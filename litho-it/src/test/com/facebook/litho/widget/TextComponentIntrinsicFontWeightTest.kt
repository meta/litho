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

import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import androidx.test.filters.SdkSuppress
import com.facebook.litho.ComponentContext
import com.facebook.litho.ComponentLayout
import com.facebook.litho.SizeSpec
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.rendercore.RenderCoreConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Legacy Text's min-content (intrinsic) width, which Yoga uses for a flex item's automatic minimum
 * size, follows the system Bold text setting like its layout does.
 */
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class TextComponentIntrinsicFontWeightTest {

  private var previousUsePrimitiveText = false
  private var previousApplyFontWeightAdjustment = false

  @Before
  fun setUp() {
    previousUsePrimitiveText = ComponentsConfiguration.usePrimitiveText
    previousApplyFontWeightAdjustment = RenderCoreConfig.applyFontWeightAdjustment
    ComponentsConfiguration.usePrimitiveText = false
  }

  @After
  fun tearDown() {
    ComponentsConfiguration.usePrimitiveText = previousUsePrimitiveText
    RenderCoreConfig.applyFontWeightAdjustment = previousApplyFontWeightAdjustment
  }

  @Test
  fun `bold text setting widens the min intrinsic width`() {
    RenderCoreConfig.applyFontWeightAdjustment = true

    assertThat(minIntrinsicWidth(adjustment = BOLD_TEXT_ADJUSTMENT, typeface = Typeface.DEFAULT))
        .isGreaterThan(minIntrinsicWidth(adjustment = 0, typeface = Typeface.DEFAULT))
    assertThat(minIntrinsicWidth(adjustment = BOLD_TEXT_ADJUSTMENT, typeface = Typeface.SERIF))
        .isGreaterThan(minIntrinsicWidth(adjustment = 0, typeface = Typeface.SERIF))
  }

  @Test
  fun `min intrinsic width is unchanged without an adjustment`() {
    for (typeface in listOf(Typeface.DEFAULT, Typeface.SERIF)) {
      RenderCoreConfig.applyFontWeightAdjustment = false
      val disabled = minIntrinsicWidth(adjustment = BOLD_TEXT_ADJUSTMENT, typeface = typeface)

      RenderCoreConfig.applyFontWeightAdjustment = true
      val noAdjustment = minIntrinsicWidth(adjustment = 0, typeface = typeface)

      assertThat(noAdjustment).isEqualTo(disabled)
    }
  }

  private fun minIntrinsicWidth(adjustment: Int, typeface: Typeface): Int {
    val base = RuntimeEnvironment.getApplication()
    val configuration = Configuration(base.resources.configuration)
    configuration.fontWeightAdjustment = adjustment
    val c = ComponentContext(base.createConfigurationContext(configuration))
    val text = TextComponent.create(c).text(TEXT).textSizePx(40).typeface(typeface).build()
    val unspecified = SizeSpec.makeSizeSpec(0, SizeSpec.UNSPECIFIED)
    return text.onMeasureIntrinsicWidth(c, mock<ComponentLayout>(), unspecified, unspecified)
  }

  private companion object {
    const val BOLD_TEXT_ADJUSTMENT = 300
    const val TEXT = "Boldtext"
  }
}
