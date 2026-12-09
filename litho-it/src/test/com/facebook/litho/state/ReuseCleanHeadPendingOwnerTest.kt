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

package com.facebook.litho.state

import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.State
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useCached
import com.facebook.litho.useEffect
import com.facebook.litho.useState
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

/**
 * A head that owns a state with a pending update is dirty even when it never reads the state: its
 * children were rendered with its previous [State] object, so keeping it would leave them stale.
 */
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ReuseCleanHeadPendingOwnerTest {
  @get:Rule val lithoTestRule = LithoTestRule()

  private lateinit var count: State<Int>
  private val effectRuns = AtomicInteger()

  @Test
  fun `child caching on a kept parent's state follows updates with reuse on`() {
    assertThat(cachedTexts(reuse = true)).containsExactly("count=0", "count=1", "count=2")
  }

  @Test
  fun `child caching on a kept parent's state follows updates with reuse off`() {
    assertThat(cachedTexts(reuse = false)).containsExactly("count=0", "count=1", "count=2")
  }

  @Test
  fun `effect keyed on a kept parent's state runs on each update with reuse on`() {
    assertThat(effectTexts(reuse = true)).containsExactly("count=0", "count=1", "count=2")
    assertThat(effectRuns.get()).isEqualTo(3)
  }

  @Test
  fun `effect keyed on a kept parent's state runs on each update with reuse off`() {
    assertThat(effectTexts(reuse = false)).containsExactly("count=0", "count=1", "count=2")
    assertThat(effectRuns.get()).isEqualTo(3)
  }

  private class CachedChild(private val count: State<Int>) : KComponent() {
    override fun ComponentScope.render(): Component {
      val text = useCached(count) { "count=${count.value}" }
      return Text(text)
    }
  }

  private inner class EffectChild(private val count: State<Int>) : KComponent() {
    override fun ComponentScope.render(): Component {
      useEffect(count) {
        effectRuns.incrementAndGet()
        null
      }
      return Text("count=${count.value}")
    }
  }

  /** Owns the state and passes it down without reading it, so only the child is a reader. */
  private inner class Parent(private val effect: Boolean) : KComponent() {
    override fun ComponentScope.render(): Component {
      val state = useState { 0 }
      count = state
      return if (effect) EffectChild(state) else CachedChild(state)
    }
  }

  private fun cachedTexts(reuse: Boolean): List<String> =
      textsAfterTwoUpdates(reuse, effect = false)

  private fun effectTexts(reuse: Boolean): List<String> {
    effectRuns.set(0)
    return textsAfterTwoUpdates(reuse, effect = true)
  }

  private fun textsAfterTwoUpdates(reuse: Boolean, effect: Boolean): List<String> {
    val tree =
        ComponentTree.create(lithoTestRule.context)
            .componentsConfiguration(
                ComponentsConfiguration.defaultInstance.copy(reuseCleanHeadComponents = reuse),
            )
            .build()
    val view =
        lithoTestRule.render(componentTree = tree, widthPx = 200, heightPx = 200) {
          Parent(effect)
        }
    val seen = mutableListOf(shown(view))
    repeat(2) {
      lithoTestRule.act(view) { count.update { it + 1 } }
      seen += shown(view)
    }
    view.release()
    return seen
  }

  private fun shown(view: TestLithoView): String =
      (0..2).map { "count=$it" }.firstOrNull { view.findViewWithTextOrNull(it) != null } ?: "none"
}
