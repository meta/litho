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

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Point
import android.graphics.Rect
import android.os.Looper
import android.view.View
import androidx.core.graphics.createBitmap
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.widget.LithoRecyclerView
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class CollectionDataRenderedDeliveryTest {
  private class ProbeView(context: Context) : LithoRecyclerView(context) {
    var draws = 0
    var drawRequests = 0
    var visibleRectChecks = 0

    override fun postInvalidateOnAnimation() {
      drawRequests++
      super.postInvalidateOnAnimation()
    }

    var invalidations = 0

    override fun invalidate() {
      invalidations++
      super.invalidate()
    }

    override fun getWindowVisibility(): Int = VISIBLE

    override fun getGlobalVisibleRect(r: Rect, globalOffset: Point?): Boolean {
      visibleRectChecks++
      return true
    }

    override fun dispatchDraw(canvas: Canvas) {
      draws++
      super.dispatchDraw(canvas)
    }
  }

  private class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var count = 0

    override fun getItemCount(): Int = count

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int) =
        object :
            RecyclerView.ViewHolder(
                View(parent.context).apply {
                  layoutParams = RecyclerView.LayoutParams(20, 20)
                },
            ) {}

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
  }

  private class Fixture {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val view = ProbeView(activity)
    val adapter = Adapter()
    val dispatcher = CollectionDataRenderedDispatcher()
    val reports = mutableListOf<String>()

    init {
      activity.setContentView(view)
      view.layoutManager = LinearLayoutManager(activity)
      view.adapter = adapter
      layout()
      dispatcher.bind(view)
    }

    fun layout() {
      val spec = View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY)
      view.measure(spec, spec)
      view.layout(0, 0, 100, 100)
    }

    fun draw() {
      view.draw(Canvas(createBitmap(100, 100)))
    }

    fun insert() {
      adapter.count++
      adapter.notifyItemInserted(adapter.count - 1)
    }

    fun add(name: String, changed: Boolean = true) {
      dispatcher.add(changed) { mounted, _, _ -> reports.add("$name:$mounted") }
    }

    fun idle() = shadowOf(Looper.getMainLooper()).idle()
  }

  @Test
  fun visibleInsertControl_waitsForDraw() {
    val f = Fixture()
    f.insert()
    assertThat(f.view.isAttachedToWindow && f.view.isShown && f.view.hasPendingAdapterUpdates())
        .isTrue()
    f.add("changed")
    f.layout()
    assertThat(f.view.hasPendingAdapterUpdates()).isFalse()
    f.idle()
    assertThat(f.reports).isEmpty()
    f.draw()
    f.idle()
    assertThat(f.reports).containsExactly("changed:true")
  }

  @Test
  fun layoutAndANoopDoNotCertifyAPreviouslyPendingDraw() {
    val f = Fixture()
    f.insert()
    assertThat(f.view.isAttachedToWindow && f.view.isShown && f.view.hasPendingAdapterUpdates())
        .isTrue()
    f.add("changed")
    val drawsBeforeLayout = f.view.draws
    f.layout()
    assertThat(f.view.hasPendingAdapterUpdates()).isFalse()
    f.add("noop", changed = false)
    f.idle()
    assertThat(f.view.draws).isEqualTo(drawsBeforeLayout)
    val beforeDraw = f.reports.toList()
    f.draw()
    f.idle()
    assertThat(f.reports).containsExactly("changed:true", "noop:true")
    assertThat(beforeDraw).describedAs("reports before any draw").isEmpty()
  }

  @Test
  fun aRetainedViewDetachFlushesTheEarlierPendingReport() {
    val f = Fixture()
    f.insert()
    assertThat(f.view.isAttachedToWindow && f.view.isShown && f.view.hasPendingAdapterUpdates())
        .isTrue()
    f.add("before-detach")
    f.activity.setContentView(View(f.activity))
    assertThat(f.view.isAttachedToWindow).isFalse()
    f.idle()
    val afterDetach = f.reports.toList()
    f.add("while-detached")
    f.idle()
    assertThat(f.reports).containsExactly("before-detach:true", "while-detached:true")
    assertThat(afterDetach)
        .describedAs("reports on detach while mount binder is retained")
        .containsExactly("before-detach:true")
  }

  @Test
  fun drawsAfterTheQueueDrainsSkipTheVisibilityCheck() {
    val f = Fixture()
    f.insert()
    f.add("changed")
    f.layout()
    f.draw()
    f.idle()
    assertThat(f.reports).containsExactly("changed:true")
    f.view.visibleRectChecks = 0
    repeat(10) { f.draw() }
    f.idle()
    assertThat(f.view.visibleRectChecks).isEqualTo(0)
  }

  @Test
  fun reattachingToAnotherWindowObservesThatWindowsPreDraw() {
    val f = Fixture()
    val otherActivity = Robolectric.buildActivity(Activity::class.java).setup().get()
    f.idle()
    f.insert()
    f.add("held")
    f.idle()
    val oldObserver = f.view.viewTreeObserver
    f.activity.setContentView(View(f.activity))
    otherActivity.setContentView(f.view)
    assertThat(f.view.viewTreeObserver).isNotSameAs(oldObserver)
    f.idle()
    assertThat(f.reports).isEmpty()
    f.view.alpha = 0f
    f.view.viewTreeObserver.dispatchOnPreDraw()
    f.idle()
    assertThat(f.reports).containsExactly("held:true")
  }

  @Test
  fun hiddenByAlpha_reportsWithoutADraw() {
    val f = Fixture()
    f.view.alpha = 0f
    assertThat(f.view.isAttachedToWindow && f.view.isShown).isTrue()
    f.insert()
    assertThat(f.view.hasPendingAdapterUpdates()).isTrue()
    f.add("alpha")
    f.idle()
    val hiddenReports = f.reports.toList()
    f.dispatcher.unbind(f.view)
    f.idle()
    assertThat(f.reports).hasSize(1)
    assertThat(hiddenReports).containsExactly("alpha:true")
  }

  @Test
  fun immediateBatchesDeliverInTheSameOrderAsApplied() {
    val f = Fixture()
    f.activity.setContentView(View(f.activity))
    assertThat(f.view.isAttachedToWindow).isFalse()
    f.add("first")
    f.add("second")
    assertThat(f.reports).isEmpty()
    f.idle()
    assertThat(f.reports).containsExactly("first:true", "second:true")
  }

  @Test
  fun moreThanTheLimitWaitingOnAMountedView_areDroppedAsInRecyclerBinder() {
    val f = Fixture()
    f.insert()
    repeat(CollectionDataRenderedDispatcher.MAX_WAITING + 1) { i ->
      f.insert()
      f.add("$i")
    }
    f.layout()
    f.draw()
    f.idle()
    assertThat(f.reports).isEmpty()
  }

  @Test
  fun firstMountCanAttachAndDrawBeforeTheDetachedFallback() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val view = ProbeView(activity)
    val dispatcher = CollectionDataRenderedDispatcher()
    val reports = mutableListOf<Pair<Boolean, Boolean>>()
    dispatcher.add(true) { mounted, drawn, _ -> reports.add(mounted to drawn) }
    dispatcher.bind(view)
    activity.setContentView(view)
    val spec = View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY)
    view.layoutManager = LinearLayoutManager(activity)
    view.adapter = Adapter().apply { count = 1 }
    view.measure(spec, spec)
    view.layout(0, 0, 100, 100)
    val looper = shadowOf(Looper.getMainLooper())
    looper.idle()
    assertThat(reports).isEmpty()
    view.draw(Canvas(createBitmap(100, 100)))
    looper.idle()
    assertThat(reports).containsExactly(true to true)
  }

  @Test
  fun actualUnmountWinsOverDetachInTheSameTurn() {
    val f = Fixture()
    f.insert()
    f.add("held")
    f.activity.setContentView(View(f.activity))
    f.dispatcher.unbind(f.view)
    f.idle()
    assertThat(f.reports).containsExactly("held:false")
  }

  @Test
  fun becomingHiddenCompletesAReportWithoutAnotherUpdateOrDraw() {
    val f = Fixture()
    f.insert()
    f.add("held")
    f.idle()
    assertThat(f.reports).isEmpty()
    val drawCount = f.view.draws
    f.view.visibility = View.INVISIBLE
    // Robolectric does not run the traversal that hiding the view schedules.
    f.view.viewTreeObserver.dispatchOnPreDraw()
    f.idle()
    assertThat(f.view.draws).isEqualTo(drawCount)
    assertThat(f.reports).containsExactly("held:true")
  }

  @Test
  fun hiddenReportRestoresOnlyTheLatestViewportWithoutAnotherReport() {
    val f = Fixture()
    f.view.alpha = 0f
    val restored = mutableListOf<String>()
    f.dispatcher.add(false, onViewportRestored = { restored.add("old") }) { mounted, _, _ ->
      f.reports.add("old:$mounted")
    }
    f.dispatcher.add(false, onViewportRestored = { restored.add("latest") }) { mounted, _, _ ->
      f.reports.add("latest:$mounted")
    }
    f.idle()
    assertThat(f.reports).containsExactly("old:true", "latest:true")
    assertThat(restored).isEmpty()

    f.view.alpha = 1f
    f.draw()
    f.idle()
    f.draw()
    f.idle()
    assertThat(restored).containsExactly("latest")
    assertThat(f.reports).containsExactly("old:true", "latest:true")
  }

  @Test
  fun hidingWhileDrainingRestoresTheLastReportsViewportOnNextDraw() {
    val f = Fixture()
    f.idle()
    val restored = mutableListOf<String>()
    f.dispatcher.add(false) { _, viewport, _ ->
      assertThat(viewport).isTrue()
      f.reports.add("first")
      f.view.alpha = 0f
    }
    f.dispatcher.add(false, onViewportRestored = { restored.add("latest") }) { _, viewport, _ ->
      assertThat(viewport).isFalse()
      f.reports.add("latest")
    }
    f.idle()
    assertThat(f.reports).containsExactly("first", "latest")
    assertThat(restored).isEmpty()
    f.view.alpha = 1f
    f.draw()
    f.idle()
    assertThat(restored).containsExactly("latest")
    assertThat(f.reports).containsExactly("first", "latest")
  }

  @Test
  fun aPreDrawAfterLayoutAppliedTheUpdate_invalidatesTheList() {
    val f = Fixture()
    f.insert()
    f.add("changed")
    f.layout()
    assertThat(f.view.hasPendingAdapterUpdates()).isFalse()
    f.view.invalidations = 0

    f.view.viewTreeObserver.dispatchOnPreDraw()

    assertThat(f.view.invalidations).isPositive()
    f.draw()
    f.idle()
    assertThat(f.reports).containsExactly("changed:true")
  }

  @Test
  fun offscreenAdapterChangeRequestsADraw() {
    val f = Fixture()
    f.idle()
    val before = f.view.drawRequests
    f.insert()
    f.add("changed")
    assertThat(f.view.drawRequests).isEqualTo(before + 1)
    f.add("noop", changed = false)
    assertThat(f.view.drawRequests).isEqualTo(before + 1)
  }

  @Test
  fun reentrantEnqueueDoesNotOvertakeReportsAlreadyReady() {
    val f = Fixture()
    f.activity.setContentView(View(f.activity))
    f.dispatcher.add(true) { mounted, _, _ ->
      f.reports.add("first:$mounted")
      f.add("reentrant")
    }
    f.add("second")
    f.idle()
    assertThat(f.reports).containsExactly("first:true", "second:true", "reentrant:true")
  }
}
