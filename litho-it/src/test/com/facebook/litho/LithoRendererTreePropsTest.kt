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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.config.RunnableHandlerProvider
import com.facebook.litho.core.height
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.RunnableHandler
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.px
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit.SECONDS
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class LithoRendererTreePropsTest {

  private val context: Context = ApplicationProvider.getApplicationContext()
  private val constraints =
      SizeConstraints(minWidth = 100, maxWidth = 100, minHeight = 100, maxHeight = 100)
  private val rowProp = treePropOf { "default" }
  private val baseProp = treePropOf { "base-default" }
  private val seen = mutableListOf<String>()
  private val handler = QueuedHandler()

  private fun renderer(base: TreePropContainer? = null, scheduling: Boolean = true) = LithoRenderer(
      context,
      componentsConfig =
          ComponentsConfiguration.create().enableTreePropsRenderScheduling(scheduling).build(),
      treePropContainer = base,
      runnableHandlerProvider = handler,
  )

  private fun treeProps(value: String) = TreePropContainer().apply { put(rowProp, value) }

  private fun LayoutState.value() = resolveResult.context.treePropContainer?.get(rowProp)

  private inner class Reader(
      private val onRender: ((String) -> Unit)? = null,
      private val onAttach: ((String) -> Unit)? = null,
      private val onState: ((State<Int>) -> Unit)? = null,
  ) : KComponent() {
    override fun ComponentScope.render(): Component {
      val value = rowProp.value
      val state = useState { 0 }
      onState?.invoke(state)
      seen.add(value)
      onRender?.invoke(value)
      useEffect(value) {
        onAttach?.invoke(value)
        null
      }
      return Row(style = Style.height(10.px))
    }
  }

  @Test
  fun sameRootRendersWithChangedPropsAndPreservesConstructorProps() {
    val renderer = renderer(TreePropContainer().apply { put(baseProp, "base") })
    val root = Reader()

    renderer.renderSync(root, constraints, treeProps("a"))
    val layout = renderer.renderSync(root, constraints, treeProps("b"))

    assertThat(seen).containsExactly("a", "b")
    assertThat(layout.resolveResult.context.treePropContainer?.get(baseProp)).isEqualTo("base")
  }

  @Test
  fun firstBaseEquivalentOverrideReusesAnInFlightResolve() {
    val renderer = renderer(treeProps("base"))
    val host = LithoRenderTreeView(context)
    renderer.bindTo(host)
    renderer.renderSyncWithCompatibilityChecks(Reader(onRender = {}), constraints)
    checkNotNull(host.layoutState)
    seen.clear()
    val entered = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val root = Reader(
        onRender = {
          if (entered.count != 0L) {
            entered.countDown()
            check(resume.await(10, SECONDS))
          }
        },
    )
    renderer.render(root, constraints)
    val first = FutureTask(checkNotNull(handler.queue.pollFirst()), Unit)
    Thread(first).start()
    try {
      check(entered.await(10, SECONDS))
      assertThat(
          renderer.renderAsyncKeepingCommittedLayout(
              root,
              constraints,
              treeProps = treeProps("base"),
          ),
      )
          .isTrue()
      val retry = FutureTask(checkNotNull(handler.queue.pollFirst()), Unit)
      Thread(retry).start()
      retry.get(10, SECONDS)
    } finally {
      resume.countDown()
      first.get(10, SECONDS)
    }
    handler.drain()

    assertThat(seen).containsExactly("base")
    assertThat(renderer.currentLayoutState?.value()).isEqualTo("base")
  }

  @Test
  fun aBaseEquivalentOverrideDoesNotAliasCallerContainers() {
    val base = treeProps("base")
    val renderer = renderer(base)
    val root = Reader()
    val layout = renderer.renderSync(root, constraints)
    val equivalent = treeProps("base")
    assertThat(renderer.renderSync(root, constraints, equivalent)).isSameAs(layout)

    equivalent.put(rowProp, "override mutated")
    base.put(rowProp, "constructor mutated")
    assertThat(layout.value()).isEqualTo("base")
    assertThat(renderer.renderSync(Reader(onRender = {}), constraints).value()).isEqualTo("base")
    assertThat(seen).containsExactly("base", "base")
  }

  @Test
  fun rollbackWithExplicitEmptyKeepsRejectingAnOlderBaseResolve() {
    val renderer = renderer(treeProps("base"))
    val entered = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val root = Reader(
        onRender = {
          if (entered.count != 0L) {
            entered.countDown()
            check(resume.await(10, SECONDS))
          }
        },
    )
    renderer.render(root, constraints)
    val old = FutureTask(checkNotNull(handler.queue.pollFirst()), Unit)
    Thread(old).start()
    try {
      check(entered.await(10, SECONDS))
      renderer.render(root, constraints, treeProps("override"))
      renderer.render(root, constraints, TreePropContainer())
      val latest = checkNotNull(handler.queue.pollFirst())
      resume.countDown()
      old.get(10, SECONDS)
      handler.drain()
      assertThat(renderer.currentLayoutState).isNull()

      latest.run()
      handler.drain()
      assertThat(renderer.currentLayoutState?.value()).isEqualTo("base")
      assertThat(seen).containsExactly("base", "base")
    } finally {
      resume.countDown()
      old.get(10, SECONDS)
    }
  }

  @Test
  fun rowReplacementComparesEffectiveValuesRatherThanTheRequestMarker() {
    val renderer = renderer(treeProps("base"))
    val root = Reader()
    val equalValues = treeProps("base")
    val base = renderer.renderSync(root, constraints, equalValues)
    val markedEquivalent = equalValues.copyAsRowTreeProps()
    assertThat(markedEquivalent).isEqualTo(equalValues)
    assertThat(markedEquivalent.hashCode()).isEqualTo(equalValues.hashCode())
    assertThat(renderer.renderSync(root, constraints, markedEquivalent)).isSameAs(base)

    val empty = TreePropContainer()
    val replace = empty.copyAsRowTreeProps()
    assertThat(replace).isEqualTo(empty)
    assertThat(renderer.isLayoutFor(base, root, replace)).isFalse()
    val removed = renderer.renderSync(root, constraints, replace)
    assertThat(removed.value()).isEqualTo("default")
    assertThat(renderer.renderSync(root, constraints)).isSameAs(removed)
    assertThat(renderer.isLayoutFor(removed, root, empty)).isFalse()
    assertThat(renderer.renderSync(root, constraints, empty).value()).isEqualTo("base")
  }

  @Test
  fun equalAndOmittedPropsReuseLayoutWhileEmptyPropsRestoreTheBase() {
    val renderer = renderer(treeProps("base"))
    val root = Reader()
    val a = renderer.renderSync(root, constraints, treeProps("a"))

    assertThat(renderer.renderSync(root, constraints, treeProps("a"))).isSameAs(a)
    assertThat(renderer.renderSync(root, constraints)).isSameAs(a)
    assertThat(renderer.isLayoutFor(a, root, null)).isTrue()
    assertThat(renderer.isLayoutFor(a, root, treeProps("b"))).isFalse()

    val cleared = renderer.renderSync(root, constraints, TreePropContainer())
    assertThat(cleared.value()).isEqualTo("base")
    assertThat(renderer.isLayoutFor(cleared, root, null)).isTrue()
    assertThat(renderer.isLayoutFor(a, root, null)).isFalse()
    assertThat(seen).containsExactly("a", "base")
  }

  @Test
  fun mutableInputsAreSnapshottedWithADisjointConstructorProp() {
    assertMutableInputIsSnapshotted(TreePropContainer().apply { put(baseProp, "base") })
  }

  @Test
  fun mutableInputsAreSnapshottedEvenWhenTheMergeAddsNoNewKeys() {
    assertMutableInputIsSnapshotted(null)
  }

  private fun assertMutableInputIsSnapshotted(base: TreePropContainer?) {
    val renderer = renderer(base)
    val root = Reader()
    val submitted = treeProps("a")
    val a = renderer.renderSync(root, constraints, submitted)

    submitted.put(rowProp, "b")
    val b = renderer.renderSync(root, constraints, submitted)

    assertThat(a.value()).isEqualTo("a")
    assertThat(b.value()).isEqualTo("b")
    assertThat(seen).containsExactly("a", "b")
  }

  @Test
  fun freshPropsInvalidateReconciliationWithAnUnreadPendingStateUpdate() {
    val renderer = renderer()
    lateinit var state: State<Int>
    val root = Reader(onState = { state = it })
    renderer.bindTo(LithoRenderTreeView(context))
    renderer.renderSyncWithCompatibilityChecks(root, constraints, treeProps("a"))
    state.update(1)
    assertThat(handler.queue).isNotEmpty()

    val b = renderer.renderSync(root, constraints, treeProps("b"))

    assertThat(seen).containsExactly("a", "b")
    assertThat(renderer.isLayoutFor(b, root, treeProps("b"))).isTrue()
    assertThat(renderer.renderSync(root, constraints, treeProps("b"))).isSameAs(b)
    assertThat(state.value).isEqualTo(1)
  }

  @Test
  fun keepingTheCommittedLayoutWithOmittedPropsRepostsWithoutAttachingOldEffects() {
    val renderer = renderer()
    val effects = mutableListOf<String>()
    val root = Reader(onAttach = { effects.add(it) })
    val a = renderer.renderSync(root, constraints, treeProps("a"))
    ShadowLooper.idleMainLooper()
    renderer.render(root, constraints, treeProps("b"))
    val posted = checkNotNull(handler.queue.peekFirst())
    val host = LithoRenderTreeView(context)
    renderer.bindTo(host)

    assertThat(renderer.isLayoutFor(a, root, null)).isFalse()
    assertThat(renderer.renderAsyncKeepingCommittedLayout(root, constraints)).isTrue()
    assertThat(host.layoutState).isSameAs(a)
    assertThat(effects).isEmpty()
    assertThat(handler.queue.peekFirst()).isNotNull().isNotSameAs(posted)

    handler.drain()
    ShadowLooper.idleMainLooper()
    assertThat(host.layoutState?.value()).isEqualTo("b")
    assertThat(effects).containsExactly("b")
  }

  @Test
  fun layoutSyncResolvesTheLatestRequestedPropsBeforeMeasuring() {
    val renderer = renderer()
    val root = Reader()
    renderer.renderSync(root, constraints, treeProps("a"))
    renderer.render(root, constraints, treeProps("b"))
    assertThat(handler.queue).isNotEmpty()

    val layout = renderer.layoutSync(constraints)

    assertThat(layout.value()).isEqualTo("b")
    assertThat(seen).containsExactly("a", "b")
    assertThat(renderer.currentLayoutState).isSameAs(layout)
  }

  @Test
  fun aQueuedRebindDoesNotAttachEffectsAfterItsPropsBecomeObsolete() {
    val renderer = renderer()
    val effects = mutableListOf<String>()
    val root = Reader(onAttach = { effects.add(it) })
    val host = LithoRenderTreeView(context)
    renderer.bindTo(host)
    renderer.renderSync(root, constraints, treeProps("a"))
    renderer.render(root, constraints, treeProps("b"))

    ShadowLooper.idleMainLooper()
    assertThat(effects).isEmpty()
    handler.drain()
    ShadowLooper.idleMainLooper()

    assertThat(host.layoutState?.value()).isEqualTo("b")
    assertThat(effects).containsExactly("b")
  }

  @Test
  fun aQueuedRebindDoesNotAttachTheEffectsOfAReplacedRoot() {
    val renderer = renderer()
    val effects = mutableListOf<String>()
    renderer.bindTo(LithoRenderTreeView(context))
    renderer.render(Reader(onAttach = { effects.add("A") }), constraints)
    handler.drain()

    renderer.renderAsyncKeepingCommittedLayout(Reader(onAttach = { effects.add("B") }), constraints)
    ShadowLooper.idleMainLooper()

    assertThat(effects).isEmpty()
  }

  @Test
  fun withoutScheduling_perCallTreePropsAreIgnored() {
    val renderer = renderer(scheduling = false)

    renderer.renderSync(Reader(), constraints, treeProps("a"))

    assertThat(seen).containsExactly("default")
  }

  @Test
  fun aDisplayOnlyLayoutDoesNotConsumeTheNextLayoutsEffectUpdate() {
    val renderer = renderer()
    lateinit var counter: State<Int>
    val observations = mutableListOf<Int>()
    val root =
        object : KComponent() {
          override fun ComponentScope.render(): Component {
            val state = useState { 0 }
            counter = state
            val prop = rowProp.value
            useEffect(Unit) {
              observations.add(state.value)
              null
            }
            return Row(style = Style.height((if (prop == "a") 10 else 20).px))
          }
        }
    renderer.bindTo(LithoRenderTreeView(context))
    renderer.renderSyncWithCompatibilityChecks(root, constraints, treeProps("a"))
    assertThat(observations).containsExactly(0)
    counter.update(1)
    handler.drain()
    assertThat(observations).containsExactly(0)

    assertThat(
        renderer.renderAsyncKeepingCommittedLayout(
            root,
            constraints,
            treeProps = treeProps("b"),
        ),
    )
        .isTrue()
    handler.drain()
    ShadowLooper.idleMainLooper()

    assertThat(observations).containsExactly(0, 1)
  }

  @Test
  fun baseEquivalentRequestPreservesDirtyEffectsOnAnOmittedPropsFallback() {
    val renderer = renderer(treeProps("base"))
    val observations = mutableListOf<Int>()
    lateinit var counter: State<Int>
    fun root(height: Int): Component =
        object : KComponent() {
          override fun ComponentScope.render(): Component {
            val state = useState { 0 }
            counter = state
            useEffect(Unit) {
              observations.add(state.value)
              null
            }
            return Row(style = Style.height(height.px))
          }
        }
    renderer.bindTo(LithoRenderTreeView(context))
    renderer.renderSyncWithCompatibilityChecks(root(10), constraints, treeProps("base"))
    assertThat(observations).containsExactly(0)
    counter.update(1)
    handler.drain()
    assertThat(observations).containsExactly(0)

    assertThat(renderer.renderAsyncKeepingCommittedLayout(root(20), constraints)).isTrue()
    handler.drain()
    ShadowLooper.idleMainLooper()

    assertThat(observations).containsExactly(0, 1)
  }

  @Test
  fun aLayoutWithObsoleteConstraintsDoesNotBindAfterABaseEquivalentRequest() {
    val renderer = renderer(treeProps("base"))
    val host = LithoRenderTreeView(context)
    renderer.bindTo(host)
    val entered = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val root =
        com.facebook.litho.layout.RenderWithConstraints {
          if (entered.count != 0L) {
            entered.countDown()
            check(resume.await(10, SECONDS))
          }
          Reader()
        }
    val change =
        FutureTask<Unit> {
          try {
            check(entered.await(10, SECONDS))
            renderer.layout(SizeConstraints.exact(120, 120))
          } finally {
            resume.countDown()
          }
        }
    Thread(change).start()
    renderer.renderSyncWithCompatibilityChecks(root, constraints, treeProps("base"))
    change.get(10, SECONDS)

    assertThat(renderer.currentLayoutState).isNull()
    assertThat(host.layoutState).isNull()
    handler.drain()
    ShadowLooper.idleMainLooper()
    assertThat(host.layoutState?.sizeConstraints).isEqualTo(SizeConstraints.exact(120, 120))
  }

  @Test
  fun reusingTheBaseLayoutRepostsItsSkippedEffectsAfterAnExplicitRequest() {
    val renderer = renderer(treeProps("base"))
    val observations = mutableListOf<String>()
    val root = Reader(onAttach = { observations.add(it) })
    val original = renderer.renderSync(root, constraints, TreePropContainer())
    ShadowLooper.idleMainLooper()
    val host = LithoRenderTreeView(context)
    renderer.bindTo(host)

    assertThat(renderer.renderAsyncKeepingCommittedLayout(Reader(), constraints)).isTrue()
    assertThat(host.layoutState).isSameAs(original)
    assertThat(observations).isEmpty()

    assertThat(renderer.renderSync(root, constraints)).isSameAs(original)
    ShadowLooper.idleMainLooper()
    assertThat(observations).containsExactly("base")
  }

  @Test
  fun rollbackCanRunADirtyEffectThatSynchronouslyRendersAgain() {
    val renderer = renderer()
    val host = LithoRenderTreeView(context)
    lateinit var counter: State<Int>
    val observations = mutableListOf<Int>()
    val root =
        object : KComponent() {
          override fun ComponentScope.render(): Component {
            val state = useState { 0 }
            counter = state
            val prop = rowProp.value
            useEffect(Unit) {
              val value = state.value
              observations.add(value)
              if (value == 1) {
                renderer.renderSyncWithCompatibilityChecks(Reader(), constraints, treeProps("c"))
              }
              null
            }
            return Row(style = Style.height((if (prop == "a") 10 else 20).px))
          }
        }
    renderer.bindTo(host)
    renderer.renderSyncWithCompatibilityChecks(root, constraints, treeProps("a"))
    counter.update(1)
    handler.drain()
    assertThat(
        renderer.renderAsyncKeepingCommittedLayout(
            root,
            constraints,
            treeProps = treeProps("b"),
        ),
    )
        .isTrue()
    assertThat(observations).containsExactly(0)

    assertThat(
        renderer.renderAsyncKeepingCommittedLayout(
            root,
            constraints,
            treeProps = treeProps("a"),
        ),
    )
        .isTrue()
    handler.drain()
    ShadowLooper.idleMainLooper()

    assertThat(observations).containsExactly(0, 1)
    assertThat(host.layoutState?.value()).isEqualTo("c")
  }

  @Test
  fun rollbackRepostsTheCommittedLayoutWhenItsOriginalRebindWasSkipped() {
    val renderer = renderer()
    val root = Reader()
    val host = LithoRenderTreeView(context)
    renderer.bindTo(host)
    val a = renderer.renderSync(root, constraints, treeProps("a"))
    renderer.render(root, constraints, treeProps("b"))
    ShadowLooper.idleMainLooper()
    assertThat(host.layoutState).isNull()

    renderer.render(root, constraints, treeProps("a"))
    handler.drain()
    ShadowLooper.idleMainLooper()

    assertThat(seen).containsExactly("a")
    assertThat(host.layoutState).isSameAs(a)
  }

  @Test
  fun releaseDropsPerCallPropsWithoutStoringTheLateSyncLayout() {
    val renderer = renderer()
    val a = renderer.renderSync(Reader(), constraints, treeProps("a"))
    assertThat(a.value()).isEqualTo("a")

    renderer.release()
    ShadowLooper.idleMainLooper()
    val late = renderer.renderSync(Reader(), constraints)

    assertThat(late.value()).isEqualTo("default")
    assertThat(seen).containsExactly("a", "default")
    assertThat(renderer.currentLayoutState).isNull()
  }

  @Test
  fun anInFlightResolveCannotCommitPropsFromBeforeARollback() {
    val renderer = renderer()
    val entered = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val root = Reader(
        onRender = { value ->
          if (value == "b") {
            entered.countDown()
            check(resume.await(10, SECONDS))
          }
        },
    )
    val a = renderer.renderSync(root, constraints, treeProps("a"))
    renderer.render(root, constraints, treeProps("b"))
    val task = FutureTask(checkNotNull(handler.queue.pollFirst()), Unit)
    Thread(task).start()
    try {
      check(entered.await(10, SECONDS))
      assertThat(renderer.renderSync(root, constraints, treeProps("a"))).isSameAs(a)
    } finally {
      resume.countDown()
      task.get(10, SECONDS)
    }

    handler.drain()

    assertThat(seen).containsExactly("a", "b")
    assertThat(renderer.currentLayoutState).isSameAs(a)
  }

  @Test
  fun returningToTheSamePropsDoesNotReviveAnOlderInFlightResolve() {
    val renderer = renderer()
    val entered = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val root = Reader(
        onRender = {
          if (entered.count != 0L) {
            entered.countDown()
            check(resume.await(10, SECONDS))
          }
        },
    )
    renderer.render(root, constraints, treeProps("a"))
    val task = FutureTask(checkNotNull(handler.queue.pollFirst()), Unit)
    Thread(task).start()
    try {
      check(entered.await(10, SECONDS))
      renderer.render(root, constraints, treeProps("b"))
      renderer.render(root, constraints, treeProps("a"))
      val latestResolve = checkNotNull(handler.queue.peekFirst())
      resume.countDown()
      task.get(10, SECONDS)
      // Execute the latest resolve last, so obsolete work cannot hide behind its commit.
      handler.queue.remove(latestResolve)
      handler.drain()
      assertThat(renderer.currentLayoutState).isNull()
      latestResolve.run()
      handler.drain()
    } finally {
      resume.countDown()
      task.get(10, SECONDS)
    }

    assertThat(seen).containsExactly("a", "a")
    assertThat(renderer.currentLayoutState?.value()).isEqualTo("a")
  }

  @Test
  fun aRejectedSynchronousLayoutCannotBindAfterReturningToEqualProps() {
    val renderer = renderer()
    val host = LithoRenderTreeView(context)
    val attaches = mutableListOf<String>()
    val measured = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val root =
        com.facebook.litho.layout.RenderWithConstraints {
          if (measured.count != 0L) {
            measured.countDown()
            check(resume.await(10, SECONDS))
          }
          Reader(onAttach = { attaches.add(it) })
        }
    val change =
        FutureTask<Unit> {
          try {
            check(measured.await(10, SECONDS))
            renderer.render(root, constraints, treeProps("b"))
            renderer.render(root, constraints, treeProps("a"))
          } finally {
            resume.countDown()
          }
        }
    renderer.bindTo(host)
    Thread(change).start()
    renderer.renderSyncWithCompatibilityChecks(root, constraints, treeProps("a"))
    change.get(10, SECONDS)

    assertThat(renderer.currentLayoutState).isNull()
    assertThat(host.layoutState).isNull()
    assertThat(attaches).isEmpty()
    handler.drain()
    ShadowLooper.idleMainLooper()
    assertThat(host.layoutState?.value()).isEqualTo("a")
    assertThat(attaches).containsExactly("a")
  }

  private class QueuedHandler : RunnableHandler, RunnableHandlerProvider {
    val queue = LinkedBlockingDeque<Runnable>()

    override fun getRunnableHandler(): RunnableHandler = this

    override fun isTracing(): Boolean = false

    override fun post(runnable: Runnable, tag: String) = queue.addLast(runnable)

    override fun postAtFront(runnable: Runnable, tag: String) = queue.addFirst(runnable)

    override fun remove(runnable: Runnable) {
      queue.remove(runnable)
    }

    fun drain() {
      repeat(10) { (queue.pollFirst() ?: return).run() }
      error("Render queue did not drain")
    }
  }
}
