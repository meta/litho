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

package com.facebook.samples.litho.kotlin.collection

import android.graphics.Color
import com.facebook.litho.Component
import com.facebook.litho.Style
import com.facebook.litho.TestComponentScope
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestCollection
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.alpha
import com.facebook.rendercore.sp
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class DepsCollectionKComponentTest {

  @get:Rule val lithoTestRule = LithoTestRule()

  @Test
  fun render_showsAllThreeToggleButtons() {
    val testLithoView = renderDepsCollection()

    assertThat(testLithoView.findViewWithTextOrNull("Toggle Color")).isNotNull
    assertThat(testLithoView.findViewWithTextOrNull("Toggle Size")).isNotNull
    assertThat(testLithoView.findViewWithTextOrNull("Toggle Alpha")).isNotNull
  }

  @Test
  fun render_collectionContainsFourDepsItems() {
    val testLithoView = renderDepsCollection()

    assertThat(collectionOf(testLithoView).itemCount).isEqualTo(4)
  }

  @Test
  fun render_initialItemsMatchDefaultState() {
    val testLithoView = renderDepsCollection()

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 1f),
        expectedDepsText(testLithoView, COLOR_SCOPED_LABEL, Color.RED, 14, 1f),
        expectedDepsText(testLithoView, SIZE_SCOPED_LABEL, Color.RED, 14, 1f),
        expectedDepsText(testLithoView, EMPTY_DEPS_LABEL, Color.RED, 14, 1f),
    )
  }

  @Test
  fun toggleColorClick_updatesUnscopedAndColorScopedItemsToBlue() {
    val testLithoView = renderDepsCollection()

    lithoTestRule.act(testLithoView) { clickOnText("Toggle Color") }

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.BLUE, 14, 1f),
        expectedDepsText(testLithoView, COLOR_SCOPED_LABEL, Color.BLUE, 14, 1f),
    )
    assertContainsNoItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 1f),
    )
  }

  @Test
  fun toggleColorClick_leavesSizeScopedAndEmptyDepsItemsRed() {
    val testLithoView = renderDepsCollection()

    lithoTestRule.act(testLithoView) { clickOnText("Toggle Color") }

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, SIZE_SCOPED_LABEL, Color.RED, 14, 1f),
        expectedDepsText(testLithoView, EMPTY_DEPS_LABEL, Color.RED, 14, 1f),
    )
  }

  @Test
  fun toggleColorClickTwice_restoresRedItems() {
    val testLithoView = renderDepsCollection()

    lithoTestRule.act(testLithoView) { clickOnText("Toggle Color") }
    lithoTestRule.act(testLithoView) { clickOnText("Toggle Color") }

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 1f),
    )
    assertContainsNoItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.BLUE, 14, 1f),
    )
  }

  @Test
  fun toggleSizeClick_updatesUnscopedAndSizeScopedItemsToLarge() {
    val testLithoView = renderDepsCollection()

    lithoTestRule.act(testLithoView) { clickOnText("Toggle Size") }

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 28, 1f),
        expectedDepsText(testLithoView, SIZE_SCOPED_LABEL, Color.RED, 28, 1f),
    )
    assertContainsNoItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 1f),
    )
  }

  @Test
  fun toggleSizeClickTwice_restoresSmallItems() {
    val testLithoView = renderDepsCollection()

    lithoTestRule.act(testLithoView) { clickOnText("Toggle Size") }
    lithoTestRule.act(testLithoView) { clickOnText("Toggle Size") }

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 1f),
    )
    assertContainsNoItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 28, 1f),
    )
  }

  @Test
  fun toggleAlphaClick_setsHalfAlphaOnUnscopedItem() {
    val testLithoView = renderDepsCollection()

    lithoTestRule.act(testLithoView) { clickOnText("Toggle Alpha") }

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 0.5f),
    )
    assertContainsNoItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 1f),
    )
  }

  @Test
  fun toggleAlphaClickTwice_restoresFullAlpha() {
    val testLithoView = renderDepsCollection()

    lithoTestRule.act(testLithoView) { clickOnText("Toggle Alpha") }
    lithoTestRule.act(testLithoView) { clickOnText("Toggle Alpha") }

    assertContainsItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 1f),
    )
    assertContainsNoItems(
        testLithoView,
        expectedDepsText(testLithoView, UNSCOPED_LABEL, Color.RED, 14, 0.5f),
    )
  }

  private fun renderDepsCollection(): TestLithoView =
      lithoTestRule.render(widthPx = 500, heightPx = 1000) { DepsCollectionKComponent() }

  private fun collectionOf(testLithoView: TestLithoView): TestCollection =
      requireNotNull(testLithoView.findCollectionComponent())

  private fun expectedDepsText(
      testLithoView: TestLithoView,
      label: String,
      color: Int,
      sizeSp: Int,
      alpha: Float,
  ): Component {
    return with(TestComponentScope(testLithoView.context)) {
      Text(
          label,
          textColor = color,
          textSize = sizeSp.sp,
          style = Style.alpha(alpha),
      )
    }
  }

  private fun assertContainsItems(testLithoView: TestLithoView, vararg expected: Component) {
    val items = collectionOf(testLithoView).items
    for (component in expected) {
      assertThat(items.any { it.component?.isEquivalentTo(component) == true })
          .describedAs("Expected collection to contain item equivalent to <%s>", component)
          .isTrue()
    }
  }

  private fun assertContainsNoItems(testLithoView: TestLithoView, vararg expected: Component) {
    val items = collectionOf(testLithoView).items
    for (component in expected) {
      assertThat(items.any { it.component?.isEquivalentTo(component) == true })
          .describedAs("Expected collection to have no item equivalent to <%s>", component)
          .isFalse()
    }
  }

  private companion object {
    const val UNSCOPED_LABEL = "deps = null (all props)"
    const val COLOR_SCOPED_LABEL = "deps = arrayOf(color.value)"
    const val SIZE_SCOPED_LABEL = "deps = arrayOf(size.value)"
    const val EMPTY_DEPS_LABEL = "deps = arrayOf()"
  }
}
