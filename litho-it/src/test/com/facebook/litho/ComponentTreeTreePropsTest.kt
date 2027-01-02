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
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.facebook.litho.SizeSpec.EXACTLY
import com.facebook.litho.SizeSpec.makeSizeSpec
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.lifecycle.LifecycleOwnerTreeProp
import com.facebook.litho.testing.Whitebox
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.RunnableHandler
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLooper

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ComponentTreeTreePropsTest {

  private val prop = treePropOf<String?> { null }
  private val seen = mutableListOf<String?>()
  private val widthSpec = makeSizeSpec(100, EXACTLY)
  private val heightSpec = makeSizeSpec(100, EXACTLY)

  private inner class Reader : KComponent() {
    override fun ComponentScope.render(): Component {
      seen.add(prop.value)
      return Row()
    }
  }

  private var counter: State<Int>? = null

  private inner class Counter : KComponent() {
    override fun ComponentScope.render(): Component {
      val count = useState { 0 }
      counter = count
      seen.add(count.value.toString())
      return Row()
    }
  }

  private fun treeProps(value: String) = TreePropContainer().apply { put(prop, value) }

  private fun layoutLooper(): ShadowLooper =
      Shadow.extract(
          Whitebox.invokeMethod<Any>(ComponentTree::class.java, "getDefaultLayoutThreadLooper")
              as Looper,
      )

  /** The rest of a measure that read [root] and the tree's TreeProps before the last update. */
  private fun finishMeasureThatRead(
      tree: ComponentTree,
      root: Component,
      treeProps: TreePropContainer? = requestedTreeProps(tree),
      width: Int = widthSpec,
      output: Size? = null,
  ) = requestRender(tree, false, RenderSource.SET_SIZE_SPEC_SYNC, root, treeProps, width, output)

  private fun requestRender(
      tree: ComponentTree,
      isAsync: Boolean,
      source: Int,
      root: Component,
      treeProps: TreePropContainer?,
      width: Int = widthSpec,
      output: Size? = null,
  ) {
    ComponentTree::class
        .java
        .getDeclaredMethod(
            "requestRenderWithSplitFutures",
            Boolean::class.javaPrimitiveType,
            Size::class.java,
            Int::class.javaPrimitiveType,
            String::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Component::class.java,
            TreePropContainer::class.java,
        )
        .apply { isAccessible = true }
        .invoke(
            tree,
            isAsync,
            output,
            source,
            null,
            width,
            heightSpec,
            root,
            treeProps,
        )
  }

  private fun requestedTreeProps(tree: ComponentTree): TreePropContainer? =
      Whitebox.getInternalState(tree, "treePropContainer")

  private fun committedTreeProps(tree: ComponentTree): TreePropContainer? =
      Whitebox.getInternalState<LayoutState?>(tree, "committedLayoutState")
          ?.resolveResult
          ?.context
          ?.treePropContainer

  private fun newTree(
      context: ComponentContext,
      enableTreePropsRenderScheduling: Boolean = true,
      renderWithCurrentInputs: Boolean = false,
  ) =
      ComponentTree.create(context)
          .componentsConfiguration(
              ComponentsConfiguration.defaultInstance.copy(
                  enableTreePropsRenderScheduling = enableTreePropsRenderScheduling,
                  renderWithCurrentInputs = renderWithCurrentInputs,
              ),
          )
          .build()

  @Test
  fun setRoot_rendersAgain_whenOnlyTheTreePropsChange() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("b"))

    assertThat(seen).containsExactly("a", "b")
  }

  @Test
  fun setRoot_reusesTheLayout_whenTheTreePropsAreEqual() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))

    assertThat(seen).containsExactly("a")
  }

  @Test
  fun setRoot_withTheCommittedTreeProps_supersedesAPendingRequestForOthers() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()
    val layoutLooper: ShadowLooper =
        Shadow.extract(
            Whitebox.invokeMethod<Any>(ComponentTree::class.java, "getDefaultLayoutThreadLooper")
                as Looper,
        )

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    layoutLooper.pause()
    tree.setRootAndSizeSpecAsync(root, widthSpec, heightSpec, treeProps("b"))
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    layoutLooper.unPause()
    layoutLooper.runToEndOfTasks()

    val committed = Whitebox.getInternalState<LayoutState?>(tree, "committedLayoutState")
    assertThat(committed?.resolveResult?.context?.treePropContainer?.get(prop)).isEqualTo("a")
  }

  @Test
  fun setRoot_withoutTreeProps_doesNotReuseALayout_whileOtherTreePropsArePending() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()
    val layoutLooper: ShadowLooper =
        Shadow.extract(
            Whitebox.invokeMethod<Any>(ComponentTree::class.java, "getDefaultLayoutThreadLooper")
                as Looper,
        )

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    layoutLooper.pause()
    tree.setRootAndSizeSpecAsync(root, widthSpec, heightSpec, treeProps("b"))
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec)

    assertThat(seen.last()).isEqualTo("b")
    layoutLooper.unPause()
  }

  @Test
  fun setRoot_withoutTreeProps_reusesTheLayout_whenNoneWereEverPassed() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec)
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec)

    assertThat(seen).hasSize(1)
  }

  @Test
  fun aMeasureThatReadTheOldRoot_doesNotCancelAConcurrentSetRootAsync() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()
    val newRoot = Reader()
    val layoutLooper = layoutLooper()

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    layoutLooper.pause()
    val captured = requestedTreeProps(tree)
    tree.setRootAsync(newRoot)
    finishMeasureThatRead(tree, root, captured)
    layoutLooper.unPause()
    layoutLooper.runToEndOfTasks()

    val committed = Whitebox.getInternalState<LayoutState?>(tree, "committedLayoutState")
    assertThat(committed?.resolveResult?.component).isSameAs(newRoot)
  }

  @Test
  fun aMeasureThatReadTheOldRoot_doesNotCancelAConcurrentStateUpdate() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Counter()
    val layoutLooper = layoutLooper()

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    layoutLooper.pause()
    val captured = requestedTreeProps(tree)
    checkNotNull(counter).update(1)
    ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
    finishMeasureThatRead(tree, root, captured)
    layoutLooper.unPause()
    layoutLooper.runToEndOfTasks()

    assertThat(seen.last()).isEqualTo("1")
  }

  @Test
  fun setRoot_reusesTheLayout_whenOnlyTheTreePropsChange_withSchedulingOff() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context, enableTreePropsRenderScheduling = false)
    val root = Reader()

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("b"))

    assertThat(seen).containsExactly("a")
  }

  @Test
  fun aStaleSizeRequestThatNeedsResolve_doesNotCancelNewerTreeProps() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()
    val looper = layoutLooper()
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    looper.pause()
    try {
      tree.setRootAndSizeSpecAsync(root, widthSpec, heightSpec, treeProps("b"))
      val captured = requestedTreeProps(tree)
      assertThat(captured?.get(prop)).isEqualTo("b")
      assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("a")
      tree.setRootAndSizeSpecAsync(root, widthSpec, heightSpec, treeProps("c"))
      finishMeasureThatRead(tree, root, captured)
    } finally {
      looper.unPause()
      looper.runToEndOfTasks()
    }
    assertThat(requestedTreeProps(tree)?.get(prop)).isEqualTo("c")
    assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("c")
  }

  @Test
  fun aStaleSizeRequest_doesNotCancelTheResolveRestoringTreePropsAtTheCurrentSize() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context)
    val root = Reader()
    val looper = layoutLooper()
    val intermediateWidthSpec = makeSizeSpec(105, EXACTLY)
    val finalWidthSpec = makeSizeSpec(110, EXACTLY)
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    looper.pause()
    try {
      tree.setRootAndSizeSpecSync(root, intermediateWidthSpec, heightSpec, null, treeProps("b"))
      assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("b")
      tree.setRootAndSizeSpecAsync(root, finalWidthSpec, heightSpec, treeProps("a"))
      // Matches the value requested now, but not the size captured by the newer request.
      finishMeasureThatRead(tree, root, requestedTreeProps(tree), intermediateWidthSpec)
    } finally {
      looper.unPause()
      looper.runToEndOfTasks()
    }
    assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("a")
    assertThat(tree.getCommittedLayoutState()?.width).isEqualTo(110)
  }

  @Test
  fun anInFlightResolve_cannotReplaceAnExplicitRestoreToCommittedTreeProps() {
    assertInFlightResolveCannotReplaceRestore(renderWithCurrentInputs = false)
  }

  @Test
  fun anInFlightResolve_cannotReplaceAnExplicitRestoreAfterReadingCurrentInputs() {
    assertInFlightResolveCannotReplaceRestore(renderWithCurrentInputs = true)
  }

  private fun assertInFlightResolveCannotReplaceRestore(renderWithCurrentInputs: Boolean) {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context, renderWithCurrentInputs = renderWithCurrentInputs)
    val root = Reader()
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    val captured = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val pauseOnce = AtomicBoolean(true)
    tree.setFutureExecutionListener(
        object : TreeFuture.FutureExecutionListener {
          override fun onPreExecution(
              version: Int,
              futureExecutionType: TreeFuture.FutureExecutionType,
              attribution: String,
          ) {
            if (
                attribution == ResolveTreeFuture.DESCRIPTION && pauseOnce.compareAndSet(true, false)
            ) {
              captured.countDown()
              check(resume.await(10, TimeUnit.SECONDS))
            }
          }

          override fun onPostExecution(version: Int, released: Boolean, attribution: String) = Unit
        },
    )
    val inFlight = FutureTask {
      tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("b"))
    }
    Thread(inFlight, "ComponentTreeTreePropsTest-resolve").start()
    try {
      assertThat(captured.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(requestedTreeProps(tree)?.get(prop)).isEqualTo("b")
      assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("a")
      tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    } finally {
      resume.countDown()
      try {
        inFlight.get(12, TimeUnit.SECONDS)
      } finally {
        tree.setFutureExecutionListener(null)
      }
    }
    assertThat(requestedTreeProps(tree)?.get(prop)).isEqualTo("a")
    assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("a")
  }

  @Test
  fun inlineLayoutHandler_doesNotRunUnderTheTreeMonitor() {
    val c = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(c)
    val handler =
        object : RunnableHandler {
          override fun isTracing(): Boolean = false

          override fun post(runnable: Runnable, tag: String) {
            assertThat(Thread.holdsLock(tree)).isFalse()
            runnable.run()
          }

          override fun postAtFront(runnable: Runnable, tag: String) = post(runnable, tag)

          override fun remove(runnable: Runnable) {
            assertThat(Thread.holdsLock(tree)).isFalse()
          }
        }
    tree.updateLayoutThreadHandler(handler)
    val root = Reader()
    tree.setRootAndSizeSpecAsync(root, widthSpec, heightSpec, treeProps("a"))
    assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("a")

    tree.setSizeSpecAsync(makeSizeSpec(110, EXACTLY), heightSpec)
    assertThat(tree.getCommittedLayoutState()?.width).isEqualTo(110)
  }

  @Test
  fun anAsyncRequestWaitingOnAnEquivalentRunningResolve_doesNotRepostIt() {
    val c = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(c)
    val posts = AtomicInteger()
    val handler =
        object : RunnableHandler {
          override fun isTracing(): Boolean = false

          override fun post(runnable: Runnable, tag: String) {
            posts.incrementAndGet()
            runnable.run()
          }

          override fun postAtFront(runnable: Runnable, tag: String) = post(runnable, tag)

          override fun remove(runnable: Runnable) = Unit
        }
    tree.updateLayoutThreadHandler(handler)
    val blockOnce = AtomicBoolean(false)
    val rendering = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val root =
        object : KComponent() {
          override fun ComponentScope.render(): Component {
            if (blockOnce.compareAndSet(true, false)) {
              rendering.countDown()
              check(resume.await(10, TimeUnit.SECONDS))
            }
            seen.add(prop.value)
            return EmptyComponent()
          }
        }
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    blockOnce.set(true)
    val running = FutureTask {
      tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("b"))
    }
    Thread(running, "ComponentTreeTreePropsTest-running").start()
    try {
      assertThat(rendering.await(5, TimeUnit.SECONDS)).isTrue()
      val requested = requestedTreeProps(tree)
      val postsBefore = posts.get()
      val waiting = FutureTask {
        requestRender(tree, true, RenderSource.SET_ROOT_ASYNC, root, requested)
      }
      Thread(waiting, "ComponentTreeTreePropsTest-waiting").start()
      waiting.get(5, TimeUnit.SECONDS)
      assertThat(posts.get() - postsBefore).isEqualTo(1)
    } finally {
      resume.countDown()
      running.get(12, TimeUnit.SECONDS)
    }
    assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("b")
  }

  @Test
  fun aStaleSizeRequestWithOutput_preservesTheCurrentLayoutWhenCurrentInputsAreEnabled() {
    val c = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(c, renderWithCurrentInputs = true)
    val root = Reader()
    val looper = layoutLooper()
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    val currentWidth = makeSizeSpec(110, EXACTLY)
    val staleWidth = makeSizeSpec(105, EXACTLY)
    val output = Size()
    looper.pause()
    try {
      val props = requestedTreeProps(tree)
      tree.setSizeSpecAsync(currentWidth, heightSpec)
      finishMeasureThatRead(tree, root, props, staleWidth, output)
      assertThat(output.width).isEqualTo(105)
    } finally {
      looper.unPause()
      looper.runToEndOfTasks()
    }
    assertThat(tree.getCommittedLayoutState()?.width).isEqualTo(110)
  }

  @Test
  fun releaseRemovesPendingWorkFromItsOriginalHandlerOutsideTheTreeMonitor() {
    val c = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(c)
    val queued = mutableListOf<Runnable>()
    val handler =
        object : RunnableHandler {
          override fun isTracing(): Boolean = false

          override fun post(runnable: Runnable, tag: String) {
            queued.add(runnable)
          }

          override fun postAtFront(runnable: Runnable, tag: String) = post(runnable, tag)

          override fun remove(runnable: Runnable) {
            assertThat(Thread.holdsLock(tree)).isFalse()
            queued.remove(runnable)
          }
        }
    tree.updateLayoutThreadHandler(handler)
    tree.setRootAndSizeSpecAsync(Reader(), widthSpec, heightSpec, treeProps("a"))
    val pending = queued.single()
    tree.updateLayoutThreadHandler(null)
    tree.release()
    assertThat(queued).isEmpty()
    pending.run()
    assertThat(seen).isEmpty()
  }

  @Test
  fun aLateResolve_returnsItsOwnSizeButLaysOutAtTheCurrentSize() {
    val c = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(c)
    val root = Reader()
    val looper = layoutLooper()
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, treeProps("a"))
    val staleWidth = makeSizeSpec(105, EXACTLY)
    val currentWidth = makeSizeSpec(110, EXACTLY)
    val staleOutput = Size()
    val layoutStarted = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val pauseOnce = AtomicBoolean(true)
    looper.pause()
    tree.setRootAndSizeSpecAsync(root, currentWidth, heightSpec, treeProps("b"))
    val captured = requestedTreeProps(tree)
    tree.setFutureExecutionListener(
        object : TreeFuture.FutureExecutionListener {
          override fun onPreExecution(
              version: Int,
              futureExecutionType: TreeFuture.FutureExecutionType,
              attribution: String,
          ) {
            if (
                attribution == LayoutTreeFuture.DESCRIPTION && pauseOnce.compareAndSet(true, false)
            ) {
              layoutStarted.countDown()
              check(resume.await(10, TimeUnit.SECONDS))
            }
          }

          override fun onPostExecution(version: Int, released: Boolean, attribution: String) = Unit
        },
    )
    val worker = FutureTask {
      looper.unPause()
      looper.runToEndOfTasks()
    }
    Thread(worker, "ComponentTreeTreePropsTest-layout").start()
    try {
      assertThat(layoutStarted.await(5, TimeUnit.SECONDS)).isTrue()
      // Resume at doResolve, after the old size request already chose to resolve rather than reuse.
      ComponentTree::class
          .java
          .getDeclaredMethod(
              "doResolve",
              Size::class.java,
              Int::class.javaPrimitiveType,
              String::class.java,
              Component::class.java,
              TreePropContainer::class.java,
              Int::class.javaPrimitiveType,
              Int::class.javaPrimitiveType,
          )
          .apply { isAccessible = true }
          .invoke(
              tree,
              staleOutput,
              RenderSource.SET_SIZE_SPEC_SYNC,
              null,
              root,
              captured,
              staleWidth,
              heightSpec,
          )
      assertThat(staleOutput.width).isEqualTo(105)
    } finally {
      resume.countDown()
      try {
        worker.get(12, TimeUnit.SECONDS)
      } finally {
        tree.setFutureExecutionListener(null)
      }
    }
    assertThat(committedTreeProps(tree)?.get(prop)).isEqualTo("b")
    assertThat(tree.getCommittedLayoutState()?.width).isEqualTo(110)
  }

  /** A TreeProp value that reports each `equals` call. */
  private class Tracked(private val name: String, private val onEquals: () -> Unit) {
    override fun equals(other: Any?): Boolean {
      onEquals()
      return other is Tracked && other.name == name
    }

    override fun hashCode(): Int = name.hashCode()
  }

  @Test
  fun withSchedulingOff_theResolveReuseCheck_comparesTreePropsOutsideTheTreeMonitor() {
    val context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
    val tree = newTree(context, enableTreePropsRenderScheduling = false)
    val root = Reader()
    val tracked = treePropOf<Tracked?> { null }
    val heldTreeMonitor = mutableListOf<Boolean>()
    fun request(name: String) =
        TreePropContainer().apply {
          put(tracked, Tracked(name) { heldTreeMonitor.add(Thread.holdsLock(tree)) })
        }
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, request("a"))
    heldTreeMonitor.clear()

    tree.setRootAndSizeSpecSync(root, makeSizeSpec(110, EXACTLY), heightSpec, null, request("b"))

    assertThat(heldTreeMonitor).contains(false)
  }

  private class TestOwner : LifecycleOwner {
    override val lifecycle: Lifecycle = LifecycleRegistry(this)
  }

  @Test
  fun explicitlySetLifecycleOwner_survivesEmptyTreeProps() {
    val inheritedOwner = TestOwner()
    val explicitOwner = TestOwner()
    val context = ComponentContext(
        ApplicationProvider.getApplicationContext<Context>(),
        treePropContainer =
            TreePropContainer().apply { put(LifecycleOwnerTreeProp, inheritedOwner) },
    )
    val tree = newTree(context)
    val root = Reader()
    tree.setLifecycleOwnerTreeProp(explicitOwner)
    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec)
    assertThat(committedTreeProps(tree)?.get(LifecycleOwnerTreeProp)).isSameAs(explicitOwner)

    tree.setRootAndSizeSpecSync(root, widthSpec, heightSpec, null, TreePropContainer())
    assertThat(committedTreeProps(tree)?.get(LifecycleOwnerTreeProp)).isSameAs(explicitOwner)
  }
}
