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
import com.facebook.litho.LithoConfiguration
import com.facebook.litho.LithoTree
import com.facebook.litho.NestedLithoTree
import com.facebook.litho.NestedLithoTreeLifecycleProvider
import com.facebook.litho.NestedMountedViewReference
import com.facebook.litho.NestedStateUpdater
import com.facebook.litho.RenderUnitIdGenerator
import com.facebook.litho.State
import com.facebook.litho.TreeState
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useState
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ReuseCleanHeadConfigurationTest {
  @get:Rule val lithoTestRule = LithoTestRule()

  @Test
  fun `disabling reuse rerenders a clean root parent`() =
      assertParentRenders(nested = false, beforeFlag = true, afterFlag = false)

  @Test
  fun `disabling reuse rerenders a clean nonroot parent`() =
      assertParentRenders(nested = true, beforeFlag = true, afterFlag = false)

  @Test
  fun `enabled reuse retains a clean root parent`() =
      assertParentRenders(nested = false, beforeFlag = true, afterFlag = true)

  @Test
  fun `enabled reuse retains a clean nonroot parent`() =
      assertParentRenders(nested = true, beforeFlag = true, afterFlag = true)

  @Test
  fun `disabled reuse rerenders a clean root parent`() =
      assertParentRenders(nested = false, beforeFlag = false, afterFlag = false)

  @Test
  fun `disabled reuse rerenders a clean nonroot parent`() =
      assertParentRenders(nested = true, beforeFlag = false, afterFlag = false)

  @Test
  fun `enabling reuse without root render metadata recreates the parent`() =
      assertParentRenders(nested = false, beforeFlag = false, afterFlag = true)

  @Test
  fun `enabling reuse without nonroot render metadata recreates the parent`() =
      assertParentRenders(nested = true, beforeFlag = false, afterFlag = true)

  private fun assertParentRenders(nested: Boolean, beforeFlag: Boolean, afterFlag: Boolean) {
    lateinit var label: State<String>
    var parentRenders = 0
    val childValues = mutableListOf<String>()
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "before" }
        childValues.add(label.value)
        return Text(label.value)
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        parentRenders++
        return Child()
      }
    }
    // Keep the submitted root fixed: these cases vary configuration, not root identity.
    val root = if (nested) Column { child(Parent()) } else Parent()
    val id = LithoTree.generateComponentTreeId()
    val committed = TreeState()
    val updater =
        NestedStateUpdater(id, { committed }) { update ->
          NestedLithoTree.run { committed.enqueue(update) }
        }
    val tree =
        NestedLithoTree.createLithoTree(
            id,
            updater,
            NestedMountedViewReference(),
            { error("Unexpected nested tree error") },
            NestedLithoTreeLifecycleProvider(),
        )
    fun context(flag: Boolean) =
        NestedLithoTree.createComponentContext(
            lithoTestRule.context.androidContext,
            null,
            LithoConfiguration(
                lithoTestRule.context.androidContext,
                ComponentsConfiguration.defaultInstance.copy(reuseCleanHeadComponents = flag),
                RenderUnitIdGenerator(id),
            ),
            tree,
        )
    val before =
        NestedLithoTree.resolve(
            id,
            context(beforeFlag),
            root,
            null,
            TreeState(committed),
            null,
            0,
        )
    committed.commitResolveState(before.treeState)
    assertThat(parentRenders).isEqualTo(1)
    assertThat(childValues).containsExactly("before")
    label.update("after")
    assertThat(committed.keysForPendingStateUpdates).isNotEmpty()
    val after =
        NestedLithoTree.resolve(
            id,
            context(afterFlag),
            root,
            null,
            TreeState(committed),
            before,
            1,
        )
    committed.commitResolveState(after.treeState)
    assertThat(after).isNotSameAs(before)
    assertThat(childValues).containsExactly("before", "after")
    assertThat(parentRenders).isEqualTo(if (beforeFlag && afterFlag) 1 else 2)
  }
}
