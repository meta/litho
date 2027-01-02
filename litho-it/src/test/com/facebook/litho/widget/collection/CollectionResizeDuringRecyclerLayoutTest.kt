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

import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

/**
 * A screen can render again synchronously from a collection callback that RecyclerView runs inside
 * its layout pass, e.g. to show a loading state from onNearEnd. If that render resizes the
 * collection, the collection must not notify its adapter while RecyclerView is still in layout, and
 * must still rebind the rows on screen once.
 */
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CollectionResizeDuringRecyclerLayoutTest {

  @get:Rule val legacy = rule(newCollection = false)
  @get:Rule val new = rule(newCollection = true)

  @Test
  fun `legacy - resizing the list from onNearEnd during a RecyclerView layout does not crash`() {
    assertResizeFromNearEndDoesNotCrash(legacy)
  }

  @Test
  fun `new - resizing the list from onNearEnd during a RecyclerView layout does not crash`() {
    assertResizeFromNearEndDoesNotCrash(new)
  }

  @Test
  fun `new - resizing the list from onNearEnd during a RecyclerView layout rebinds the rows on screen once`() {
    // Two resizes inside the same RecyclerView layout pass still need only one rebind.
    val sizeRebinds =
        assertResizeFromNearEndDoesNotCrash(new, listHeightsFromNearEnd = listOf(900, 800))

    assertThat(sizeRebinds).containsExactly(0 until ROW_COUNT)
  }

  /** Returns the row ranges the collection asked to rebind for a size change, after the setup. */
  private fun assertResizeFromNearEndDoesNotCrash(
      rule: LithoTestRule,
      listHeightsFromNearEnd: List<Int> = listOf(900),
  ): List<IntRange> {
    val controller = LazyCollectionController()
    var nearEndCount = 0
    lateinit var view: TestLithoView
    val onNearEnd = {
      nearEndCount++
      // Like a screen showing its loading state: a synchronous render that resizes the list.
      for (listHeight in listHeightsFromNearEnd) {
        view.lithoView.setComponent(
            Screen(controller, listHeight = listHeight, rowHeight = 200, onNearEnd = {}),
        )
      }
    }

    // scenario: rows of 400px in a 1000px list, rows 0..2 on screen, not near the end
    view =
        rule.render(widthPx = 1080, heightPx = 1920) {
          Screen(controller, listHeight = 1000, rowHeight = 400, onNearEnd = onNearEnd)
        }
    idle(rule)
    assertThat(nearEndCount).isEqualTo(0)
    val sizeRebinds = recordSizeRebinds(requireNotNull(controller.recyclerView))

    // scenario: the rows shrink to 200px. RecyclerView applies the row updates in a layout pass on
    // the next frame, all four rows come on screen, and onNearEnd fires inside that pass.
    view.setRoot(Screen(controller, listHeight = 1000, rowHeight = 200, onNearEnd = onNearEnd))

    // expectation: the list is resized from inside the pass without crashing
    assertThatCode { idle(rule) }.doesNotThrowAnyException()
    assertThat(nearEndCount).isEqualTo(1)
    return sizeRebinds
  }

  // Row updates from a data change carry no payload; a rebind for a size change does.
  private fun recordSizeRebinds(recyclerView: RecyclerView): List<IntRange> {
    val sizeRebinds = mutableListOf<IntRange>()
    requireNotNull(recyclerView.adapter)
        .registerAdapterDataObserver(
            object : RecyclerView.AdapterDataObserver() {
              override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                if (payload != null) {
                  sizeRebinds.add(positionStart until positionStart + itemCount)
                }
              }
            },
        )
    return sizeRebinds
  }

  private fun idle(rule: LithoTestRule) {
    repeat(3) {
      ShadowLooper.idleMainLooper()
      rule.idle()
    }
  }

  private class Screen(
      private val controller: LazyCollectionController,
      private val listHeight: Int,
      private val rowHeight: Int,
      private val onNearEnd: () -> Unit,
  ) : KComponent() {
    override fun ComponentScope.render(): Component {
      return LazyList(
          lazyCollectionController = controller,
          style = Style.width(1080.px).height(listHeight.px),
          onNearEnd = OnNearCallback(callback = onNearEnd),
      ) {
        for (row in 0 until ROW_COUNT) {
          child(id = "row_$row", component = Column(style = Style.height(rowHeight.px)))
        }
      }
    }
  }

  companion object {
    private const val ROW_COUNT = 4

    private fun rule(newCollection: Boolean): LithoTestRule = LithoTestRule(
        componentsConfiguration =
            ComponentsConfiguration.defaultInstance.copy(enableNewCollection = newCollection),
        attachToRealWindow = true,
    )
  }
}
