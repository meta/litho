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
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import androidx.test.filters.SdkSuppress
import com.facebook.litho.Component
import com.facebook.litho.ComponentHost
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.TextContent
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoTestRule
import com.facebook.rendercore.RenderCoreConfig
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

/** Legacy and primitive Text both lay out with the system Bold text setting applied. */
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class TextFontWeightAdjustmentParityTest(private val usePrimitiveText: Boolean) {

  @JvmField @Rule val lithoTestRule = LithoTestRule()

  private var previousUsePrimitiveText = false
  private var previousApplyFontWeightAdjustment = false
  private var previousFontWeightAdjustment = 0

  @Before
  fun setUp() {
    previousUsePrimitiveText = ComponentsConfiguration.usePrimitiveText
    previousApplyFontWeightAdjustment = RenderCoreConfig.applyFontWeightAdjustment
    previousFontWeightAdjustment = configuration().fontWeightAdjustment
    ComponentsConfiguration.usePrimitiveText = usePrimitiveText
  }

  @After
  fun tearDown() {
    ComponentsConfiguration.usePrimitiveText = previousUsePrimitiveText
    RenderCoreConfig.applyFontWeightAdjustment = previousApplyFontWeightAdjustment
    setFontWeightAdjustment(previousFontWeightAdjustment)
  }

  @Test
  fun `bold text setting increases the laid out weight`() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    setFontWeightAdjustment(BOLD_TEXT_ADJUSTMENT)

    val typeface = renderedTypeface(typeface = Typeface.DEFAULT)

    assertThat(typeface.weight).isEqualTo(Typeface.DEFAULT.weight + BOLD_TEXT_ADJUSTMENT)
  }

  @Test
  fun `bold text setting adds to a custom typeface and keeps it italic`() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    setFontWeightAdjustment(BOLD_TEXT_ADJUSTMENT)
    val italic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    val typeface = renderedTypeface(typeface = italic)

    assertThat(typeface.weight).isEqualTo(italic.weight + BOLD_TEXT_ADJUSTMENT)
    assertThat(typeface.isItalic).isTrue()
  }

  @Test
  fun `bold text setting is ignored when disabled`() {
    RenderCoreConfig.applyFontWeightAdjustment = false
    setFontWeightAdjustment(BOLD_TEXT_ADJUSTMENT)

    val typeface = renderedTypeface(typeface = Typeface.DEFAULT)

    assertThat(typeface.weight).isEqualTo(Typeface.DEFAULT.weight)
  }

  @Test
  fun `weight is unchanged without the bold text setting`() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    setFontWeightAdjustment(0)

    val typeface = renderedTypeface(typeface = Typeface.DEFAULT)

    assertThat(typeface.weight).isEqualTo(Typeface.DEFAULT.weight)
  }

  @Test
  fun `bold text in a wrap content row is not truncated`() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    setFontWeightAdjustment(BOLD_TEXT_ADJUSTMENT)

    val item = renderedItem(
        object : KComponent() {
          override fun ComponentScope.render(): Component = Row {
            child(
                Text(
                    text = "Bold text",
                    maxLines = 1,
                    ellipsize = TextUtils.TruncateAt.END,
                ),
            )
          }
        },
    )

    assertThat(item.typeface?.weight).isEqualTo(Typeface.DEFAULT.weight + BOLD_TEXT_ADJUSTMENT)
    assertThat(item.isTruncated).isFalse()
  }

  private fun renderedTypeface(typeface: Typeface): Typeface = checkNotNull(
      renderedItem(
          object : KComponent() {
            override fun ComponentScope.render(): Component =
                Text(text = "Bold text", typeface = typeface)
          },
      )
          .typeface,
  )

  private fun renderedItem(component: Component): TextContent.Item {
    val testLithoView = lithoTestRule.render(widthPx = 500, heightPx = 200) { component }
    return renderedItems(testLithoView.lithoView).single()
  }

  private fun renderedItems(view: View): List<TextContent.Item> {
    val items = mutableListOf<TextContent.Item>()
    if (view is ComponentHost) {
      view.textContent.flatMap { it.items }.forEach { items += it }
    }
    if (view is ViewGroup) {
      for (i in 0 until view.childCount) {
        items += renderedItems(view.getChildAt(i))
      }
    }
    return items
  }

  private fun configuration(): Configuration =
      RuntimeEnvironment.getApplication().resources.configuration

  @Suppress("DEPRECATION")
  private fun setFontWeightAdjustment(adjustment: Int) {
    val resources = RuntimeEnvironment.getApplication().resources
    val configuration = Configuration(resources.configuration)
    configuration.fontWeightAdjustment = adjustment
    resources.updateConfiguration(configuration, resources.displayMetrics)
  }

  companion object {
    private const val BOLD_TEXT_ADJUSTMENT = 300

    @JvmStatic
    @ParameterizedRobolectricTestRunner.Parameters(name = "usePrimitiveText={0}")
    fun parameters(): Collection<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
  }
}
