/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.facebook.litho.widget.collection

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.UiThread
import com.facebook.litho.ComponentsReporter
import com.facebook.litho.debug.DebugInfoReporter
import com.facebook.litho.widget.LithoRecyclerView
import com.facebook.litho.widget.PostDispatchDrawListener

internal fun interface CollectionDataRenderedCallback {
  /**
   * @param isMounted whether the list is bound to its RecyclerView, even while the view is detached
   *   from its window or hidden. False for an update reported after unmount or release.
   * @param isDrawn whether the list's current layout shows this update's data while the list is
   *   visible to the user: attached to a visible window, with it and every ancestor `VISIBLE` and
   *   not fully transparent, and partly on screen. Stricter than [View.isShown]; always false when
   *   [isMounted] is false.
   * @param uptimeMillis [SystemClock.uptimeMillis] when the update is reported, shared by updates
   *   reported together.
   */
  fun onDataRendered(isMounted: Boolean, isDrawn: Boolean, uptimeMillis: Long)
}

/** A list `onDataRendered` whose row tracking takes only the visible rows of its latest data. */
internal interface ViewportRestoringDataRendered : (Boolean, Boolean, Long, Int, Int) -> Unit {
  fun onViewportRestored(firstVisibleIndex: Int, lastVisibleIndex: Int)
}

/**
 * Reports `onDataRendered` once the RecyclerView has drawn an applied update, as `RecyclerBinder`
 * does for the Sections-backed engine: after a draw with no pending adapter updates, or right away
 * when the view is detached or not visible to the user. Updates applied before the first mount wait
 * for it; ones pending when the view is unmounted are reported with `isMounted = false`. Like
 * `RecyclerBinder`, it drops every waiting report when more than [MAX_WAITING] wait on a mounted
 * view, and trims to [MAX_WAITING] before the first mount when [boundBeforeMount] is set.
 *
 * When the latest update is reported without a draw, its `onViewportRestored` runs after the next
 * draw that shows it.
 */
@UiThread
internal class CollectionDataRenderedDispatcher(private val boundBeforeMount: Boolean = false) :
    PostDispatchDrawListener, View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {

  private class Report(
      val sequence: Long,
      val isDataChanged: Boolean,
      val onViewportRestored: (() -> Unit)?,
      val callback: CollectionDataRenderedCallback,
  ) {
    var isMounted = true
    var isDrawn = false
  }

  private val waiting = ArrayDeque<Report>()
  private val ready = ArrayDeque<Report>()
  private val mainHandler = Handler(Looper.getMainLooper())
  private val visibleRect = Rect()
  private var recyclerView: LithoRecyclerView? = null
  private var preDrawObserver: ViewTreeObserver? = null
  private var wasMounted = false
  private var drainPosted = false
  private var lastSequence = 0L
  private var viewportRestore: (() -> Unit)? = null
  private var hasReportedDroppedBeforeMount = false

  fun bind(view: LithoRecyclerView) {
    recyclerView = view
    wasMounted = true
    view.registerPostDispatchDrawListener(this)
    view.addOnAttachStateChangeListener(this)
    if (view.isAttachedToWindow) observePreDraw(view)
    postVisibilityCheck()
  }

  fun unbind(view: LithoRecyclerView) {
    view.unregisterPostDispatchDrawListener(this)
    view.removeOnAttachStateChangeListener(this)
    stopObservingPreDraw()
    recyclerView = null
    release()
  }

  /** Reports every waiting update as not mounted. */
  fun release() {
    viewportRestore = null
    flush(isMounted = false, isDrawn = false)
  }

  fun add(
      isDataChanged: Boolean,
      onViewportRestored: (() -> Unit)? = null,
      callback: CollectionDataRenderedCallback,
  ) {
    viewportRestore = null
    val report = Report(++lastSequence, isDataChanged, onViewportRestored, callback)
    val view = recyclerView
    when {
      !wasMounted -> {
        waiting.addLast(report)
        if (boundBeforeMount && waiting.size > MAX_WAITING) trimBeforeMount()
      }
      view == null -> enqueueReady(report, isMounted = false, isDrawn = false)
      !canDraw(view) -> {
        flush(isMounted = true, isDrawn = false)
        enqueueReady(report, isMounted = true, isDrawn = false)
      }
      // Layout can apply the adapter updates before the draw that shows them.
      isDataChanged || waiting.isNotEmpty() || view.hasPendingAdapterUpdates() -> {
        // An update to off-screen rows can be applied without a layout or draw.
        if (waiting.isEmpty()) view.postInvalidateOnAnimation()
        waiting.addLast(report)
        if (waiting.size > MAX_WAITING) dropWaiting(view)
      }
      else -> enqueueReady(report, isMounted = true, isDrawn = true)
    }
  }

  override fun postDispatchDraw(childCount: Int) {
    if (waiting.isEmpty() && viewportRestore == null) return
    val view = recyclerView ?: return
    if (!canDraw(view)) {
      flush(isMounted = true, isDrawn = false)
    } else if (!view.hasPendingAdapterUpdates()) {
      flush(isMounted = true, isDrawn = true)
      viewportRestore?.let { restore ->
        viewportRestore = null
        mainHandler.postAtFrontOfQueue(restore)
      }
    }
  }

  override fun onPreDraw(): Boolean {
    checkVisibility()
    val view = recyclerView
    // Layout can apply updates to off-screen rows without redrawing the list.
    if (waiting.isNotEmpty() && view != null && !view.hasPendingAdapterUpdates()) {
      view.invalidate()
    }
    return true
  }

  override fun onViewAttachedToWindow(v: View) {
    observePreDraw(v)
    postVisibilityCheck()
  }

  override fun onViewDetachedFromWindow(v: View) {
    stopObservingPreDraw()
    postVisibilityCheck()
  }

  // Posted so a bind can see the view attach and lay out, and an unbind in the same turn wins.
  private fun postVisibilityCheck() {
    mainHandler.postAtFrontOfQueue(::checkVisibility)
  }

  private fun checkVisibility() {
    val view = recyclerView ?: return
    if (waiting.isNotEmpty() && !canDraw(view)) flush(isMounted = true, isDrawn = false)
  }

  private fun observePreDraw(view: View) {
    stopObservingPreDraw()
    preDrawObserver = view.viewTreeObserver.also { it.addOnPreDrawListener(this) }
  }

  private fun stopObservingPreDraw() {
    preDrawObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
    preDrawObserver = null
  }

  private fun flush(isMounted: Boolean, isDrawn: Boolean) {
    while (waiting.isNotEmpty()) enqueueReady(waiting.removeFirst(), isMounted, isDrawn)
  }

  private fun dropWaiting(view: LithoRecyclerView) {
    val count = waiting.size
    waiting.clear()
    ComponentsReporter.emitMessage(
        ComponentsReporter.LogLevel.ERROR,
        DATA_RENDERED_NOT_TRIGGERED,
        "onDataRendered callbacks aren't triggered as expected: dropped $count, " +
            "hasPendingAdapterUpdates(): ${view.hasPendingAdapterUpdates()}, " +
            "windowVisibility: ${view.windowVisibility}, " +
            "isComputingLayout(): ${view.isComputingLayout}",
    )
  }

  private fun trimBeforeMount() {
    if (!hasReportedDroppedBeforeMount) {
      hasReportedDroppedBeforeMount = true
      DebugInfoReporter.report(DATA_RENDERED_DROPPED_BEFORE_MOUNT) { put("waiting", waiting.size) }
    }
    val latestDataChanged = waiting.lastOrNull { it.isDataChanged }
    var excess = waiting.size - MAX_WAITING
    val iterator = waiting.iterator()
    while (excess > 0 && iterator.hasNext()) {
      if (iterator.next() !== latestDataChanged) {
        iterator.remove()
        excess--
      }
    }
  }

  private fun enqueueReady(report: Report, isMounted: Boolean, isDrawn: Boolean) {
    report.isMounted = isMounted
    report.isDrawn = isDrawn
    ready.addLast(report)
    if (drainPosted) return
    drainPosted = true
    // One posted drain, so reports queued by later flushes still run after earlier ones.
    mainHandler.postAtFrontOfQueue {
      drainPosted = false
      val uptimeMillis = SystemClock.uptimeMillis()
      while (ready.isNotEmpty()) {
        val report = ready.removeFirst()
        val view = recyclerView
        // The view can be hidden between the flush and this drain.
        val isDrawn = report.isDrawn && view != null && canDraw(view)
        if (report.isMounted && !isDrawn && view != null && report.sequence == lastSequence) {
          viewportRestore = report.onViewportRestored
        }
        report.callback.onDataRendered(report.isMounted, isDrawn, uptimeMillis)
      }
    }
  }

  private fun canDraw(view: View): Boolean {
    if (!view.isAttachedToWindow || view.windowVisibility != View.VISIBLE) return false
    var current: Any? = view
    while (current is View) {
      if (current.alpha <= 0 || current.visibility != View.VISIBLE) return false
      current = current.parent
    }
    return view.getGlobalVisibleRect(visibleRect)
  }

  internal companion object {
    const val MAX_WAITING = 20
    private const val DATA_RENDERED_NOT_TRIGGERED = "Collection:DataRenderedNotTriggered"
    private const val DATA_RENDERED_DROPPED_BEFORE_MOUNT =
        "Collection:DataRenderedDroppedBeforeMount"
  }
}
