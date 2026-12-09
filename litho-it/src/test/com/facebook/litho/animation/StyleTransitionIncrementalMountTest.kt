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

import android.graphics.Color
import android.graphics.Rect
import android.os.Looper.getMainLooper
import android.widget.FrameLayout
import com.facebook.litho.Component
import com.facebook.litho.ComponentHost
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.flexbox.border
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoAnimationTestRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.alpha
import com.facebook.litho.view.backgroundColor
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.PoolingPolicy
import com.facebook.rendercore.extensions.VisibilityChangeReason
import com.facebook.rendercore.ms
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class StyleTransitionIncrementalMountTest {
  @JvmField @Rule val litho = LithoTestRule()
  @JvmField @Rule val animation = LithoAnimationTestRule { shadowOf(getMainLooper()).idle() }

  @Test
  fun viewportUnmountReleasesCleanHostToAnotherTree() {
    assertRecycledHostStaysClean {
      lithoView.notifyVisibleBoundsChanged(
          Rect(0, 0, 100, 100),
          true,
          VisibilityChangeReason.SCROLL,
      )
    }
  }

  @Test
  fun layoutRemovalReleasesCleanHostToAnotherTree() {
    assertRecycledHostStaysClean { setRoot { Column { child(Row(style = square)) } } }
  }

  @Suppress("DEPRECATION")
  @Test
  fun fullUnmountPreservesCallerTranslationOnRootView() {
    val tree =
        litho.render(componentTree = pooledTree(), widthPx = 100, heightPx = 120) {
          Column(style = Style.transition { bounds = tween(duration = 1_000.ms) }) {
            child(Row(style = square))
          }
        }
    assertThat(tree.committedLayoutState?.rootStyleTransitionTarget).isNotNull()
    assertThat(animation.hasScheduledFrames()).isFalse()

    val view = tree.lithoView
    view.translationX = 19f
    view.translationY = 37f
    view.unmountAllItems()

    assertThat(view.translationX).isEqualTo(19f)
    assertThat(view.translationY).isEqualTo(37f)
  }

  private fun assertRecycledHostStaysClean(unmountHost: TestLithoView.() -> Unit) {
    val firstTree =
        litho.render(componentTree = pooledTree(), widthPx = 100, heightPx = 400) {
          MovingHost(top = 220)
        }
    firstTree.setRoot(MovingHost(top = 200))
    shadowOf(getMainLooper()).idle()
    animation.advanceBy(250.ms)

    val host = firstTree.findViewWithTag("moving-host")
    assertThat(host.translationY).isEqualTo(15f)
    unmountHost(firstTree)
    shadowOf(getMainLooper()).idle()
    assertThat(host.parent).isNull()
    assertThat(host.translationY).describedAs("host before pool reuse").isZero()

    val secondTree =
        litho.render(componentTree = pooledTree(), widthPx = 100, heightPx = 100) {
          Column { child(Row(style = square.viewTag("new-owner"))) }
        }
    val reusedHost = secondTree.findViewWithTag("new-owner")
    assertThat(reusedHost).isSameAs(host)
    assertThat(reusedHost.translationY).isZero()

    animation.advanceBy(50.ms)
    assertThat(reusedHost.translationY).isZero()
    animation.advanceBy(700.ms)
    assertThat(reusedHost.translationY).isZero()
  }

  @Test
  fun viewportRemountKeepsInFlightValuesAcrossOffscreenCommit() {
    val parent = FrameLayout(litho.context.androidContext).apply { layout(0, 0, 300, 300) }
    val tree =
        litho.createTestLithoView(componentTree = pooledTree(), widthPx = 300, heightPx = 300)
    val view = tree.lithoView
    parent.addView(view)
    tree.setRoot(BorderedHost(widthPx = 200, alpha = 1f, color = Color.RED))
    tree.attachToWindow().measure().layout()
    tree.setRoot(BorderedHost(widthPx = 100, alpha = 0f, color = Color.RED))
    shadowOf(getMainLooper()).idle()
    animation.advanceBy(250.ms)

    fun currentHost() = tree.findViewWithTag("bordered-host") as ComponentHost

    fun scrollTo(offset: Int) {
      view.translationY = -offset.toFloat()
      val visibleRect = Rect()
      check(view.getLocalVisibleRect(visibleRect))
      view.notifyVisibleBoundsChanged(visibleRect, true, VisibilityChangeReason.SCROLL)
    }

    val host = currentHost()
    assertAnimatedHost("before scroll", host, alpha = 0.75f, width = 175)
    scrollTo(110)
    assertThat(host.parent).describedAs("first viewport unmount").isNull()
    animation.advanceBy(100.ms)
    scrollTo(0)
    val remounted = currentHost()
    assertThat(remounted).describedAs("remount without a commit").isSameAs(host)
    assertAnimatedHost("remount without a commit", remounted, alpha = 0.65f, width = 165)

    animation.advanceBy(50.ms)
    assertAnimatedHost("next frame after first remount", remounted, alpha = 0.60f, width = 160)

    scrollTo(110)
    assertThat(remounted.parent).describedAs("second viewport unmount").isNull()
    tree.setRoot(BorderedHost(widthPx = 100, alpha = 0f, color = Color.BLUE))
    shadowOf(getMainLooper()).idle()
    assertThat(view.findViewWithTag<ComponentHost>("bordered-host"))
        .describedAs("host after offscreen commit")
        .isNull()
    animation.advanceBy(100.ms)
    scrollTo(0)
    assertAnimatedHost("remount after offscreen commit", currentHost(), alpha = 0.50f, width = 150)

    tree.setRoot(BorderedHost(widthPx = 100, alpha = 0f, color = Color.GREEN))
    shadowOf(getMainLooper()).idle()
    assertAnimatedHost("after mounted commit", currentHost(), alpha = 0.50f, width = 150)

    tree.setRoot(BorderedHost(widthPx = 120, alpha = 0f, color = Color.GREEN, animateWidth = false))
    shadowOf(getMainLooper()).idle()
    assertAnimatedHost("after dropping width animation", currentHost(), alpha = 0.50f, width = 120)

    scrollTo(110)
    tree.setRoot(BorderedHost(widthPx = 140, alpha = 1f, color = Color.GREEN))
    shadowOf(getMainLooper()).idle()
    assertThat(view.findViewWithTag<ComponentHost>("bordered-host"))
        .describedAs("host after offscreen retarget")
        .isNull()
    animation.advanceBy(250.ms)
    scrollTo(0)
    // Width had nothing running, so its timeline starts on its first frame; alpha carries its
    // clock.
    assertAnimatedHost(
        "remount after offscreen retarget",
        currentHost(),
        alpha = 0.625f,
        width = 120,
    )
    animation.advanceBy(250.ms)
    assertAnimatedHost("next frame after retarget", currentHost(), alpha = 0.75f, width = 125)
  }

  private fun assertAnimatedHost(phase: String, host: ComponentHost, alpha: Float, width: Int) {
    assertThat(host.alpha).describedAs("$phase: alpha").isEqualTo(alpha)
    assertThat(host.width).describedAs("$phase: host width").isEqualTo(width)
    val border = checkNotNull(host.linkedDrawablesForAnimation).single()
    assertThat(border.bounds.width()).describedAs("$phase: linked border width").isEqualTo(width)
  }

  private fun pooledTree(): ComponentTree =
      ComponentTree.create(litho.context)
          .componentsConfiguration(
              ComponentsConfiguration.defaultInstance.copy(
                  componentHostPoolingPolicy = PoolingPolicy.Default,
                  shouldAddHostViewForRootComponent = false,
              ),
          )
          .build()

  private class MovingHost(private val top: Int) : KComponent() {
    override fun ComponentScope.render(): Component = Column {
      child(Row(style = Style.width(100.px).height(top.px)))
      child(
          Row(
              style =
                  square.viewTag("moving-host").transition {
                    y = tween(duration = 1_000.ms, easing = Easing.Linear)
                  },
          ),
      )
    }
  }

  private class BorderedHost(
      private val widthPx: Int,
      private val alpha: Float,
      private val color: Int,
      private val animateWidth: Boolean = true,
  ) : KComponent() {
    override fun ComponentScope.render(): Component = Column {
      child(
          Row(
              style =
                  Style.width(widthPx.px)
                      .height(100.px)
                      .border(1.px, Color.GREEN)
                      .backgroundColor(color)
                      .viewTag("bordered-host")
                      .alpha(alpha)
                      .transition {
                        val spec = tween<Float>(duration = 1_000.ms, easing = Easing.Linear)
                        alpha = spec
                        width = if (animateWidth) spec else null
                      },
          ),
      )
      child(Row(style = Style.width(100.px).height(200.px)))
    }
  }

  private companion object {
    val square: Style = Style.width(100.px).height(100.px)
  }
}
