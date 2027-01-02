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

package com.facebook.litho

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.facebook.litho.binders.viewBinder
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.config.UnmountOnDetach
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.BinderScope
import com.facebook.rendercore.RenderUnit
import com.facebook.rendercore.extensions.VisibilityChangeReason
import com.facebook.rendercore.incrementalmount.GapWorkerMode
import com.facebook.rendercore.incrementalmount.IncrementalMountGapWorker
import com.facebook.rendercore.primitives.FixedSizeLayoutBehavior
import com.facebook.rendercore.primitives.MountBehavior
import com.facebook.rendercore.primitives.ViewAllocator
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * How incremental mount behaves as seen through [BaseMountingView]: visible-bounds requests that
 * arrive during a mount, the request RecyclerBinder runs at every bind, and detaches with
 * UnmountOnDetach.Always. Three items of [ITEM_HEIGHT] are stacked in a view of [VIEW_HEIGHT]: item
 * 0 is [0, 20), item 1 is [20, 40), item 2 is [40, 60).
 *
 * A test that turns on [ComponentsConfiguration.preciseVisibleBoundsRequests] or
 * [ComponentsConfiguration.gapWorkerTracksTreeLifecycle] has a twin, named "without the fix", that
 * leaves it off and shows the old behaviour.
 */
@RunWith(LithoTestRunner::class)
class BaseMountingViewIncrementalMountContractsTest {

  private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  private val container = FrameLayout(activity)

  /** The content each item has bound, until it unbinds; it is mounted while it has a parent. */
  private val contents = arrayOfNulls<View>(ITEM_COUNT)
  private var onItemBind: (Int) -> Unit = {}
  private var bindCount = 0

  /** [ComponentsConfiguration.preciseVisibleBoundsRequests] of the trees that [config] makes. */
  private var preciseVisibleBoundsRequests = false

  /** Whether item 2 is excluded from incremental mount. */
  private var excludeLastItem = false

  /** When set, item 2 is a LithoView that shows this tree. */
  private var nestedTree: ComponentTree? = null

  @After
  fun tearDown() {
    IncrementalMountGapWorker.resetWorkerForTesting()
  }

  // Item 1's mount scrolls the same view, so that visible-bounds pass arrives while the view is
  // mounting and is queued. Once the mount ends, the queued pass is applied with its own rect,
  // although the RenderTree did not change.
  @Test
  fun `a visible-bounds pass queued during a mount is applied with its own rect`() {
    preciseVisibleBoundsRequests = true

    // The latest viewport is [30, 60): items 1 and 2 intersect it, item 0 left.
    assertThat(scrollQueuedDuringMount()).containsExactly(false, true, true)
  }

  // Old behaviour, switch off: the queued pass is replayed as a mount of the unchanged tree, which
  // drops its rect, so the view still shows what [10, 30) showed.
  @Test
  fun `a visible-bounds pass queued during a mount is dropped without the fix`() {
    preciseVisibleBoundsRequests = false

    assertThat(scrollQueuedDuringMount()).containsExactly(true, true, false)
  }

  /**
   * What RecyclerBinder runs at every bind with requestMountForPrefetchedItems: the request for the
   * excluded items with the switch on, an empty requestMount without it.
   */
  private fun requestBindMount(componentTree: ComponentTree) {
    if (preciseVisibleBoundsRequests) {
      MountHelper.requestMountForExcludedItems(componentTree)
    } else {
      MountHelper.requestMount(componentTree, Rect(), false)
    }
  }

  /**
   * Shows [0, 10), then scrolls to [10, 30); item 1's mount scrolls the same view to [30, 60),
   * which is queued until the mount ends. Returns what is mounted afterwards.
   */
  private fun scrollQueuedDuringMount(): List<Boolean> {
    val lithoView = show(config(GapWorkerMode.OFF))
    scroll(lithoView, Rect(0, 0, WIDTH, 10))
    assertThat(mountedItems()).containsExactly(true, false, false)

    var armed = true
    onItemBind = { index ->
      if (armed && index == 1) {
        armed = false
        // Item 1's mount moves the viewport of this same view, for example through a scroll.
        scroll(lithoView, Rect(0, 30, WIDTH, VIEW_HEIGHT))
      }
    }
    scroll(lithoView, Rect(0, 10, WIDTH, 30))
    return mountedItems()
  }

  // A request queued while a queued request is replayed waits for the next mountComponent. It is
  // older than that call's rect, so it must not be applied after it: the scroll back to [0, 15)
  // wins.
  @Test
  fun `a request queued during a replay is not applied after a newer request`() {
    preciseVisibleBoundsRequests = true

    val (afterReplay, afterScrollBack) = requestQueuedDuringReplayThenScrollBack()

    assertThat(afterReplay).describedAs("after the replay").containsExactly(false, true, true)
    // [0, 15) shows item 0 only.
    assertThat(afterScrollBack)
        .describedAs("after the scroll back")
        .containsExactly(true, false, false)
  }

  // Old behaviour, switch off: the first queued request is dropped, so there is no replay to queue
  // anything during; the scroll back then shows item 0 only.
  @Test
  fun `a request queued during a mount is dropped before a newer request without the fix`() {
    preciseVisibleBoundsRequests = false

    val (afterReplay, afterScrollBack) = requestQueuedDuringReplayThenScrollBack()

    assertThat(afterReplay).describedAs("after the replay").containsExactly(true, true, false)
    assertThat(afterScrollBack)
        .describedAs("after the scroll back")
        .containsExactly(true, false, false)
  }

  /**
   * Item 1's mount scrolls to [30, 60), which the replay applies; item 2's mount during that replay
   * scrolls to [40, 60), which stays queued. Then the user scrolls back to [0, 15). Returns what is
   * mounted after the replay and after the scroll back.
   */
  private fun requestQueuedDuringReplayThenScrollBack(): Pair<List<Boolean>, List<Boolean>> {
    val lithoView = show(config(GapWorkerMode.OFF))
    scroll(lithoView, Rect(0, 0, WIDTH, 10))

    var armedItem = 1
    onItemBind = { index ->
      if (index == armedItem) {
        if (index == 1) {
          armedItem = 2
          // Queued during the mount, applied by the replay.
          scroll(lithoView, Rect(0, 30, WIDTH, VIEW_HEIGHT))
        } else {
          armedItem = -1
          // Queued during the replay, so it waits for the next mountComponent.
          scroll(lithoView, Rect(0, 40, WIDTH, VIEW_HEIGHT))
        }
      }
    }
    scroll(lithoView, Rect(0, 10, WIDTH, 30))
    val afterReplay = mountedItems()

    scroll(lithoView, Rect(0, 0, WIDTH, 15))

    return afterReplay to mountedItems()
  }

  // As above, but the next mountComponent is the bind's request. It carries no viewport, so it must
  // neither drop the queued request nor mount or unmount anything itself: the queued scroll back to
  // [0, 15) still applies.
  @Test
  fun `the bind's request keeps a viewport request queued during a replay`() {
    preciseVisibleBoundsRequests = true

    // The latest viewport is [0, 15): item 0 only.
    assertThat(viewportQueuedDuringReplayThenEmptyRequestMount())
        .containsExactly(true, false, false)
  }

  // Old behaviour, switch off: the bind runs an empty requestMount, which with GapWorkerMode.OFF is
  // an unmeasured empty pass and unmounts everything.
  @Test
  fun `the bind's request after a request queued during a mount unmounts everything without the fix`() {
    preciseVisibleBoundsRequests = false

    assertThat(viewportQueuedDuringReplayThenEmptyRequestMount())
        .containsExactly(false, false, false)
  }

  /**
   * Item 1's mount scrolls to [30, 60), which the replay applies with the fix; item 2's mount
   * during that replay scrolls back to [0, 15), which stays queued. Then the bind's empty
   * requestMount arrives. Returns what is mounted afterwards.
   */
  private fun viewportQueuedDuringReplayThenEmptyRequestMount(): List<Boolean> {
    val lithoView = show(config(GapWorkerMode.OFF))
    scroll(lithoView, Rect(0, 0, WIDTH, 10))
    assertThat(mountedItems()).containsExactly(true, false, false)

    var armedItem = 1
    onItemBind = { index ->
      if (index == armedItem) {
        if (index == 1) {
          armedItem = 2
          // Queued during the mount, applied by the replay.
          scroll(lithoView, Rect(0, 30, WIDTH, VIEW_HEIGHT))
        } else {
          armedItem = -1
          // Queued during the replay, so it waits for the next mountComponent.
          scroll(lithoView, Rect(0, 0, WIDTH, 15))
        }
      }
    }
    scroll(lithoView, Rect(0, 10, WIDTH, 30))

    // RecyclerBinder with requestMountForPrefetchedItems, on a rebind of this attached row.
    requestBindMount(requireNotNull(lithoView.componentTree))
    return mountedItems()
  }

  // As above, but the next mountComponent is the detach with UnmountOnDetach.Always. Its empty rect
  // says that nothing is visible, so it is newer than the queued request and drops it: nothing is
  // mounted again after the detach.
  @Test
  fun `a detach drops a viewport request queued during a replay`() {
    preciseVisibleBoundsRequests = true

    val (afterReplay, afterDetach) = requestQueuedDuringReplayThenDetach()

    assertThat(afterReplay).describedAs("after the replay").containsExactly(false, true, true)
    assertThat(afterDetach).describedAs("after the detach").containsExactly(false, false, false)
  }

  // Old behaviour, switch off: the first queued request is dropped, so there is no replay to queue
  // anything during, and the detach unmounts everything.
  @Test
  fun `a detach unmounts everything after a request queued during a mount without the fix`() {
    preciseVisibleBoundsRequests = false

    val (afterReplay, afterDetach) = requestQueuedDuringReplayThenDetach()

    assertThat(afterReplay).describedAs("after the replay").containsExactly(true, true, false)
    assertThat(afterDetach).describedAs("after the detach").containsExactly(false, false, false)
  }

  /**
   * Item 1's mount scrolls to [30, 60), which the replay applies with the fix; item 2's mount
   * during that replay scrolls to [40, 60), which stays queued. Then the view is detached with
   * UnmountOnDetach.Always. Returns what is mounted after the replay and after the detach.
   */
  private fun requestQueuedDuringReplayThenDetach(): Pair<List<Boolean>, List<Boolean>> {
    val lithoView = show(config(GapWorkerMode.OFF, UnmountOnDetach.Always))
    scroll(lithoView, Rect(0, 0, WIDTH, 10))
    assertThat(mountedItems()).containsExactly(true, false, false)

    var armedItem = 1
    onItemBind = { index ->
      if (index == armedItem) {
        if (index == 1) {
          armedItem = 2
          // Queued during the mount, applied by the replay.
          scroll(lithoView, Rect(0, 30, WIDTH, VIEW_HEIGHT))
        } else {
          armedItem = -1
          // Queued during the replay, so it waits for the next mountComponent.
          scroll(lithoView, Rect(0, 40, WIDTH, VIEW_HEIGHT))
        }
      }
    }
    scroll(lithoView, Rect(0, 10, WIDTH, 30))
    val afterReplay = mountedItems()

    container.removeView(lithoView)

    return afterReplay to mountedItems()
  }

  // RecyclerBinder with requestMountForPrefetchedItems requests a mount of the excluded items at
  // every bind (requestBindMount). A rebind of an attached row whose tree did not change must not
  // unmount anything.
  @Test
  fun `the bind's request on an attached view unmounts nothing`() {
    preciseVisibleBoundsRequests = true
    val lithoView = show(config(GapWorkerMode.OFF))
    assertThat(mountedItems()).containsExactly(true, true, true)

    requestBindMount(requireNotNull(lithoView.componentTree))

    assertThat(mountedItems()).containsExactly(true, true, true)
  }

  // Old behaviour, switch off: the bind's empty requestMount is an unmeasured empty pass and
  // releases everything on screen.
  @Test
  fun `the bind's request on an attached view unmounts it without the fix`() {
    preciseVisibleBoundsRequests = false
    val lithoView = show(config(GapWorkerMode.OFF))
    assertThat(mountedItems()).containsExactly(true, true, true)

    requestBindMount(requireNotNull(lithoView.componentTree))

    assertThat(mountedItems()).containsExactly(false, false, false)
  }

  // An empty requestMount keeps its old meaning with the switch on: only the request for the
  // excluded items is precise.
  @Test
  fun `requestMount with an empty rect keeps its old meaning with the switch on`() {
    preciseVisibleBoundsRequests = true
    val lithoView = show(config(GapWorkerMode.OFF))
    assertThat(mountedItems()).containsExactly(true, true, true)

    MountHelper.requestMount(requireNotNull(lithoView.componentTree), Rect(), false)

    assertThat(mountedItems()).containsExactly(false, false, false)
  }

  // After the empty request on an unchanged tree the view still unmounts on detach: the request
  // kept the last visible rect.
  @Test
  fun `detach with UnmountOnDetach Always still unmounts after the bind's request`() {
    preciseVisibleBoundsRequests = true
    val lithoView = show(config(GapWorkerMode.OFF, UnmountOnDetach.Always))
    scroll(lithoView, Rect(0, 0, WIDTH, VIEW_HEIGHT))
    requestBindMount(requireNotNull(lithoView.componentTree))

    container.removeView(lithoView)

    assertThat(mountedItems()).containsExactly(false, false, false)
  }

  // A rebind of an attached row, then the layout RecyclerView runs for the row after a bind: the
  // row keeps its items throughout, and nothing is bound again. The twin shows the old cost: the
  // request unmounts everything, and the layout mounts and binds all of it again.
  @Test
  fun `an attached row keeps its items through a rebind and the layout after it`() {
    preciseVisibleBoundsRequests = true

    val (afterRequest, afterLayout, binds) = rebindAttachedRowThenLayout()

    assertThat(afterRequest).describedAs("after the request").containsExactly(true, true, true)
    assertThat(afterLayout).describedAs("after the layout").containsExactly(true, true, true)
    assertThat(binds).describedAs("binds after the rebind").isEqualTo(0)
  }

  @Test
  fun `an attached row is unmounted by a rebind and mounted again by the layout without the fix`() {
    preciseVisibleBoundsRequests = false

    val (afterRequest, afterLayout, binds) = rebindAttachedRowThenLayout()

    assertThat(afterRequest).describedAs("after the request").containsExactly(false, false, false)
    assertThat(afterLayout).describedAs("after the layout").containsExactly(true, true, true)
    assertThat(binds).describedAs("binds after the rebind").isEqualTo(ITEM_COUNT)
  }

  /**
   * Shows the three items, runs the bind's empty requestMount, then the layout RecyclerView runs
   * for the row after a bind. Returns what is mounted after each, and how many binds they caused.
   */
  private fun rebindAttachedRowThenLayout(): Triple<List<Boolean>, List<Boolean>, Int> {
    val lithoView = show(config(GapWorkerMode.OFF))
    assertThat(mountedItems()).containsExactly(true, true, true)
    val bindsBefore = bindCount

    requestBindMount(requireNotNull(lithoView.componentTree))
    val afterRequest = mountedItems()
    lithoView.requestLayout()
    lithoView.measure(exactly(WIDTH), exactly(VIEW_HEIGHT))
    lithoView.layout(0, 0, WIDTH, VIEW_HEIGHT)

    return Triple(afterRequest, mountedItems(), bindCount - bindsBefore)
  }

  // The purpose of the bind's request: on a view that is not attached yet, it mounts what is
  // excluded from incremental mount, and only that, with the fix or without it.
  @Test
  fun `the bind's request on a view that is not attached mounts only the excluded item`() {
    preciseVisibleBoundsRequests = true

    assertThat(emptyRequestMountOfUnattachedView()).containsExactly(false, false, true)
  }

  @Test
  fun `the bind's request on a view that is not attached mounts only the excluded item without the fix`() {
    preciseVisibleBoundsRequests = false

    assertThat(emptyRequestMountOfUnattachedView()).containsExactly(false, false, true)
  }

  private fun emptyRequestMountOfUnattachedView(): List<Boolean> {
    excludeLastItem = true
    val lithoView = LithoView(activity)
    val tree =
        ComponentTree.create(ComponentContext(activity), Content())
            .componentsConfiguration(config(GapWorkerMode.OFF))
            .build()
    tree.setRootAndSizeSpecSync(Content(), exactly(WIDTH), exactly(VIEW_HEIGHT))
    lithoView.componentTree = tree
    assertThat(mountedItems()).containsExactly(false, false, false)

    requestBindMount(tree)

    return mountedItems()
  }

  // After the empty request of a changed tree, the passes that follow still release what leaves
  // the screen: the request leaves nothing behind that keeps items.
  @Test
  fun `a scroll and a detach after the bind's request of a changed tree release what left`() {
    preciseVisibleBoundsRequests = true
    excludeLastItem = true
    val lithoView = show(config(GapWorkerMode.OFF, UnmountOnDetach.Always))
    scroll(lithoView, Rect(0, 0, WIDTH, VIEW_HEIGHT))
    commitNewLayout(lithoView)

    requestBindMount(requireNotNull(lithoView.componentTree))
    assertThat(mountedItems()).describedAs("after the request").containsExactly(true, true, true)
    scroll(lithoView, Rect(0, 30, WIDTH, VIEW_HEIGHT))
    assertThat(mountedItems()).describedAs("after the scroll").containsExactly(false, true, true)
    container.removeView(lithoView)
    runPendingLayout()

    // The excluded item stays mounted, as it always does.
    assertThat(mountedItems()).describedAs("after the detach").containsExactly(false, false, true)
  }

  // The bind's other empty mount: a tree registering for premount first mounts with an empty rect,
  // before the request. On an attached row whose tree changed, that mount must not unmount either.
  @Test
  fun `the premount registration of an attached row with a changed tree keeps its items`() {
    preciseVisibleBoundsRequests = true

    val (afterRegistration, afterRequest) = registerAttachedRowWithChangedTree()

    assertThat(afterRegistration)
        .describedAs("after the registration")
        .containsExactly(true, true, true)
    assertThat(afterRequest).describedAs("after the request").containsExactly(true, true, true)
  }

  @Test
  fun `the premount registration of an attached row with a changed tree unmounts it without the fix`() {
    preciseVisibleBoundsRequests = false

    val (afterRegistration, afterRequest) = registerAttachedRowWithChangedTree()

    assertThat(afterRegistration)
        .describedAs("after the registration")
        .containsExactly(false, false, false)
    assertThat(afterRequest).describedAs("after the request").containsExactly(false, false, false)
  }

  /**
   * Shows a row that is not registered for premount yet, commits a new layout, then binds it as
   * RecyclerBinder does: registers it, then runs the empty requestMount. Returns what is mounted
   * after the registration and after the request.
   */
  private fun registerAttachedRowWithChangedTree(): Pair<List<Boolean>, List<Boolean>> {
    val lithoView = show(config(GapWorkerMode.COST_AWARE_PREMOUNT))
    assertThat(mountedItems()).containsExactly(true, true, true)
    commitNewLayout(lithoView)

    lithoView.onRegisterForPremount(null)
    val afterRegistration = mountedItems()
    requestBindMount(requireNotNull(lithoView.componentTree))
    val afterRequest = mountedItems()
    runPendingLayout()

    return afterRegistration to afterRequest
  }

  // The modes with a premount lifecycle: a rebind of a registered row keeps what it shows, with an
  // unchanged tree or a changed one. A detach there is the premount lifecycle's business.
  @Test
  fun `a rebind keeps what a registered PREMOUNT row shows`() {
    preciseVisibleBoundsRequests = true

    assertThat(rebindRegisteredRow(GapWorkerMode.PREMOUNT, changeTree = false))
        .containsExactly(true, true, true)
  }

  @Test
  fun `a rebind keeps what a registered PREMOUNT row with a changed tree shows`() {
    preciseVisibleBoundsRequests = true

    assertThat(rebindRegisteredRow(GapWorkerMode.PREMOUNT, changeTree = true))
        .containsExactly(true, true, true)
  }

  @Test
  fun `a rebind keeps what a registered COST_AWARE_PREMOUNT row shows`() {
    preciseVisibleBoundsRequests = true

    assertThat(rebindRegisteredRow(GapWorkerMode.COST_AWARE_PREMOUNT, changeTree = false))
        .containsExactly(true, true, true)
  }

  @Test
  fun `a rebind keeps what a registered COST_AWARE_PREMOUNT row with a changed tree shows`() {
    preciseVisibleBoundsRequests = true

    assertThat(rebindRegisteredRow(GapWorkerMode.COST_AWARE_PREMOUNT, changeTree = true))
        .containsExactly(true, true, true)
  }

  /**
   * Shows a row registered at its first bind, scrolls it fully on screen, optionally commits a new
   * layout, then binds it again: registers it and runs the empty requestMount. Returns what is
   * mounted afterwards.
   */
  private fun rebindRegisteredRow(
      gapWorkerMode: GapWorkerMode,
      changeTree: Boolean,
  ): List<Boolean> {
    val lithoView = show(config(gapWorkerMode))
    lithoView.onRegisterForPremount(null)
    scroll(lithoView, Rect(0, 0, WIDTH, VIEW_HEIGHT))
    assertThat(mountedItems()).containsExactly(true, true, true)
    if (changeTree) {
      commitNewLayout(lithoView)
    }

    lithoView.onRegisterForPremount(null)
    requestBindMount(requireNotNull(lithoView.componentTree))
    val afterRequest = mountedItems()
    runPendingLayout()

    return afterRequest
  }

  // The intent of the bind's request lasts as long as the mount it was given for, also when that
  // mount returns early: a tree with restartable work runs it and mounts nothing. Left behind, it
  // would keep everything at the detach.
  @Test
  fun `the intent of the bind's request does not outlive a mount that returns early`() {
    preciseVisibleBoundsRequests = true

    assertThat(detachAfterEmptyRequestMountThatReturnsEarly()).containsExactly(false, false, false)
  }

  // Old behaviour, switch off: the request records an empty rect, so the detach is skipped as one
  // that has nothing to unmount.
  @Test
  fun `a detach after the bind's request that returns early unmounts nothing without the fix`() {
    preciseVisibleBoundsRequests = false

    assertThat(detachAfterEmptyRequestMountThatReturnsEarly()).containsExactly(true, true, true)
  }

  /**
   * Item 2 hosts a nested tree whose binder registers a continuation, so the outer mount state has
   * restart work on every pass: the empty requestMount runs `MountState.mount`, which returns
   * before `afterMount`. The nested tree then drops its continuation, so the detach that follows is
   * a visible-bounds pass. Returns what stays mounted after the detach.
   */
  private fun detachAfterEmptyRequestMountThatReturnsEarly(): List<Boolean> {
    val nested =
        ComponentTree.create(ComponentContext(activity), NestedContent(restarting = true))
            .componentsConfiguration(
                ComponentsConfiguration.defaultInstance.copy(
                    incrementalMountEnabled = false,
                    pauseMountingWhileHidden = false,
                ),
            )
            .build()
    nestedTree = nested
    val lithoView = show(config(GapWorkerMode.OFF, UnmountOnDetach.Always))
    assertThat(mountedItems()).containsExactly(true, true, true)
    assertThat(lithoView.mountStateNeedsRemount()).describedAs("restart work").isTrue()

    requestBindMount(requireNotNull(lithoView.componentTree))
    assertThat(mountedItems()).describedAs("after the request").containsExactly(true, true, true)
    nested.setRootSync(NestedContent(restarting = false))
    assertThat(lithoView.mountStateNeedsRemount()).describedAs("restart work").isFalse()

    container.removeView(lithoView)

    return mountedItems()
  }

  // The bind's request on an attached row whose tree changed, as after a new layout: the request
  // keeps what is mounted, and a later detach with UnmountOnDetach.Always still unmounts it,
  // although the mount left an empty visible rect behind.
  @Test
  fun `the bind's request of a changed tree keeps everything and a later detach unmounts it`() {
    preciseVisibleBoundsRequests = true

    val (afterRequest, afterDetach) = emptyRequestMountOfChangedTreeThenDetach()

    assertThat(afterRequest).describedAs("after the request").containsExactly(true, true, true)
    assertThat(afterDetach).describedAs("after the detach").containsExactly(false, false, false)
  }

  // Old behaviour, switch off: the bind's empty requestMount already unmounts everything.
  @Test
  fun `the bind's request of a changed tree unmounts everything without the fix`() {
    preciseVisibleBoundsRequests = false

    val (afterRequest, afterDetach) = emptyRequestMountOfChangedTreeThenDetach()

    assertThat(afterRequest).describedAs("after the request").containsExactly(false, false, false)
    assertThat(afterDetach).describedAs("after the detach").containsExactly(false, false, false)
  }

  /**
   * Shows the three items with UnmountOnDetach.Always, commits a new layout that the view has not
   * mounted yet, then runs the bind's empty requestMount and detaches. Returns what is mounted
   * after the request and after the detach.
   */
  private fun emptyRequestMountOfChangedTreeThenDetach(): Pair<List<Boolean>, List<Boolean>> {
    val lithoView = show(config(GapWorkerMode.OFF, UnmountOnDetach.Always))
    scroll(lithoView, Rect(0, 0, WIDTH, VIEW_HEIGHT))
    assertThat(mountedItems()).containsExactly(true, true, true)

    commitNewLayout(lithoView)
    requestBindMount(requireNotNull(lithoView.componentTree))
    val afterRequest = mountedItems()

    container.removeView(lithoView)
    val afterDetach = mountedItems()
    runPendingLayout()

    return afterRequest to afterDetach
  }

  // In the modes with a premount lifecycle, a detach with UnmountOnDetach.Always unmounts
  // everything incremental mount can unmount, whatever lastVisibilityReason is. This view was
  // bound, registered and laid out but never scrolled, so lastVisibilityReason is UNKNOWN.
  @Test
  fun `detach with UnmountOnDetach Always unmounts a registered view that was never scrolled`() {
    assertThat(
        detachAfterRegisterWithoutScroll(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = true,
        ),
    )
        .containsExactly(false, false, false)
  }

  @Test
  fun `detach with UnmountOnDetach Always unmounts a registered drain view that was never scrolled`() {
    assertThat(
        detachAfterRegisterWithoutScroll(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_OFFSCREEN_DRAIN,
            tracksTreeLifecycle = true,
        ),
    )
        .containsExactly(false, false, false)
  }

  // Old behaviour, switch off: the layout's visibility reason makes the detach a pass that keeps
  // everything.
  @Test
  fun `detach with UnmountOnDetach Always keeps a registered view that was never scrolled without the fix`() {
    assertThat(
        detachAfterRegisterWithoutScroll(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = false,
        ),
    )
        .containsExactly(true, true, true)
  }

  // Items premounted ahead of the screen and never seen go too: nothing is visible after a detach.
  @Test
  fun `detach with UnmountOnDetach Always unmounts premounted items that were never seen`() {
    assertThat(detachAfterPremountingOffscreenItems(tracksTreeLifecycle = true))
        .containsExactly(false, false, false)
  }

  // Old behaviour, switch off: the premounted item stays, as after a measured empty pass.
  @Test
  fun `detach with UnmountOnDetach Always keeps premounted items that were never seen without the fix`() {
    assertThat(detachAfterPremountingOffscreenItems(tracksTreeLifecycle = false)[1])
        .describedAs("item 1 mounted")
        .isTrue()
  }

  // The view scrolled out before the detach, so the last measured pass left an empty rect; the
  // detach still releases the premounted items.
  @Test
  fun `detach with UnmountOnDetach Always unmounts premounted items after a scroll to an empty rect`() {
    assertThat(detachAfterScrollToEmptyRect(tracksTreeLifecycle = true))
        .containsExactly(false, false, false)
  }

  // Old behaviour, switch off: the "visible area is 0" shortcut skips the detach.
  @Test
  fun `detach with UnmountOnDetach Always keeps premounted items after a scroll to an empty rect without the fix`() {
    assertThat(detachAfterScrollToEmptyRect(tracksTreeLifecycle = false)[1])
        .describedAs("item 1 mounted")
        .isTrue()
  }

  // Control: the same detach after a measured pass does unmount, without the fix.
  @Test
  fun `detach with UnmountOnDetach Always unmounts a registered view after a scroll`() {
    val lithoView = show(
        config(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            UnmountOnDetach.Always,
        ),
    )
    lithoView.onRegisterForPremount(0L)
    scroll(lithoView, Rect(0, 0, WIDTH, VIEW_HEIGHT))

    container.removeView(lithoView)

    assertThat(mountedItems()).containsExactly(false, false, false)
  }

  // Unmounting everything at a detach applies only to the modes with a premount lifecycle: PREMOUNT
  // keeps off-screen content until teardown by design, also on a detach with UnmountOnDetach.Always
  // and the switch on.
  @Test
  fun `detach with UnmountOnDetach Always keeps a registered PREMOUNT view after a scroll`() {
    val lithoView =
        show(config(GapWorkerMode.PREMOUNT, UnmountOnDetach.Always, tracksTreeLifecycle = true))
    lithoView.onRegisterForPremount(0L)
    scroll(lithoView, Rect(0, 0, WIDTH, VIEW_HEIGHT))

    container.removeView(lithoView)

    assertThat(mountedItems()).containsExactly(true, true, true)
  }

  /** Shows, registers and detaches a view that was never scrolled; returns what stays mounted. */
  private fun detachAfterRegisterWithoutScroll(
      gapWorkerMode: GapWorkerMode,
      tracksTreeLifecycle: Boolean,
  ): List<Boolean> {
    val lithoView = show(config(gapWorkerMode, UnmountOnDetach.Always, tracksTreeLifecycle))
    lithoView.onRegisterForPremount(0L)
    assertThat(mountedItems()).containsExactly(true, true, true)

    container.removeView(lithoView)

    return mountedItems()
  }

  /**
   * Shows only item 0, premounts item 1 through the gap worker's legacy route, then detaches;
   * returns what stays mounted. Item 2 is mounted in the same ask too, but not as premounted.
   */
  private fun detachAfterPremountingOffscreenItems(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = show(
        config(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            UnmountOnDetach.Always,
            tracksTreeLifecycle,
        ),
    )
    lithoView.onRegisterForPremount(0L)
    scroll(lithoView, Rect(0, 0, WIDTH, 10))
    assertThat(mountedItems()).containsExactly(true, false, false)
    premountAll(lithoView)
    assertThat(mountedItems()[1]).describedAs("item 1 premounted").isTrue()

    container.removeView(lithoView)

    return mountedItems()
  }

  /**
   * Shows item 0, premounts the rest, scrolls to an empty rect with a measured pass, then detaches;
   * returns what stays mounted.
   */
  private fun detachAfterScrollToEmptyRect(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = show(
        config(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            UnmountOnDetach.Always,
            tracksTreeLifecycle,
        ),
    )
    lithoView.onRegisterForPremount(0L)
    scroll(lithoView, Rect(0, 0, WIDTH, 10))
    premountAll(lithoView)
    assertThat(mountedItems()[1]).describedAs("item 1 premounted").isTrue()
    scroll(lithoView, Rect())

    container.removeView(lithoView)

    return mountedItems()
  }

  private fun premountAll(lithoView: LithoView) {
    val mountDelegate = requireNotNull(lithoView.mountDelegateTarget.getMountDelegate())
    var asks = 0
    while (mountDelegate.hasItemToMount() && asks < 10) {
      mountDelegate.premountNext()
      asks++
    }
  }

  private fun mountedItems(): List<Boolean> = contents.map { content -> content?.parent != null }

  private fun scroll(lithoView: LithoView, rect: Rect) {
    lithoView.notifyVisibleBoundsChanged(rect, true, VisibilityChangeReason.SCROLL)
  }

  private fun config(
      gapWorkerMode: GapWorkerMode,
      unmountOnDetach: UnmountOnDetach = UnmountOnDetach.Never,
      tracksTreeLifecycle: Boolean = false,
  ): ComponentsConfiguration =
      ComponentsConfiguration.defaultInstance.copy(
          gapWorkerMode = gapWorkerMode,
          unmountOnDetach = unmountOnDetach,
          gapWorkerTracksTreeLifecycle = tracksTreeLifecycle,
          preciseVisibleBoundsRequests = preciseVisibleBoundsRequests,
          pauseMountingWhileHidden = false,
      )

  /** Shows the content in [container], fully on screen, and runs the first layout and mount. */
  private fun show(config: ComponentsConfiguration): LithoView {
    val lithoView = LithoView(activity)
    lithoView.componentTree =
        ComponentTree.create(ComponentContext(activity), Content())
            .componentsConfiguration(config)
            .build()
    container.addView(lithoView, FrameLayout.LayoutParams(WIDTH, VIEW_HEIGHT))
    activity.setContentView(
        container,
        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, VIEW_HEIGHT),
    )
    shadowOf(Looper.getMainLooper()).idle()
    return lithoView
  }

  /**
   * Commits a new layout of the shown tree, taller than the view, which the view mounts only at its
   * next layout, as a row bound with a layout computed for another size. The main looper stays
   * paused until [runPendingLayout], so that layout waits.
   */
  private fun commitNewLayout(lithoView: LithoView) {
    shadowOf(Looper.getMainLooper()).pause()
    requireNotNull(lithoView.componentTree)
        .setRootAndSizeSpecSync(Content(), exactly(WIDTH), exactly(VIEW_HEIGHT + ITEM_HEIGHT))
    assertThat(lithoView.isMountStateDirty).describedAs("a layout to mount").isTrue()
  }

  /** Runs the layout that [commitNewLayout] left waiting. */
  private fun runPendingLayout() {
    shadowOf(Looper.getMainLooper()).unPause()
  }

  private fun exactly(size: Int): Int =
      View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

  private inner class Content : KComponent() {
    override fun ComponentScope.render(): Component = Column {
      for (index in 0 until ITEM_COUNT) {
        val isLast = index == ITEM_COUNT - 1
        child(
            if (isLast && nestedTree != null) NestedTreeHost(index)
            else Item(index, isLast && excludeLastItem),
        )
      }
    }
  }

  private inner class Item(private val index: Int, private val excluded: Boolean) :
      PrimitiveComponent() {
    override fun PrimitiveComponentScope.render(): LithoPrimitive {
      shouldExcludeFromIncrementalMount = excluded
      return LithoPrimitive(
          layoutBehavior = FixedSizeLayoutBehavior(WIDTH, ITEM_HEIGHT),
          mountBehavior =
              MountBehavior(ViewAllocator { context -> View(context) }) {
                bind(index) { content ->
                  contents[index] = content
                  bindCount++
                  onItemBind(index)
                  // The pool can hand this view to another item right after.
                  onUnbind { contents[index] = null }
                }
              },
          style = null,
      )
    }
  }

  /** An item that hosts [nestedTree] in a LithoView of its own. */
  private inner class NestedTreeHost(private val index: Int) : PrimitiveComponent() {
    override fun PrimitiveComponentScope.render(): LithoPrimitive = LithoPrimitive(
        layoutBehavior = FixedSizeLayoutBehavior(WIDTH, ITEM_HEIGHT),
        mountBehavior =
            MountBehavior(ViewAllocator { context -> LithoView(context) }) {
              bind(nestedTree) { content ->
                content.componentTree = nestedTree
                contents[index] = content
                onUnbind {
                  content.componentTree = null
                  contents[index] = null
                }
              }
            },
        style = null,
    )
  }

  /** The root of [nestedTree]; when [restarting], its view registers a continuation. */
  private class NestedContent(private val restarting: Boolean) : KComponent() {
    override fun ComponentScope.render(): Component {
      val size = Style.width(WIDTH.px).height(ITEM_HEIGHT.px)
      return Column {
        child(Row(style = if (restarting) size.viewBinder(RestartingBinder) else size))
      }
    }
  }

  /**
   * Registers a continuation that reads no versioned value, so its mount state always has restart
   * work while the view is mounted.
   */
  private object RestartingBinder : RenderUnit.Binder<Unit, View, Unit> {
    override fun shouldUpdate(
        currentModel: Unit,
        newModel: Unit,
        currentLayoutData: Any?,
        nextLayoutData: Any?,
    ): Boolean = false

    override fun BinderScope.bind(
        context: Context,
        content: View,
        model: Unit,
        layoutData: Any?,
    ): Unit? {
      useContinuation {}
      return null
    }
  }

  private companion object {
    const val ITEM_COUNT = 3
    const val WIDTH = 100
    const val ITEM_HEIGHT = 20
    const val VIEW_HEIGHT = 60
  }
}
