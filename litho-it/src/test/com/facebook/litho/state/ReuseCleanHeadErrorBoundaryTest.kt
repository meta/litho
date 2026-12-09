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

package com.facebook.litho.state

import com.facebook.litho.Component
import com.facebook.litho.ComponentContext
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.ComponentUtils
import com.facebook.litho.ErrorEventHandler
import com.facebook.litho.KComponent
import com.facebook.litho.LithoConfiguration
import com.facebook.litho.LithoTree
import com.facebook.litho.NestedLithoTree
import com.facebook.litho.NestedLithoTreeLifecycleProvider
import com.facebook.litho.NestedMountedViewReference
import com.facebook.litho.NestedStateUpdater
import com.facebook.litho.RenderUnitIdGenerator
import com.facebook.litho.State
import com.facebook.litho.TreeState
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useErrorBoundary
import com.facebook.litho.useState
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

/**
 * A state update makes `Dirty` render a crashing child below the clean heads `Outer` and `Inner`,
 * which share its LithoNode. Each scenario runs with
 * [ComponentsConfiguration.reuseCleanHeadComponents] off (full rebuild) and on (rebuild below the
 * clean heads) and expects the same error routing.
 */
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ReuseCleanHeadErrorBoundaryTest {
  @get:Rule val lithoTestRule = LithoTestRule()

  private enum class Boundary {
    NONE,
    HANDLES,
    RERAISES,
  }

  private data class Outcome(
      val innerErrors: List<String?>,
      val outerErrors: List<String?>,
      val rootErrors: List<String?>,
      val thrown: String?,
      val nodeIsNull: Boolean?,
  )

  @Test
  fun `an unhandled error reaches the tree's error handler once`() {
    val outcome =
        assertSameAsFullRebuild(inner = Boundary.NONE, outer = false, rootRethrows = false)
    assertThat(outcome).isEqualTo(Outcome(listOf(), listOf(), listOf("crash"), null, true))
  }

  @Test
  fun `an error the tree's error handler re-raises is thrown out of the resolve`() {
    val outcome = assertSameAsFullRebuild(inner = Boundary.NONE, outer = false, rootRethrows = true)
    assertThat(outcome.thrown).isEqualTo("crash")
    assertThat(outcome.rootErrors).isNotEmpty.containsOnly("crash")
  }

  @Test
  fun `an error below a clean outer boundary is dispatched to it once`() {
    val outcome = assertSameAsFullRebuild(inner = Boundary.NONE, outer = true, rootRethrows = true)
    assertThat(outcome).isEqualTo(Outcome(listOf(), listOf("crash"), listOf(), null, true))
  }

  @Test
  fun `an error handled by a clean inner boundary is dispatched once`() {
    val outcome =
        assertSameAsFullRebuild(inner = Boundary.HANDLES, outer = true, rootRethrows = true)
    assertThat(outcome).isEqualTo(Outcome(listOf("crash"), listOf(), listOf(), null, true))
  }

  @Test
  fun `an error re-raised by a clean inner boundary reaches the clean outer boundary once`() {
    val outcome =
        assertSameAsFullRebuild(inner = Boundary.RERAISES, outer = true, rootRethrows = true)
    assertThat(outcome).isEqualTo(Outcome(listOf("crash"), listOf("crash"), listOf(), null, true))
  }

  @Test
  fun `an error re-raised by a clean inner boundary reaches the tree's error handler once`() {
    val outcome =
        assertSameAsFullRebuild(inner = Boundary.RERAISES, outer = false, rootRethrows = false)
    assertThat(outcome).isEqualTo(Outcome(listOf("crash"), listOf(), listOf("crash"), null, true))
  }

  @Test
  fun `a handled error keeps the clean heads' state with reuse disabled`() =
      assertHandledErrorKeepsCleanHeadState(reuse = false)

  @Test
  fun `a handled error keeps the clean heads' state with reuse enabled`() =
      assertHandledErrorKeepsCleanHeadState(reuse = true)

  private fun assertSameAsFullRebuild(
      inner: Boundary,
      outer: Boolean,
      rootRethrows: Boolean,
  ): Outcome {
    val fullRebuild = crashBelowCleanHeads(false, inner, outer, rootRethrows)
    val cleanHeadRebuild = crashBelowCleanHeads(true, inner, outer, rootRethrows)
    assertThat(fullRebuild.second).isEqualTo(2)
    assertThat(cleanHeadRebuild.second).isEqualTo(1)
    assertThat(cleanHeadRebuild.first).isEqualTo(fullRebuild.first)
    return cleanHeadRebuild.first
  }

  /** Returns the outcome of the crashing resolve and how many times `Outer` rendered. */
  private fun crashBelowCleanHeads(
      reuse: Boolean,
      inner: Boundary,
      outer: Boolean,
      rootRethrows: Boolean,
  ): Pair<Outcome, Int> {
    val innerErrors = mutableListOf<String?>()
    val outerErrors = mutableListOf<String?>()
    val rootErrors = mutableListOf<String?>()
    var outerRenders = 0
    lateinit var label: State<String>

    class Crasher : KComponent() {
      override fun ComponentScope.render(): Component = throw RuntimeException("crash")
    }
    class Dirty : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "ok" }
        return if (label.value == "crash") Crasher() else Text(label.value)
      }
    }
    class InnerBoundary : KComponent() {
      override fun ComponentScope.render(): Component {
        useErrorBoundary { e ->
          innerErrors.add(e.rootMessage())
          if (inner == Boundary.RERAISES) {
            ComponentUtils.raise(context, e)
          }
        }
        return Dirty()
      }
    }
    class Inner : KComponent() {
      override fun ComponentScope.render(): Component =
          if (inner == Boundary.NONE) Dirty() else InnerBoundary()
    }
    class OuterBoundary : KComponent() {
      override fun ComponentScope.render(): Component {
        outerRenders++
        useErrorBoundary { e -> outerErrors.add(e.rootMessage()) }
        return Inner()
      }
    }
    class Outer : KComponent() {
      override fun ComponentScope.render(): Component {
        outerRenders++
        return Inner()
      }
    }

    val rootHandler =
        object : ErrorEventHandler() {
          override fun onError(cc: ComponentContext, e: Exception): Component? {
            rootErrors.add(e.rootMessage())
            if (rootRethrows) {
              ComponentUtils.rethrow(e)
            }
            return null
          }
        }
    val root: Component = if (outer) OuterBoundary() else Outer()
    val id = LithoTree.generateComponentTreeId()
    val committed = TreeState()
    val updater =
        NestedStateUpdater(id, { committed }) { update ->
          NestedLithoTree.run { committed.enqueue(update) }
        }
    val tree =
        NestedLithoTree.createLithoTree(
            id,
            updater,
            NestedMountedViewReference(),
            { error("Unexpected error component") },
            NestedLithoTreeLifecycleProvider(),
        )
    val context =
        NestedLithoTree.createComponentContext(
            lithoTestRule.context.androidContext,
            null,
            LithoConfiguration(
                lithoTestRule.context.androidContext,
                ComponentsConfiguration.defaultInstance.copy(
                    reuseCleanHeadComponents = reuse,
                    errorEventHandler = rootHandler,
                ),
                RenderUnitIdGenerator(id),
            ),
            tree,
        )
    val before = NestedLithoTree.resolve(id, context, root, null, TreeState(committed), null, 0)
    committed.commitResolveState(before.treeState)
    assertThat(outerRenders).isEqualTo(1)

    label.update("crash")
    var thrown: String? = null
    var nodeIsNull: Boolean? = null
    try {
      val after = NestedLithoTree.resolve(id, context, root, null, TreeState(committed), before, 1)
      nodeIsNull = after.node == null
    } catch (e: Exception) {
      thrown = e.rootMessage()
    }
    return Outcome(innerErrors, outerErrors, rootErrors, thrown, nodeIsNull) to outerRenders
  }

  private fun assertHandledErrorKeepsCleanHeadState(reuse: Boolean) {
    lateinit var label: State<String>
    val outerTokens = mutableListOf<Any>()
    val innerErrors = mutableListOf<String?>()

    class Crasher : KComponent() {
      override fun ComponentScope.render(): Component = throw RuntimeException("crash")
    }
    class Dirty : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "ok" }
        return if (label.value == "crash") Crasher() else Text(label.value)
      }
    }
    class InnerBoundary : KComponent() {
      override fun ComponentScope.render(): Component {
        useErrorBoundary { e -> innerErrors.add(e.rootMessage()) }
        return Dirty()
      }
    }
    class Outer : KComponent() {
      override fun ComponentScope.render(): Component {
        val token = useState { Any() }
        outerTokens.add(token.value)
        return InnerBoundary()
      }
    }

    val componentTree =
        ComponentTree.create(lithoTestRule.context)
            .componentsConfiguration(
                lithoTestRule.context.lithoConfiguration.componentsConfig.copy(
                    reuseCleanHeadComponents = reuse,
                ),
            )
            .build()
    val testLithoView = lithoTestRule.render(componentTree = componentTree) { Outer() }
    lithoTestRule.act(testLithoView) { label.update("crash") }
    lithoTestRule.act(testLithoView) { label.update("ok") }

    assertThat(innerErrors).containsExactly("crash")
    assertThat(testLithoView.findViewWithTextOrNull("ok")).isNotNull
    assertThat(outerTokens).hasSizeGreaterThanOrEqualTo(2)
    assertThat(outerTokens.toSet()).hasSize(1)
  }

  private fun Throwable.rootMessage(): String? = generateSequence(this) { it.cause }.last().message
}
