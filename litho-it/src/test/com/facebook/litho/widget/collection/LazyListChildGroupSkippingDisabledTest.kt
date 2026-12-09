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
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupSkippingDisabledTest {

  @get:Rule val rule = LithoTestRule()

  @Test
  fun `a group skips only with all three flags on, on both engines`() {
    val flags = listOf(false, true)
    for (newEngine in flags) {
      for (groups in flags) {
        for (treeProps in flags) {
          for (skip in flags) {
            assertGroupRuns(newEngine, groups, treeProps, skip)
          }
        }
      }
    }
  }

  private fun assertGroupRuns(
      newEngine: Boolean,
      groups: Boolean,
      treeProps: Boolean,
      skip: Boolean,
  ) {
    val runs = ChildGroupRuns()
    class Owner(private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        childGroup(id = "group", deps = arrayOf()) {
          runs.ran("group")
          child(id = "row", component = Text("row"))
        }
      }
    }
    val config =
        ComponentsConfiguration.defaultInstance.copy(
            enableNewCollection = newEngine,
            enableLazyListChildGroups = groups,
            enableTreePropsRenderScheduling = treeProps,
            skipUnchangedChildGroups = skip,
        )
    val view =
        rule
            .createTestLithoView(
                componentTree =
                    ComponentTree.create(rule.context, Owner(0))
                        .componentsConfiguration(config)
                        .build(),
                widthPx = 500,
                heightPx = 1000,
            )
            .attachToWindow()
            .measure()
            .layout()
    try {
      rule.idle()
      rule.act(view) { view.setRoot(Owner(1)) }
      rule.idle()

      assertThat(runs["group"])
          .describedAs(
              "newEngine=%s, groups=%s, treeProps=%s, skip=%s",
              newEngine,
              groups,
              treeProps,
              skip,
          )
          .isEqualTo(if (groups && treeProps && skip) 1 else 2)
      assertThat(view.collectionRowIds()).containsExactly("tick:1", ChildGroupRowId("group", "row"))
    } finally {
      view.release()
    }
  }
}
