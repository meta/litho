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

package com.facebook.litho.widget

import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.test.filters.SdkSuppress
import com.facebook.litho.Component
import com.facebook.litho.ComponentHost
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.rendercore.RenderCoreConfig
import com.facebook.rendercore.text.FontWeightAdjustment
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Before API 31 there is no Bold text setting, so legacy and primitive Text lay out with their
 * typeface unchanged even when [RenderCoreConfig.applyFontWeightAdjustment] is on.
 */
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.P)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [Build.VERSION_CODES.R])
class TextFontWeightAdjustmentPreApi31Test(private val usePrimitiveText: Boolean) {

  @JvmField @Rule val lithoTestRule = LithoTestRule()

  private var previousUsePrimitiveText = false
  private var previousApplyFontWeightAdjustment = false

  @Before
  fun setUp() {
    previousUsePrimitiveText = ComponentsConfiguration.usePrimitiveText
    previousApplyFontWeightAdjustment = RenderCoreConfig.applyFontWeightAdjustment
    ComponentsConfiguration.usePrimitiveText = usePrimitiveText
    RenderCoreConfig.applyFontWeightAdjustment = true
  }

  @After
  fun tearDown() {
    ComponentsConfiguration.usePrimitiveText = previousUsePrimitiveText
    RenderCoreConfig.applyFontWeightAdjustment = previousApplyFontWeightAdjustment
  }

  @Test
  fun `there is no adjustment to apply`() {
    val configuration = RuntimeEnvironment.getApplication().resources.configuration

    assertThat(FontWeightAdjustment.adjust(Typeface.SERIF, configuration)).isSameAs(Typeface.SERIF)
  }

  @Test
  fun `default typeface renders at its regular weight`() {
    val typeface = renderedTypeface(Typeface.DEFAULT)

    assertThat(typeface.weight).isEqualTo(Typeface.DEFAULT.weight)
  }

  @Test
  fun `custom typeface renders unchanged`() {
    val italic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    assertThat(renderedTypeface(italic)).isSameAs(italic)
  }

  private fun renderedTypeface(typeface: Typeface): Typeface {
    val testLithoView =
        lithoTestRule.render(widthPx = 500, heightPx = 200) {
          object : KComponent() {
            override fun ComponentScope.render(): Component =
                Text(text = "Bold text", typeface = typeface)
          }
        }
    return checkNotNull(renderedTypefaces(testLithoView.lithoView).single())
  }

  private fun renderedTypefaces(view: View): List<Typeface?> {
    val typefaces = mutableListOf<Typeface?>()
    if (view is ComponentHost) {
      view.textContent.flatMap { it.items }.forEach { typefaces += it.typeface }
    }
    if (view is ViewGroup) {
      for (i in 0 until view.childCount) {
        typefaces += renderedTypefaces(view.getChildAt(i))
      }
    }
    return typefaces
  }

  companion object {
    @JvmStatic
    @ParameterizedRobolectricTestRunner.Parameters(name = "usePrimitiveText={0}")
    fun parameters(): Collection<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
  }
}
