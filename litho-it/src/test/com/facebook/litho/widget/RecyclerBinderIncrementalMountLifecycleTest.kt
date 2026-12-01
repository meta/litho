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

package com.facebook.litho.widget

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.Component
import com.facebook.litho.ComponentContext
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.LithoConfiguration
import com.facebook.litho.LithoPrimitive
import com.facebook.litho.LithoView
import com.facebook.litho.PrimitiveComponent
import com.facebook.litho.PrimitiveComponentScope
import com.facebook.litho.Size
import com.facebook.litho.SizeSpec.EXACTLY
import com.facebook.litho.SizeSpec.makeSizeSpec
import com.facebook.litho.Style
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.config.UnmountOnDetach
import com.facebook.litho.flexbox.flex
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.RenderCoreSystrace
import com.facebook.rendercore.extensions.VisibilityChangeReason
import com.facebook.rendercore.incrementalmount.GapWorkerMode
import com.facebook.rendercore.incrementalmount.IncrementalMountGapWorker
import com.facebook.rendercore.primitives.FixedSizeLayoutBehavior
import com.facebook.rendercore.primitives.MountBehavior
import com.facebook.rendercore.primitives.ViewAllocator
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * How incremental mount and the gap worker behave through the real [RecyclerView] lifecycle of a
 * [RecyclerBinder] row: the view cache, a wrapped item view, the RecyclerView itself detaching,
 * scrap during a layout pass and change animations. The gap worker's clock is pinned at 0, so no
 * frame deadline is reached. Each row is [ROW_HEIGHT] tall with [ITEMS_PER_ROW] items of
 * [ITEM_HEIGHT]; the list is [LIST_HEIGHT] tall, so row 0 is fully shown and row 1 half shown.
 *
 * A test that turns on [ComponentsConfiguration.gapWorkerTracksTreeLifecycle] has a twin, named
 * "without the fix", that leaves it off and shows the old behaviour.
 */
@RunWith(LithoTestRunner::class)
class RecyclerBinderIncrementalMountLifecycleTest {

  private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

  /** The content each item has bound, until it unbinds; it is mounted while it has a parent. */
  private val contents = Array(ROW_COUNT) { arrayOfNulls<View>(ITEMS_PER_ROW) }

  @Before
  fun setUp() {
    IncrementalMountGapWorker.resetWorkerForTesting()
    IncrementalMountGapWorker.get(null, RenderCoreSystrace.getInstance()) { 0L }
  }

  @After
  fun tearDown() {
    IncrementalMountGapWorker.resetWorkerForTesting()
  }

  // Control: a row whose LithoView is the item view, scrolled past its top and moved into the view
  // cache, is drained.
  @Test
  fun `a row scrolled past its top and moved into the view cache is drained`() {
    val list = TestList(GapWorkerMode.COST_AWARE_PREMOUNT_WITH_OFFSCREEN_DRAIN, wrapped = false)
    list.runFrames()
    assertThat(mountedItems(0)).containsExactly(true, true, true, true)

    list.scrollBy(10)
    list.scrollBy(ROW_HEIGHT * 2)
    assertThat(list.isInViewCache(0)).describedAs("row 0 in the view cache").isTrue()
    list.runFrames()

    assertThat(list.delegate.recycleCount).isEqualTo(0)
    assertThat(mountedItems(0)).containsExactly(false, false, false, false)
  }

  // A wrapped row, as some apps build it: the item view is a FrameLayout holding the LithoView. The
  // RecyclerView never offsets the LithoView itself, so here the scroll is forwarded, as a product
  // listener would. The drain is requested, then cancelled because the wrapper parent makes the
  // root look in use, so the row keeps its content until it is recycled. No switch changes that.
  @Test
  fun `a wrapped row scrolled past its top and moved into the view cache keeps its content`() {
    assertThat(wrappedRowAfterMoveToViewCache(forwardScroll = true))
        .containsExactly(true, true, true, true)
  }

  // Without forwarding, the wrapped LithoView never sees a measured scroll, so it is never marked
  // as scrolled past its top and no drain is even requested.
  @Test
  fun `a wrapped row without forwarded scrolls keeps its content in the view cache`() {
    assertThat(wrappedRowAfterMoveToViewCache(forwardScroll = false))
        .containsExactly(true, true, true, true)
  }

  private fun wrappedRowAfterMoveToViewCache(forwardScroll: Boolean): List<Boolean> {
    val list = TestList(GapWorkerMode.COST_AWARE_PREMOUNT_WITH_OFFSCREEN_DRAIN, wrapped = true)
    list.forwardScrollToLithoViews = forwardScroll
    list.runFrames()
    assertThat(mountedItems(0)).containsExactly(true, true, true, true)

    list.scrollBy(10)
    list.scrollBy(ROW_HEIGHT * 2)
    assertThat(list.isInViewCache(0)).describedAs("row 0 in the view cache").isTrue()
    list.runFrames()

    assertThat(list.delegate.recycleCount).isEqualTo(0)
    return mountedItems(0)
  }

  // Through the view cache in COST_AWARE_PREMOUNT, which keeps off-screen content until teardown by
  // design: a row keeps everything, even with UnmountOnDetach.Always. On the way back it is neither
  // rebound nor registered again.
  @Test
  fun `a COST_AWARE_PREMOUNT row keeps its content across the view cache`() {
    val (afterDetach, afterReturn) =
        rowThroughViewCache(GapWorkerMode.COST_AWARE_PREMOUNT, tracksTreeLifecycle = true)

    assertThat(afterDetach).containsExactly(true, true, true, true)
    assertThat(afterReturn).containsExactly(true, true, true, true)
  }

  // Through the view cache in COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT with
  // UnmountOnDetach.Always: the detach releases everything, premounted items included, without
  // recording anything as scrolled past; the gap worker premounts nothing while the row is away and
  // premounts its off-screen content again once it is back, without a rebind or a new registration.
  @Test
  fun `a row back from the view cache gets its off-screen items premounted again`() {
    val (afterDetach, afterReturn) =
        rowThroughViewCache(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = true,
        )

    assertThat(afterDetach).containsExactly(false, false, false, false)
    assertThat(afterReturn).containsExactly(true, true, true, true)
  }

  // Old behaviour, switch off: the detach keeps all of the row's content in the view cache, since
  // its last pass was not a measured scroll.
  @Test
  fun `a row back from the view cache without the fix`() {
    val (afterDetach, afterReturn) =
        rowThroughViewCache(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = false,
        )

    assertThat(afterDetach).describedAs("after the detach").containsExactly(true, true, true, true)
    assertThat(afterReturn).describedAs("after the return").containsExactly(true, true, true, true)
  }

  /**
   * Row 1, half shown and premounted, leaves into the view cache and comes back half shown, with
   * UnmountOnDetach.Always. Returns row 1's mounted items after the detach and after the return.
   */
  private fun rowThroughViewCache(
      gapWorkerMode: GapWorkerMode,
      tracksTreeLifecycle: Boolean,
  ): Pair<List<Boolean>, List<Boolean>> {
    val list = TestList(gapWorkerMode, wrapped = false, UnmountOnDetach.Always, tracksTreeLifecycle)
    list.runFrames()
    assertThat(mountedItems(1)).containsExactly(true, true, true, true)
    val bindsBefore = list.delegate.boundPositions.size
    val registrationsBefore = list.registrationCount

    list.scrollBy(ROW_HEIGHT * 2 + 10)
    assertThat(list.isInViewCache(1)).describedAs("row 1 in the view cache").isTrue()
    list.runFrames()
    val afterDetach = mountedItems(1)
    list.scrollBy(-(ROW_HEIGHT * 2 + 10))
    list.runFrames()

    assertThat(list.bindsSinceAtPositions(bindsBefore, 0, 1))
        .describedAs("rebinds of rows 0 and 1")
        .isEqualTo(0)
    assertThat(list.registrationsSinceForRows(registrationsBefore, 0, 1)).isEqualTo(0)
    assertThat(list.delegate.recycleCount).isEqualTo(0)
    return afterDetach to mountedItems(1)
  }

  // The RecyclerView itself is detached (a tab switch) and reattached. Its rows stay its children
  // and are not recycled; the drain a row requests at detach is cancelled because the row still has
  // a parent, so its content stays.
  @Test
  fun `rows of a detached RecyclerView are neither recycled nor drained`() {
    val list = TestList(GapWorkerMode.COST_AWARE_PREMOUNT_WITH_OFFSCREEN_DRAIN, wrapped = false)
    list.runFrames()
    list.scrollBy(10)
    assertThat(mountedItems(0)).containsExactly(true, true, true, true)

    list.detachRecyclerView()
    list.runFrames()

    assertThat(list.delegate.recycleCount).isEqualTo(0)
    assertThat(list.detachCountForRow(0)).isEqualTo(1)
    assertThat(mountedItems(0)).containsExactly(true, true, true, true)

    list.attachRecyclerView()
    list.runFrames()
    assertThat(mountedItems(0)).containsExactly(true, true, true, true)
  }

  // A detached and reattached RecyclerView with UnmountOnDetach.Always, switch off (the old
  // behaviour): the detach unmounts the rows' content except, in the premount modes, the items
  // premounted and never seen, and after the RecyclerView is reattached nothing more is mounted
  // until the next scroll, in OFF too. This may be a Robolectric artifact: no traversal lays the
  // rows out again with changed bounds.
  @Test
  fun `rows of a reattached RecyclerView stay as the detach left them until the next scroll without the fix`() {
    for (gapWorkerMode in
        listOf(GapWorkerMode.OFF, GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT)) {
      val (afterDetach, afterReattach, _) =
          rowsAroundRecyclerViewReattach(gapWorkerMode, tracksTreeLifecycle = false)
      assertThat(afterReattach).describedAs("$gapWorkerMode").isEqualTo(afterDetach)
      assertThat(afterDetach.take(3))
          .describedAs("$gapWorkerMode, on-screen items after the detach")
          .containsExactly(false, false, false)
      shadowOf(Looper.getMainLooper()).unPause()
    }
  }

  // A detached and reattached RecyclerView in COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT with
  // UnmountOnDetach.Always: the detach releases all of row 1's items without recording them as
  // scrolled past, and after the reattach its content, on screen or not, is premounted again.
  @Test
  fun `rows of a reattached RecyclerView get their off-screen items premounted again`() {
    val (afterDetach, afterReattach, afterScroll) =
        rowsAroundRecyclerViewReattach(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = true,
        )

    assertThat(afterDetach)
        .describedAs("after the detach")
        .containsExactly(false, false, false, false)
    // The gap worker mounts the row again right after the reattach, before any scroll.
    assertThat(afterReattach)
        .describedAs("after the reattach")
        .containsExactly(true, true, true, true)
    assertThat(afterScroll).describedAs("after the scroll").containsExactly(true, true, true, true)
  }

  // Old behaviour, switch off: the detach keeps the item premounted and never seen, and the others
  // mount again only with the next scroll.
  @Test
  fun `rows of a reattached RecyclerView without the fix`() {
    val (afterDetach, afterReattach, afterScroll) =
        rowsAroundRecyclerViewReattach(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = false,
        )

    assertThat(afterDetach)
        .describedAs("after the detach")
        .containsExactly(false, false, false, true)
    assertThat(afterReattach)
        .describedAs("after the reattach")
        .containsExactly(false, false, false, true)
    assertThat(afterScroll).describedAs("after the scroll").containsExactly(true, true, true, true)
  }

  /**
   * Scrolls by 10, detaches and reattaches the RecyclerView with UnmountOnDetach.Always, then
   * scrolls by 1. Returns row 1's mounted items after the detach, after the reattach and after that
   * scroll; row 1 then shows [190, 300) of the list, so its items 0 to 2 are on screen.
   */
  private fun rowsAroundRecyclerViewReattach(
      gapWorkerMode: GapWorkerMode,
      tracksTreeLifecycle: Boolean,
  ): Triple<List<Boolean>, List<Boolean>, List<Boolean>> {
    for (row in 0 until ROW_COUNT) contents[row].fill(null)
    IncrementalMountGapWorker.resetWorkerForTesting()
    IncrementalMountGapWorker.get(null, RenderCoreSystrace.getInstance()) { 0L }
    val list = TestList(gapWorkerMode, wrapped = false, UnmountOnDetach.Always, tracksTreeLifecycle)
    list.runFrames()
    list.scrollBy(10)

    list.detachRecyclerView()
    list.runFrames()
    val afterDetach = mountedItems(1)
    assertThat(list.delegate.recycleCount).isEqualTo(0)
    list.attachRecyclerView()
    list.runFrames()
    val afterReattach = mountedItems(1)
    list.scrollBy(1)
    list.runFrames()

    return Triple(afterDetach, afterReattach, mountedItems(1))
  }

  // A full layout pass scraps every row with detachViewFromParent and puts it back. The rows go
  // parent-null while still attached to the window, BaseMountingView.onDetached is not called, and
  // nothing is unmounted.
  @Test
  fun `a layout pass scraps rows without detaching or unmounting them`() {
    val list = TestList(GapWorkerMode.COST_AWARE_PREMOUNT_WITH_OFFSCREEN_DRAIN, wrapped = false)
    list.runFrames()
    val mountedBefore = (0 until 2).map { row -> mountedItems(row) }

    list.recyclerView.requestLayout()
    list.layout()

    assertThat(list.recyclerView.scrappedWhileAttached).isGreaterThan(0)
    assertThat(list.recyclerView.scrappedWhileDetached).isEqualTo(0)
    assertThat(list.detachCountForRow(0)).isEqualTo(0)
    assertThat((0 until 2).map { row -> mountedItems(row) }).isEqualTo(mountedBefore)
  }

  // With change animations on, a change without a payload makes the RecyclerView bind the changed
  // position to a second view holder while the old one is still attached for the cross-fade.
  // RecyclerBinder binds the row's single ComponentTree to the new LithoView.
  @Test
  fun `a change animation binds the same ComponentTree to a second LithoView`() {
    val list = TestList(
        GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
        wrapped = false,
        itemAnimator = DefaultItemAnimator().apply { supportsChangeAnimations = true },
    )
    list.runFrames()
    val oldView = list.lithoViewAt(0)
    val tree = requireNotNull(oldView.componentTree)
    val bindsBefore = list.delegate.boundPositions.size
    val registrationsBefore = list.registrationCount

    list.binder.updateItemAt(0, list.rowRenderInfo(0, generation = 1))
    list.binder.notifyChangeSetComplete(true, null)
    list.runFrames(count = 1)
    val rebindsFromUpdate = list.bindsSinceAtPositions(bindsBefore, 0)
    // What RecyclerBinder does once the row's new size is known (notifyUpdatedItem); called here
    // directly so the test does not depend on when the background layout finishes.
    requireNotNull(list.recyclerView.adapter).notifyItemChanged(0)
    list.layout()

    val views = list.recyclerView.lithoViews()
    val newView = views.firstOrNull { view -> view !== oldView && list.positionOf(view) == 0 }
    val observations = linkedMapOf<String, Any?>()
    observations["rebindsFromUpdateOnly"] = rebindsFromUpdate
    observations["rebindsOfRow0"] = list.bindsSinceAtPositions(bindsBefore, 0)
    observations["childLithoViews"] = views.size
    observations["secondViewForRow0"] = newView != null
    observations["viewsWithTree"] = views.count { view -> view.componentTree === tree }
    observations["oldViewAttached"] = oldView.isAttachedToWindow
    observations["oldViewHasTree"] = oldView.componentTree === tree
    observations["newViewHasTree"] = newView?.componentTree === tree
    observations["oldViewMountItems"] = oldView.mountDelegateTarget.getMountItemCount()
    observations["newViewRegistered"] =
        newView != null && list.registrations.size > registrationsBefore

    // Let a cross-fade end, if any; the old holder is then recycled.
    list.runFrames(count = 60)
    observations["recycleCountAfterAnimation"] = list.delegate.recycleCount
    observations["oldViewHasTreeAfterAnimation"] = oldView.componentTree === tree
    observations["oldViewStillChild"] = oldView.parent === list.recyclerView
    observations["oldViewMountItemsAfterAnimation"] =
        oldView.mountDelegateTarget.getMountItemCount()
    observations["newViewHasTreeAfterAnimation"] = newView?.componentTree === tree
    observations["row0MountedAfterAnimation"] = mountedItems(0)

    // RecyclerView binds the changed position to a second holder; RecyclerBinder moves the row's
    // single ComponentTree to the new LithoView while the old one is still attached.
    assertThat(observations["secondViewForRow0"]).isEqualTo(true)
    assertThat(observations["oldViewAttached"]).isEqualTo(true)
    assertThat(observations["oldViewHasTree"]).isEqualTo(false)
    assertThat(observations["newViewHasTree"]).isEqualTo(true)
    assertThat(mountedItems(0)).containsExactly(true, true, true, true)
  }

  private fun mountedItems(row: Int): List<Boolean> =
      contents[row].map { content -> content?.parent != null }

  /** A RecyclerView that records whether scrapped rows are still attached to the window. */
  private class TrackingRecyclerView(context: Context) : RecyclerView(context) {
    var scrappedWhileAttached = 0
    var scrappedWhileDetached = 0

    override fun detachViewFromParent(index: Int) {
      val child = getChildAt(index)
      super.detachViewFromParent(index)
      if (child != null) {
        if (child.isAttachedToWindow && child.parent == null) {
          scrappedWhileAttached++
        } else {
          scrappedWhileDetached++
        }
      }
    }

    fun lithoViews(): List<LithoView> =
        (0 until childCount).mapNotNull { index ->
          val child = getChildAt(index)
          child as? LithoView ?: (child as? ViewGroup)?.getChildAt(0) as? LithoView
        }
  }

  /** A LithoView that counts registrations and detaches, keyed by the row it was last bound to. */
  private inner class CountingLithoView(context: ComponentContext, val list: TestList) :
      LithoView(context) {
    var row = -1

    override fun onRegisterForPremount(frameTimeMs: Long?) {
      list.registrations.add(row)
      super.onRegisterForPremount(frameTimeMs)
    }

    override fun onDetached() {
      list.detaches.add(row)
      super.onDetached()
    }
  }

  private class TestHolder(itemView: View, override val lithoView: LithoView) :
      RecyclerBinderViewHolder(itemView) {
    var wrapped = false

    override fun setLithoViewLayoutParams(
        lithoView: LithoView?,
        width: Int,
        height: Int,
        widthSpec: Int,
        heightSpec: Int,
        isFullSpan: Boolean,
    ) {
      val params =
          RecyclerViewLayoutManagerOverrideParams(width, height, widthSpec, heightSpec, isFullSpan)
      if (wrapped) {
        itemView.layoutParams = params
        lithoView?.layoutParams =
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
      } else {
        lithoView?.layoutParams = params
      }
    }
  }

  private inner class TestDelegate(private val list: TestList, private val wrapped: Boolean) :
      RecyclerBinderAdapterDelegate<RecyclerBinderViewHolder> {
    var bindCount = 0
    var recycleCount = 0
    val boundPositions = mutableListOf<Int>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerBinderViewHolder {
      val lithoView = CountingLithoView(list.context, list)
      if (!wrapped) {
        return TestHolder(lithoView, lithoView)
      }
      val frame = FrameLayout(parent.context)
      frame.addView(lithoView)
      return TestHolder(frame, lithoView).apply { this.wrapped = true }
    }

    override fun onBindViewHolder(
        viewHolder: RecyclerBinderViewHolder,
        position: Int,
        componentTree: ComponentTree?,
        renderInfo: RenderInfo?,
    ) {
      bindCount++
      boundPositions.add(position)
      (viewHolder.lithoView as CountingLithoView).row = position
    }

    override fun onViewRecycled(viewHolder: RecyclerBinderViewHolder) {
      recycleCount++
    }

    override fun hasStableIds(): Boolean = false

    override fun getItemId(position: Int): Long = position.toLong()
  }

  private inner class TestList(
      gapWorkerMode: GapWorkerMode,
      wrapped: Boolean,
      unmountOnDetach: UnmountOnDetach = UnmountOnDetach.Never,
      tracksTreeLifecycle: Boolean = false,
      itemAnimator: RecyclerView.ItemAnimator? = null,
  ) {
    val context: ComponentContext
    val recyclerView = TrackingRecyclerView(activity)
    private val container = FrameLayout(activity)
    val binder: RecyclerBinder
    val delegate: TestDelegate
    val registrations = mutableListOf<Int>()
    val detaches = mutableListOf<Int>()
    var forwardScrollToLithoViews = false
    private val listSpec = makeSizeSpec(LIST_HEIGHT, EXACTLY)
    private val widthSpec = makeSizeSpec(WIDTH, EXACTLY)

    val registrationCount: Int
      get() = registrations.size

    init {
      recyclerView.itemAnimator = itemAnimator
      container.addView(recyclerView, FrameLayout.LayoutParams(WIDTH, LIST_HEIGHT))
      val config =
          ComponentsConfiguration.defaultInstance.copy(
              gapWorkerMode = gapWorkerMode,
              unmountOnDetach = unmountOnDetach,
              gapWorkerTracksTreeLifecycle = tracksTreeLifecycle,
              pauseMountingWhileHidden = false,
          )
      context = ComponentContext(activity, LithoConfiguration(activity, config))
      delegate = TestDelegate(this, wrapped)
      binder =
          RecyclerBinder.Builder()
              .layoutInfo(LinearLayoutInfo(activity, RecyclerView.VERTICAL, false))
              .recyclerBinderConfig(RecyclerBinderConfig(itemViewCacheSize = VIEW_CACHE_SIZE))
              .setAdapterDelegate(delegate)
              .build(context)
      for (row in 0 until ROW_COUNT) {
        binder.insertItemAt(row, rowRenderInfo(row))
      }
      binder.notifyChangeSetComplete(true, null)
      binder.measure(Size(), widthSpec, listSpec, null)
      // Legacy looper mode runs a posted task at once, which would run the worker inside the bind,
      // before the row's first mount. Paused, it runs after the layout, as on a device, and then
      // only per frame.
      shadowOf(Looper.getMainLooper()).pause()
      binder.mount(recyclerView)
      activity.setContentView(
          container,
          ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, LIST_HEIGHT),
      )
      shadowOf(Looper.getMainLooper()).idleFor(17, TimeUnit.MILLISECONDS)
    }

    fun rowRenderInfo(row: Int, generation: Int = 0): RenderInfo =
        ComponentRenderInfo.create().component(Row(row, generation)).build()

    fun runFrames(count: Int = FRAMES) {
      repeat(count) { shadowOf(Looper.getMainLooper()).idleFor(17, TimeUnit.MILLISECONDS) }
    }

    fun layout() {
      recyclerView.measure(widthSpec, listSpec)
      recyclerView.layout(0, 0, WIDTH, LIST_HEIGHT)
    }

    fun scrollBy(dy: Int) {
      recyclerView.scrollBy(0, dy)
      if (forwardScrollToLithoViews) {
        recyclerView.lithoViews().forEach { view ->
          view.notifyVisibleBoundsChanged(VisibilityChangeReason.SCROLL)
        }
      }
    }

    fun lithoViewAt(position: Int): LithoView =
        recyclerView.lithoViews().first { view -> positionOf(view) == position }

    fun positionOf(view: LithoView): Int {
      val itemView = if (view.parent === recyclerView) view else view.parent as View
      return recyclerView.getChildAdapterPosition(itemView)
    }

    /** Row [position] is bound to a holder that is not a child of the RecyclerView. */
    fun isInViewCache(position: Int): Boolean =
        recyclerView.lithoViews().none { view -> positionOf(view) == position } &&
            delegate.recycleCount == 0

    fun bindsSinceAtPositions(since: Int, vararg positions: Int): Int =
        delegate.boundPositions.drop(since).count { position -> position in positions }

    fun registrationsSinceForRows(since: Int, vararg rows: Int): Int =
        registrations.drop(since).count { row -> row in rows }

    fun detachCountForRow(row: Int): Int = detaches.count { detachedRow -> detachedRow == row }

    fun detachRecyclerView() {
      container.removeView(recyclerView)
    }

    fun attachRecyclerView() {
      container.addView(recyclerView, FrameLayout.LayoutParams(WIDTH, LIST_HEIGHT))
      layout()
    }
  }

  private inner class Row(private val row: Int, private val generation: Int) : KComponent() {
    override fun ComponentScope.render(): Component = Column {
      for (item in 0 until ITEMS_PER_ROW) {
        child(Item(row, item, generation))
      }
    }
  }

  private inner class Item(
      private val row: Int,
      private val item: Int,
      private val generation: Int,
  ) : PrimitiveComponent() {
    override fun PrimitiveComponentScope.render(): LithoPrimitive = LithoPrimitive(
        // Generation 1 makes item 0 taller, so the row's size changes and RecyclerBinder notifies
        // the adapter of the change.
        layoutBehavior =
            FixedSizeLayoutBehavior(
                WIDTH,
                if (generation == 1 && item == 0) ITEM_HEIGHT * 2 else ITEM_HEIGHT,
            ),
        mountBehavior =
            MountBehavior(ViewAllocator { context -> View(context) }) {
              bind(row, item, generation) { content ->
                contents[row][item] = content
                // The pool can hand this view to another item right after.
                onUnbind { if (contents[row][item] === content) contents[row][item] = null }
              }
            },
        // Items keep their height and overflow the row rather than shrink into it.
        style = Style.flex(shrink = 0f),
    )
  }

  private companion object {
    const val ROW_COUNT = 8
    const val ITEMS_PER_ROW = 4
    const val WIDTH = 100
    const val ITEM_HEIGHT = 50
    const val ROW_HEIGHT = ITEM_HEIGHT * ITEMS_PER_ROW
    const val LIST_HEIGHT = 300
    const val VIEW_CACHE_SIZE = 2
    const val FRAMES = 10
  }
}
