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

import android.os.Looper.getMainLooper
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.State
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoAnimationTestRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useState
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.ms
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

/**
 * A size spring that overshoots past zero lays out at zero. Yoga lays a negative size out as if it
 * were undeclared, so without the floor the host pops back to its natural size on every negative
 * swing. Each host has 50px of content, so that natural size differs from zero.
 */
@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class AnimatedSizeOvershootTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  @Rule @JvmField val animationRule = LithoAnimationTestRule { shadowOf(getMainLooper()).idle() }

  private var expanded: State<Boolean>? = null
  private var commits: State<Int>? = null

  @Test
  fun `a reflow height spring overshooting past zero never returns to full size`() {
    assertCollapsesWithoutPopping {
      ReflowHost()
    }
  }

  @Test
  fun `a reflow height spring held through a commit past zero never returns to full size`() {
    assertCollapsesWithoutPopping(commitEachFrame = true) {
      ReflowHost()
    }
  }

  @Test
  fun `an animated dimen height overshooting past zero never returns to full size`() {
    assertCollapsesWithoutPopping {
      DimenHost()
    }
  }

  /**
   * Collapses the host from 50px to 0 and checks its sibling never moves back down to 50. With
   * [commitEachFrame], an unrelated state update commits a layout after each frame, which holds the
   * host at its animated size instead of laying it out as the frame.
   */
  private fun assertCollapsesWithoutPopping(
      commitEachFrame: Boolean = false,
      root: () -> Component,
  ) {
    val testView = lithoTestRule.render { root() }
    shadowOf(getMainLooper()).idle()
    testView.measure().layout()
    fun siblingTop() = checkNotNull(testView.findViewWithTagOrNull(SIBLING_TAG)).top
    assertThat(siblingTop()).isEqualTo(50)

    checkNotNull(expanded).updateSync { false }
    shadowOf(getMainLooper()).idle()
    val tops = mutableListOf<Int>()
    repeat(120) {
      animationRule.advanceBy(16.ms)
      if (commitEachFrame) {
        checkNotNull(commits).updateSync { it + 1 }
        shadowOf(getMainLooper()).idle()
      }
      testView.measure().layout()
      tops.add(siblingTop())
    }
    val collapsed = tops.indexOf(0)
    assertThat(collapsed).isNotNegative()
    assertThat(tops.drop(collapsed)).allMatch { it < 50 }
    assertThat(tops.last()).isZero()
  }

  private inner class ReflowHost : KComponent() {
    override fun ComponentScope.render(): Component {
      val state = useState { true }.also { expanded = it }
      val commitCount = useState { 0 }.also { commits = it }
      return Column(style = Style.width(200.px).viewTag(commitCount.value)) {
        child(
            Column(
                style =
                    Style.width(200.px).height(if (state.value) 50.px else 0.px).transition {
                      bounds(spring(dampingRatio = DampingRatio.HighBouncy), reflow = true)
                    },
            ) {
              child(Content())
            },
        )
        child(Sibling())
      }
    }
  }

  private inner class DimenHost : KComponent() {
    override fun ComponentScope.render(): Component {
      val state = useState { true }.also { expanded = it }
      val height = useAnimatedDimen(
          if (state.value) 50.px else 0.px,
          spring(dampingRatio = DampingRatio.HighBouncy),
      )
      return Column(style = Style.width(200.px)) {
        child(Column(style = Style.width(200.px).height(height)) { child(Content()) })
        child(Sibling())
      }
    }
  }

  private fun Content(): Component = Row(style = Style.width(200.px).height(50.px))

  private fun Sibling(): Component =
      Row(style = Style.width(50.px).height(10.px).viewTag(SIBLING_TAG))

  private companion object {
    const val SIBLING_TAG = "sibling"
  }
}
