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
import com.facebook.litho.State
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.RenderWithConstraints
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useErrorBoundary
import com.facebook.litho.useState
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupReplayTest {
  private fun withList(newEngine: Boolean, test: (LithoTestRule) -> Unit) {
    val rule = LithoTestRule(
        ComponentsConfiguration.defaultInstance.copy(
            enableNewCollection = newEngine,
            enableLazyListChildGroups = true,
            enableTreePropsRenderScheduling = true,
            detachStateIdFromValue = true,
            skipUnchangedChildGroups = true,
        ),
    )
    rule
        .apply(
            object : Statement() {
              override fun evaluate() = test(rule)
            },
            Description.EMPTY,
        )
        .evaluate()
  }

  @Test
  fun `a deferred new collection row factory reaches the group error boundary`() =
      withList(newEngine = true) { rule ->
        val seen = Collections.synchronizedList(ArrayList<String>())
        class Owner(private val tick: Int) : KComponent() {
          override fun ComponentScope.render(): Component {
            useErrorBoundary { seen.add("owner") }
            return LazyList {
              childGroup(id = "boundary", deps = arrayOf()) {
                useErrorBoundary { seen.add("group") }
                child(id = "safe", component = Text("safe"))
              }
              child(id = "factory:$tick", deps = arrayOf(tick)) {
                check(tick == 0) { "row factory failure" }
                Text("factory")
              }
            }
          }
        }
        val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(0) }
        rule.idle()
        assertThat(seen).isEmpty()
        rule.act(view) { view.setRoot(Owner(1)) }
        rule.idle()
        assertThat(seen).containsExactly("group")
      }

  @Test
  fun `a resolve state update refreshes a group rendered during layout`() {
    for (newEngine in listOf(false, true)) {
      withList(newEngine) { rule ->
        val state = AtomicReference<State<Int>>()
        val attempts = AtomicInteger()
        class Owner : KComponent() {
          override fun ComponentScope.render(): Component {
            val value = useState { 0 }.also(state::set)
            return RenderWithConstraints {
              attempts.incrementAndGet()
              LazyList {
                childGroup(id = "group", deps = arrayOf(value)) {
                  val snapshot = value.value
                  child(id = "value:$snapshot", component = Text("value"))
                }
              }
            }
          }
        }
        val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
        rule.idle()
        assertThat(view.collectionRowIds()).containsExactly(ChildGroupRowId("group", "value:0"))
        val before = attempts.get()
        rule.act(view) { state.get().update { 1 } }
        rule.idle()
        assertThat(attempts.get()).isGreaterThan(before)
        assertThat(view.collectionRowIds()).containsExactly(ChildGroupRowId("group", "value:1"))
      }
    }
  }
}
