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

import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.TreePropContainer
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.treePropOf
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

/** Row TreeProps are not applied while the TreeProps scheduling is off, as before child groups. */
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListRowTreePropsSchedulingOffTest : LazyListRowTreePropsSchedulingOffCases(false)

abstract class LazyListRowTreePropsSchedulingOffCases(enableNewCollection: Boolean) {

  @get:Rule
  val lithoTestRule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = enableNewCollection,
          enableLazyListChildGroups = true,
      ),
  )

  @Test
  fun `a row's TreeProps are not applied`() {
    val prop = treePropOf<String?> { null }
    val seen = mutableListOf<String?>()

    class Reader : KComponent() {
      override fun ComponentScope.render(): Component {
        seen.add(prop.value)
        return Text("row")
      }
    }

    val reader = Reader()

    class Owner(private val value: String) : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(style = Style.height(1000.px)) {
            children.addResolved(
                CollectionChild(
                    id = "row",
                    component = reader,
                    treePropContainer = TreePropContainer().apply { put(prop, value) },
                ),
            )
          }
    }

    val testLithoView = lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner("a") }
    lithoTestRule.idle()
    testLithoView.setRoot(Owner("b"))
    lithoTestRule.idle()

    assertThat(seen).isNotEmpty.containsOnlyNulls()
  }
}
