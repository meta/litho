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

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.config.UnmountOnDetach
import com.facebook.litho.flexbox.flex
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.RenderCoreSystrace
import com.facebook.rendercore.extensions.VisibilityChangeReason
import com.facebook.rendercore.incrementalmount.GapWorkerMode
import com.facebook.rendercore.incrementalmount.IncrementalMountExtensionConfigs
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
 * How the gap worker behaves as seen through [BaseMountingView], driven by the real worker: release
 * caps, premount after layout changes, rows that leave the window, and detaches. The worker's clock
 * is pinned at 0, so no frame deadline is ever reached and every frame premounts until the tree has
 * nothing left. Items are [ITEM_HEIGHT] tall and stacked from the top.
 *
 * A test that turns on [ComponentsConfiguration.gapWorkerTracksTreeLifecycle] has a twin, named
 * "without the fix", that leaves it off and shows the old behaviour.
 */
@RunWith(LithoTestRunner::class)
class IncrementalMountGapWorkerContractsTest {

  // Each test makes its own activity, which lives no longer than the test.
  @SuppressLint("ActivityStoredInField")
  private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  private val container = FrameLayout(activity)

  /** The content each item has bound, until it unbinds; it is mounted while it has a parent. */
  private val contents = arrayOfNulls<View>(MAX_ITEM_COUNT)
  private var onItemBind: (Int) -> Unit = {}
  private var onItemUnbind: (Int) -> Unit = {}

  private val savedGlobalReleaseCap = IncrementalMountExtensionConfigs.maxPendingOffscreenReleases

  @Before
  fun setUp() {
    IncrementalMountGapWorker.resetWorkerForTesting()
    IncrementalMountGapWorker.get(null, RenderCoreSystrace.getInstance()) { 0L }
  }

  @After
  fun tearDown() {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = savedGlobalReleaseCap
    IncrementalMountGapWorker.resetWorkerForTesting()
  }

  // A tree's own cap on queued releases: with ComponentsConfiguration.maxPendingOffscreenReleases
  // set and the process-wide cap at 0, an item that scrolls off is queued and released by the gap
  // worker afterwards, not inside the scroll.
  @Test
  fun `a tree with its own release cap queues an item that scrolls off`() {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = 0

    val (afterScroll, afterFrames) = scrollItemZeroOff(showRegistered(treeCap = 8))

    assertThat(afterScroll).describedAs("item 0 right after the scroll").isTrue()
    assertThat(afterFrames).describedAs("item 0 after a few frames").isFalse()
  }

  // Without a cap of its own the tree uses the process-wide cap, 0 here: released in the scroll.
  @Test
  fun `a tree without its own release cap releases an item that scrolls off at once`() {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = 0

    val (afterScroll, afterFrames) = scrollItemZeroOff(showRegistered(treeCap = null))

    assertThat(afterScroll).describedAs("item 0 right after the scroll").isFalse()
    assertThat(afterFrames).describedAs("item 0 after a few frames").isFalse()
  }

  // A tree's own cap of 0 releases at once, whatever the process-wide cap.
  @Test
  fun `a tree whose own release cap is 0 releases an item that scrolls off at once`() {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = 32

    val (afterScroll, _) = scrollItemZeroOff(showRegistered(treeCap = 0))

    assertThat(afterScroll).describedAs("item 0 right after the scroll").isFalse()
  }

  // Control: the same tree without a cap of its own queues under the process-wide cap of 32.
  @Test
  fun `a tree without its own release cap queues under a process-wide cap`() {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = 32

    val (afterScroll, afterFrames) = scrollItemZeroOff(showRegistered(treeCap = null))

    assertThat(afterScroll).describedAs("item 0 right after the scroll").isTrue()
    assertThat(afterFrames).describedAs("item 0 after a few frames").isFalse()
  }

  // Two trees with different caps in one gap worker: each follows its own.
  @Test
  fun `two trees with different release caps each follow their own in one gap worker`() {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = 0
    val queueing = showRegistered(treeCap = 8)
    val queueingItems = contents.copyOf()
    val releasing = showRegistered(treeCap = null)

    queueing.translationY = -65f
    val queueingItemAfterScroll = queueingItems[0]?.parent != null
    releasing.translationY = -65f
    val releasingItemAfterScroll = contents[0]?.parent != null
    runFrames()

    assertThat(queueingItemAfterScroll).describedAs("capped tree, after the scroll").isTrue()
    assertThat(queueingItems[0]?.parent).describedAs("capped tree, after frames").isNull()
    assertThat(releasingItemAfterScroll).describedAs("uncapped tree, after the scroll").isFalse()
  }

  // A reused LithoView keeps its first gap worker mode, but the release cap follows the tree it
  // mounts now: here the first tree has no cap of its own and the second has 8.
  @Test
  fun `a reused LithoView takes the release cap of its new tree`() {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = 0
    val lithoView = showRegistered(treeCap = null)

    lithoView.componentTree = registeredTree(treeCap = 8)
    runFrames()
    lithoView.onRegisterForPremount(0L)
    scroll(lithoView, Rect(0, 0, WIDTH, 15))
    runFrames()
    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)
    val (afterScroll, afterFrames) = scrollItemZeroOff(lithoView)

    assertThat(afterScroll).describedAs("item 0 right after the scroll").isTrue()
    assertThat(afterFrames).describedAs("item 0 after a few frames").isFalse()
  }

  // Control for the tests below: a tree registered with items off screen gets them premounted.
  @Test
  fun `items off screen at registration are premounted`() {
    val lithoView =
        show(GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT, itemCount = 5, height = 60)
    assertThat(mountedItems(5)).containsExactly(true, true, true, false, false)

    lithoView.onRegisterForPremount(0L)
    runFrames()

    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)
  }

  // Control for the tests below: the same layout change before the worker ran a frame, while it
  // still holds the tree, needs no fix.
  @Test
  fun `items a layout change adds off screen are premounted while the worker holds the tree`() {
    val lithoView =
        show(GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT, itemCount = 3, height = 60)
    lithoView.onRegisterForPremount(0L)

    requireNotNull(lithoView.componentTree).setRootSync(Content(itemCount = 5))
    // The worker's first run is already posted, so it can premount as soon as this idles.
    idle()
    runFrames()

    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)
  }

  // Premount keeps up with layout changes: the worker drops a tree once it has nothing left to
  // premount, and a later layout that adds items off screen gets them premounted too.
  @Test
  fun `items a layout change adds off screen are premounted after the worker dropped the tree`() {
    assertThat(
        layoutChangeAfterWorkerDroppedTree(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = true,
        ),
    )
        .containsExactly(true, true, true, true, true)
  }

  @Test
  fun `items a layout change adds off screen are premounted after the worker dropped a PREMOUNT tree`() {
    assertThat(
        layoutChangeAfterWorkerDroppedTree(GapWorkerMode.PREMOUNT, tracksTreeLifecycle = true),
    )
        .containsExactly(true, true, true, true, true)
  }

  // Old behaviour, switch off: nothing adds the tree back, so the new items stay unmounted.
  @Test
  fun `items a layout change adds off screen stay unmounted after the worker dropped the tree without the fix`() {
    assertThat(
        layoutChangeAfterWorkerDroppedTree(
            GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
            tracksTreeLifecycle = false,
        ),
    )
        .containsExactly(true, true, true, false, false)
  }

  /**
   * Shows three items, all on screen, so the worker finds nothing to premount and drops the tree;
   * then lays out five, two of them off screen, and returns what is mounted after a few frames.
   */
  private fun layoutChangeAfterWorkerDroppedTree(
      gapWorkerMode: GapWorkerMode,
      tracksTreeLifecycle: Boolean,
  ): List<Boolean> {
    val lithoView = show(
        gapWorkerMode,
        itemCount = 3,
        height = 60,
        tracksTreeLifecycle = tracksTreeLifecycle,
    )
    lithoView.onRegisterForPremount(0L)
    runFrames()
    assertThat(mountedItems(3)).containsExactly(true, true, true)

    requireNotNull(lithoView.componentTree).setRootSync(Content(itemCount = 5))
    idle()
    runFrames()

    return mountedItems(5)
  }

  // Control for the tests below: a row that scrolled past the top and is then detached is drained.
  @Test
  fun `a row removed after scrolling past the top is drained`() {
    val lithoView = showScrolledPastTop(tracksTreeLifecycle = false)
    runFrames()
    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)

    container.removeView(lithoView)
    runFrames()

    assertThat(mountedItems(5)).containsExactly(false, false, false, false, false)
  }

  // A drain requested while the worker premounts the same tree is not lost. Here a premounted
  // item's mount detaches the row, as a RecyclerView moving it into its view cache would; the drain
  // request wakes the worker during the tree's own ask, which then keeps it.
  @Test
  fun `a row removed during its own premount is drained`() {
    assertThat(removeRowDuringItsOwnPremount(tracksTreeLifecycle = true))
        .containsExactly(false, false, false, false, false)
  }

  // Old behaviour, switch off: the worker drops the tree with its drain request at the end of the
  // ask, so items 3 and 4, premounted in that ask, stay.
  @Test
  fun `a row removed during its own premount keeps its premounted items without the fix`() {
    assertThat(removeRowDuringItsOwnPremount(tracksTreeLifecycle = false).drop(3))
        .containsExactly(true, true)
  }

  /**
   * Premounts a row scrolled past the top; item 3's mount detaches it. Returns what is mounted. The
   * row keeps its content on detach, so the drain, not the detach, releases it.
   */
  private fun removeRowDuringItsOwnPremount(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = showScrolledPastTop(tracksTreeLifecycle)
    var armed = true
    onItemBind = { index ->
      if (armed && index == 3) {
        armed = false
        container.removeView(lithoView)
      }
    }

    runFrames()
    assertThat(armed).describedAs("item 3 premounted").isFalse()
    runFrames()

    return mountedItems(5)
  }

  /**
   * Shows five items in a 100-tall view clipped to its top 20 by its parent, in the drain mode,
   * registers it, then scrolls it from the top to 1 px past it with measured passes. Only items 0
   * and 1 are mounted; the row keeps its content on detach.
   */
  private fun showScrolledPastTop(tracksTreeLifecycle: Boolean): LithoView {
    val lithoView = show(
        GapWorkerMode.COST_AWARE_PREMOUNT_WITH_OFFSCREEN_DRAIN,
        itemCount = 5,
        height = 100,
        containerHeight = 20,
        unmountOnDetach = UnmountOnDetach.Never,
        tracksTreeLifecycle = tracksTreeLifecycle,
    )
    assertThat(mountedItems(5)).containsExactly(true, false, false, false, false)
    lithoView.onRegisterForPremount(0L)
    scroll(lithoView, Rect(0, 0, WIDTH, 20))
    scroll(lithoView, Rect(0, 1, WIDTH, 21))
    assertThat(mountedItems(5)).containsExactly(true, true, false, false, false)
    return lithoView
  }

  // Nothing is premounted into a row that was shown and has left the window, here with the whole
  // list leaving it (a tab switch): the row keeps its parent and gets no adapter callback. Once the
  // list is back, the row's off-screen items are premounted.
  @Test
  fun `a row whose list left the window gets nothing premounted until the list is back`() {
    val lithoView = showShownAndRegistered(tracksTreeLifecycle = true)

    activity.setContentView(FrameLayout(activity))
    runFrames()
    assertThat(mountedItems(5).drop(1))
        .describedAs("while the list is away")
        .containsExactly(false, false, false, false)

    activity.setContentView(
        container,
        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20),
    )
    scroll(lithoView, Rect(0, 0, WIDTH, 15))
    runFrames()
    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)
  }

  // Old behaviour, switch off: the worker premounts into the row while its list is away.
  @Test
  fun `a row whose list left the window gets premounted while away without the fix`() {
    showShownAndRegistered(tracksTreeLifecycle = false)

    activity.setContentView(FrameLayout(activity))
    runFrames()

    assertThat(mountedItems(5).drop(1)).containsExactly(true, true, true, true)
  }

  // A row that leaves the window in the middle of an ask, here from a premounted item's mount, gets
  // nothing more premounted in that ask.
  @Test
  fun `a row that leaves the window during an ask gets nothing more premounted`() {
    assertThat(leaveWindowDuringAsk(tracksTreeLifecycle = true).drop(3))
        .containsExactly(false, false)
  }

  // Old behaviour, switch off: the ask goes on premounting into the removed row.
  @Test
  fun `a row that leaves the window during an ask keeps being premounted without the fix`() {
    assertThat(leaveWindowDuringAsk(tracksTreeLifecycle = false).drop(3))
        .containsExactly(true, true)
  }

  // A row whose only pass with a rect since it registered mounted a new layout (no visible-bounds
  // pass): removed before any gap worker frame, it gets nothing premounted.
  @Test
  fun `a row first shown by mounting a new layout gets nothing premounted once removed`() {
    assertThat(removeRowShownOnlyByNewLayout(tracksTreeLifecycle = true).drop(1))
        .containsExactly(false, false, false, false)
  }

  // Old behaviour, switch off: the worker premounts into the removed row.
  @Test
  fun `a row first shown by mounting a new layout is premounted once removed without the fix`() {
    assertThat(removeRowShownOnlyByNewLayout(tracksTreeLifecycle = false).drop(1))
        .containsExactly(true, true, true, true)
  }

  // A row attached but never on screen, here moved below its parent's bounds before it registers,
  // is away too once it leaves the window: removed before any gap worker frame, it gets nothing
  // premounted.
  @Test
  fun `a row attached but never shown gets nothing premounted once removed`() {
    assertThat(removeRowNeverShown(tracksTreeLifecycle = true))
        .containsExactly(true, false, false, false, false)
  }

  // Old behaviour, switch off: the worker premounts into the removed row.
  @Test
  fun `a row attached but never shown is premounted once removed without the fix`() {
    assertThat(removeRowNeverShown(tracksTreeLifecycle = false))
        .containsExactly(true, true, true, true, true)
  }

  // The same in PREMOUNT, which does not take the cost-aware route: a row removed after it was
  // attached gets nothing premounted.
  @Test
  fun `a PREMOUNT row removed after it was attached gets nothing premounted`() {
    assertThat(removePremountRowAfterAttach(tracksTreeLifecycle = true))
        .containsExactly(true, false, false, false, false)
  }

  // Old behaviour, switch off: the worker premounts into the removed PREMOUNT row.
  @Test
  fun `a PREMOUNT row removed after it was attached is premounted without the fix`() {
    assertThat(removePremountRowAfterAttach(tracksTreeLifecycle = false))
        .containsExactly(true, true, true, true, true)
  }

  // Items that scrolls released (RELEASED) stay released when the row comes back: here the list
  // leaves the window and comes back (a tab switch).
  @Test
  fun `a window reattach premounts nothing that scrolls released`() {
    assertThat(premountedAgainAfter(tracksTreeLifecycle = true) { swapContentViewAndBack() })
        .isEmpty()
  }

  @Test
  fun `a window reattach premounts nothing that scrolls released without the fix`() {
    assertThat(premountedAgainAfter(tracksTreeLifecycle = false) { swapContentViewAndBack() })
        .isEmpty()
  }

  // The same with the row removed from its parent and added back.
  @Test
  fun `a row removed and added back premounts nothing that scrolls released`() {
    assertThat(
        premountedAgainAfter(tracksTreeLifecycle = true) { lithoView ->
          removeAndAddBack(lithoView)
        },
    )
        .isEmpty()
  }

  @Test
  fun `a row removed and added back premounts nothing that scrolls released without the fix`() {
    assertThat(
        premountedAgainAfter(tracksTreeLifecycle = false) { lithoView ->
          removeAndAddBack(lithoView)
        },
    )
        .isEmpty()
  }

  // The same with a temporary detach, which ends through the same attach hook.
  @Test
  fun `a temporary detach premounts nothing that scrolls released`() {
    assertThat(
        premountedAgainAfter(tracksTreeLifecycle = true) { lithoView ->
          temporaryDetach(lithoView)
        },
    )
        .isEmpty()
  }

  @Test
  fun `a temporary detach premounts nothing that scrolls released without the fix`() {
    assertThat(
        premountedAgainAfter(tracksTreeLifecycle = false) { lithoView ->
          temporaryDetach(lithoView)
        },
    )
        .isEmpty()
  }

  // A row attached again while the gap worker drains it, from an unmount the drain runs: the drain
  // stops at once and the row keeps what it still holds.
  @Test
  fun `a row attached again during its own drain stops draining at once`() {
    assertThat(reattachRowDuringItsOwnDrain(tracksTreeLifecycle = true))
        .containsExactly(true, true, true, true, false)
  }

  // Old behaviour, switch off: nothing tells the drain, which goes on in the row it is in;
  // afterwards only item 0 is mounted.
  @Test
  fun `a row attached again during its own drain is emptied without the fix`() {
    assertThat(reattachRowDuringItsOwnDrain(tracksTreeLifecycle = false))
        .containsExactly(true, false, false, false, false)
  }

  /**
   * Premounts a row scrolled past the top, detaches it so the worker drains it, and attaches it
   * again from the first unmount the drain runs. Returns what is mounted a few frames later. The
   * row keeps its content on detach, so the drain, not the detach, releases it.
   */
  private fun reattachRowDuringItsOwnDrain(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = showScrolledPastTop(tracksTreeLifecycle)
    runFrames()
    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)
    var reattached = false
    onItemUnbind = { _ ->
      if (!reattached && lithoView.parent == null) {
        reattached = true
        container.addView(lithoView, 0, FrameLayout.LayoutParams(WIDTH, 100))
      }
    }

    container.removeView(lithoView)
    runFrames()
    assertThat(reattached).describedAs("attached again during the drain").isTrue()
    onItemUnbind = {}
    runFrames()

    return mountedItems(5)
  }

  private fun swapContentViewAndBack() {
    activity.setContentView(FrameLayout(activity))
    runFrames()
    activity.setContentView(
        container,
        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20),
    )
  }

  private fun removeAndAddBack(lithoView: LithoView) {
    container.removeView(lithoView)
    runFrames()
    container.addView(lithoView, 0, FrameLayout.LayoutParams(WIDTH, 100))
  }

  private fun temporaryDetach(lithoView: LithoView) {
    lithoView.onStartTemporaryDetach()
    lithoView.onFinishTemporaryDetach()
  }

  /**
   * A registered tree of five items, all premounted; the view is moved up twice, so items 1 and 2
   * are seen and items 0 to 2 are released by those on-screen scrolls (the process-wide cap is 0).
   * Runs [reattach], then a few frames, and returns the indices bound again afterwards.
   */
  private fun premountedAgainAfter(
      tracksTreeLifecycle: Boolean,
      reattach: (LithoView) -> Unit,
  ): List<Int> {
    IncrementalMountExtensionConfigs.maxPendingOffscreenReleases = 0
    val lithoView = showShownAndRegistered(tracksTreeLifecycle)
    runFrames()
    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)

    // Viewport [25, 45): items 1 and 2 seen, item 0 released.
    lithoView.translationY = -25f
    // Viewport [65, 85): items 3 and 4 seen, items 1 and 2 released.
    lithoView.translationY = -65f
    runFrames()
    assertThat(mountedItems(5))
        .describedAs("after the scrolls")
        .containsExactly(false, false, false, true, true)

    val bound = mutableListOf<Int>()
    onItemBind = { index -> bound.add(index) }
    reattach(lithoView)
    runFrames()
    onItemBind = {}
    return bound.sorted()
  }

  /**
   * Registers a shown row, mounts a new layout into it, which is its only pass since the
   * registration, and removes it before any gap worker frame. Returns what is mounted afterwards.
   */
  private fun removeRowShownOnlyByNewLayout(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = show(
        GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
        itemCount = 5,
        height = 100,
        containerHeight = 20,
        unmountOnDetach = UnmountOnDetach.Never,
        tracksTreeLifecycle = tracksTreeLifecycle,
    )
    lithoView.onRegisterForPremount(0L)
    requireNotNull(lithoView.componentTree).setRootSync(Content(itemCount = 5))
    assertThat(mountedItems(5)).containsExactly(true, false, false, false, false)

    container.removeView(lithoView)
    runFrames()

    return mountedItems(5)
  }

  /**
   * Moves a row below its parent's bounds, so no pass shows it, registers it and removes it before
   * any gap worker frame. Returns what is mounted afterwards; item 0 stays from the first layout.
   */
  private fun removeRowNeverShown(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = show(
        GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
        itemCount = 5,
        height = 100,
        containerHeight = 20,
        unmountOnDetach = UnmountOnDetach.Never,
        tracksTreeLifecycle = tracksTreeLifecycle,
    )
    lithoView.translationY = 1000f
    lithoView.onRegisterForPremount(0L)

    container.removeView(lithoView)
    runFrames()

    return mountedItems(5)
  }

  /**
   * Shows five items in a 100-tall view clipped to its top 20 by its parent, in PREMOUNT, registers
   * it while attached and removes it before any gap worker frame. Returns what is mounted
   * afterwards; item 0 stays from the first layout.
   */
  private fun removePremountRowAfterAttach(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = show(
        GapWorkerMode.PREMOUNT,
        itemCount = 5,
        height = 100,
        containerHeight = 20,
        unmountOnDetach = UnmountOnDetach.Never,
        tracksTreeLifecycle = tracksTreeLifecycle,
    )
    assertThat(mountedItems(5)).containsExactly(true, false, false, false, false)
    lithoView.onRegisterForPremount(0L)

    container.removeView(lithoView)
    runFrames()

    return mountedItems(5)
  }

  /** Item 2's premount removes the row from its parent. Returns what is mounted afterwards. */
  private fun leaveWindowDuringAsk(tracksTreeLifecycle: Boolean): List<Boolean> {
    val lithoView = showShownAndRegistered(tracksTreeLifecycle)
    var armed = true
    onItemBind = { index ->
      if (armed && index == 2) {
        armed = false
        container.removeView(lithoView)
      }
    }

    runFrames()
    assertThat(armed).describedAs("item 2 premounted").isFalse()

    return mountedItems(5)
  }

  /**
   * Shows five items in a 100-tall view clipped to its top 20 by its parent, registers it and
   * scrolls it to the top with a measured pass, so it counts as shown. No gap worker frame has run:
   * only item 0 is mounted. The row keeps its content on detach.
   */
  private fun showShownAndRegistered(tracksTreeLifecycle: Boolean): LithoView {
    val lithoView = show(
        GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
        itemCount = 5,
        height = 100,
        containerHeight = 20,
        unmountOnDetach = UnmountOnDetach.Never,
        tracksTreeLifecycle = tracksTreeLifecycle,
    )
    lithoView.onRegisterForPremount(0L)
    // [0, 15) rather than [0, 20): a scroll keeps an item whose top touches the rect's bottom.
    scroll(lithoView, Rect(0, 0, WIDTH, 15))
    assertThat(mountedItems(5)).containsExactly(true, false, false, false, false)
    return lithoView
  }

  /**
   * Moves the view up so item 0 is off screen; later passes see the same viewport, [65, 85).
   * Returns whether item 0 is mounted right after the move and after a few frames.
   */
  private fun scrollItemZeroOff(lithoView: LithoView): Pair<Boolean, Boolean> {
    lithoView.translationY = -65f
    val afterScroll = mountedItems(5)[0]
    runFrames()
    return afterScroll to mountedItems(5)[0]
  }

  /**
   * Shows five items in a 100-tall view clipped to its top 20 by its parent, with [treeCap] as its
   * own release cap, registers it, shows [0, 15) and lets the gap worker premount the rest.
   */
  private fun showRegistered(treeCap: Int?): LithoView {
    val lithoView = show(
        GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
        itemCount = 5,
        height = 100,
        containerHeight = 20,
        unmountOnDetach = UnmountOnDetach.Never,
        maxPendingOffscreenReleases = treeCap,
    )
    lithoView.onRegisterForPremount(0L)
    scroll(lithoView, Rect(0, 0, WIDTH, 15))
    runFrames()
    assertThat(mountedItems(5)).containsExactly(true, true, true, true, true)
    return lithoView
  }

  private fun registeredTree(treeCap: Int?): ComponentTree =
      ComponentTree.create(ComponentContext(activity), Content(itemCount = 5))
          .componentsConfiguration(
              configuration(
                  GapWorkerMode.COST_AWARE_PREMOUNT_WITH_INCREMENTAL_UNMOUNT,
                  UnmountOnDetach.Never,
                  treeCap,
              ),
          )
          .build()

  private fun mountedItems(count: Int): List<Boolean> =
      contents.take(count).map { content -> content?.parent != null }

  private fun scroll(lithoView: LithoView, rect: Rect) {
    lithoView.notifyVisibleBoundsChanged(rect, true, VisibilityChangeReason.SCROLL)
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  private fun runFrames() {
    repeat(FRAMES) { shadowOf(Looper.getMainLooper()).idleFor(17, TimeUnit.MILLISECONDS) }
  }

  private fun configuration(
      gapWorkerMode: GapWorkerMode,
      unmountOnDetach: UnmountOnDetach,
      maxPendingOffscreenReleases: Int?,
      tracksTreeLifecycle: Boolean = false,
  ): ComponentsConfiguration =
      ComponentsConfiguration.defaultInstance.copy(
          gapWorkerMode = gapWorkerMode,
          unmountOnDetach = unmountOnDetach,
          maxPendingOffscreenReleases = maxPendingOffscreenReleases,
          gapWorkerTracksTreeLifecycle = tracksTreeLifecycle,
          pauseMountingWhileHidden = false,
      )

  /**
   * Shows the content in [container], on top of any view already there, and runs the first layout
   * and mount.
   */
  private fun show(
      gapWorkerMode: GapWorkerMode,
      itemCount: Int,
      height: Int,
      containerHeight: Int = height,
      unmountOnDetach: UnmountOnDetach = ComponentsConfiguration.defaultInstance.unmountOnDetach,
      maxPendingOffscreenReleases: Int? = null,
      tracksTreeLifecycle: Boolean = false,
      content: Component = Content(itemCount),
  ): LithoView {
    val lithoView = LithoView(activity)
    lithoView.componentTree =
        ComponentTree.create(ComponentContext(activity), content)
            .componentsConfiguration(
                configuration(
                    gapWorkerMode,
                    unmountOnDetach,
                    maxPendingOffscreenReleases,
                    tracksTreeLifecycle,
                ),
            )
            .build()
    container.addView(lithoView, FrameLayout.LayoutParams(WIDTH, height))
    if (container.parent == null) {
      activity.setContentView(
          container,
          ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, containerHeight),
      )
    }
    idle()
    // Legacy looper mode runs a posted task at once; pausing makes the worker run only per frame.
    shadowOf(Looper.getMainLooper()).pause()
    return lithoView
  }

  private inner class Content(private val itemCount: Int) : KComponent() {
    override fun ComponentScope.render(): Component = Column {
      for (index in 0 until itemCount) {
        child(Item(index))
      }
    }
  }

  private inner class Item(private val index: Int) : PrimitiveComponent() {
    override fun PrimitiveComponentScope.render(): LithoPrimitive = LithoPrimitive(
        layoutBehavior = FixedSizeLayoutBehavior(WIDTH, ITEM_HEIGHT),
        mountBehavior =
            MountBehavior(ViewAllocator { context -> View(context) }) {
              bind(index) { content ->
                contents[index] = content
                onItemBind(index)
                // The pool can hand this view to another item right after.
                onUnbind {
                  if (contents[index] === content) {
                    contents[index] = null
                  }
                  onItemUnbind(index)
                }
              }
            },
        // Items keep their height and overflow the view rather than shrink into it.
        style = Style.flex(shrink = 0f),
    )
  }

  private companion object {
    const val MAX_ITEM_COUNT = 5
    const val WIDTH = 100
    const val ITEM_HEIGHT = 20
    const val FRAMES = 10
  }
}
