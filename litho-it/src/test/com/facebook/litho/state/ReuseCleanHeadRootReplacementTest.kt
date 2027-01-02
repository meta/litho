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
import com.facebook.litho.Handle
import com.facebook.litho.KComponent
import com.facebook.litho.State
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.handle
import com.facebook.litho.key
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.exactly
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useState
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ReuseCleanHeadRootReplacementTest {
  @get:Rule val lithoTestRule = LithoTestRule()

  @Test
  fun `single-node replacement carries new child handle with reuse on`() =
      checkReplacement(true, false)

  @Test
  fun `single-node replacement carries new child handle with reuse off`() =
      checkReplacement(false, false)

  @Test
  fun `single-node replacement carries new child key with reuse on`() = checkReplacement(true, true)

  @Test
  fun `single-node replacement carries new child key with reuse off`() =
      checkReplacement(false, true)

  @Test
  fun `single-node replacement carries new handle when the pending state has no readers`() =
      checkReplacement(reuse = true, changeKey = false, readState = false)

  private fun checkReplacement(reuse: Boolean, changeKey: Boolean, readState: Boolean = true) {
    lateinit var label: State<String>
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "before" }
        return Text(if (readState) label.value else "before")
      }
    }
    class Owner(private val child: Child) : KComponent() {
      override fun ComponentScope.render(): Component {
        return child
      }
    }
    val oldHandle = Handle()
    val newHandle = if (changeKey) oldHandle else Handle()
    val first = Owner(handle(oldHandle) { key("old") { Child() } } as Child)
    val second =
        Owner(handle(newHandle) { key(if (changeKey) "new" else "old") { Child() } } as Child)
    assertThat(first.isEquivalentTo(second))
        .describedAs("control: root props compare equivalent")
        .isTrue()
    val tree =
        ComponentTree.create(lithoTestRule.context)
            .componentsConfiguration(
                ComponentsConfiguration.defaultInstance.copy(reuseCleanHeadComponents = reuse),
            )
            .build()
    val view = lithoTestRule.render(componentTree = tree, widthPx = 100, heightPx = 100) { first }
    val before = checkNotNull(checkNotNull(view.committedLayoutState).resolveResult.node)
    val oldInfo = before.scopedComponentInfos.single { it.component is Child }
    assertThat(oldInfo.component.handle).isSameAs(oldHandle)
    val oldKey = oldInfo.context.globalKey.toString()
    assertThat(oldKey).contains("old")
    assertThat(view.findViewWithTextOrNull("before")).isNotNull()
    lithoTestRule.act(view) {
      label.update("after")
      tree.setRootAndSizeSpecSync(second, exactly(100), exactly(100))
      view.measure().layout()
    }
    val layout = checkNotNull(view.committedLayoutState)
    val after = checkNotNull(layout.resolveResult.node)
    assertThat(after.headComponent.instanceId).isEqualTo(checkNotNull(tree.root).instanceId)
    assertThat(after.headComponent.instanceId).isNotEqualTo(before.headComponent.instanceId)
    val newInfo = after.scopedComponentInfos.single { it.component is Child }
    val newKey = newInfo.context.globalKey.toString()
    if (changeKey) {
      assertThat(newKey)
          .describedAs("replacement child manual key")
          .isNotEqualTo(oldKey)
          .contains("new")
    } else {
      assertThat(newKey).describedAs("same child manual key").isEqualTo(oldKey)
    }
    assertThat(layout.findBoundsForHandle(newHandle))
        .describedAs("replacement child handle should resolve to mounted bounds")
        .isNotNull()
    if (!changeKey) assertThat(layout.findBoundsForHandle(oldHandle)).isNull()
    assertThat(view.findViewWithTextOrNull(if (changeKey || !readState) "before" else "after"))
        .describedAs("keeps state only for the same manual key")
        .isNotNull()
    view.release()
  }
}
