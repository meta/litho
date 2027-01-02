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

import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.LithoAnimationTestRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.ms
import com.facebook.rendercore.sp
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

/**
 * The new-API way to write the host and text fade-out that `AnimationTest` covers with a legacy
 * `disappearTo` transition: [AnimatedVisibility] and [AnimatedContent] keep outgoing content on
 * screen until its exit ends.
 */
@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class DisappearingContentParityTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  @Rule @JvmField val animationRule = LithoAnimationTestRule { lithoTestRule.idleAndLayout() }

  private val linearFade = tween<Float>(duration = 1_000.ms, easing = Easing.Linear)

  @Test
  fun `a host and its text fading out with AnimatedVisibility keep the text until the fade ends`() {
    val testView = lithoTestRule.render { fadingHost(isVisible = true) }
    lithoTestRule.idleAndLayout()
    assertThat(labels(testView)).describedAs("text before the fade").containsExactly(OLD_TEXT)

    testView.setRoot(fadingHost(isVisible = false))
    animationRule.advanceBy(500.ms)

    val host = checkNotNull(testView.findViewWithTagOrNull(HOST_TAG))
    assertThat(host.alpha).describedAs("host alpha mid-fade").isGreaterThan(0f).isLessThan(1f)
    assertThat(labels(testView)).describedAs("text mid-fade").containsExactly(OLD_TEXT)

    animationRule.advanceBy(600.ms)
    lithoTestRule.idleAndLayout()

    assertThat(labels(testView)).describedAs("text after the fade").isEmpty()
  }

  @Test
  fun `a text swap with AnimatedContent shows the old and the new text mid-change and only the new one at the end`() {
    val testView = lithoTestRule.render { swappingText(OLD_TEXT) }
    lithoTestRule.idleAndLayout()
    assertThat(labels(testView)).describedAs("text before the swap").containsExactly(OLD_TEXT)

    testView.setRoot(swappingText(NEW_TEXT))
    animationRule.advanceBy(500.ms)

    assertThat(labels(testView))
        .describedAs("text mid-change")
        .containsExactlyInAnyOrder(OLD_TEXT, NEW_TEXT)

    animationRule.advanceBy(600.ms)
    lithoTestRule.idleAndLayout()

    assertThat(labels(testView)).describedAs("text after the swap").containsExactly(NEW_TEXT)
  }

  private fun fadingHost(isVisible: Boolean): Component = Column {
    child(
        AnimatedVisibility(
            visible = isVisible,
            enter = fadeIn(linearFade),
            exit = fadeOut(linearFade),
            style = Style.viewTag(HOST_TAG),
        ) {
          Label(OLD_TEXT)
        },
    )
  }

  private fun swappingText(text: String): Component = Column {
    child(
        AnimatedContent(
            targetState = text,
            transitionSpec = {
              enter = fadeIn(linearFade)
              exit = fadeOut(linearFade)
            },
        ) { state ->
          Label(state)
        },
    )
  }

  private fun labels(testView: TestLithoView): List<String> =
      testView.findAllComponents(Label::class).map { (it as Label).text }

  private class Label(val text: String) : KComponent() {
    override fun ComponentScope.render(): Component = Text(textSize = 16.sp, text = text)
  }

  companion object {
    private const val HOST_TAG = "host"
    private const val OLD_TEXT = "old"
    private const val NEW_TEXT = "new"
  }
}
