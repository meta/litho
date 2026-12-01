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
  ): ComponentsConfiguration =
      ComponentsConfiguration.defaultInstance.copy(
          gapWorkerMode = gapWorkerMode,
          unmountOnDetach = unmountOnDetach,
          maxPendingOffscreenReleases = maxPendingOffscreenReleases,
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
      content: Component = Content(itemCount),
  ): LithoView {
    val lithoView = LithoView(activity)
    lithoView.componentTree =
        ComponentTree.create(ComponentContext(activity), content)
            .componentsConfiguration(
                configuration(gapWorkerMode, unmountOnDetach, maxPendingOffscreenReleases),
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
