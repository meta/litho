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
import com.facebook.litho.KComponent
import com.facebook.litho.State
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.onCleanup
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useEffect
import com.facebook.litho.useState
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

/**
 * A component rendered straight from its parent's render() shares the parent's LithoNode. With
 * [ComponentsConfiguration.reuseCleanHeadComponents], a state update that dirties it rebuilds the
 * node from it down and keeps the clean parent.
 */
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ReuseCleanHeadComponentsTest {

  @get:Rule
  val lithoTestRule =
      LithoTestRule(ComponentsConfiguration.defaultInstance.copy(reuseCleanHeadComponents = true))

  private val parentRenders = AtomicInteger()
  private val childRenders = AtomicInteger()
  private lateinit var childLabel: State<String>

  private inner class Child : KComponent() {
    override fun ComponentScope.render(): Component {
      childRenders.incrementAndGet()
      val label = useState { "before" }
      childLabel = label
      return Text(label.value)
    }
  }

  @Test
  fun `a dirty component rendered by its parent does not render the parent again`() {
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        parentRenders.incrementAndGet()
        return Child()
      }
    }

    val testLithoView = lithoTestRule.render(widthPx = 100, heightPx = 100) { Parent() }
    lithoTestRule.act(testLithoView) { childLabel.update("after") }

    assertThat(testLithoView.findViewWithTextOrNull("after")).isNotNull
    assertThat(childRenders.get()).isEqualTo(2)
    assertThat(parentRenders.get()).isEqualTo(1)
  }

  @Test
  fun `every clean component above the dirty one is kept`() {
    val grandparentRenders = AtomicInteger()

    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        parentRenders.incrementAndGet()
        return Child()
      }
    }

    class Grandparent : KComponent() {
      override fun ComponentScope.render(): Component {
        grandparentRenders.incrementAndGet()
        return Parent()
      }
    }

    val testLithoView = lithoTestRule.render(widthPx = 100, heightPx = 100) { Grandparent() }
    lithoTestRule.act(testLithoView) { childLabel.update("after") }

    assertThat(testLithoView.findViewWithTextOrNull("after")).isNotNull
    assertThat(childRenders.get()).isEqualTo(2)
    assertThat(parentRenders.get()).isEqualTo(1)
    assertThat(grandparentRenders.get()).isEqualTo(1)
  }

  @Test
  fun `the kept parent's effects stay attached`() {
    val calls = mutableListOf<String>()

    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        useEffect(Unit) {
          calls.add("attach")
          onCleanup { calls.add("detach") }
        }
        return Child()
      }
    }

    val testLithoView = lithoTestRule.render(widthPx = 100, heightPx = 100) { Parent() }
    lithoTestRule.act(testLithoView) { childLabel.update("after") }

    assertThat(calls).containsExactly("attach")
  }

  @Test
  fun `the kept parent still renders again for a state it reads`() {
    lateinit var parentLabel: State<String>

    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        parentRenders.incrementAndGet()
        val label = useState { "parent-before" }
        parentLabel = label
        return if (label.value == "parent-before") Child() else Text(label.value)
      }
    }

    val testLithoView = lithoTestRule.render(widthPx = 100, heightPx = 100) { Parent() }
    lithoTestRule.act(testLithoView) { childLabel.update("after") }
    lithoTestRule.act(testLithoView) { parentLabel.update("parent-after") }

    assertThat(testLithoView.findViewWithTextOrNull("parent-after")).isNotNull
    assertThat(parentRenders.get()).isEqualTo(2)
  }
}
