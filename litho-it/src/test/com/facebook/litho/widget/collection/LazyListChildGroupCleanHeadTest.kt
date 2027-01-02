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
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.State
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useState
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupCleanHeadTest :
    LazyListChildGroupCleanHeadTestCases(enableNewCollection = false)

abstract class LazyListChildGroupCleanHeadTestCases(enableNewCollection: Boolean) {

  private val config =
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = enableNewCollection,
          enableLazyListChildGroups = true,
          enableTreePropsRenderScheduling = true,
          reuseCleanHeadComponents = true,
          skipUnchangedChildGroups = true,
      )

  @get:Rule val rule = LithoTestRule(config)

  @Test
  fun `group state update re-renders neither an owner that returns the list nor other groups`() {
    assertGroupUpdate(enableChildGroups = true, reuseCleanHeads = true)
  }

  @Test
  fun `group state update re-renders owner and siblings when both gates are off`() {
    assertGroupUpdate(enableChildGroups = false, reuseCleanHeads = false)
  }

  @Test
  fun `group skipping works without clean head reuse`() {
    assertGroupUpdate(enableChildGroups = true, reuseCleanHeads = false)
  }

  @Test
  fun `clean head reuse does not turn on group skipping`() {
    assertGroupUpdate(enableChildGroups = false, reuseCleanHeads = true)
  }

  private fun assertGroupUpdate(enableChildGroups: Boolean, reuseCleanHeads: Boolean) {
    val ownerRenders = AtomicInteger()
    val runs = ChildGroupRuns()
    val counts = mutableMapOf<String, State<Int>>()
    class Owner : KComponent() {
      // Packaged lint predates childGroup; its body runs synchronously during the list's render.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component {
        ownerRenders.incrementAndGet()
        return LazyList {
          listOf("a", "b").forEach { name ->
            childGroup(id = name, deps = arrayOf(name)) {
              runs.ran(name)
              val count = useState { 0 }
              counts[name] = count
              child(id = "count:${count.value}", component = Text(name))
            }
          }
        }
      }
    }
    val tree =
        ComponentTree.create(rule.context)
            .componentsConfiguration(
                config.copy(
                    enableLazyListChildGroups = enableChildGroups,
                    reuseCleanHeadComponents = reuseCleanHeads,
                ),
            )
            .build()
    val view = rule.render(componentTree = tree, widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()
    assertThat(ownerRenders.get()).isEqualTo(1)
    assertThat(runs["a"]).isEqualTo(1)
    assertThat(runs["b"]).isEqualTo(1)

    rule.act(view) { counts.getValue("a").update { 1 } }
    rule.idle()

    assertThat(ownerRenders.get()).isEqualTo(if (reuseCleanHeads) 1 else 2)
    assertThat(runs["a"]).isEqualTo(2)
    assertThat(runs["b"]).isEqualTo(if (enableChildGroups) 1 else 2)
    assertThat(view.collectionRowIds())
        .containsExactly(ChildGroupRowId("a", "count:1"), ChildGroupRowId("b", "count:0"))
  }

  @Test
  fun `owner state update re-renders the owner and its list`() {
    val runs = ChildGroupRuns()
    val title = mutableMapOf<String, State<String>>()
    class Owner : KComponent() {
      override fun ComponentScope.render(): Component {
        val current = useState { "before" }
        title["owner"] = current
        val text = current.value
        return LazyList {
          childGroup(id = "group", deps = arrayOf(text)) {
            runs.ran("group")
            child(id = text, component = Text(text))
          }
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()

    rule.act(view) { title.getValue("owner").update("after") }
    rule.idle()

    assertThat(runs["group"]).isEqualTo(2)
    assertThat(view.collectionRowIds()).containsExactly(ChildGroupRowId("group", "after"))
  }
}
