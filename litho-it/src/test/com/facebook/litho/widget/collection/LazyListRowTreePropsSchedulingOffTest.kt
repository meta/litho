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
import com.facebook.litho.TreePropProvider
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

  /** A TreeProp value that counts `equals` calls. */
  private class Tracked(private val onEquals: () -> Unit) {
    override fun equals(other: Any?): Boolean {
      onEquals()
      return other is Tracked
    }

    override fun hashCode(): Int = 0
  }

  @Test
  fun `a group's TreeProp reaches neither its row factories nor its rows`() {
    val theme = treePropOf { "default" }
    val seen = mutableMapOf<String, String>()

    class ThemedRow(private val name: String) : KComponent() {
      override fun ComponentScope.render(): Component {
        seen[name] = theme.value
        return Text(name, style = Style.height(100.px))
      }
    }

    class Owner : KComponent() {
      override fun ComponentScope.render(): Component =
          TreePropProvider(theme to "light") {
            LazyList(style = Style.height(1000.px)) {
              childGroup("g") {
                theme.value = "dark"
                child(id = "factory", deps = arrayOf()) {
                  seen["factory"] = theme.value
                  Text("factory", style = Style.height(100.px))
                }
                child(id = "row", component = ThemedRow("row"))
              }
            }
          }
    }

    lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner() }
    lithoTestRule.idle()

    assertThat(seen).containsEntry("factory", "light").containsEntry("row", "light")
  }

  @Test
  fun `re-rendering a grouped list compares TreeProp values as often as without groups`() {
    fun equalsCallsOverRerenders(withGroup: Boolean): Int {
      val tracked = treePropOf<Tracked?> { null }
      var equalsCalls = 0

      class Owner(private val round: Int) : KComponent() {
        override fun ComponentScope.render(): Component =
            TreePropProvider(tracked to Tracked { equalsCalls++ }) {
              LazyList(style = Style.height(1000.px)) {
                child(id = "top", component = Text("top $round"))
                if (withGroup)
                    childGroup(id = "group") { child(id = "row", component = Text("row")) }
              }
            }
      }

      val view = lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner(0) }
      lithoTestRule.idle()
      equalsCalls = 0
      repeat(5) { round ->
        lithoTestRule.act(view) { view.setRoot(Owner(round + 1)) }
        lithoTestRule.idle()
      }
      return equalsCalls
    }

    assertThat(equalsCallsOverRerenders(withGroup = true))
        .isEqualTo(equalsCallsOverRerenders(withGroup = false))
  }
}
