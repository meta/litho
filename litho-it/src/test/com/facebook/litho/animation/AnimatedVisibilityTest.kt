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

package com.facebook.litho.animation

import android.view.View.MeasureSpec
import com.facebook.litho.Component
import com.facebook.litho.ComponentHost
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoAnimationTestRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.ms
import com.facebook.rendercore.px
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

/** Tests for the public [AnimatedVisibility] container-owned enter/exit API. */
@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class AnimatedVisibilityTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  // Size effects resize the root, which the view traversal lays out and mounts.
  @Rule @JvmField val animationRule = LithoAnimationTestRule { lithoTestRule.idleAndLayout() }

  private val linearFade = tween<Float>(duration = 1_000.ms, easing = Easing.Linear)

  @Test
  fun visibleContent_isMounted() {
    val testView = lithoTestRule.render { wrapped(visible = true) }
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNotNull()
  }

  @Test
  fun exitWithAnimation_retainsContentUntilSettleThenUnmounts() {
    val testView = lithoTestRule.render { wrapped(visible = true) }
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNotNull()

    testView.setRoot(wrapped(visible = false))

    animationRule.advanceBy(500.ms)
    assertThat(testView.findComponent(Marker::class)).isNotNull()

    animationRule.advanceBy(500.ms)
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNull()
  }

  @Test
  fun exitNone_unmountsImmediately() {
    val testView = lithoTestRule.render { wrapped(visible = true, exit = ExitTransition.None) }
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNotNull()

    testView.setRoot(wrapped(visible = false, exit = ExitTransition.None))
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNull()
  }

  @Test
  fun reverseMidExit_neverUnmounts() {
    val testView = lithoTestRule.render { wrapped(visible = true) }
    lithoTestRule.idle()

    testView.setRoot(wrapped(visible = false))
    animationRule.advanceBy(500.ms)
    assertThat(testView.findComponent(Marker::class)).isNotNull()

    testView.setRoot(wrapped(visible = true))
    animationRule.advanceBy(2_000.ms)
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNotNull()
  }

  @Test
  fun rapidToggle_doesNotLeakOrDoubleUnmount() {
    val testView = lithoTestRule.render { wrapped(visible = true) }
    lithoTestRule.idle()

    testView.setRoot(wrapped(visible = false))
    testView.setRoot(wrapped(visible = true))
    animationRule.advanceBy(2_000.ms)
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNotNull()

    testView.setRoot(wrapped(visible = false))
    animationRule.advanceBy(2_000.ms)
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNull()
  }

  @Test
  fun fadeOut_appliesDecreasingAlpha() {
    val testView = lithoTestRule.render { wrapped(visible = true) }
    lithoTestRule.idle()
    assertThat(testView.findViewWithTagOrNull(WRAPPER_TAG)?.alpha).isEqualTo(1f)

    testView.setRoot(wrapped(visible = false))
    animationRule.advanceBy(500.ms)

    // Mid fade-out: the wrapper's alpha is partway between opaque and transparent.
    val alpha = testView.findViewWithTagOrNull(WRAPPER_TAG)?.alpha
    assertThat(alpha).isNotNull()
    assertThat(alpha!!).isGreaterThan(0f).isLessThan(1f)
  }

  @Test
  fun slideOnlyOnEnter_staysAtRestOnExit() {
    fun container(visible: Boolean) = AnimatedVisibility(
        visible = visible,
        enter = fadeIn(linearFade) + slideInVertically(tween(1_000.ms)) { 100 },
        exit = fadeOut(linearFade),
        style = Style.viewTag(WRAPPER_TAG),
    ) {
      Marker()
    }
    val testView = lithoTestRule.render { container(true) }
    lithoTestRule.idle()

    testView.setRoot(container(false))
    animationRule.advanceBy(500.ms)

    val wrapper = checkNotNull(testView.findViewWithTagOrNull(WRAPPER_TAG))
    assertThat(wrapper.alpha).isGreaterThan(0f).isLessThan(1f)
    assertThat(wrapper.translationY).isZero()
  }

  @Test
  fun slideOnEachSide_movesOnlyAlongThatSidesAxis() {
    fun container(visible: Boolean) = AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(tween(1_000.ms)) { 100 },
        exit = slideOutVertically(tween(1_000.ms)) { 100 },
        style = Style.viewTag(WRAPPER_TAG),
    ) {
      Marker()
    }
    val testView = lithoTestRule.render { container(false) }
    testView.setRoot(container(true))
    animationRule.advanceBy(500.ms)

    val wrapper = checkNotNull(testView.findViewWithTagOrNull(WRAPPER_TAG))
    assertThat(wrapper.translationX).isGreaterThan(0f)
    assertThat(wrapper.translationY).isZero()

    animationRule.advanceBy(1_000.ms)
    testView.setRoot(container(false))
    animationRule.advanceBy(500.ms)
    assertThat(wrapper.translationX).isZero()
    assertThat(wrapper.translationY).isGreaterThan(0f)
  }

  @Test
  fun `spring slide and size both settle before reporting and removing`() {
    val settled = mutableListOf<Boolean>()
    fun container(visible: Boolean) = AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally { 1080 } + expandIn(),
        exit = slideOutHorizontally { 1080 } + shrinkOut(),
        style = Style.viewTag(WRAPPER_TAG),
        onSettled = { settled.add(it) },
    ) {
      Marker()
    }
    val testView = lithoTestRule.render { container(false) }
    testView.setRoot(container(true))
    animationRule.advanceBy(100.ms)
    val wrapper = testView.findViewWithTagOrNull(WRAPPER_TAG) as ComponentHost
    assertThat(wrapper.translationX).isGreaterThan(0f)
    // The root's width is exact, so only its height can follow the size.
    assertThat(wrapper.height).isGreaterThan(0).isLessThan(50)
    assertThat(wrapper.clipsMountedContentToBounds).isTrue()
    assertThat(wrapper.clipBounds).isNull()
    assertThat(settled).isEmpty()
    animationRule.advanceBy(2_000.ms)
    assertThat(wrapper.translationX).isZero()
    assertThat(wrapper.height).isEqualTo(50)
    assertThat(settled).containsExactly(true)

    testView.setRoot(container(false))
    animationRule.advanceBy(100.ms)
    assertThat(testView.findComponent(Marker::class)).isNotNull()
    assertThat(settled).containsExactly(true)
    animationRule.advanceBy(2_000.ms)
    assertThat(testView.findComponent(Marker::class)).isNull()
    assertThat(settled).containsExactly(true, false)
  }

  @Test
  fun `a root container expands from nothing`() {
    fun container(visible: Boolean) = AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(1_000.ms, easing = Easing.Linear)),
        style = Style.viewTag(WRAPPER_TAG),
    ) {
      Marker()
    }
    val testView = lithoTestRule.render { container(false) }
    testView.setRoot(container(true))
    lithoTestRule.idleAndLayout()
    // Nothing is visible yet, but the entrance still mounts, which starts the animation.
    assertThat(testView.lithoView.height).isEqualTo(0)

    animationRule.advanceBy(500.ms)
    assertThat(testView.lithoView.height).isBetween(20, 30)
    animationRule.advanceBy(1_000.ms)
    assertThat(testView.lithoView.height).isEqualTo(50)
    assertThat(checkNotNull(testView.findViewWithTagOrNull(WRAPPER_TAG)).height).isEqualTo(50)
  }

  @Test
  fun `completed size entrance does not replay on detached remeasurement`() {
    val settled = mutableListOf<Boolean>()
    fun container(visible: Boolean) = Column {
      child(
          AnimatedVisibility(
              visible = visible,
              enter = expandVertically(tween(1_000.ms, easing = Easing.Linear)),
              exit = shrinkVertically(200.ms),
              onSettled = { settled.add(it) },
          ) {
            Marker()
          },
      )
      child(Row(style = Style.width(50.px).height(10.px).viewTag("sibling")))
    }

    val testView = lithoTestRule.render(widthPx = 300) { container(false) }
    fun siblingTop() = checkNotNull(testView.findViewWithTagOrNull("sibling")).top
    testView.setRoot(container(true))
    animationRule.advanceBy(1_500.ms)
    assertThat(siblingTop()).isEqualTo(50)

    val host = testView.lithoView
    val tree = testView.componentTree
    val width = MeasureSpec.makeMeasureSpec(320, MeasureSpec.EXACTLY)
    val height = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
    host.componentTree = null
    tree.setSizeSpec(width, height)
    lithoTestRule.idle()
    testView.setSizeSpecs(width, height)
    host.componentTree = tree
    lithoTestRule.idleAndLayout()
    assertThat(siblingTop()).isEqualTo(50)
    animationRule.advanceBy(100.ms)
    assertThat(siblingTop()).isEqualTo(50)
    assertThat(settled).containsExactly(true)

    testView.setRoot(container(false))
    animationRule.advanceBy(1_000.ms)
    assertThat(siblingTop()).isZero()
    testView.setRoot(container(true))
    animationRule.advanceBy(500.ms)
    assertThat(siblingTop()).isGreaterThan(0).isLessThan(50)
    animationRule.advanceBy(1_000.ms)
    assertThat(settled).containsExactly(true, false, true)
  }

  @Test
  fun `an empty mount reconciles an intervening container token change at the same size`() {
    val testView = renderWithSettledZeroHeightCapture()
    val layout = checkNotNull(testView.componentTree.mainThreadLayoutState)
    val captures = checkNotNull(layout.reflowCaptures)
    val key = buildList { captures.targetSizes.forEach { key, _ -> add(key) } }.single()
    val size = checkNotNull(captures.targetSizes[key])
    val spec = checkNotNull(layout.styleTransitionTargets.single().data.spec.container)
    val provider = checkNotNull(layout.resolveResult.context.lithoTree).reflowProvider

    // Stand in for another layout mounting a different token after this capture.
    provider.reconcileContainer(
        key,
        size,
        captures.contentOf(key),
        size,
        spec.copy(token = EnterExitState.AfterExit),
    )

    val host = testView.lithoView
    host.setMountStateDirty()
    host.mountComponentIfNeeded()

    assertThat(provider.reflowView.isAtRestFor(key, spec.token)).isTrue()
  }

  @Test
  fun `an empty remount does not recreate a released reflow store`() {
    val testView = renderWithSettledZeroHeightCapture()
    val tree = testView.componentTree
    val layout = checkNotNull(tree.mainThreadLayoutState)
    val provider = checkNotNull(layout.resolveResult.context.lithoTree).reflowProvider
    assertThat(provider.reflowView.isEmpty).isFalse()

    val host = testView.lithoView
    host.setComponentTree(null, true)
    assertThat(provider.reflowView.isEmpty).isTrue()
    host.componentTree = tree

    host.mountComponentIfNeeded()
    assertThat(provider.reflowView.isEmpty).isTrue()
  }

  // --- Helpers ---

  private fun renderWithSettledZeroHeightCapture() =
      lithoTestRule
          .render(widthPx = 300) {
            Column {
              child(
                  AnimatedVisibility(visible = true, enter = expandVertically()) {
                    Row(style = Style.width(50.px).height(0.px))
                  },
              )
            }
          }
          .also { testView ->
            lithoTestRule.idleAndLayout()
            val tree = testView.componentTree
            val width = MeasureSpec.makeMeasureSpec(320, MeasureSpec.EXACTLY)
            val height = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            tree.setSizeSpec(width, height)
            lithoTestRule.idle()
            testView.setSizeSpecs(width, height)
            val layout = checkNotNull(tree.mainThreadLayoutState)
            assertThat(checkNotNull(layout.reflowCaptures).hasUnsettledSize).isFalse()
            assertThat(testView.lithoView.height).isZero()
          }

  @Test
  fun `content hidden by the first committed render never mounts after a discarded visible resolve`() {
    val settled = mutableListOf<Boolean>()
    fun container(visible: Boolean): Component = Column {
      child(
          AnimatedVisibility(
              visible = visible,
              exit = ExitTransition.None,
              onSettled = { settled.add(it) },
          ) {
            Marker()
          },
      )
    }
    val tree = ComponentTree.create(lithoTestRule.context).build()
    val sizeSpec = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)
    val resolve = FutureTask {
      tree.setRootAndSizeSpecSync(container(visible = true), sizeSpec, sizeSpec)
    }
    Thread(resolve).start()
    resolve.get(10, TimeUnit.SECONDS)

    val testView = lithoTestRule.render(componentTree = tree) { container(visible = false) }
    assertThat(testView.findComponent(Marker::class)).isNull()
    lithoTestRule.idle()
    animationRule.advanceBy(1_000.ms)
    assertThat(testView.findComponent(Marker::class)).isNull()
    assertThat(settled).isEmpty()
  }

  private fun wrapped(visible: Boolean, exit: ExitTransition = fadeOut(linearFade)): Component =
      Column {
        child(
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(linearFade),
                exit = exit,
                style = Style.viewTag(WRAPPER_TAG),
            ) {
              Marker()
            },
        )
      }

  private class Marker : KComponent() {
    override fun ComponentScope.render(): Component = Row(style = Style.width(50.px).height(50.px))
  }

  companion object {
    private const val WRAPPER_TAG = "avWrapper"
  }
}
