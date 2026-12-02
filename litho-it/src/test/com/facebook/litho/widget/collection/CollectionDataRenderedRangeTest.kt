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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(RobolectricTestRunner::class)
class CollectionDataRenderedRangeTest {
  @get:Rule
  val rule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = true,
          enableLazyListChildGroups = true,
          enableOnDataRenderedAfterDrawInNewCollection = true,
      ),
      attachToRealWindow = true,
  )
  private val controller = LazyCollectionController()
  private val group = mutableListOf<Pair<Int, Int>>()
  private val list = mutableListOf<Triple<Int, Int, Int>>()
  private var replacementNearViewportCalls = 0

  private inner class Owner(private val version: Int, private val withGroup: Boolean) :
      KComponent() {
    override fun ComponentScope.render(): Component = LazyList(
        lazyCollectionController = controller,
        onDataRendered = { _, _, _, first, last ->
          if (version > 0) list.add(Triple(version, first, last))
        },
    ) {
      if (withGroup) {
        childGroup(id = "old-group") {
          onDataRendered = { _, _, _, first, last -> if (version == 1) group.add(first to last) }
          child(id = "old-row", component = Text("old:$version"))
        }
      } else {
        child(
            id = "different-row",
            component = Text("different"),
            onNearViewport = OnNearCallback { replacementNearViewportCalls++ },
        )
      }
    }
  }

  @Test
  fun aSupersededReportGetsTheLastLaidOutRange_asInSections() {
    val spec = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)
    val host = rule.render(widthPx = 100, heightPx = 100) { Owner(0, true) }
    val rv = checkNotNull(controller.recyclerView)
    val root = checkNotNull(rv.rootView.parent)
    root.javaClass
        .getMethod("dispatchAppVisibility", Boolean::class.javaPrimitiveType)
        .invoke(root, true)
    rv.rootView.requestLayout()
    rule.idle()
    assertThat(rv.windowVisibility).isEqualTo(View.VISIBLE)
    rv.draw(Canvas(createBitmap(100, 100)))
    rule.idle()
    rv.suppressLayout(true)
    host.setRootAndSizeSpecSync(Owner(1, true), spec, spec)
    host.setRootAndSizeSpecSync(Owner(2, false), spec, spec)
    rule.idle()
    assertThat(rv.hasPendingAdapterUpdates()).isTrue()
    assertThat(group).isEmpty()
    assertThat(list).isEmpty()
    rv.suppressLayout(false)
    rule.idle()
    rv.draw(Canvas(createBitmap(100, 100)))
    rule.idle()
    assertThat(list).containsExactly(Triple(1, 0, 0), Triple(2, 0, 0))
    assertThat(group).containsExactly(0 to 0)
    assertThat(replacementNearViewportCalls).isEqualTo(1)
  }

  private var keptNearViewportCalls = 0

  private inner class KeptRowOwner(private val version: Int) : KComponent() {
    override fun ComponentScope.render(): Component =
        LazyList(lazyCollectionController = controller) {
          child(
              id = "kept",
              component = Text("kept"),
              onNearViewport = OnNearCallback { keptNearViewportCalls++ },
          )
          child(id = "row", component = Text("row:$version"))
        }
  }

  @Test
  fun aSupersededUpdateDoesNotReplayNearViewportForAVisibleRow() {
    val spec = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)
    val host = rule.render(widthPx = 100, heightPx = 100) { KeptRowOwner(0) }
    val rv = checkNotNull(controller.recyclerView)
    val root = checkNotNull(rv.rootView.parent)
    root.javaClass
        .getMethod("dispatchAppVisibility", Boolean::class.javaPrimitiveType)
        .invoke(root, true)
    rv.rootView.requestLayout()
    rule.idle()
    rv.draw(Canvas(createBitmap(100, 100)))
    rule.idle()
    assertThat(keptNearViewportCalls).isEqualTo(1)
    rv.suppressLayout(true)
    host.setRootAndSizeSpecSync(KeptRowOwner(1), spec, spec)
    host.setRootAndSizeSpecSync(KeptRowOwner(2), spec, spec)
    rule.idle()
    assertThat(rv.hasPendingAdapterUpdates()).isTrue()
    rv.suppressLayout(false)
    rule.idle()
    rv.draw(Canvas(createBitmap(100, 100)))
    rule.idle()
    assertThat(keptNearViewportCalls).isEqualTo(1)
  }

  private var reappearingNearViewportCalls = 0

  private inner class ReappearingOwner(private val show: Boolean) : KComponent() {
    override fun ComponentScope.render(): Component =
        LazyList(lazyCollectionController = controller) {
          if (show) {
            child(
                id = "row",
                component = Text("row"),
                onNearViewport = OnNearCallback { reappearingNearViewportCalls++ },
            )
          }
        }
  }

  @Test
  fun aRowThatComesBackAfterTheListWasEmptied_entersTheViewportAgain() {
    val spec = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)
    val host = rule.render(widthPx = 100, heightPx = 100) { ReappearingOwner(true) }
    val rv = checkNotNull(controller.recyclerView)
    val root = checkNotNull(rv.rootView.parent)
    root.javaClass
        .getMethod("dispatchAppVisibility", Boolean::class.javaPrimitiveType)
        .invoke(root, true)
    rv.rootView.requestLayout()
    rule.idle()
    rv.draw(Canvas(createBitmap(100, 100)))
    rule.idle()
    assertThat(reappearingNearViewportCalls).isEqualTo(1)

    for (show in listOf(false, true)) {
      host.setRootAndSizeSpecSync(ReappearingOwner(show), spec, spec)
      rule.idle()
      rv.draw(Canvas(createBitmap(100, 100)))
      rule.idle()
    }

    assertThat(reappearingNearViewportCalls).isEqualTo(2)
  }

  private val removalReports = mutableListOf<Triple<Boolean, Int, Int>>()

  private inner class ListOrNothing(private val version: Int, private val showList: Boolean) :
      KComponent() {
    override fun ComponentScope.render(): Component =
        if (showList) {
          LazyList(
              lazyCollectionController = controller,
              onDataRendered = { _, mounted, _, first, last ->
                removalReports.add(Triple(mounted, first, last))
              },
          ) {
            child(id = "row:$version", component = Text("row $version"))
          }
        } else {
          Text("no list")
        }
  }

  @Test
  fun aReportForAListRemovedBeforeItDraws_getsTheLastKnownRange() {
    val spec = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)
    val host = rule.render(widthPx = 100, heightPx = 100) { ListOrNothing(0, showList = true) }
    val rv = checkNotNull(controller.recyclerView)
    val root = checkNotNull(rv.rootView.parent)
    root.javaClass
        .getMethod("dispatchAppVisibility", Boolean::class.javaPrimitiveType)
        .invoke(root, true)
    rv.rootView.requestLayout()
    rule.idle()
    rv.draw(Canvas(createBitmap(100, 100)))
    rule.idle()
    removalReports.clear()

    rv.suppressLayout(true)
    host.setRootAndSizeSpecSync(ListOrNothing(1, showList = true), spec, spec)
    rule.idle()
    assertThat(removalReports).isEmpty()
    host.setRootAndSizeSpecSync(ListOrNothing(1, showList = false), spec, spec)
    rule.idle()

    assertThat(removalReports).containsExactly(Triple(false, 0, 0))
  }
}
