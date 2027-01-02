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
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.ms
import com.facebook.rendercore.px
import java.util.concurrent.CountDownLatch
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
  fun `a shrink whose spring overshoots past zero never returns to full size`() {
    fun container(visible: Boolean) = Column {
      child(
          AnimatedVisibility(
              visible = visible,
              exit = shrinkVertically(spring(dampingRatio = DampingRatio.HighBouncy)),
          ) {
            Marker()
          },
      )
      child(Row(style = Style.width(50.px).height(10.px).viewTag("sibling")))
    }

    val testView = lithoTestRule.render(widthPx = 300) { container(true) }
    fun siblingTop() = checkNotNull(testView.findViewWithTagOrNull("sibling")).top
    assertThat(siblingTop()).isEqualTo(50)

    testView.setRoot(container(false))
    val tops = mutableListOf<Int>()
    repeat(120) {
      animationRule.runNextFrame()
      tops.add(siblingTop())
    }
    val collapsed = tops.indexOf(0)
    assertThat(collapsed).isNotNegative()
    assertThat(tops.drop(collapsed)).allMatch { it < 50 }
    assertThat(tops.last()).isZero()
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

  @Test
  fun `initial enter animates from the enter values and reports once, in a single render`() {
    val settled = mutableListOf<Boolean>()
    var renders = 0
    val testView = lithoTestRule.render {
      initialEnter(visible = true, onSettled = { settled.add(it) }) { renders++ }
    }
    lithoTestRule.idle()
    // Mounted at the enter's initial values, before the first frame runs.
    assertThat(wrapperAlpha(testView)).isEqualTo(0f)
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(1f)
    assertThat(settled).isEmpty()
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isEqualTo(1f)
    assertThat(settled).containsExactly(true)
    assertThat(renders).isEqualTo(1)
  }

  @Test
  fun `initial enter without enter effects reports without motion`() {
    val settled = mutableListOf<Boolean>()
    lithoTestRule.render {
      initialEnter(visible = true, enter = EnterTransition.None, onSettled = { settled.add(it) })
    }
    lithoTestRule.idle()
    // Settlement delivery needs a frame; no motion runs.
    animationRule.runNextFrame()
    assertThat(animationRule.hasScheduledFrames()).isFalse()
    assertThat(settled).containsExactly(true)
  }

  @Test
  fun `initial enter does nothing for content hidden on the first mount`() {
    val settled = mutableListOf<Boolean>()
    val testView = lithoTestRule.render {
      initialEnter(visible = false, onSettled = { settled.add(it) })
    }
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNull()
    assertThat(settled).isEmpty()

    testView.setRoot(initialEnter(visible = true, onSettled = { settled.add(it) }))
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(1f)
    animationRule.advanceBy(500.ms)
    assertThat(settled).containsExactly(true)
  }

  @Test
  fun `initial enter set after mount has no effect`() {
    val testView = lithoTestRule.render {
      initialEnter(visible = true, animateInitialEnter = false)
    }
    lithoTestRule.idle()
    testView.setRoot(initialEnter(visible = true))
    lithoTestRule.idle()
    assertThat(wrapperAlpha(testView)).isEqualTo(1f)
    assertThat(animationRule.hasScheduledFrames()).isFalse()
  }

  @Test
  fun `hiding during the initial enter exits from the current value`() {
    val settled = mutableListOf<Boolean>()
    val testView = lithoTestRule.render {
      initialEnter(visible = true, onSettled = { settled.add(it) })
    }
    animationRule.advanceBy(500.ms)
    val midEnter = wrapperAlpha(testView)
    testView.setRoot(initialEnter(visible = false, onSettled = { settled.add(it) }))
    animationRule.advanceBy(100.ms)
    assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(midEnter)
    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idle()
    assertThat(testView.findComponent(Marker::class)).isNull()
    assertThat(settled).containsExactly(false)
  }

  @Test
  fun `initial enter expands from nothing`() {
    val testView = lithoTestRule.render {
      AnimatedVisibility(
          visible = true,
          enter = expandVertically(tween(1_000.ms, easing = Easing.Linear)),
          style = Style.viewTag(WRAPPER_TAG),
          animateInitialEnter = true,
      ) {
        Marker()
      }
    }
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
  fun `initial fade and size enter follow the first committed render`() {
    val enter = fadeIn(linearFade) + expandVertically(tween(1_000.ms, easing = Easing.Linear))
    for (visibleBeforeMount in listOf(false, true)) {
      val settled = mutableListOf<Boolean>()
      val testView = renderAfterResolves(
          initialEnter(visibleBeforeMount, animateInitialEnter = false, enter = enter),
          initialEnter(visible = true, enter = enter, onSettled = { settled.add(it) }),
      )
      assertThat(testView.lithoView.height).isZero()
      animationRule.advanceBy(500.ms)
      assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(1f)
      assertThat(testView.lithoView.height).isBetween(20, 30)
      assertThat(settled).isEmpty()
      animationRule.advanceBy(500.ms)
      assertThat(wrapperAlpha(testView)).isEqualTo(1f)
      assertThat(testView.lithoView.height).isEqualTo(50)
      assertThat(settled).containsExactly(true)

      testView.setRoot(initialEnter(visible = true, animateInitialEnter = false, enter = enter))
      lithoTestRule.idleAndLayout()
      assertThat(wrapperAlpha(testView)).isEqualTo(1f)
      assertThat(testView.lithoView.height).isEqualTo(50)
      assertThat(animationRule.hasScheduledFrames()).isFalse()
      testView.release()
    }
  }

  @Test
  fun `initial fade and size enter disabled before commit stay at rest`() {
    val enter = fadeIn(linearFade) + expandVertically(tween(1_000.ms, easing = Easing.Linear))
    val settled = mutableListOf<Boolean>()
    val testView = renderAfterResolves(
        initialEnter(visible = true, enter = enter),
        initialEnter(
            visible = true,
            animateInitialEnter = false,
            enter = enter,
            onSettled = { settled.add(it) },
        ),
    )
    assertThat(wrapperAlpha(testView)).isEqualTo(1f)
    assertThat(testView.lithoView.height).isEqualTo(50)
    assertThat(animationRule.hasScheduledFrames()).isFalse()
    animationRule.advanceBy(1_000.ms)
    assertThat(settled).isEmpty()

    testView.setRoot(initialEnter(visible = true, enter = enter))
    lithoTestRule.idleAndLayout()
    assertThat(wrapperAlpha(testView)).isEqualTo(1f)
    assertThat(testView.lithoView.height).isEqualTo(50)
    assertThat(animationRule.hasScheduledFrames()).isFalse()
  }

  @Test
  fun `equal-endpoint initial enter preserves keyframes and timing while paused`() {
    val specs = listOf(
        keyframes<Float>(1_000.ms) { 0.5f at 500.ms } to 0.5f,
        tween<Float>(duration = 1_000.ms) to 1f,
        tween<Float>(duration = 0.ms, delay = 1_000.ms) to 1f,
    )
    for ((spec, midpointAlpha) in specs) {
      val settled = mutableListOf<Boolean>()
      val playback = AnimationPlayback(false)
      val testView = lithoTestRule.render {
        initialEnter(
            visible = true,
            enter = fadeIn(spec, initialAlpha = 1f),
            onSettled = { settled.add(it) },
            playback = playback,
        )
      }
      lithoTestRule.idle()
      animationRule.advanceBy(2_000.ms)
      assertThat(wrapperAlpha(testView)).isEqualTo(1f)
      assertThat(settled).isEmpty()
      assertThat(animationRule.hasScheduledFrames()).isFalse()

      playback.play()
      animationRule.advanceBy(500.ms)
      assertThat(wrapperAlpha(testView)).isEqualTo(midpointAlpha)
      assertThat(settled).isEmpty()
      animationRule.advanceBy(500.ms)
      assertThat(wrapperAlpha(testView)).isEqualTo(1f)
      assertThat(settled).containsExactly(true)
      assertThat(animationRule.hasScheduledFrames()).isFalse()
      testView.release()
    }
  }

  @Test
  fun `initial fade promoted before attach starts when it mounts, even if a later layout disables it`() {
    for (laterAnimateInitialEnter in listOf(true, false)) {
      val settled = mutableListOf<Boolean>()
      val testView = renderAfterDetachedPromotion(
          initialEnter(visible = true),
          initialEnter(
              visible = true,
              animateInitialEnter = laterAnimateInitialEnter,
              onSettled = { settled.add(it) },
          ),
      ) {
        assertThat(settled).isEmpty()
      }
      assertThat(wrapperAlpha(testView)).isEqualTo(0f)
      animationRule.advanceBy(500.ms)
      assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(1f)
      animationRule.advanceBy(500.ms)
      assertThat(wrapperAlpha(testView)).isEqualTo(1f)
      assertThat(settled).containsExactly(true)
      testView.release()
    }
  }

  @Test
  fun `initial fade and expand promoted before attach start together when mounted`() {
    val enter = fadeIn(linearFade) + expandVertically(tween(1_000.ms, easing = Easing.Linear))
    val settled = mutableListOf<Boolean>()
    val testView = renderAfterDetachedPromotion(
        initialEnter(visible = true, enter = enter, onSettled = { settled.add(it) }),
    ) {
      assertThat(settled).isEmpty()
    }
    assertThat(testView.lithoView.height).isZero()
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(1f)
    assertThat(testView.lithoView.height).isBetween(20, 30)
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isEqualTo(1f)
    assertThat(testView.lithoView.height).isEqualTo(50)
    assertThat(settled).containsExactly(true)
  }

  @Test
  fun `initial enter hidden before mount is dropped without an exit`() {
    val settled = mutableListOf<Boolean>()
    val testView = renderAfterDetachedPromotion(
        initialEnter(visible = true),
        initialEnter(visible = false, onSettled = { settled.add(it) }),
    ) {
      assertThat(settled).containsExactly(false)
    }
    assertThat(testView.findComponent(Marker::class)).isNull()
    assertThat(animationRule.hasScheduledFrames()).isFalse()

    testView.setRoot(initialEnter(visible = true, onSettled = { settled.add(it) }))
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(1f)
    animationRule.advanceBy(500.ms)
    assertThat(settled).containsExactly(false, true)
  }

  @Test
  fun `initial enter that a later layout can't start settles before mount, then stays at rest`() {
    val cannotStart: List<(((Boolean) -> Unit)) -> Component> = listOf(
        { onSettled ->
          initialEnter(
              visible = true,
              enter = EnterTransition.None,
              exit = ExitTransition.None,
              onSettled = onSettled,
          )
        },
        { onSettled -> initialEnter(visible = true, hasContent = false, onSettled = onSettled) },
    )
    for (later in cannotStart) {
      val settled = mutableListOf<Boolean>()
      val testView = renderAfterDetachedPromotion(
          initialEnter(visible = true),
          later { settled.add(it) },
      ) {
        assertThat(settled).containsExactly(true)
      }
      assertThat(animationRule.hasScheduledFrames()).isFalse()

      testView.setRoot(initialEnter(visible = true, onSettled = { settled.add(it) }))
      lithoTestRule.idle()
      assertThat(wrapperAlpha(testView)).isEqualTo(1f)
      assertThat(animationRule.hasScheduledFrames()).isFalse()
      assertThat(settled).containsExactly(true)
      testView.release()
    }
  }

  @Test
  fun `visible first commit without content skips the initial enter`() {
    val enter = fadeIn(linearFade) + expandVertically(tween(1_000.ms, easing = Easing.Linear))
    val settled = mutableListOf<Boolean>()
    val testView = renderAfterDetachedPromotion(
        initialEnter(
            visible = true,
            enter = enter,
            hasContent = false,
            onSettled = { settled.add(it) },
        ),
        initialEnter(visible = true, enter = enter, onSettled = { settled.add(it) }),
    ) {
      assertThat(settled).containsExactly(true)
    }
    assertThat(wrapperAlpha(testView)).isEqualTo(1f)
    assertThat(testView.lithoView.height).isEqualTo(50)
    assertThat(animationRule.hasScheduledFrames()).isFalse()
    assertThat(settled).containsExactly(true)
  }

  /**
   * Lays out and promotes each of [roots] off the main thread while detached, then attaches the
   * last. Nothing may tick in between.
   */
  private fun renderAfterDetachedPromotion(
      vararg roots: Component,
      whileDetached: () -> Unit,
  ): TestLithoView {
    val tree = ComponentTree.create(lithoTestRule.context).build()
    for (root in roots) {
      resolveInBackground(tree, root)
      lithoTestRule.idle()
    }
    animationRule.advanceBy(2_000.ms)
    assertThat(animationRule.hasScheduledFrames()).isFalse()
    whileDetached()
    return lithoTestRule
        .render(componentTree = tree, widthPx = 100) { roots.last() }
        .also { lithoTestRule.idleAndLayout() }
  }

  @Test
  fun `initial fade survives a newer resolve that chose its binders before the first commit`() {
    val tree = ComponentTree.create(lithoTestRule.context).build()
    resolveInBackground(tree, initialEnter(visible = true))
    val renderingContent = CountDownLatch(1)
    val finishRender = CountDownLatch(1)
    val settled = mutableListOf<Boolean>()
    var renders = 0
    val newer = startResolveInBackground(
        tree,
        initialEnter(
            visible = true,
            animateInitialEnter = false,
            onSettled = { settled.add(it) },
            onContent = { renders++ },
            // Runs after the container's render chose its binders.
            onContentRender = {
              renderingContent.countDown()
              check(finishRender.await(10, TimeUnit.SECONDS))
            },
        ),
    )
    try {
      check(renderingContent.await(10, TimeUnit.SECONDS))
      // Promotes the first layout, committing its initial enter, while the newer resolve waits.
      lithoTestRule.idle()
      assertThat(tree.mainThreadLayoutState).isNotNull()
    } finally {
      finishRender.countDown()
    }
    newer.get(10, TimeUnit.SECONDS)
    lithoTestRule.idle()
    animationRule.advanceBy(2_000.ms)
    assertThat(animationRule.hasScheduledFrames()).isFalse()
    assertThat(settled).isEmpty()

    val testView = attach(tree)
    assertThat(wrapperAlpha(testView)).isEqualTo(0f)
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isGreaterThan(0f).isLessThan(1f)
    animationRule.advanceBy(500.ms)
    assertThat(wrapperAlpha(testView)).isEqualTo(1f)
    assertThat(settled).containsExactly(true)
    // The hold needs no re-render: the newer layout already carried the release binder.
    assertThat(renders).isEqualTo(1)
  }

  private fun resolveInBackground(tree: ComponentTree, root: Component) {
    startResolveInBackground(tree, root).get(10, TimeUnit.SECONDS)
  }

  private fun startResolveInBackground(tree: ComponentTree, root: Component): FutureTask<Unit> {
    val width = MeasureSpec.makeMeasureSpec(100, MeasureSpec.EXACTLY)
    val height = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
    val resolve = FutureTask { tree.setRootAndSizeSpecSync(root, width, height) }
    Thread(resolve).start()
    return resolve
  }

  /** Attaches [tree] as laid out, without setting a new root. */
  private fun attach(tree: ComponentTree): TestLithoView =
      lithoTestRule
          .createTestLithoView(componentTree = tree, widthPx = 100)
          .attachToWindow()
          .measure()
          .layout()

  private fun renderAfterResolves(vararg roots: Component): TestLithoView {
    val tree = ComponentTree.create(lithoTestRule.context).build()
    for (root in roots) resolveInBackground(tree, root)
    return lithoTestRule
        .render(componentTree = tree, widthPx = 100) { roots.last() }
        .also { lithoTestRule.idleAndLayout() }
  }

  private fun wrapperAlpha(testView: TestLithoView): Float =
      checkNotNull(testView.findViewWithTagOrNull(WRAPPER_TAG)).alpha

  private fun initialEnter(
      visible: Boolean,
      animateInitialEnter: Boolean = true,
      enter: EnterTransition = fadeIn(linearFade),
      exit: ExitTransition = fadeOut(linearFade),
      onSettled: ((Boolean) -> Unit)? = null,
      playback: AnimationPlayback? = null,
      hasContent: Boolean = true,
      onContent: () -> Unit = {},
      onContentRender: () -> Unit = {},
  ): Component = Column {
    child(
        AnimatedVisibility(
            visible = visible,
            enter = enter,
            exit = exit,
            style = Style.viewTag(WRAPPER_TAG),
            onSettled = onSettled,
            animateInitialEnter = animateInitialEnter,
            playback = playback,
        ) {
          onContent()
          if (hasContent) Marker(onContentRender) else null
        },
    )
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

  private class Marker(private val onRender: () -> Unit = {}) : KComponent() {
    override fun ComponentScope.render(): Component {
      onRender()
      return Row(style = Style.width(50.px).height(50.px))
    }
  }

  companion object {
    private const val WRAPPER_TAG = "avWrapper"
  }
}
