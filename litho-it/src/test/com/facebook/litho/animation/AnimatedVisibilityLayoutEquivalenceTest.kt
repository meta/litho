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

import android.graphics.Rect
import android.view.View
import com.facebook.litho.Component
import com.facebook.litho.LithoView
import com.facebook.litho.ResourcesScope
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.heightIn
import com.facebook.litho.core.margin
import com.facebook.litho.core.marginPercent
import com.facebook.litho.core.maxHeight
import com.facebook.litho.core.minWidth
import com.facebook.litho.core.padding
import com.facebook.litho.core.size
import com.facebook.litho.core.width
import com.facebook.litho.core.widthIn
import com.facebook.litho.core.widthPercent
import com.facebook.litho.flexbox.alignSelf
import com.facebook.litho.flexbox.flex
import com.facebook.litho.flexbox.marginAuto
import com.facebook.litho.flexbox.position
import com.facebook.litho.flexbox.positionPercent
import com.facebook.litho.flexbox.positionType
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.px
import com.facebook.yoga.YogaAlign
import com.facebook.yoga.YogaEdge
import com.facebook.yoga.YogaPositionType
import org.assertj.core.api.SoftAssertions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A host wrapped in [AnimatedVisibility] lays out exactly like the unwrapped host, for every parent
 * axis and `alignItems`, when the props that face the parent (margin, fixed, percent or auto; flex;
 * `alignSelf`; position, fixed or percent; and every size: fixed, percent, min and max) move to the
 * container's style, the container gets `alignSelf(AUTO)` unless the host had its own, and the host
 * gets `flex(grow = 1f)`. This is the split the transition codemod writes. Each case compares the
 * host, its sibling and a child inside the host, in a `Row` and a `Column` with default, `CENTER`
 * or `FLEX_END` `alignItems`.
 */
@OptIn(ExperimentalLithoApi::class)
@RunWith(LithoTestRunner::class)
class AnimatedVisibilityLayoutEquivalenceTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  @Test
  fun hostWithNoParentFacingProps_laysOutTheSameWrapped() {
    assertEquivalent(outer = Style)
  }

  @Test
  fun hostMargin_movesToTheContainer() {
    assertEquivalent(outer = Style.margin(start = 5.px, top = 7.px, end = 11.px, bottom = 13.px))
  }

  @Test
  fun hostPercentWidth_movesToTheContainer() {
    assertEquivalent(outer = Style.widthPercent(50f))
  }

  @Test
  fun hostFixedSize_movesToTheContainer() {
    assertEquivalent(outer = Style.width(100.px).height(40.px))
  }

  @Test
  fun hostMinAndMaxSizes_moveToTheContainer() {
    assertEquivalent(outer = Style.minWidth(120.px).maxHeight(15.px))
  }

  @Test
  fun hostFlexGrowOverFixedHeight_movesToTheContainer() {
    assertEquivalent(outer = Style.flex(grow = 1f).height(40.px))
  }

  @Test
  fun hostFlexGrow_movesToTheContainer() {
    assertEquivalent(outer = Style.flex(grow = 1f))
  }

  @Test
  fun hostAlignSelf_replacesAutoOnTheContainer() {
    assertEquivalent(outer = Style.alignSelf(YogaAlign.FLEX_END), ownAlignSelf = true)
  }

  @Test
  fun absoluteHost_movesItsPositionToTheContainer() {
    assertEquivalent(
        outer = Style.positionType(YogaPositionType.ABSOLUTE).position(start = 11.px, top = 13.px),
    )
  }

  @Test
  fun hostAutoMargin_movesToTheContainer() {
    assertEquivalent(outer = Style.marginAuto(YogaEdge.START))
  }

  @Test
  fun hostPercentMargin_movesToTheContainer() {
    assertEquivalent(outer = Style.marginPercent(start = 10f, top = 5f))
  }

  @Test
  fun absoluteHost_movesItsPercentPositionToTheContainer() {
    assertEquivalent(
        outer =
            Style.positionType(YogaPositionType.ABSOLUTE).positionPercent(start = 10f, top = 20f),
    )
  }

  @Test
  fun hostSquareSize_movesToTheContainer() {
    assertEquivalent(outer = Style.size(50.px))
  }

  @Test
  fun hostSizeRanges_moveToTheContainer() {
    assertEquivalent(
        outer = Style.widthIn(min = 120.px, max = 200.px).heightIn(min = 5.px, max = 15.px),
    )
  }

  @Test
  fun hostPadding_staysOnTheHostWhenItsSizeMoves() {
    assertEquivalent(outer = Style.width(100.px), inner = Style.padding(all = 10.px))
  }

  /**
   * Compares bounds, unwrapped vs wrapped, under every parent shape. [outer] moves to the
   * container; [inner] stays on the host.
   */
  private fun assertEquivalent(outer: Style, ownAlignSelf: Boolean = false, inner: Style = Style) {
    val container = if (ownAlignSelf) outer else Style.alignSelf(YogaAlign.AUTO) + outer
    val softly = SoftAssertions()
    for (isRow in listOf(false, true)) {
      for (alignItems in listOf(null, YogaAlign.CENTER, YogaAlign.FLEX_END)) {
        val unwrapped = layout(isRow, alignItems) { Host(outer + inner) }
        val wrapped =
            layout(isRow, alignItems) {
              AnimatedVisibility(visible = true, style = container) {
                Host(Style.flex(grow = 1f) + inner)
              }
            }
        softly
            .assertThat(wrapped)
            .describedAs("%s alignItems=%s", if (isRow) "Row" else "Column", alignItems)
            .isEqualTo(unwrapped)
      }
    }
    softly.assertAll()
  }

  /** Host, sibling and host child bounds relative to the root, under a 300x200 parent. */
  private fun layout(
      isRow: Boolean,
      alignItems: YogaAlign?,
      host: ResourcesScope.() -> Component,
  ): List<Rect> {
    val testView =
        lithoTestRule.render(widthPx = 300, heightPx = 200) {
          val parentStyle = Style.width(300.px).height(200.px)
          if (isRow) {
            Row(alignItems = alignItems, style = parentStyle) {
              child(host())
              child(Sibling())
            }
          } else {
            Column(alignItems = alignItems, style = parentStyle) {
              child(host())
              child(Sibling())
            }
          }
        }
    lithoTestRule.idle()
    return listOf(HOST_TAG, SIBLING_TAG, CHILD_TAG).map { tag ->
      boundsInRoot(checkNotNull(testView.findViewWithTagOrNull(tag)), testView.lithoView)
    }
  }

  private fun boundsInRoot(view: View, root: LithoView): Rect {
    var left = 0
    var top = 0
    var current: View = view
    while (current !== root) {
      left += current.left
      top += current.top
      current = current.parent as View
    }
    return Rect(left, top, left + view.width, top + view.height)
  }

  /** Intrinsically 30x20, so stretch, percent and grow each change its size. */
  private fun ResourcesScope.Host(style: Style): Component =
      Column(style = style.viewTag(HOST_TAG)) {
        child(Row(style = Style.width(30.px).height(20.px).viewTag(CHILD_TAG)))
      }

  private fun ResourcesScope.Sibling(): Component =
      Row(style = Style.width(40.px).height(10.px).viewTag(SIBLING_TAG))

  private companion object {
    const val HOST_TAG = "host"
    const val SIBLING_TAG = "sibling"
    const val CHILD_TAG = "child"
  }
}
