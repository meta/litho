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
import android.view.View
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Layout
import com.facebook.litho.LithoView
import com.facebook.litho.State
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.layout.RenderWithConstraints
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
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

/**
 * The reflow contract, for every way a `Layout` lays a node out: the commit that changes its
 * destination keeps it at its start size, each frame lays it out at its animated size and what is
 * placed after it follows, a relayout mid-animation keeps the size it's animated to, and it ends at
 * its destination. Shadow validation is on throughout, so a held layout must match a fresh one in
 * the same box.
 */
@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class CustomLayoutReflowContractTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  @Rule @JvmField val animationRule = LithoAnimationTestRule { shadowOf(getMainLooper()).idle() }

  private var expanded: State<Boolean>? = null
  private var ticks: State<Int>? = null
  private var validationWas = false

  @Before
  fun turnValidationOn() {
    validationWas = ComponentsConfiguration.customLayoutShadowValidation
    ComponentsConfiguration.customLayoutShadowValidation = true
  }

  @After
  fun restoreValidation() {
    ComponentsConfiguration.customLayoutShadowValidation = validationWas
  }

  @Test fun `a Layout's leaf child`() = assertContract(Shape.LEAF_CHILD)

  @Test fun `a Layout's container child`() = assertContract(Shape.CONTAINER_CHILD)

  @Test fun `a Layout's Layout child`() = assertContract(Shape.LAYOUT_CHILD)

  @Test fun `a node below the root of a Layout's Yoga child`() = assertContract(Shape.IN_YOGA_CHILD)

  @Test fun `a Layout in a Yoga tree`() = assertContract(Shape.LAYOUT_IN_YOGA)

  @Test
  fun `a Layout at the root of deferred content in a Layout`() =
      assertContract(Shape.DEFERRED_ROOT_IN_LAYOUT)

  @Test
  fun `a Layout at the root of deferred content in a Yoga tree`() =
      assertContract(Shape.DEFERRED_ROOT_IN_YOGA)

  private fun assertContract(shape: Shape) {
    val testView = lithoTestRule.render { Scene(shape) }
    settle(testView)
    assertGeometry(testView, width = 100, stage = "settled")

    checkNotNull(expanded).updateSync { true }
    settle(testView)
    assertGeometry(testView, width = 100, stage = "commit")

    animationRule.advanceBy(72.ms)
    testView.measure().layout()
    val midway = widthOf(testView, GROW_TAG)
    assertThat(midway).describedAs("$shape midway").isGreaterThan(100).isLessThan(250)
    assertGeometry(testView, width = midway, stage = "frame")

    checkNotNull(ticks).updateSync { count -> count + 1 }
    settle(testView)
    assertGeometry(testView, width = midway, stage = "relayout mid-animation")

    animationRule.advanceBy(200.ms)
    testView.measure().layout()
    assertGeometry(testView, width = 250, stage = "end")
  }

  private fun assertGeometry(testView: TestLithoView, width: Int, stage: String) {
    assertThat(widthOf(testView, GROW_TAG)).describedAs("$stage: width").isEqualTo(width)
    assertThat(leftOf(testView, AFTER_TAG))
        .describedAs("$stage: what is placed after it")
        .isEqualTo(leftOf(testView, GROW_TAG) + width)
  }

  private fun settle(testView: TestLithoView) {
    shadowOf(getMainLooper()).idle()
    testView.measure().layout()
  }

  private fun viewOf(testView: TestLithoView, tag: String): View =
      checkNotNull(testView.findViewWithTagOrNull(tag)) { "no view tagged $tag" }

  private fun widthOf(testView: TestLithoView, tag: String): Int = viewOf(testView, tag).width

  /** Its left edge in the `LithoView`, through any hosts between. */
  private fun leftOf(testView: TestLithoView, tag: String): Int {
    var view: View = viewOf(testView, tag)
    var left = 0
    while (view !is LithoView) {
      left += view.left
      view = view.parent as View
    }
    return left
  }

  private enum class Shape {
    LEAF_CHILD,
    CONTAINER_CHILD,
    LAYOUT_CHILD,
    IN_YOGA_CHILD,
    LAYOUT_IN_YOGA,
    DEFERRED_ROOT_IN_LAYOUT,
    DEFERRED_ROOT_IN_YOGA,
  }

  /** [shape]'s tree: a node growing from 100 to 250 px wide, one placed after it, and a ticker. */
  private inner class Scene(private val shape: Shape) : KComponent() {
    override fun ComponentScope.render(): Component {
      val expandedState = useState { false }.also { state -> expanded = state }
      val growStyle =
          Style.width(if (expandedState.value) 250.px else 100.px)
              .height(100.px)
              .transition { size(tween(144.ms, Easing.Linear), reflow = true) }
              .viewTag(GROW_TAG)
      val after = Row(style = Style.width(50.px).height(100.px).viewTag(AFTER_TAG))
      val box = Row(style = Style.width(10.px).height(10.px))
      return when (shape) {
        Shape.LEAF_CHILD -> StartToEndRow(listOf(Row(style = growStyle), after, Ticker()))
        Shape.CONTAINER_CHILD ->
            StartToEndRow(listOf(Row(style = growStyle) { child(box) }, after, Ticker()))
        Shape.LAYOUT_CHILD ->
            StartToEndRow(listOf(FillingLayout(listOf(box), growStyle), after, Ticker()))
        Shape.IN_YOGA_CHILD ->
            StartToEndRow(
                listOf(
                    Row {
                      child(Row(style = growStyle))
                      child(after)
                    },
                    Ticker(),
                ),
            )
        Shape.LAYOUT_IN_YOGA ->
            Row(style = Style.width(500.px)) {
              child(FillingLayout(listOf(box, Ticker()), growStyle))
              child(after)
            }
        Shape.DEFERRED_ROOT_IN_LAYOUT ->
            StartToEndRow(
                listOf(
                    RenderWithConstraints { FillingLayout(listOf(box, Ticker()), growStyle) },
                    after,
                ),
            )
        Shape.DEFERRED_ROOT_IN_YOGA ->
            Row(style = Style.width(500.px)) {
              child(RenderWithConstraints { FillingLayout(listOf(box, Ticker()), growStyle) })
              child(after)
            }
      }
    }
  }

  /**
   * A child whose own state, [ticks], re-runs the `Layout` that holds it without touching the rest.
   */
  private inner class Ticker : KComponent() {
    override fun ComponentScope.render(): Component {
      val tickState = useState { 0 }.also { state -> ticks = state }
      return Row(style = Style.width(10.px).height(10.px).viewTag("tick-${tickState.value}"))
    }
  }

  /** A `Layout` as large as its constraints, holding its children at the start. */
  private fun FillingLayout(children: List<Component>, style: Style): Component =
      Layout(children, style = style) { measurables, constraints ->
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { child -> child.measure(childConstraints) }
        layout(width = constraints.maxWidth, height = constraints.maxHeight) {
          placeables.forEach { placeable -> placeable.placeRelative(start = 0, top = 0) }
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
    private const val GROW_TAG = "contract_grow"
    private const val AFTER_TAG = "contract_after"
  }
}
