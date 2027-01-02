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

import android.text.SpannableString
import android.text.Spanned
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Size
import com.facebook.litho.State
import com.facebook.litho.allowingMeasureInResolve
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.onCleanup
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.exactly
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.treePropOf
import com.facebook.litho.useEffect
import com.facebook.litho.useState
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupSkippingTest :
    LazyListChildGroupSkippingTestCases(enableNewCollection = false)

private val label = treePropOf { "default" }

internal class ChildGroupRuns {
  private val counts = mutableMapOf<String, AtomicInteger>()

  fun ran(name: String) {
    counts.getOrPut(name) { AtomicInteger() }.incrementAndGet()
  }

  operator fun get(name: String): Int = counts[name]?.get() ?: 0
}

abstract class LazyListChildGroupSkippingTestCases(enableNewCollection: Boolean) {

  @get:Rule
  val rule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = enableNewCollection,
          // Group TreeProps reach nested groups and rows only with both of these on.
          enableLazyListChildGroups = true,
          enableTreePropsRenderScheduling = true,
          skipUnchangedChildGroups = true,
      ),
  )

  @Test
  fun `group whose deps are unchanged keeps its rows without running`() {
    val runs = ChildGroupRuns()
    class Owner(private val title: String, private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        childGroup(id = "group", deps = arrayOf(title)) {
          runs.ran("group")
          child(id = title, component = Text(title))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner("a", 0) }
    rule.idle()

    rule.act(view) { view.setRoot(Owner("a", 1)) }
    rule.idle()

    assertThat(runs["group"]).isEqualTo(1)
    assertThat(view.collectionRowIds()).containsExactly("tick:1", ChildGroupRowId("group", "a"))
  }

  @Test
  fun `group runs again when its deps change`() {
    val runs = ChildGroupRuns()
    class Owner(private val title: String) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "group", deps = arrayOf(title)) {
          runs.ran("group")
          child(id = title, component = Text(title))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner("a") }
    rule.idle()

    rule.act(view) { view.setRoot(Owner("b")) }
    rule.idle()

    assertThat(runs["group"]).isEqualTo(2)
    assertThat(view.collectionRowIds()).containsExactly(ChildGroupRowId("group", "b"))
  }

  @Test
  fun `state update runs only that group`() {
    val runs = ChildGroupRuns()
    val counts = mutableMapOf<String, State<Int>>()
    class Owner : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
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
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()

    rule.act(view) { counts.getValue("a").update { 1 } }
    rule.idle()

    assertThat(runs["a"]).isEqualTo(2)
    assertThat(runs["b"]).isEqualTo(1)
    assertThat(view.collectionRowIds())
        .containsExactly(ChildGroupRowId("a", "count:1"), ChildGroupRowId("b", "count:0"))
  }

  @Test
  fun `nested group's state update runs neither its ancestor nor siblings`() {
    val runs = ChildGroupRuns()
    val counts = mutableMapOf<String, State<Int>>()
    class Owner : KComponent() {
      // The packaged Android Lint flags hooks in groups nested under childGroup(id, deps) until it
      // ships this diff's KComponentHooksMisuseDetector fix; drop this suppression once it does.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "outer", deps = arrayOf()) {
          runs.ran("outer")
          child(id = "header", component = Text("header"))
          childGroup(id = "inner", deps = arrayOf()) {
            runs.ran("inner")
            val count = useState { 0 }
            counts["inner"] = count
            child(id = "count:${count.value}", component = Text("inner"))
          }
          child(id = "footer", component = Text("footer"))
        }
        childGroup(id = "sibling", deps = arrayOf()) {
          runs.ran("sibling")
          child(id = "row", component = Text("sibling"))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()

    rule.act(view) { counts.getValue("inner").update { 1 } }
    rule.idle()
    rule.act(view) { counts.getValue("inner").update { 2 } }
    rule.idle()

    assertThat(runs["inner"]).isEqualTo(3)
    assertThat(runs["outer"]).isEqualTo(1)
    assertThat(runs["sibling"]).isEqualTo(1)
    assertThat(view.collectionRowIds())
        .containsExactly(
            ChildGroupRowId("outer", "header"),
            ChildGroupRowId("inner", "count:2"),
            ChildGroupRowId("outer", "footer"),
            ChildGroupRowId("sibling", "row"),
        )
  }

  @Test
  fun `ancestor's state update runs the ancestor and keeps an unchanged nested group`() {
    val runs = ChildGroupRuns()
    val counts = mutableMapOf<String, State<Int>>()
    class Owner : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "outer", deps = arrayOf()) {
          runs.ran("outer")
          val count = useState { 0 }
          counts["outer"] = count
          child(id = "count:${count.value}", component = Text("outer"))
          childGroup(id = "inner", deps = arrayOf()) {
            runs.ran("inner")
            child(id = "row", component = Text("inner"))
          }
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()

    rule.act(view) { counts.getValue("outer").update { 1 } }
    rule.idle()

    assertThat(runs["outer"]).isEqualTo(2)
    assertThat(runs["inner"]).isEqualTo(1)
    assertThat(view.collectionRowIds())
        .containsExactly(ChildGroupRowId("outer", "count:1"), ChildGroupRowId("inner", "row"))
  }

  @Test
  fun `group runs again when an inherited TreeProp changes`() {
    val runs = ChildGroupRuns()
    class Owner(private val provided: String, private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        childGroup(id = "outer", deps = arrayOf(provided)) {
          label.value = provided
          childGroup(id = "inner", deps = arrayOf()) {
            runs.ran("inner")
            child(id = "label:${label.value}", component = Text("inner"))
          }
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner("a", 0) }
    rule.idle()

    rule.act(view) { view.setRoot(Owner("b", 0)) }
    rule.idle()
    assertThat(runs["inner"]).isEqualTo(2)
    assertThat(view.collectionRowIds()).contains(ChildGroupRowId("inner", "label:b"))

    rule.act(view) { view.setRoot(Owner("b", 1)) }
    rule.idle()
    assertThat(runs["inner"]).isEqualTo(2)
  }

  @Test
  fun `skipped group keeps its state and effect until it is removed`() {
    val counts = mutableMapOf<String, State<Int>>()
    val attached = AtomicInteger()
    val detached = AtomicInteger()
    class Owner(private val show: Boolean, private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        if (show) {
          childGroup(id = "group", deps = arrayOf()) {
            val count = useState { 0 }
            counts["group"] = count
            useEffect(Unit) {
              attached.incrementAndGet()
              onCleanup { detached.incrementAndGet() }
            }
            child(id = "count:${count.value}", component = Text("group"))
          }
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(true, 0) }
    rule.idle()
    rule.act(view) { counts.getValue("group").update { 1 } }
    rule.idle()

    rule.act(view) { view.setRoot(Owner(true, 1)) }
    rule.idle()
    rule.act(view) { view.setRoot(Owner(true, 2)) }
    rule.idle()
    assertThat(view.collectionRowIds()).contains(ChildGroupRowId("group", "count:1"))
    assertThat(attached.get()).isEqualTo(1)
    assertThat(detached.get()).isEqualTo(0)

    rule.act(view) { counts.getValue("group").update { 2 } }
    rule.idle()
    assertThat(view.collectionRowIds()).contains(ChildGroupRowId("group", "count:2"))

    rule.act(view) { view.setRoot(Owner(false, 3)) }
    rule.idle()
    assertThat(detached.get()).isEqualTo(1)
  }

  @Test
  fun `group declared without deps always runs`() {
    val runs = ChildGroupRuns()
    val body: LazyListChildGroupScope.() -> Unit = {
      runs.ran("group")
      child(id = "row", component = Text("row"))
    }
    class Owner(private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        childGroup(id = "group", content = body)
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(0) }
    rule.idle()

    rule.act(view) { view.setRoot(Owner(1)) }
    rule.idle()

    assertThat(runs["group"]).isEqualTo(2)
  }

  @Test
  fun `a kept group keeps the nested groups it declared, so its deps must cover them`() {
    class Owner(private val items: List<String>, private val sectionDeps: Array<Any?>) :
        KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "section", deps = sectionDeps) {
          child(id = "header", component = Text("header"))
          childGroup(id = "items", deps = arrayOf(items)) {
            items.forEach { child(id = it, component = Text(it)) }
          }
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(listOf("a"), arrayOf()) }
    rule.idle()

    rule.act(view) { view.setRoot(Owner(listOf("a", "b"), arrayOf())) }
    rule.idle()
    assertThat(view.collectionRowIds())
        .containsExactly(ChildGroupRowId("section", "header"), ChildGroupRowId("items", "a"))

    rule.act(view) { view.setRoot(Owner(listOf("a", "b"), arrayOf(listOf("a", "b")))) }
    rule.idle()
    assertThat(view.collectionRowIds())
        .containsExactly(
            ChildGroupRowId("section", "header"),
            ChildGroupRowId("items", "a"),
            ChildGroupRowId("items", "b"),
        )
  }

  @Test
  fun `explicit deps decide when the group runs`() {
    val runs = ChildGroupRuns()
    class Owner(private val version: Int, private val title: String) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        childGroup(id = "group", deps = arrayOf(version)) {
          runs.ran("group")
          child(id = title, component = Text(title))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(0, "a") }
    rule.idle()

    rule.act(view) { view.setRoot(Owner(0, "b")) }
    rule.idle()
    assertThat(runs["group"]).isEqualTo(1)

    rule.act(view) { view.setRoot(Owner(1, "c")) }
    rule.idle()
    assertThat(runs["group"]).isEqualTo(2)
    assertThat(view.collectionRowIds()).containsExactly(ChildGroupRowId("group", "c"))
  }

  @Test
  fun `a span equality failure in a nested map value reruns the group`() {
    val runs = ChildGroupRuns()
    class Owner(private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        val title =
            SpannableString("title").apply {
              setSpan(ThrowingSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        val rows = linkedMapOf("row" to arrayListOf(title))
        childGroup(id = "group", deps = arrayOf(rows)) {
          runs.ran("group")
          child(id = "row", component = Text(rows.getValue("row").single().toString()))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(0) }
    rule.idle()
    assertThat(runs["group"]).isEqualTo(1)

    rule.act(view) { view.setRoot(Owner(1)) }
    rule.idle()

    assertThat(runs["group"]).isEqualTo(2)
    assertThat(view.collectionRowIds()).containsExactly("tick:1", ChildGroupRowId("group", "row"))
  }

  @Test
  fun `a span equality failure inside a dep's own equals reruns the group`() {
    val runs = ChildGroupRuns()
    class Owner(private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        val post = SpannedPost(
            SpannableString("title").apply {
              setSpan(ThrowingSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            },
        )
        childGroup(id = "group", deps = arrayOf(post)) {
          runs.ran("group")
          child(id = "row", component = Text(post.title.toString()))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(0) }
    rule.idle()
    assertThat(runs["group"]).isEqualTo(1)

    rule.act(view) { view.setRoot(Owner(1)) }
    rule.idle()

    assertThat(runs["group"]).isEqualTo(2)
    assertThat(view.collectionRowIds()).containsExactly("tick:1", ChildGroupRowId("group", "row"))
  }

  @Test
  fun `an explicit deps array is snapshotted at each declaration`() {
    val deps = arrayOf<Any?>("a")
    class Owner(private val label: String, private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        child(id = "tick:$tick", component = Text("tick"))
        childGroup(id = "group", deps = deps) { child(id = label, component = Text(label)) }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner("a", 0) }
    rule.idle()
    assertThat(view.collectionRowIds()).containsExactly("tick:0", ChildGroupRowId("group", "a"))

    deps[0] = "b"
    rule.act(view) { view.setRoot(Owner("b", 1)) }
    rule.idle()
    assertThat(view.collectionRowIds()).containsExactly("tick:1", ChildGroupRowId("group", "b"))
  }

  @Test
  fun `group whose body changes under the same id runs the new body`() {
    val runs = ChildGroupRuns()
    val effects = Collections.synchronizedList(ArrayList<String>())
    class Owner(private val second: Boolean) : KComponent() {
      override fun ComponentScope.render(): Component = LazyList {
        if (second) {
          childGroup(id = "group", deps = arrayOf()) {
            runs.ran("second")
            useEffect("second") {
              effects += "attach second"
              onCleanup { effects += "detach second" }
            }
            child(id = "second", component = Text("second"))
          }
        } else {
          childGroup(id = "group", deps = arrayOf()) {
            runs.ran("first")
            useEffect("first") {
              effects += "attach first"
              onCleanup { effects += "detach first" }
            }
            child(id = "first", component = Text("first"))
          }
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(second = false) }
    rule.idle()

    rule.act(view) { view.setRoot(Owner(second = true)) }
    rule.idle()

    assertThat(runs["second"]).isEqualTo(1)
    assertThat(view.collectionRowIds()).containsExactly(ChildGroupRowId("group", "second"))
    assertThat(effects).containsExactlyInAnyOrder("attach first", "detach first", "attach second")
  }

  @Test
  fun `a discarded measurement cannot supply a replayable group to the mounted list`() {
    allowingMeasureInResolve {
      val runs = AtomicInteger()
      class Owner : KComponent() {
        override fun ComponentScope.render(): Component {
          val list = LazyList {
            childGroup(id = "group", deps = arrayOf()) {
              val run = runs.incrementAndGet()
              child(id = "run:$run", component = Text("row"))
            }
          }
          list.measure(context, exactly(500), exactly(1000), Size(), false)
          return list
        }
      }
      val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
      rule.idle()

      assertThat(runs.get()).isGreaterThanOrEqualTo(2)
      assertThat(view.collectionRowIds()).doesNotContain(ChildGroupRowId("group", "run:1"))
      assertThat(view.collectionRowIds()).contains(ChildGroupRowId("group", "run:${runs.get()}"))
    }
  }
}

private data class SpannedPost(val title: CharSequence)

private class ThrowingSpan {
  override fun equals(other: Any?): Boolean = throw NullPointerException("span equality failed")

  override fun hashCode(): Int = 0
}

internal fun TestLithoView.collectionRowIds(): List<Any?>? =
    findCollectionComponent()?.items?.map { it.id }
