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

package com.facebook.litho.animation

import android.os.Looper.getMainLooper
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Layout
import com.facebook.litho.State
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.minWidth
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoAnimationTestRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useState
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.ms
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

/**
 * Read-based reflow (`Style.transition { size(spec, reflow = true) }`) on a node a `Layout` lays
 * out: its own child, or a node in a child's Yoga tree. Its size animates through relayout, frame
 * by frame, so what the `Layout` places after it moves with it, as in a Yoga parent.
 */
@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class CustomLayoutReflowTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  @Rule @JvmField val animationRule = LithoAnimationTestRule { shadowOf(getMainLooper()).idle() }

  private var expanded: State<Boolean>? = null
  private var unrelated: State<Int>? = null

  @Test
  fun `a Layout's child grows frame by frame, and what the Layout places after it follows`() {
    val testView = lithoTestRule.render { GrowingChildRow(nested = false) }
    assertGrowsFrameByFrame(testView)
  }

  @Test
  fun `a node in a Layout's Yoga child grows frame by frame, and both siblings follow`() {
    val testView = lithoTestRule.render { GrowingChildRow(nested = true) }
    assertGrowsFrameByFrame(testView)
  }

  @Test
  fun `a commit mid-animation holds a Layout child's interpolated size`() {
    val testView = lithoTestRule.render { GrowingChildRow(nested = false) }
    settle(testView)
    checkNotNull(expanded).updateSync { true }
    settle(testView)
    animationRule.advanceBy(72.ms)
    testView.measure().layout()
    val midway = widthOf(testView, GROW_TAG)
    assertThat(midway).isGreaterThan(100).isLessThan(250)

    // Re-resolves the tree without touching the reflow node: it must not flash to its destination.
    checkNotNull(unrelated).updateSync { count -> count + 1 }
    settle(testView)
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(midway)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(midway)

    animationRule.advanceBy(200.ms)
    testView.measure().layout()
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(250)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(250)
  }

  @Test
  fun `a held size stays within the child's own min, as in a Yoga parent`() {
    val yogaSmallest = smallestWidthWhileShrinking(inLayout = false)
    val layoutSmallest = smallestWidthWhileShrinking(inLayout = true)
    // The spring overshoots its destination, which is the child's min: both parents keep it there.
    assertThat(yogaSmallest).isEqualTo(120)
    assertThat(layoutSmallest).isEqualTo(yogaSmallest)
  }

  @Test
  fun `a Layout that declares reflow itself grows frame by frame under a Yoga parent`() {
    val testView = lithoTestRule.render { GrowingLayoutInRow() }
    settle(testView)
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(100)

    checkNotNull(expanded).updateSync { true }
    settle(testView)
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(100)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(100)

    animationRule.advanceBy(72.ms)
    testView.measure().layout()
    val midway = widthOf(testView, GROW_TAG)
    assertThat(midway).isGreaterThan(100).isLessThan(250)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(midway)

    animationRule.advanceBy(200.ms)
    testView.measure().layout()
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(250)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(250)
  }

  private fun smallestWidthWhileShrinking(inLayout: Boolean): Int {
    val testView = lithoTestRule.render { ShrinkingToItsMin(inLayout) }
    settle(testView)
    checkNotNull(expanded).updateSync { true }
    settle(testView)
    var smallest = Int.MAX_VALUE
    repeat(120) {
      animationRule.advanceBy(16.ms)
      testView.measure().layout()
      smallest = minOf(smallest, widthOf(testView, GROW_TAG))
    }
    return smallest
  }

  private fun assertGrowsFrameByFrame(testView: TestLithoView) {
    settle(testView)
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(100)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(100)

    // The commit that changes its destination keeps it at its start size: no flash.
    checkNotNull(expanded).updateSync { true }
    settle(testView)
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(100)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(100)

    animationRule.advanceBy(72.ms)
    testView.measure().layout()
    val midway = widthOf(testView, GROW_TAG)
    assertThat(midway).isGreaterThan(100).isLessThan(250)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(midway)
    // Placed by the `Layout` after both, so it moves with the growing node in either shape.
    assertThat(leftOf(testView, "unrelated-0")).isEqualTo(midway + 50)

    animationRule.advanceBy(200.ms)
    testView.measure().layout()
    assertThat(widthOf(testView, GROW_TAG)).isEqualTo(250)
    assertThat(leftOf(testView, AFTER_TAG)).isEqualTo(250)
    assertThat(leftOf(testView, "unrelated-0")).isEqualTo(300)
  }

  private fun settle(testView: TestLithoView) {
    shadowOf(getMainLooper()).idle()
    testView.measure().layout()
  }

  private fun widthOf(testView: TestLithoView, tag: String): Int =
      checkNotNull(testView.findViewWithTagOrNull(tag)).width

  private fun leftOf(testView: TestLithoView, tag: String): Int =
      checkNotNull(testView.findViewWithTagOrNull(tag)).left

  /**
   * A `Layout` row, under a Yoga `Column`, of a node that grows from 100 to 250 px wide and one
   * placed after it. [nested]: the growing node and the one after it are in a Yoga `Row`, the
   * `Layout`'s only child, rather than the `Layout`'s own children.
   */
  private inner class GrowingChildRow(private val nested: Boolean) : KComponent() {
    override fun ComponentScope.render(): Component {
      val expandedState = useState { false }.also { state -> expanded = state }
      val unrelatedState = useState { 0 }.also { state -> unrelated = state }
      val growing = Row(
          style =
              Style.width(if (expandedState.value) 250.px else 100.px)
                  .height(100.px)
                  .transition { size(tween(144.ms, Easing.Linear), reflow = true) }
                  .viewTag(GROW_TAG),
      )
      val after = Row(style = Style.width(50.px).height(100.px).viewTag(AFTER_TAG))
      // Reads `unrelated` through its tag, so updating it re-resolves the tree.
      val unrelatedChild =
          Row(style = Style.width(10.px).height(10.px).viewTag("unrelated-${unrelatedState.value}"))
      val children =
          if (nested) {
            listOf(
                Row {
                  child(growing)
                  child(after)
                },
                unrelatedChild,
            )
          } else {
            listOf(growing, after, unrelatedChild)
          }
      return Column(style = Style.width(500.px)) { child(StartToEndRow(children)) }
    }
  }

  /**
   * A node that shrinks from 250 px wide to its 120 px min on a bouncy spring, which overshoots
   * below it, in a `Layout` row or, with [inLayout] false, a Yoga `Row`.
   */
  private inner class ShrinkingToItsMin(private val inLayout: Boolean) : KComponent() {
    override fun ComponentScope.render(): Component {
      val expandedState = useState { false }.also { state -> expanded = state }
      val shrinking = Row(
          style =
              Style.width(if (expandedState.value) 120.px else 250.px)
                  .minWidth(120.px)
                  .height(100.px)
                  .transition {
                    size(spring(dampingRatio = DampingRatio.HighBouncy), reflow = true)
                  }
                  .viewTag(GROW_TAG),
      )
      val after = Row(style = Style.width(50.px).height(100.px).viewTag(AFTER_TAG))
      return Column(style = Style.width(500.px)) {
        if (inLayout) {
          child(StartToEndRow(listOf(shrinking, after)))
        } else {
          child(
              Row {
                child(shrinking)
                child(after)
              },
          )
        }
      }
    }
  }

  /** A `Layout` that grows from 100 to 250 px wide by its own style, in a Yoga `Row`. */
  private inner class GrowingLayoutInRow : KComponent() {
    override fun ComponentScope.render(): Component {
      val expandedState = useState { false }.also { state -> expanded = state }
      return Row(style = Style.width(500.px)) {
        child(
            Layout(
                listOf(Row(style = Style.width(10.px).height(10.px))),
                style =
                    Style.width(if (expandedState.value) 250.px else 100.px)
                        .height(100.px)
                        .transition { size(tween(144.ms, Easing.Linear), reflow = true) }
                        .viewTag(GROW_TAG),
            ) { measurables, constraints ->
              val placeable = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
              layout(width = constraints.maxWidth, height = constraints.maxHeight) {
                placeable.placeRelative(start = 0, top = 0)
              }
            },
        )
        child(Row(style = Style.width(50.px).height(100.px).viewTag(AFTER_TAG)))
      }
    }
  }

  /** Places its children start to end, each at the size it measures to with no upper width. */
  private fun StartToEndRow(children: List<Component>): Component =
      Layout(children) { measurables, constraints ->
        val childConstraints =
            constraints.copy(minWidth = 0, minHeight = 0, maxWidth = SizeConstraints.Infinity)
        val placeables = measurables.map { child -> child.measure(childConstraints) }
        val width = placeables.sumOf { placeable -> placeable.width }
        val height = placeables.maxOfOrNull { placeable -> placeable.height } ?: 0
        layout(width = width, height = height) {
          var start = 0
          placeables.forEach { placeable ->
            placeable.placeRelative(start = start, top = 0)
            start += placeable.width
          }
        }
      }

  companion object {
    private const val GROW_TAG = "custom_layout_reflow_grow"
    private const val AFTER_TAG = "custom_layout_reflow_after"
  }
}
