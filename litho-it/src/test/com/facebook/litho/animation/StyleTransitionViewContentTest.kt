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
import android.view.View
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.LithoPrimitive
import com.facebook.litho.PrimitiveComponent
import com.facebook.litho.PrimitiveComponentScope
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoAnimationTestRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.ms
import com.facebook.rendercore.primitives.FixedSizeLayoutBehavior
import com.facebook.rendercore.primitives.MountBehavior
import com.facebook.rendercore.primitives.ViewAllocator
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode

/** `Style.transition` on a component that mounts its own view, so it has no host view. */
@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class StyleTransitionViewContentTest {

  @JvmField @Rule val lithoTestRule = LithoTestRule()

  @JvmField @Rule val animationRule = LithoAnimationTestRule { shadowOf(getMainLooper()).idle() }

  @Before
  fun setUp() {
    ComponentsConfiguration.enableStyleTransitionOnMountedView = true
  }

  @After
  fun tearDown() {
    ComponentsConfiguration.enableStyleTransitionOnMountedView = false
  }

  @Test
  fun widthChange_animatesTheMountedView() {
    val testView = lithoTestRule.render { ViewContentRow(contentWidth = 100) }
    shadowOf(getMainLooper()).idle()
    val view = testView.findViewWithTag(VIEW_CONTENT_TAG)
    assertThat(view.width).isEqualTo(100)

    testView.setRoot(ViewContentRow(contentWidth = 200))
    shadowOf(getMainLooper()).idle()
    assertThat(view.width).isEqualTo(100)

    animationRule.advanceBy(250.ms)
    assertThat(view.width).isEqualTo(125)

    animationRule.advanceBy(750.ms)
    assertThat(view.width).isEqualTo(200)
  }

  @Test
  fun widthChange_whenDisabled_snapsTheMountedView() {
    ComponentsConfiguration.enableStyleTransitionOnMountedView = false
    val testView = lithoTestRule.render { ViewContentRow(contentWidth = 100) }
    shadowOf(getMainLooper()).idle()
    val view = testView.findViewWithTag(VIEW_CONTENT_TAG)

    testView.setRoot(ViewContentRow(contentWidth = 200))
    shadowOf(getMainLooper()).idle()
    assertThat(view.width).isEqualTo(200)
  }

  private class ViewContentRow(private val contentWidth: Int) : KComponent() {
    override fun ComponentScope.render(): Component = Row { child(ViewContent(contentWidth)) }
  }

  private class ViewContent(private val contentWidth: Int) : PrimitiveComponent() {
    override fun PrimitiveComponentScope.render(): LithoPrimitive = LithoPrimitive(
        layoutBehavior = FixedSizeLayoutBehavior(contentWidth, 40),
        mountBehavior = MountBehavior(ViewAllocator { context -> View(context) }) {},
        style =
            Style.transition { width = tween(duration = 1_000.ms, easing = Easing.Linear) }
                .viewTag(VIEW_CONTENT_TAG),
    )
  }

  private companion object {
    const val VIEW_CONTENT_TAG = "view_content"
  }
}
