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

package com.facebook.litho

import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.annotations.Hook
import com.facebook.litho.annotations.RunsInOwnHookScope
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.RenderWithConstraints
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.transition.useTransition
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class HookScopeOutputsTest {

  @Rule
  @JvmField
  val rule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(enableLazyListChildGroups = true),
  )

  // Every block below runs under its own withNewScope key, which is what the annotation promises.
  @RunsInOwnHookScope private class BlockScope(host: ComponentScope) : ComponentScope(host)

  private class Recorded(val text: String, val outputs: HookScopeOutputs)

  /**
   * Runs [body] under [key] when [run] is true, nothing was recorded, or a state it uses has a
   * pending update. Otherwise keeps its last outputs and returns its last text.
   */
  @Hook
  private fun ComponentScope.useBlock(
      key: Any,
      run: Boolean,
      body: BlockScope.() -> String,
  ): String =
      withNewScope(key) {
        checkNotNull(
            useRenderCachedValue<Recorded?>(null) { previous ->
              if (
                  !run &&
                      previous != null &&
                      canKeepHookOutputs(previous.outputs) &&
                      !hasPendingUpdates(previous.outputs)
              ) {
                keepHookOutputs(previous.outputs)
                previous
              } else {
                val (text, outputs) = recordHookOutputs { BlockScope(this).body() }
                Recorded(text, outputs)
              }
            },
        )
            .text
      }

  private val runs = mutableMapOf<String, AtomicInteger>()
  private val states = mutableMapOf<String, State<Int>>()

  // useBlock invokes this hosted receiver synchronously under a keyed hook scope.
  @Suppress("KComponentHookCallsite")
  private fun counter(name: String): BlockScope.() -> String = {
    runs.getOrPut(name) { AtomicInteger() }.incrementAndGet()
    val count = useState { 0 }
    states[name] = count
    "$name:${count.value}"
  }

  private fun runsOf(name: String): Int = runs[name]?.get() ?: 0

  private inner class Blocks(private val run: Set<String>, private val names: List<String>) :
      KComponent() {
    override fun ComponentScope.render(): Component = Column {
      names.forEach { name -> child(Text(useBlock(name, name in run, counter(name)))) }
    }
  }

  @Test
  fun `recording with child groups disabled does not enter the block`() {
    val runs = AtomicInteger()
    var error: Throwable? = null
    val body =
        object : KComponent() {
          override fun ComponentScope.render(): Component {
            error = runCatching { recordHookOutputs { runs.incrementAndGet() } }.exceptionOrNull()
            return Text("legacy")
          }
        }
    val config = ComponentsConfiguration.defaultInstance.copy(enableLazyListChildGroups = false)
    val tree = ComponentTree.create(rule.context).componentsConfiguration(config).build()
    val view = rule.render(componentTree = tree, widthPx = 500, heightPx = 1000) { body }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("legacy")).isNotNull()
    assertThat(runs.get()).isZero()
    assertThat(error).isInstanceOf(IllegalStateException::class.java)
    assertThat(error?.message).contains("enableLazyListChildGroups")
  }

  private fun ComponentScope.readRepeatedHook(seed: Int): Int {
    // Model the compiler's entry at one dynamically repeated hook call site.
    enterHook(0xAD1)
    return try {
      getUpdatedState { seed }
    } finally {
      exitHook()
    }
  }

  @Test
  fun `replay advances a shared ordinal and rejects a different starting ordinal`() {
    val firstBlockRuns = AtomicInteger()
    val laterState = AtomicInteger()
    var previous: HookScopeOutputs? = null
    class Owner(private val tick: Int) : KComponent() {
      override fun ComponentScope.render(): Component =
          withNewScope("shared-ordinal") {
            if (tick == 2) readRepeatedHook(0)
            val outputs = previous
            if (outputs != null && canKeepHookOutputs(outputs) && !hasPendingUpdates(outputs)) {
              keepHookOutputs(outputs)
            } else {
              previous =
                  recordHookOutputs {
                    firstBlockRuns.incrementAndGet()
                    readRepeatedHook(10)
                  }
                      .second
            }
            laterState.set(readRepeatedHook(if (tick == 2) 30 else 20))
            Text("tick:$tick")
          }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(0) }
    rule.idle()
    assertThat(laterState.get()).isEqualTo(20)

    rule.act(view) { view.setRoot(Owner(1)) }
    assertThat(view.findViewWithTextOrNull("tick:1")).isNotNull()
    assertThat(firstBlockRuns.get()).isEqualTo(1)
    assertThat(laterState.get()).isEqualTo(20)

    rule.act(view) { view.setRoot(Owner(2)) }
    assertThat(view.findViewWithTextOrNull("tick:2")).isNotNull()
    assertThat(firstBlockRuns.get()).isEqualTo(2)
    assertThat(laterState.get()).isEqualTo(30)
  }

  @Test
  fun `a block that advances a shared keyed scope counter cannot be kept`() {
    var replayable = true
    class Owner : KComponent() {
      override fun ComponentScope.render(): Component =
          withNewScope("owner") {
            val (_, outputs) =
                recordHookOutputs {
                  // The nested keyed scope advances a duplicate counter owned by this recording's
                  // scope.
                  enterHook(0xAD2, 0)
                  try {
                    val compilerKey = enterNewHookScope("nested")
                    exitNewHookScope(compilerKey)
                  } finally {
                    exitHook()
                  }
                }
            replayable = canKeepHookOutputs(outputs)
            Text("recorded")
          }
    }
    val view = rule.render(widthPx = 500, heightPx = 500) { Owner() }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("recorded")).isNotNull()
    assertThat(replayable).isFalse()
  }

  @Test
  fun `uncached measurement neither supplies nor replays the mounted block`() {
    val bodyRuns = AtomicInteger()
    class Reader : KComponent() {
      override fun ComponentScope.render(): Component =
          Text(useBlock("measurement", run = false) { "reader:${bodyRuns.incrementAndGet()}" })
    }
    class Host(private val measuring: Boolean) : KComponent() {
      override fun ComponentScope.render(): Component = RenderWithConstraints {
        if (measuring) {
          val spec = SizeSpec.makeSizeSpec(100, SizeSpec.EXACTLY)
          Reader().measure(context, spec, spec, Size(), false)
          Text("measure-only")
        } else {
          Reader()
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 500) { Host(true) }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("measure-only")).isNotNull()
    assertThat(bodyRuns.get()).isEqualTo(1)

    rule.act(view) { view.setRoot(Host(false)) }
    assertThat(bodyRuns.get()).isEqualTo(2)
    assertThat(view.findViewWithTextOrNull("reader:2")).isNotNull()

    rule.act(view) { view.setRoot(Host(true)) }
    assertThat(view.findViewWithTextOrNull("measure-only")).isNotNull()
    assertThat(bodyRuns.get()).isEqualTo(3)
  }

  @Test
  fun `kept block keeps its state`() {
    val view = rule.render(widthPx = 500, heightPx = 1000) { Blocks(setOf("a"), listOf("a")) }
    rule.idle()
    rule.act(view) { checkNotNull(states["a"]).update { 1 } }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("a:1")).isNotNull()

    rule.act(view) { view.setRoot(Blocks(emptySet(), listOf("a"))) }
    rule.idle()
    rule.act(view) { view.setRoot(Blocks(emptySet(), listOf("a"))) }
    rule.idle()
    val runsWhileKept = runsOf("a")
    rule.act(view) { view.setRoot(Blocks(setOf("a"), listOf("a"))) }
    rule.idle()

    assertThat(runsOf("a")).isEqualTo(runsWhileKept + 1)
    assertThat(view.findViewWithTextOrNull("a:1")).isNotNull()
  }

  @Test
  fun `update to a kept block's state runs that block`() {
    val view = rule.render(widthPx = 500, heightPx = 1000) { Blocks(setOf("a"), listOf("a")) }
    rule.idle()
    rule.act(view) { view.setRoot(Blocks(emptySet(), listOf("a"))) }
    rule.idle()

    rule.act(view) { checkNotNull(states["a"]).update { 2 } }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("a:2")).isNotNull()
  }

  @Test
  fun `update to one block's state keeps the other block`() {
    val names = listOf("a", "b")
    val view = rule.render(widthPx = 500, heightPx = 1000) { Blocks(names.toSet(), names) }
    rule.idle()
    rule.act(view) { view.setRoot(Blocks(emptySet(), names)) }
    rule.idle()
    val bRuns = runsOf("b")

    rule.act(view) { checkNotNull(states["a"]).update { 3 } }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("a:3")).isNotNull()
    assertThat(view.findViewWithTextOrNull("b:0")).isNotNull()
    assertThat(runsOf("b")).isEqualTo(bRuns)
  }

  @Test
  fun `keeping a block does not change the state of a later block`() {
    val names = listOf("a", "b")
    val view = rule.render(widthPx = 500, heightPx = 1000) { Blocks(names.toSet(), names) }
    rule.idle()
    rule.act(view) { checkNotNull(states["b"]).update { 5 } }
    rule.idle()

    rule.act(view) { view.setRoot(Blocks(setOf("b"), names)) }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("b:5")).isNotNull()
  }

  @Test
  fun `kept block keeps its effect attached until it is removed`() {
    val bodyRuns = AtomicInteger()
    val attached = AtomicInteger()
    val detached = AtomicInteger()
    class Owner(private val run: Boolean, private val show: Boolean) : KComponent() {
      // useBlock runs its body synchronously in this render.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component {
        if (!show) {
          return Text("hidden")
        }
        val text =
            useBlock("effect", run) {
              bodyRuns.incrementAndGet()
              useEffect(Unit) {
                attached.incrementAndGet()
                onCleanup { detached.incrementAndGet() }
              }
              "shown"
            }
        return Text(text)
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(run = true, show = true) }
    rule.idle()
    rule.act(view) { view.setRoot(Owner(run = false, show = true)) }
    rule.idle()
    rule.act(view) { view.setRoot(Owner(run = false, show = true)) }
    rule.idle()
    assertThat(bodyRuns.get()).isEqualTo(1)
    assertThat(attached.get()).isEqualTo(1)
    assertThat(detached.get()).isEqualTo(0)

    rule.act(view) { view.setRoot(Owner(run = false, show = false)) }
    rule.idle()

    assertThat(detached.get()).isEqualTo(1)
  }

  // The local hosted receiver is run synchronously inside withNewScope below.
  @Suppress("DEPRECATION", "KComponentHookCallsite")
  @Test
  fun `block that registers a transition cannot be kept`() {
    var registered = false
    var canKeepWithTransition = true
    var canKeepWithout = false
    @Suppress("KComponentHookInDeferredLambda")
    val withTransition: BlockScope.() -> Unit = { useTransition(Transition.allLayout()) }
    class Owner : KComponent() {
      override fun ComponentScope.render(): Component {
        withNewScope("transition") {
          val outputs = recordHookOutputs { BlockScope(this).withTransition() }.second
          registered = outputs.registeredTransitions
          canKeepWithTransition = canKeepHookOutputs(outputs)
          canKeepWithout = canKeepHookOutputs(recordHookOutputs {}.second)
        }
        return Text("transition")
      }
    }
    rule.render(widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()

    assertThat(registered).isTrue()
    assertThat(canKeepWithTransition).isFalse()
    assertThat(canKeepWithout).isTrue()
  }

  @Test
  fun `block that reads state declared outside it runs again when that state updates`() {
    var outer: State<Int>? = null
    var runs = 0
    class Owner : KComponent() {
      override fun ComponentScope.render(): Component {
        val count = useState { 0 }
        outer = count
        return Text(
            useBlock("reader", run = false) {
              runs++
              "outer:${count.value}"
            },
        )
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()

    rule.act(view) { checkNotNull(outer).update { it + 1 } }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("outer:1")).isNotNull()
    assertThat(runs).isEqualTo(2)
  }

  @Test
  fun `layout block observes a resolve state update before it can be kept`() {
    assertCrossPhaseStateUpdate()
  }

  private fun assertCrossPhaseStateUpdate() {
    lateinit var outer: State<Int>
    val runs = AtomicInteger()
    class Host : KComponent() {
      override fun ComponentScope.render(): Component {
        val state = useState { 0 }
        outer = state
        return RenderWithConstraints {
          Text(
              useBlock("layout-reader", run = false) {
                runs.incrementAndGet()
                "layout:${state.value}"
              },
          )
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Host() }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("layout:0")).isNotNull()
    val initialRuns = runs.get()
    rule.act(view) { outer.update { it + 1 } }
    rule.idle()
    assertThat(runs.get())
        .describedAs("deferred hook block reruns after ancestor state update")
        .isGreaterThan(initialRuns)
    assertThat(view.findViewWithTextOrNull("layout:1")).isNotNull()
  }

  @Test
  fun `block sees external render time state change before it can be kept`() {
    assertRenderTimeStateChange()
  }

  private fun assertRenderTimeStateChange() {
    class Host(private val input: Int) : KComponent() {
      override fun ComponentScope.render(): Component {
        val state = useStateWithDeps(input) { input }
        return Text(useBlock("reader", run = false) { "external:${state.value}" })
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Host(0) }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("external:0")).isNotNull()
    rule.act(view) { view.setRoot(Host(1)) }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("external:1")).isNotNull()
  }

  @Test
  fun `error boundary catches a child failure on rerender`() {
    assertErrorBoundaryPersists()
  }

  private fun assertErrorBoundaryPersists() {
    val inner = AtomicInteger()
    val outer = AtomicInteger()
    class Child(private val fail: Boolean) : KComponent() {
      override fun ComponentScope.render(): Component {
        if (fail) error("review probe child failure")
        return Text("initial child")
      }
    }
    class Boundary(private val fail: Boolean) : KComponent() {
      // useBlock runs its body synchronously in this render.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component {
        useBlock("boundary", run = false) {
          useErrorBoundary { inner.incrementAndGet() }
          "boundary"
        }
        return Child(fail)
      }
    }
    class Host(private val fail: Boolean) : KComponent() {
      override fun ComponentScope.render(): Component {
        useErrorBoundary { outer.incrementAndGet() }
        return Boundary(fail)
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Host(false) }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("initial child")).isNotNull()
    rule.act(view) { view.setRoot(Host(true)) }
    rule.idle()
    assertThat(listOf(inner.get(), outer.get())).containsExactly(1, 0)
  }

  @Test
  fun `recording cannot keep a state slot that an intervening render pruned`() {
    var saved: HookScopeOutputs? = null
    var keepAfterPruning = true
    class Owner(private val phase: Int) : KComponent() {
      override fun ComponentScope.render(): Component =
          withNewScope("pruned") {
            when (phase) {
              0 -> saved = recordHookOutputs { counter("pruned").invoke(BlockScope(this)) }.second
              2 -> keepAfterPruning = canKeepHookOutputs(checkNotNull(saved))
            }
            Text("phase:$phase")
          }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner(0) }
    rule.idle()
    assertThat(saved).isNotNull()
    rule.act(view) { view.setRoot(Owner(1)) }
    rule.idle()
    rule.act(view) { view.setRoot(Owner(2)) }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("phase:2")).isNotNull()
    assertThat(keepAfterPruning).isFalse()
  }

  @Test
  fun `saveable state must run even when no update was queued`() {
    var canKeep = true
    class Owner : KComponent() {
      // The hosted receiver runs synchronously inside the keyed scope.
      @Suppress("KComponentHookInDeferredLambda")
      override fun ComponentScope.render(): Component =
          withNewScope("saveable") {
            val body: BlockScope.() -> Int = { useSaveableState { 7 }.value }
            val (value, outputs) = recordHookOutputs { BlockScope(this).body() }
            canKeep = canKeepHookOutputs(outputs)
            Text("saveable:$value")
          }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner() }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("saveable:7")).isNotNull()
    assertThat(canKeep).isFalse()
  }
}

/**
 * Test access to the per-calculation cache slot that skipped child groups keep their outputs in.
 */
@Hook
private fun <T> ComponentScope.useRenderCachedValue(initialValue: T, update: (T) -> T): T =
    updateRenderCacheSlot(requireCurrentHookKey(), initialValue, update)
