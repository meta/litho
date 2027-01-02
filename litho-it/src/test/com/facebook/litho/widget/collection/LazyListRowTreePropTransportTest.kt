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

import android.view.View
import androidx.lifecycle.LifecycleOwner
import com.facebook.litho.BaseMountingView
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.LithoSaveableStateRegistry
import com.facebook.litho.LithoSaveableStateRegistryTreeProp
import com.facebook.litho.LithoView
import com.facebook.litho.Style
import com.facebook.litho.TreePropContainer
import com.facebook.litho.TreePropProvider
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.lifecycle.LifecycleOwnerTreeProp
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.treePropOf
import com.facebook.litho.view.viewTag
import com.facebook.litho.widget.SectionsRecyclerView
import com.facebook.rendercore.px
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListRowTreePropTransportTest : LazyListRowTreePropTransportCases(false)

@OptIn(ExperimentalLithoApi::class)
abstract class LazyListRowTreePropTransportCases(private val newEngine: Boolean) {
  private val configuration =
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = newEngine,
          enableLazyListChildGroups = true,
          enableTreePropsRenderScheduling = true,
      )

  @get:Rule val rule = LithoTestRule(configuration)

  private val stickyRowIds = (0 until 60).toList()
  private val ambient = treePropOf { "missing" }
  private val local = treePropOf { "unprovided" }
  private val readings = ConcurrentHashMap<String, Reading>()

  @Test
  fun `the inherited key can disappear from a retained group row`() {
    val top = Reader("top")
    val grouped = Reader("grouped")
    val view = renderRows(Rows("A", top, grouped))
    assertThat(readings.getValue("grouped").ambient).isEqualTo("A")
    update(view, Rows("B", top, grouped))
    assertThat(readings.getValue("grouped").ambient).isEqualTo("B")
    update(view, Rows(null, top, grouped))
    assertThat(readings.getValue("grouped").ambient).isEqualTo("missing")
    assertThat(readings.getValue("grouped").local).isEqualTo("scoped")
    assertThat(readings.getValue("top").local).isEqualTo("unprovided")
  }

  @Test
  fun `an empty group does not share the ancestor registry between ordinary rows`() {
    val registry = LithoSaveableStateRegistry()
    val top = Reader("top")
    val another = Reader("another")
    val view = renderRows(Rows("A", top, another = another, emptyGroup = true), registry)
    val first = readings.getValue("top")
    val second = readings.getValue("another")
    assertThat(first.registry).isNotNull().isNotSameAs(registry).isNotSameAs(second.registry)
    assertThat(second.registry).isNotNull().isNotSameAs(registry)
    if (!newEngine) assertThat(first.lifecycleOwner).isNotNull().isNotSameAs(second.lifecycleOwner)
    update(view, Rows("B", top, another = another, emptyGroup = true))
    assertThat(readings.getValue("top").registry).isSameAs(first.registry)
    assertThat(readings.getValue("another").registry).isSameAs(second.registry)
  }

  @Test
  fun `a retained row drops an explicit snapshot when the wrapper goes away`() {
    if (!newEngine) return // The legacy holder's null-input contract is unchanged.
    val registry = LithoSaveableStateRegistry()
    val row = Reader("top")
    val view = renderRows(ExplicitRow(row, true), registry)
    val rendered = readings.getValue("top")
    assertThat(rendered.ambient).isEqualTo("override")
    assertThat(rendered.registry).isNotNull().isNotSameAs(registry)

    update(view, ExplicitRow(row, false))

    val reset = readings.getValue("top")
    assertThat(reset.ambient).isEqualTo("base")
    assertThat(reset.registry).isSameAs(rendered.registry)
  }

  @Test
  fun `an ungrouped list keeps normal deferred factory reuse`() {
    val calls = AtomicInteger()
    val row = Reader("top")
    val view = renderRows(UngroupedRows("A", row, calls))
    assertThat(readings.getValue("top").ambient).isEqualTo("A")
    val initialCalls = calls.get()
    assertThat(initialCalls).isPositive()
    update(view, UngroupedRows("B", row, calls))
    assertThat(calls.get()).isEqualTo(initialCalls)
  }

  @Test
  fun `the floating sticky row cannot render with the ancestor registry`() {
    val registry = LithoSaveableStateRegistry()
    val view = renderRows(StickyRows(), registry)
    val listHost = view.findViewWithTag("list")
    val sectionsView =
        if (listHost is SectionsRecyclerView) listHost
        else (listHost as LithoView).getChildAt(0) as SectionsRecyclerView
    rule.act(view) { sectionsView.recyclerView.scrollBy(0, 600) }
    rule.idle()
    val stickyView = sectionsView.stickyHeaderView as BaseMountingView
    assertThat(stickyView.visibility).isEqualTo(View.VISIBLE)
    val floatingProps = checkNotNull(stickyView.currentLayoutState).resolveResult.context
    assertThat(floatingProps.getTreeProp(ambient)).isEqualTo("outside")
    assertThat(floatingProps.getTreeProp(LithoSaveableStateRegistryTreeProp)).isNotSameAs(registry)
    if (newEngine) {
      assertThat(floatingProps.getTreeProp(LithoSaveableStateRegistryTreeProp)).isNull()
    }
  }

  private fun renderRows(
      root: Component,
      registry: LithoSaveableStateRegistry? = null,
  ): TestLithoView {
    val builder = ComponentTree.create(rule.context, root).componentsConfiguration(configuration)
    registry?.let(builder::withRetainedSaveableStateRegistryForTreeReplacement)
    return rule
        .createTestLithoView(componentTree = builder.build(), widthPx = 400, heightPx = 400)
        .attachToWindow()
        .measure()
        .layout()
        .also { rule.idle() }
  }

  private fun update(view: TestLithoView, root: Component) {
    rule.act(view) { view.setRoot(root) }
    rule.idle()
  }

  private inner class Rows(
      private val value: String?,
      private val top: Component,
      private val grouped: Component? = null,
      private val another: Component? = null,
      private val emptyGroup: Boolean = false,
  ) : KComponent() {
    override fun ComponentScope.render(): Component =
        TreePropProvider(*(if (value == null) emptyArray() else arrayOf(ambient to value))) {
          LazyList(style = Style.height(400.px)) {
            child(id = "top", component = top)
            if (emptyGroup) childGroup("empty") {}
            if (grouped != null) {
              childGroup("group") {
                local.value = "scoped"
                child(id = "grouped", component = grouped)
              }
            }
            if (another != null) child(id = "another", component = another)
          }
        }
  }

  private inner class ExplicitRow(private val row: Component, private val wrapped: Boolean) :
      KComponent() {
    override fun ComponentScope.render(): Component =
        TreePropProvider(ambient to "base") {
          LazyList(style = Style.height(400.px)) {
            if (wrapped) {
              children.addResolved(
                  CollectionChild(
                      id = "top",
                      component = row,
                      treePropContainer = TreePropContainer().apply { put(ambient, "override") },
                  ),
              )
            } else {
              child(id = "top", component = row)
            }
          }
        }
  }

  private inner class UngroupedRows(
      private val value: String,
      private val row: Component,
      private val calls: AtomicInteger,
  ) : KComponent() {
    override fun ComponentScope.render(): Component =
        TreePropProvider(ambient to value) {
          LazyList(style = Style.height(400.px)) {
            child(id = "top", deps = emptyArray()) {
              calls.incrementAndGet()
              row
            }
          }
        }
  }

  private inner class StickyRows : KComponent() {
    override fun ComponentScope.render(): Component =
        TreePropProvider(ambient to "outside") {
          LazyList(style = Style.height(400.px).viewTag("list")) {
            childGroup("sticky") {
              child(id = "sticky", isSticky = true, component = Reader("sticky"))
            }
            children(stickyRowIds, id = { it }) {
              Text("$it", style = Style.height(100.px))
            }
          }
        }
  }

  private inner class Reader(private val id: String) : KComponent() {
    override fun ComponentScope.render(): Component {
      readings[id] =
          Reading(
              ambient.value,
              local.value,
              LithoSaveableStateRegistryTreeProp.value,
              LifecycleOwnerTreeProp.value,
          )
      return Text(id, style = Style.height(100.px))
    }
  }

  private data class Reading(
      val ambient: String,
      val local: String,
      val registry: LithoSaveableStateRegistry?,
      val lifecycleOwner: LifecycleOwner?,
  )
}
