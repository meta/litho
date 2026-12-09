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
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.State
import com.facebook.litho.Style
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useState
import com.facebook.litho.widget.SectionsRecyclerView
import com.facebook.rendercore.px
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupEventsTest : LazyListChildGroupEventsTestCases(enableNewCollection = false)

abstract class LazyListChildGroupEventsTestCases(enableNewCollection: Boolean) {

  @get:Rule
  val lithoTestRule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = enableNewCollection,
          enableLazyListChildGroups = true,
          enableKeyboardPullToRefresh = true,
      ),
  )

  private val controller = LazyCollectionController()
  private val nearEndCalls = AtomicInteger()
  private val viewports = mutableListOf<List<Int>>()
  private val emptyViewports = mutableListOf<List<Int>>()
  private val renderedRanges = mutableListOf<IntRange>()
  private val boundCalls = AtomicInteger()

  private inner class Feed(private val feedRows: Int) : KComponent() {
    override fun ComponentScope.render(): Component =
        LazyList(lazyCollectionController = controller) {
          children(items = 0 until 2, id = { "top:$it" }) {
            Text("top $it", style = Style.height(20.px))
          }
          childGroup(id = "empty") {
            onNearEnd = OnNearCallback { error("an empty group never fires onNearEnd") }
            onViewportChanged = { first, last, total, firstFully, lastFully ->
              emptyViewports.add(listOf(first, last, total, firstFully, lastFully))
            }
          }
          childGroup(id = "feed") {
            onNearEnd = OnNearCallback { nearEndCalls.incrementAndGet() }
            onViewportChanged = { first, last, total, firstFully, lastFully ->
              viewports.add(listOf(first, last, total, firstFully, lastFully))
            }
            onDataRendered = { _, _, _, first, last -> renderedRanges.add(first..last) }
            onDataBound = { boundCalls.incrementAndGet() }
            children(items = 0 until feedRows, id = { it }) {
              Text("$it", style = Style.height(20.px))
            }
          }
          children(items = 0 until 30, id = { "after:$it" }) {
            Text("after $it", style = Style.height(20.px))
          }
        }
  }

  @Test
  fun onNearEnd_firesOnce_whenGroupsLastRowComesIntoView() {
    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    lithoTestRule.idle()
    assertThat(nearEndCalls.get()).isEqualTo(0)

    view.scroll(Feed(feedRows = 10)) { controller.scrollToIdInGroup("feed", 9) }
    view.scroll(Feed(feedRows = 10)) { controller.scrollToId("after:5") }

    assertThat(nearEndCalls.get()).isEqualTo(1)
  }

  @Test
  fun onNearEnd_doesNotFire_whenTheListJumpsPastTheGroup() {
    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    lithoTestRule.idle()

    view.scroll(Feed(feedRows = 10)) { controller.scrollToId("after:5") }

    assertThat(nearEndCalls.get()).isEqualTo(0)
  }

  @Test
  fun onNearEnd_firesAgain_afterScrollingBackAway() {
    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    lithoTestRule.idle()

    view.scroll(Feed(feedRows = 10)) { controller.scrollToIdInGroup("feed", 9) }
    view.scroll(Feed(feedRows = 10)) { controller.scrollToIndex(0) }
    view.scroll(Feed(feedRows = 10)) { controller.scrollToIdInGroup("feed", 9) }

    assertThat(nearEndCalls.get()).isEqualTo(2)
  }

  @Test
  fun onNearEnd_firesAgain_whenGroupsNewLastRowComesIntoView() {
    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    lithoTestRule.idle()

    view.scroll(Feed(feedRows = 10)) { controller.scrollToIdInGroup("feed", 9) }
    view.setRoot(Feed(feedRows = 20))
    lithoTestRule.idle()
    view.scroll(Feed(feedRows = 20)) { controller.scrollToIdInGroup("feed", 19) }

    assertThat(nearEndCalls.get()).isEqualTo(2)
  }

  @Test
  fun onViewportChanged_reportsGroupLocalIndices_onlyWhenTheyChange() {
    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    lithoTestRule.idle()
    val atTop = viewports.last()
    assertThat(atTop[0]).isEqualTo(0)
    assertThat(atTop[1]).isEqualTo(lastVisiblePosition() - 2)
    assertThat(atTop[2]).isEqualTo(10)

    view.scroll(Feed(feedRows = 10)) { controller.scrollToIdInGroup("feed", 9) }
    assertThat(viewports.last()[1]).isEqualTo(9)

    view.scroll(Feed(feedRows = 10)) { controller.scrollToId("after:5") }
    val callsWhenHidden = viewports.size
    view.scroll(Feed(feedRows = 10)) { controller.scrollToId("after:15") }

    assertThat(viewports.last()).containsExactly(-1, -1, 10, -1, -1)
    assertThat(viewports.size).isEqualTo(callsWhenHidden)
  }

  @Test
  fun onViewportChanged_reportsMinusOne_forAnEmptyGroupInsideTheViewport() {
    lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    lithoTestRule.idle()

    assertThat(emptyViewports.last()).containsExactly(-1, -1, 0, -1, -1)
  }

  @Test
  fun onViewportChanged_reportsANestedGroupAfterItsParent_withItsOwnIndices() {
    val reports = mutableListOf<String>()
    lithoTestRule.render(widthPx = 100, heightPx = 95) {
      object : KComponent() {
        override fun ComponentScope.render(): Component = LazyList {
          childGroup(id = "outer") {
            onViewportChanged = { first, last, total, _, _ ->
              reports.add("outer:$first,$last,$total")
            }
            child(Text("outer row", style = Style.height(20.px)), id = "outer-row")
            childGroup(id = "inner") {
              onViewportChanged = { first, last, total, _, _ ->
                reports.add("inner:$first,$last,$total")
              }
              children(items = 0 until 10, id = { it }) { Text("$it", style = Style.height(20.px)) }
            }
          }
        }
      }
    }
    lithoTestRule.idleAndLayout()

    assertThat(reports.take(2)).containsExactly("outer:0,4,11", "inner:0,3,10")
  }

  @Test
  fun onDataRendered_reportsGroupLocalVisibleRows_afterEachUpdate() {
    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    view.rerender(Feed(feedRows = 10))
    assertThat(renderedRanges.last()).isEqualTo(0..(lastVisiblePosition() - 2))
    val renders = renderedRanges.size

    view.rerender(Feed(feedRows = 11))
    view.rerender(Feed(feedRows = 11))

    assertThat(renderedRanges.size).isGreaterThan(renders)
    assertThat(renderedRanges.last()).isEqualTo(0..(lastVisiblePosition() - 2))
  }

  @Test
  fun onDataBound_isCalled_afterEachUpdateIsApplied() {
    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Feed(feedRows = 10) }
    view.rerender(Feed(feedRows = 10))
    val bound = boundCalls.get()
    assertThat(bound).isGreaterThan(0)

    view.rerender(Feed(feedRows = 11))

    assertThat(boundCalls.get()).isGreaterThan(bound)
  }

  @Test
  fun onRefresh_callsTheListThenOuterBeforeNestedGroups_includingEmptyAndOffscreenOnes() {
    val calls = mutableListOf<String>()

    class Refreshable : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(onPullToRefresh = { calls.add("list") }) {
            childGroup(id = "outer") {
              onRefresh = { calls.add("outer") }
              childGroup(id = "inner") {
                onRefresh = { calls.add("inner") }
                child(id = "row", component = Text("row"))
              }
            }
            children(items = 0 until 30, id = { it }) { Text("$it") }
            childGroup(id = "offscreen") {
              onRefresh = { calls.add("offscreen") }
              child(id = "row", component = Text("row"))
            }
            childGroup(id = "empty") { onRefresh = { calls.add("empty") } }
          }
    }

    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Refreshable() }
    lithoTestRule.idle()
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(calls).containsExactly("list", "outer", "inner", "offscreen", "empty")
  }

  @Test
  fun nestedGroup_replacesEveryOuterCallback_withoutDeps() {
    assertNestedCallbackReplacement(skip = true, deps = false)
  }

  @Test
  fun nestedGroup_replacesEveryOuterCallback_whenTheOuterGroupHasDeps() {
    assertNestedCallbackReplacement(skip = true, deps = true)
  }

  @Test
  fun nestedGroup_replacesEveryOuterCallback_whenSkippingIsOff() {
    // An explicit deps array cannot opt the group in with the flag off.
    assertNestedCallbackReplacement(skip = false, deps = true)
  }

  private fun assertNestedCallbackReplacement(skip: Boolean, deps: Boolean) {
    val calls = mutableListOf<String>()
    class Owner(private val label: String) : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(onPullToRefresh = { calls.add("list") }) {
            val outerBody: LazyListChildGroupScope.() -> Unit = {
              val outer = this
              setEveryCallback(calls, "early")
              child(id = "outer-row", component = Text("outer row", style = Style.height(20.px)))
              childGroup(id = "inner") {
                outer.setEveryCallback(calls, "late")
                onRefresh = { calls.add("inner") }
                child(id = "row", component = Text("row $label", style = Style.height(20.px)))
              }
            }
            if (deps) {
              childGroup(id = "outer", deps = arrayOf(), content = outerBody)
            } else {
              childGroup(id = "outer", content = outerBody)
            }
          }
    }
    val view = renderWithSkipping(skip) { Owner(label = "a") }
    view.rerender(Owner(label = "b"))
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(calls.filter { it.startsWith("early") }).isEmpty()
    assertThat(calls).contains("late:nearEnd", "late:viewport", "late:rendered", "late:bound")
    assertThat(calls).containsSubsequence("list", "late:refresh", "inner")
  }

  @Test
  fun nestedGroup_updatesTheCallbackOfAnOuterGroupWithDeps() {
    val calls = mutableListOf<String>()
    val innerCount = AtomicReference<State<Int>>()
    val outerRuns = AtomicInteger()
    class Owner : KComponent() {
      // The packaged Android Lint flags hooks in groups nested under childGroup(id, deps) until it
      // ships this diff's KComponentHooksMisuseDetector fix; drop this suppression once it does.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component =
          LazyList(onPullToRefresh = { calls.add("list") }) {
            childGroup(id = "outer", deps = arrayOf()) {
              outerRuns.incrementAndGet()
              val outer = this
              onRefresh = { calls.add("early") }
              child(id = "outer-row", component = Text("outer row"))
              childGroup(id = "inner") {
                val count = useState { 0 }
                innerCount.set(count)
                val value = count.value
                outer.onRefresh = { calls.add("late:$value") }
                child(id = "row", component = Text("row $value"))
              }
            }
          }
    }
    val view = renderWithSkipping(skip = true) { Owner() }
    lithoTestRule.act(view) { innerCount.get().updateSync(1) }
    lithoTestRule.idle()
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(outerRuns.get()).isEqualTo(2)
    assertThat(calls).containsExactly("list", "late:1")
  }

  @Test
  fun nestedGroupWithDeps_setsTheCallbackOfAnOuterGroupThatRunsAgain() {
    val calls = mutableListOf<String>()
    val siblingRuns = AtomicInteger()
    class Owner(private val label: String) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "outer") {
          val outer = this
          onRefresh = { calls.add("early:$label") }
          child(id = "outer-row", component = Text("outer row"))
          childGroup(id = "inner", deps = arrayOf()) {
            outer.onRefresh = { calls.add("late") }
            child(id = "row", component = Text("row"))
          }
        }
        childGroup(id = "sibling", deps = arrayOf()) {
          siblingRuns.incrementAndGet()
          child(id = "row", component = Text("sibling"))
        }
      }
    }
    val view = renderWithSkipping(skip = true) { Owner(label = "a") }
    view.rerender(Owner(label = "b"))
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(calls).containsExactly("late")
    assertThat(siblingRuns.get()).isEqualTo(1)
  }

  @Test
  fun groupBetweenANestedWriterAndTheOuterGroup_setsTheCallbackOfTheOuterGroup() {
    val calls = mutableListOf<String>()
    class Owner(private val label: String) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "outer") {
          val outer = this
          onRefresh = { calls.add("early:$label") }
          child(id = "outer-row", component = Text("outer row"))
          childGroup(id = "middle", deps = arrayOf()) {
            child(id = "middle-row", component = Text("middle row"))
            childGroup(id = "inner") {
              outer.onRefresh = { calls.add("late") }
              child(id = "row", component = Text("row"))
            }
          }
        }
      }
    }
    val view = renderWithSkipping(skip = true) { Owner(label = "a") }
    view.rerender(Owner(label = "b"))
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(calls).containsExactly("late")
  }

  @Test
  fun nestedGroupUnderAKeptGroup_setsTheCallbackOfAnOuterGroupThatRunsAgain() {
    val calls = mutableListOf<String>()
    val write = AtomicReference<State<Boolean>>()
    class Owner : KComponent() {
      // The packaged Android Lint flags hooks in groups nested under childGroup(id, deps) until it
      // ships this diff's KComponentHooksMisuseDetector fix; drop this suppression once it does.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "outer") {
          val outer = this
          onRefresh = { calls.add("early") }
          child(id = "outer-row", component = Text("outer row"))
          childGroup(id = "middle", deps = arrayOf()) {
            child(id = "middle-row", component = Text("middle row"))
            childGroup(id = "inner") {
              val state = useState { false }
              write.set(state)
              if (state.value) outer.onRefresh = { calls.add("late") }
              child(id = "row:${state.value}", component = Text("row"))
            }
          }
        }
      }
    }
    val view = renderWithSkipping(skip = true) { Owner() }
    lithoTestRule.act(view) { write.get().updateSync(true) }
    lithoTestRule.idle()
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(calls).containsExactly("late")
  }

  @Test
  fun outerGroupWithDeps_dropsTheCallbackANestedGroupStopsSetting() {
    val calls = mutableListOf<String>()
    val replace = AtomicReference<State<Boolean>>()
    class Owner : KComponent() {
      // The packaged Android Lint flags hooks in groups nested under childGroup(id, deps) until it
      // ships this diff's KComponentHooksMisuseDetector fix; drop this suppression once it does.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "outer", deps = arrayOf()) {
          val outer = this
          onRefresh = { calls.add("early") }
          child(id = "outer-row", component = Text("outer row"))
          childGroup(id = "inner") {
            val state = useState { true }
            replace.set(state)
            if (state.value) outer.onRefresh = { calls.add("late") }
            child(id = "row:${state.value}", component = Text("row"))
          }
        }
      }
    }
    val view = renderWithSkipping(skip = true) { Owner() }
    lithoTestRule.act(view) { replace.get().updateSync(false) }
    lithoTestRule.idle()
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(calls).containsExactly("early")
  }

  @Test
  fun outerGroupWithDeps_doesNotGainACallbackOnlyANestedGroupSets() {
    val calls = mutableListOf<String>()
    class Owner(private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        childGroup(id = "outer", deps = arrayOf()) {
          val outer = this
          child(id = "outer-row", component = Text("outer row"))
          childGroup(id = "inner") {
            outer.onRefresh = { calls.add("late") }
            onRefresh = { calls.add("inner") }
            child(id = "row", component = Text("row"))
          }
        }
      }
    }
    val view = renderWithSkipping(skip = true) { Owner(tick = 0) }
    view.rerender(Owner(tick = 1))
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(calls).containsExactly("inner")
  }

  private fun LazyListChildGroupScope.setEveryCallback(calls: MutableList<String>, tag: String) {
    onNearEnd = OnNearCallback { calls.add("$tag:nearEnd") }
    onViewportChanged = { _, _, _, _, _ -> calls.add("$tag:viewport") }
    onDataRendered = { _, _, _, _, _ -> calls.add("$tag:rendered") }
    onDataBound = { calls.add("$tag:bound") }
    onRefresh = { calls.add("$tag:refresh") }
  }

  private fun renderWithSkipping(skip: Boolean, root: () -> Component): TestLithoView {
    val config =
        checkNotNull(lithoTestRule.componentsConfiguration)
            .copy(
                enableTreePropsRenderScheduling = true,
                skipUnchangedChildGroups = skip,
            )
    val tree = ComponentTree.create(lithoTestRule.context).componentsConfiguration(config).build()
    val view = lithoTestRule.render(componentTree = tree, widthPx = 100, heightPx = 100) { root() }
    lithoTestRule.idle()
    return view
  }

  @Test
  fun onRefresh_enablesPullToRefresh_withoutAListLevelCallback() {
    val refreshes = AtomicInteger()

    class Refreshable : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "group") {
          onRefresh = { refreshes.incrementAndGet() }
          child(id = "row", component = Text("row"))
        }
      }
    }

    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Refreshable() }
    lithoTestRule.idle()
    val list = view.list()
    checkNotNull(list.onKeyboardRefresh).invoke()

    assertThat(list.isEnabled).isTrue()
    assertThat(refreshes.get()).isEqualTo(1)
  }

  @Test
  fun onRefresh_isCalled_onACircularList() {
    val refreshes = AtomicInteger()

    class Refreshable : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(isCircular = true) {
            childGroup(id = "group") {
              onRefresh = { refreshes.incrementAndGet() }
              child(id = "row", component = Text("row"))
            }
          }
    }

    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Refreshable() }
    lithoTestRule.idle()
    checkNotNull(view.list().onKeyboardRefresh).invoke()

    assertThat(refreshes.get()).isEqualTo(1)
  }

  @Test
  fun onDataBound_isCalled_onACircularList() {
    val listCalls = AtomicInteger()
    val groupCalls = AtomicInteger()

    class Owner(private val label: String) : KComponent() {
      override fun ComponentScope.render(): Component =
          LazyList(isCircular = true, onDataBound = { listCalls.incrementAndGet() }) {
            childGroup(id = "group") {
              onDataBound = { groupCalls.incrementAndGet() }
              children(items = 0 until 3, id = { it }) { Text("$label $it") }
            }
          }
    }

    val view = lithoTestRule.render(widthPx = 100, heightPx = 100) { Owner(label = "a") }
    view.rerender(Owner(label = "b"))
    lithoTestRule.idle()

    assertThat(groupCalls.get()).isPositive().isEqualTo(listCalls.get())
  }

  private fun TestLithoView.list(): SectionsRecyclerView = checkNotNull(lithoView.findList())

  private fun View.findList(): SectionsRecyclerView? {
    if (this is SectionsRecyclerView) return this
    if (this is ViewGroup) {
      for (i in 0 until childCount) {
        getChildAt(i).findList()?.let {
          return it
        }
      }
    }
    return null
  }

  private fun lastVisiblePosition(): Int =
      (controller.recyclerView?.layoutManager as LinearLayoutManager).findLastVisibleItemPosition()

  // Robolectric does not draw, so a re-render is what dispatches queued rendered callbacks.
  private fun TestLithoView.rerender(root: Component) {
    lithoTestRule.idle()
    setRoot(root)
    lithoTestRule.idle()
  }

  private fun TestLithoView.scroll(root: Component, scroll: () -> Unit) {
    lithoTestRule.act(this) { scroll() }
    // Applies the RecyclerView's pending scroll.
    setRoot(root)
    lithoTestRule.idle()
  }
}
