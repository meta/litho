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

import android.graphics.Canvas
import android.view.View
import android.view.View.MeasureSpec
import androidx.core.graphics.createBitmap
import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(ParameterizedRobolectricTestRunner::class)
class CollectionDataRenderedIntegrationTest(private val gated: Boolean) {
  companion object {
    @JvmStatic
    @ParameterizedRobolectricTestRunner.Parameters(name = "gated={0}")
    fun settings(): Collection<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
  }

  @get:Rule
  val rule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = true,
          enableLazyListChildGroups = gated,
          enableOnDataRenderedAfterDrawInNewCollection = gated,
      ),
      attachToRealWindow = true,
  )

  private val controller = LazyCollectionController()

  private data class Report(val name: String, val changed: Boolean, val mounted: Boolean)

  private val listReports = mutableListOf<Report>()
  private val groupReports = mutableListOf<String>()
  private val spec = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)

  private inner class Owner(
      private val version: Int,
      private val showGroup: Boolean,
  ) : KComponent() {
    override fun ComponentScope.render(): Component = LazyList(
        lazyCollectionController = controller,
        onDataRendered = { changed, mounted, _, _, _ ->
          listReports.add(Report("v$version", changed, mounted))
        },
    ) {
      if (gated && showGroup) {
        childGroup(id = "group") {
          onDataRendered = { _, _, _, _, _ -> groupReports.add("v$version") }
          child(id = "row", component = Text("group:$version"))
        }
      }
      child(id = "tail", component = Text("tail:$version"))
    }
  }

  @Test fun keepsAppliedCallbackOwnerForTwoHeldUpdates() = checkOwners(keepGroup = true)

  @Test fun reportsToRemovedGroupForUpdateAppliedBeforeRemoval() = checkOwners(keepGroup = false)

  private fun checkOwners(keepGroup: Boolean) {
    val host = rule.render(widthPx = 100, heightPx = 100) { Owner(0, true) }
    rule.idle()
    val view = checkNotNull(controller.recyclerView)
    showWindow(view)
    draw(view)
    listReports.clear()
    groupReports.clear()

    view.suppressLayout(true)
    host.setRootAndSizeSpecSync(Owner(1, true), spec, spec)
    assertThat(view.hasPendingAdapterUpdates()).isTrue()
    host.setRootAndSizeSpecSync(Owner(2, keepGroup), spec, spec)
    rule.idle()
    val early = listReports.map { it.name }
    view.suppressLayout(false)
    rule.idle()
    draw(view)
    val listed = listReports.map { it.name }
    val groups = groupReports.toList()
    assertThat(listReports.map { it.changed }).containsExactly(true, true)
    if (gated) {
      assertThat(early).isEmpty()
      assertThat("$listed / $groups")
          .isEqualTo(if (keepGroup) "[v1, v2] / [v1, v2]" else "[v1, v2] / [v1]")
    } else {
      assertThat(early).containsExactly("v1", "v2")
      assertThat(groups).isEmpty()
    }
  }

  @Test
  fun hiddenListDeliversAppliedChangeWithoutDrawing() {
    val host = rule.render(widthPx = 100, heightPx = 100) { Owner(0, false) }
    rule.idle()
    val view = checkNotNull(controller.recyclerView)
    showWindow(view)
    draw(view)
    listReports.clear()
    view.alpha = 0f
    assertThat(view.isAttachedToWindow && view.isShown).isTrue()
    view.suppressLayout(true)
    host.setRootAndSizeSpecSync(Owner(1, false), spec, spec)
    assertThat(view.hasPendingAdapterUpdates()).isTrue()
    rule.idle()
    val early = listReports.toList()
    view.suppressLayout(false)
    draw(view)
    assertThat(listReports).containsExactly(Report("v1", true, true))
    assertThat(early).containsExactly(Report("v1", true, true))
  }

  @Test
  fun invisibleWindowDeliversAppliedChangeWithoutDrawing() {
    val host = rule.render(widthPx = 100, heightPx = 100) { Owner(0, false) }
    rule.idle()
    val view = checkNotNull(controller.recyclerView)
    showWindow(view)
    draw(view)
    listReports.clear()

    dispatchWindowVisibility(view, false)
    assertThat(view.isAttachedToWindow).isTrue()
    assertThat(view.windowVisibility).isNotEqualTo(View.VISIBLE)
    view.suppressLayout(true)
    try {
      host.setRootAndSizeSpecSync(Owner(1, false), spec, spec)
      assertThat(view.hasPendingAdapterUpdates()).isTrue()
      rule.idle()
      assertThat(listReports).containsExactly(Report("v1", true, true))
    } finally {
      view.suppressLayout(false)
    }
    draw(view)
    assertThat(listReports).containsExactly(Report("v1", true, true))
  }

  private fun showWindow(view: RecyclerView) {
    dispatchWindowVisibility(view, true)
    assertThat(view.windowVisibility).isEqualTo(View.VISIBLE)
  }

  private fun dispatchWindowVisibility(view: RecyclerView, visible: Boolean) {
    val viewRoot = checkNotNull(view.rootView.parent)
    viewRoot.javaClass
        .getMethod("dispatchAppVisibility", Boolean::class.javaPrimitiveType)
        .invoke(viewRoot, visible)
    view.rootView.requestLayout()
    rule.idle()
  }

  private fun draw(view: View) {
    view.draw(Canvas(createBitmap(100, 100)))
    rule.idle()
  }
}
