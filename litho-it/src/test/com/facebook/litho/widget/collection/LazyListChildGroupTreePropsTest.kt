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
import com.facebook.litho.Style
import com.facebook.litho.TreePropProvider
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.getTreeProp
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.legacyTreePropOf
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.treePropOf
import com.facebook.litho.useErrorBoundary
import com.facebook.litho.useState
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupTreePropsTest :
    LazyListChildGroupTreePropsTestCases(enableNewCollection = false)

private class LegacyContext(val name: String)

abstract class LazyListChildGroupTreePropsTestCases(enableNewCollection: Boolean) {

  @get:Rule
  val lithoTestRule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = enableNewCollection,
          enableLazyListChildGroups = true,
          enableTreePropsRenderScheduling = true,
      ),
  )

  private val prop = treePropOf { "default" }
  private val seen = mutableMapOf<String, String?>()

  private inner class Reader(private val name: String) : KComponent() {
    override fun ComponentScope.render(): Component {
      seen[name] = prop.value
      return Text(name)
    }
  }

  private fun render(content: LazyListScope.() -> Unit) {
    class Owner : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(style = Style.height(1000.px), init = content)
    }
    lithoTestRule.render(widthPx = 500, heightPx = 2000) { Owner() }
    lithoTestRule.idle()
  }

  @Test
  fun aValue_reachesOnlyTheGroupsLaterRows_notSiblingsOrTheList() {
    render {
      childGroup(id = "provider") {
        child(id = "before", component = Reader("before"))
        prop.value = "provided"
        child(id = "after", component = Reader("after"))
      }
      childGroup(id = "sibling") { child(id = "row", component = Reader("sibling")) }
      child(id = "top", component = Reader("top"))
    }

    assertThat(seen)
        .containsEntry("before", "default")
        .containsEntry("after", "provided")
        .containsEntry("sibling", "default")
        .containsEntry("top", "default")
  }

  @Test
  fun aNestedGroup_inheritsAndOverrides_withoutChangingItsParentsLaterRows() {
    val inherited = mutableListOf<String>()
    render {
      childGroup(id = "outer") {
        inherited += prop.value
        prop.value = "outer"
        childGroup(id = "inherits") {
          inherited += prop.value
          child(id = "row", component = Reader("inherits"))
        }
        childGroup(id = "overrides") {
          prop.value = "inner"
          child(id = "row", component = Reader("overrides"))
        }
        child(id = "after", component = Reader("outer-after"))
      }
    }

    assertThat(inherited).containsExactly("default", "outer")
    assertThat(seen)
        .containsEntry("inherits", "outer")
        .containsEntry("overrides", "inner")
        .containsEntry("outer-after", "outer")
  }

  @Test
  fun aLegacyClassTreeProp_isReadableByClass() {
    var legacy: String? = null

    class LegacyReader : KComponent() {
      override fun ComponentScope.render(): Component {
        legacy = getTreeProp<LegacyContext>()?.name
        return Text("legacy")
      }
    }

    render {
      childGroup(id = "group") {
        legacyTreePropOf<LegacyContext>().value = LegacyContext("provided")
        child(id = "row", component = LegacyReader())
      }
    }

    assertThat(legacy).isEqualTo("provided")
  }

  @Test
  fun aChangedValue_rendersTheRowAgain_whenItsComponentIsUnchanged() {
    lateinit var value: State<String>
    val reader = Reader("row")

    class Owner : KComponent() {
      override fun ComponentScope.render(): Component {
        val state = useState { "first" }
        value = state
        return LazyList(style = Style.height(1000.px)) {
          childGroup(id = "group") {
            prop.value = state.value
            child(id = "row", component = reader)
          }
        }
      }
    }

    val testLithoView = lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner() }
    lithoTestRule.idle()
    lithoTestRule.act(testLithoView) { value.update("second") }
    lithoTestRule.idle()

    assertThat(seen).containsEntry("row", "second")
  }

  @Test
  fun aTopLevelRow_readsTheSameOuterValues_withOrWithoutGroups() {
    fun topValuesAfterOuterChange(withGroup: Boolean): List<String?> {
      seen.clear()
      val top = Reader("top")

      class Owner(private val outer: String) : KComponent() {
        override fun ComponentScope.render(): Component =
            TreePropProvider(prop to outer) {
              LazyList(style = Style.height(1000.px)) {
                child(id = "top", component = top)
                if (withGroup)
                    childGroup(id = "group") { child(id = "row", component = Text("row")) }
              }
            }
      }

      val view = lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner("first") }
      lithoTestRule.idle()
      val first = seen["top"]
      lithoTestRule.act(view) { view.setRoot(Owner("second")) }
      lithoTestRule.idle()
      return listOf(first, seen["top"])
    }

    assertThat(topValuesAfterOuterChange(withGroup = true))
        .isEqualTo(topValuesAfterOuterChange(withGroup = false))
  }

  @Test
  fun anOuterValueChange_reachesTheRowsOfEveryGroup() {
    val other = treePropOf { "none" }
    val providing = Reader("providing")
    val plain = Reader("plain")

    class Owner(private val outer: String) : KComponent() {
      override fun ComponentScope.render(): Component =
          TreePropProvider(prop to outer) {
            LazyList(style = Style.height(1000.px)) {
              childGroup(id = "providing") {
                other.value = "provided"
                child(id = "row", component = providing)
              }
              childGroup(id = "plain") { child(id = "row", component = plain) }
            }
          }
    }

    val view = lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner("first") }
    lithoTestRule.idle()
    assertThat(seen).containsEntry("providing", "first").containsEntry("plain", "first")

    lithoTestRule.act(view) { view.setRoot(Owner("second")) }
    lithoTestRule.idle()

    assertThat(seen).containsEntry("providing", "second").containsEntry("plain", "second")
  }

  @Test
  fun bulkFactories_useTheTreePropsAtEachYield() {
    render {
      for (form in BulkFactoryForm.entries) {
        childGroup(id = form) {
          prop.value = "first"
          val provideSecond = { prop.value = "second" }
          val items = sequence {
            yield("$form-first")
            provideSecond()
            yield("$form-second")
          }
              .asIterable()
          when (form) {
            BulkFactoryForm.EAGER -> children(items, id = { it }) { recordFactory(it) }
            BulkFactoryForm.DEFERRED ->
                children(items, id = { it }, deps = { arrayOf(it) }) { recordFactory(it) }
            BulkFactoryForm.INDEXED ->
                childrenIndexed(items, id = { _, item -> item }) { _, item -> recordFactory(item) }
            BulkFactoryForm.INDEXED_DEFERRED ->
                childrenIndexed(
                    items,
                    id = { _, item -> item },
                    deps = { _, item -> arrayOf(item) },
                ) { _, item ->
                  recordFactory(item)
                }
          }
          prop.value = "later"
        }
      }
      child(id = "ungrouped", deps = emptyArray()) { recordFactory("ungrouped") }
    }

    for (form in BulkFactoryForm.entries) {
      assertFactoryAndRow("$form-first", "first")
      assertFactoryAndRow("$form-second", "second")
    }
    assertFactoryAndRow("ungrouped", "default")
  }

  @Test
  fun factorySnapshot_isTakenAfterMetadataAndBeforeTheFactoryRuns() {
    render {
      childGroup(id = "group") {
        val provide: (String) -> Unit = { prop.value = it }
        prop.value = "initial"
        children(
            items = listOf("eager"),
            id = { item ->
              provide("id")
              item
            },
            parentHeightPercent =
                FloatMapper {
                  provide("last-mapper")
                  -1f
                },
        ) { item ->
          val reader = recordFactory(item)
          provide("after-factory")
          reader
        }
        children(
            items = listOf("deferred"),
            id = { item ->
              provide("deferred-id")
              item
            },
            deps = { emptyArray() },
        ) {
          recordFactory(it)
        }
        childrenIndexed(
            items = listOf("indexed"),
            id = { _, item ->
              provide("indexed-id")
              item
            },
            deps = { _, _ -> emptyArray() },
        ) { _, item ->
          recordFactory(item)
        }
        child(
            item = "model",
            id = { it },
            deps = {
              provide("model-deps")
              emptyArray()
            },
        ) {
          recordFactory(it)
        }
        child(id = "next", deps = emptyArray()) { recordFactory("next") }
        prop.value = "too-late"
      }
    }

    assertFactoryAndRow("eager", "last-mapper")
    assertFactoryAndRow("deferred", "deferred-id")
    assertFactoryAndRow("indexed", "indexed-id")
    assertFactoryAndRow("model", "model-deps")
    assertFactoryAndRow("next", "model-deps")
  }

  @Test
  fun factoryScope_keepsTheDeclaringComponentAndErrorBoundary() {
    class Owner : KComponent() {
      @Suppress("DEPRECATION")
      override fun ComponentScope.render(): Component {
        useErrorBoundary { _ -> }
        return LazyList(style = Style.height(1000.px)) {
          childGroup(id = "group") {
            val inheritedHandler = context.errorEventHandler
            val defaultHandler = context.lithoConfiguration.componentsConfig.errorEventHandler
            seen["custom-boundary"] = (inheritedHandler !== defaultHandler).toString()
            prop.value = "provided"
            children(items = listOf("eager"), id = { it }) { item ->
              val label = Text(item)
              seen["will-render"] = Component.willRender(context, label).toString()
              seen["eager-handler"] = (context.errorEventHandler === inheritedHandler).toString()
              label
            }
            child(id = "deferred", deps = emptyArray()) {
              seen["deferred-handler"] = (context.errorEventHandler === inheritedHandler).toString()
              recordFactory("deferred")
            }
          }
        }
      }
    }
    lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner() }
    lithoTestRule.idle()

    assertThat(seen)
        .containsEntry("custom-boundary", "true")
        .containsEntry("will-render", "true")
        .containsEntry("eager-handler", "true")
        .containsEntry("deferred-handler", "true")
    assertFactoryAndRow("deferred", "provided")
  }

  @Test
  fun inheritedKeyRemoval_updatesTheRetainedFactoryAndRowTogether() {
    val local = treePropOf { "not-provided" }
    val row =
        object : KComponent() {
          override fun ComponentScope.render(): Component {
            seen["row-local"] = local.value
            return Reader("stable")
          }
        }
    class ListBody : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(style = Style.height(1000.px)) {
            childGroup(id = "group") {
              local.value = "provided"
              child(id = "stable", deps = emptyArray()) {
                seen["factory-local"] = local.value
                seen["factory-stable"] = prop.value
                row
              }
            }
          }
    }
    class Owner(private val value: String?) : KComponent() {
      override fun ComponentScope.render(): Component {
        val entries = if (value == null) emptyArray() else arrayOf(prop to value)
        return TreePropProvider(*entries) { ListBody() }
      }
    }
    val view = lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner("A") }
    lithoTestRule.idle()
    assertFactoryAndRow("stable", "A")
    lithoTestRule.act(view) { view.setRoot(Owner("B")) }
    lithoTestRule.idle()
    assertFactoryAndRow("stable", "B")
    lithoTestRule.act(view) { view.setRoot(Owner(null)) }
    lithoTestRule.idle()
    assertFactoryAndRow("stable", "default")
    assertThat(seen)
        .containsEntry("factory-local", "provided")
        .containsEntry("row-local", "provided")
  }

  private fun ComponentCreationScope.recordFactory(id: String): Component {
    seen["factory-$id"] = prop.value
    return Reader(id)
  }

  private fun assertFactoryAndRow(id: String, value: String) {
    assertThat(seen).containsEntry("factory-$id", value).containsEntry(id, value)
  }

  private enum class BulkFactoryForm {
    EAGER,
    DEFERRED,
    INDEXED,
    INDEXED_DEFERRED,
  }

  @Test
  fun aRow_seesTheDefault_afterItsGroupStopsProvidingTheValue() {
    val reader = Reader("row")
    class Owner(private val provide: Boolean) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "group") {
          if (provide) {
            prop.value = "provided"
          }
          child(id = "row", component = reader)
        }
      }
    }
    val view = lithoTestRule.render(widthPx = 500, heightPx = 1000) { Owner(provide = true) }
    lithoTestRule.idle()
    assertThat(seen).containsEntry("row", "provided")

    lithoTestRule.act(view) { view.setRoot(Owner(provide = false)) }
    lithoTestRule.idle()

    assertThat(seen).containsEntry("row", "default")
  }
}
