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
import com.facebook.litho.ResourcesScope
import com.facebook.litho.Style
import com.facebook.litho.TreePropProvider
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.getTreeProp
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.legacyTreePropOf
import com.facebook.litho.requireTreeProp
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.treePropOf
import com.facebook.rendercore.px
import java.util.concurrent.ConcurrentHashMap
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupDeclarationScopeLegacyTest :
    LazyListChildGroupDeclarationScopeTestCases(enableNewCollection = false)

abstract class LazyListChildGroupDeclarationScopeTestCases(enableNewCollection: Boolean) {
  @get:Rule
  val lithoTestRule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = enableNewCollection,
          enableLazyListChildGroups = true,
          enableTreePropsRenderScheduling = true,
      ),
  )

  private val prop = treePropOf { "default" }
  private val legacy = legacyTreePropOf<LegacyValue>()
  private val seen = ConcurrentHashMap<String, String>()

  private data class LegacyValue(val label: String)

  private inner class Reader(private val id: String) : KComponent() {
    override fun ComponentScope.render(): Component {
      seen["$id-row"] = prop.value
      return Text(id)
    }
  }

  private fun render(content: LazyListScope.() -> Unit) {
    val root =
        object : KComponent() {
          override fun ComponentScope.render(): Component =
              TreePropProvider(prop to "ambient", legacy to LegacyValue("ambient")) {
                LazyList(style = Style.height(600.px), init = content)
              }
        }
    lithoTestRule.render(widthPx = 500, heightPx = 1600) { root }
    lithoTestRule.idle()
  }

  @Test
  fun `eager factories and their rows read the declaring snapshot`() {
    render {
      childGroup("group") {
        children(listOf("before"), id = { it }) { id ->
          seen["$id-factory"] = prop.value
          Reader(id)
        }
        prop.value = "provided"
        children(listOf("plain"), id = { it }) { id ->
          seen["$id-factory"] = prop.value
          Reader(id)
        }
        childrenIndexed(listOf("indexed"), id = { _, id -> id }) { _, id ->
          seen["$id-factory"] = prop.value
          Reader(id)
        }
        prop.value = "later"
      }
      children(listOf("top"), id = { it }) { id ->
        seen["$id-factory"] = prop.value
        Reader(id)
      }
      childGroup("sibling") {
        children(listOf("sibling"), id = { it }) { id ->
          seen["$id-factory"] = prop.value
          Reader(id)
        }
      }
    }

    assertThat(seen)
        .containsEntry("before-factory", "ambient")
        .containsEntry("before-row", "ambient")
        .containsEntry("plain-factory", "provided")
        .containsEntry("plain-row", "provided")
        .containsEntry("indexed-factory", "provided")
        .containsEntry("indexed-row", "provided")
        .containsEntry("top-factory", "default")
        .containsEntry("top-row", "ambient")
        .containsEntry("sibling-factory", "ambient")
        .containsEntry("sibling-row", "ambient")
  }

  @Test
  fun `factory TreeProp snapshots retain the declaring ComponentContext metadata`() {
    render {
      childGroup("group") {
        val declaring = context
        val scoped = context.scopedComponentInfo
        children(listOf("before"), id = { it }) { id ->
          assertThat(context).isSameAs(declaring)
          Reader(id)
        }
        prop.value = "provided"
        children(listOf("after"), id = { it }) { id ->
          assertThat(context.scopedComponentInfo).isSameAs(scoped)
          assertThat(context.isContextForLayout).isEqualTo(declaring.isContextForLayout)
          assertThat(prop.value).isEqualTo("provided")
          Reader(id)
        }
        child(id = "deferred", deps = emptyArray()) {
          assertThat(context.scopedComponentInfo).isSameAs(scoped)
          assertThat(prop.value).isEqualTo("provided")
          Reader("deferred")
        }
      }
    }

    assertThat(seen)
        .containsEntry("before-row", "ambient")
        .containsEntry("after-row", "provided")
        .containsEntry("deferred-row", "provided")
  }

  @Test
  fun `all deferred factory variants retain the snapshot before later assignments`() {
    render {
      childGroup("group") {
        child(id = "before", deps = emptyArray()) {
          seen["before-factory"] = prop.value
          Reader("before")
        }
        prop.value = "first"
        child(id = "single", deps = emptyArray()) {
          seen["single-factory"] = prop.value
          Reader("single")
        }
        prop.value = "second"
        child(item = "model", id = { it }, deps = { emptyArray() }) { id ->
          seen["$id-factory"] = prop.value
          Reader(id)
        }
        children(listOf("bulk"), id = { it }, deps = { emptyArray() }) { id ->
          seen["$id-factory"] = prop.value
          Reader(id)
        }
        childrenIndexed(
            listOf("indexed"),
            id = { _, id -> id },
            deps = { _, _ -> emptyArray() },
        ) { _, id ->
          seen["$id-factory"] = prop.value
          Reader(id)
        }
        prop.value = "later"
      }
    }

    assertThat(seen)
        .containsEntry("before-factory", "ambient")
        .containsEntry("before-row", "ambient")
    assertThat(seen).containsEntry("single-factory", "first").containsEntry("single-row", "first")
    for (id in listOf("model", "bulk", "indexed")) {
      assertThat(seen).containsEntry("$id-factory", "second").containsEntry("$id-row", "second")
    }
  }

  @Test
  fun `legacy lookup honours inherited values scoped overrides and explicit nulls`() {
    render {
      childGroup("group") {
        val scope: ResourcesScope = this
        seen["body-before"] = scope.requireTreeProp<LegacyValue>().label
        legacy.value = LegacyValue("provided")
        seen["body-typed"] = legacy.value?.label ?: "absent"
        seen["body-get"] = getTreeProp<LegacyValue>()?.label ?: "absent"
        seen["body-require"] = scope.requireTreeProp<LegacyValue>().label
        childGroup("nested") {
          seen["nested-before"] = requireTreeProp<LegacyValue>().label
          legacy.value = null
          seen["nested-get"] = getTreeProp<LegacyValue>()?.label ?: "absent"
          seen["nested-typed"] = legacy.value?.label ?: "absent"
        }
        legacy.value = LegacyValue("later")
      }
      childGroup("sibling") { seen["sibling"] = requireTreeProp<LegacyValue>().label }
    }

    assertThat(seen)
        .containsEntry("body-before", "ambient")
        .containsEntry("body-typed", "provided")
        .containsEntry("body-get", "provided")
        .containsEntry("body-require", "provided")
        .containsEntry("nested-before", "provided")
        .containsEntry("nested-get", "absent")
        .containsEntry("nested-typed", "absent")
        .containsEntry("sibling", "ambient")
  }

  @Test
  fun `nested list initializers keep the direct or factory declaring snapshot`() {
    render {
      childGroup("group") {
        prop.value = "direct-value"
        legacy.value = LegacyValue("direct-value")
        child(id = "direct", component = nestedList("direct"))
        prop.value = "eager-value"
        legacy.value = LegacyValue("eager-value")
        children(listOf("eager"), id = { it }) { nestedList(it) }
        prop.value = "deferred-value"
        legacy.value = LegacyValue("deferred-value")
        child(id = "deferred", deps = emptyArray()) { nestedList("deferred") }
        prop.value = "later"
        legacy.value = LegacyValue("later")
      }
    }

    for (id in listOf("direct", "eager", "deferred")) {
      assertThat(seen)
          .containsEntry("$id-init", "$id-value")
          .containsEntry("$id-class", "$id-value")
          .containsEntry("$id-row", "$id-value")
    }
  }

  @Test
  fun `stable explicit deps do not keep an obsolete group factory value`() {
    class Root(private val value: String) : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(style = Style.height(600.px)) {
            childGroup("group") {
              prop.value = value
              child(id = "row", deps = emptyArray()) {
                val captured = prop.value
                Text(captured)
              }
            }
          }
    }

    val view = lithoTestRule.render(widthPx = 500, heightPx = 500) { Root("first") }
    lithoTestRule.idle()
    com.facebook.litho.testing.assertj.LithoAssertions.assertThat(view).hasVisibleText("first")

    lithoTestRule.act(view) { view.setRoot(Root("second")) }
    lithoTestRule.idle()
    com.facebook.litho.testing.assertj.LithoAssertions.assertThat(view)
        .hasVisibleText("second")
        .doesNotHaveVisibleText("first")
  }

  private fun ResourcesScope.nestedList(id: String): Component =
      LazyList(orientation = RecyclerView.HORIZONTAL, style = Style.height(160.px)) {
        seen["$id-init"] = prop.value
        seen["$id-class"] = requireTreeProp<LegacyValue>().label
        child(id = "row", component = Reader(id))
      }
}
