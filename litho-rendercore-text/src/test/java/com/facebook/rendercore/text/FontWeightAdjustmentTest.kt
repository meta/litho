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

package com.facebook.rendercore.text

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.FontStyle
import android.os.Build
import android.text.PrecomputedText
import android.view.View
import androidx.test.filters.SdkSuppress
import com.facebook.rendercore.LayoutCache
import com.facebook.rendercore.LayoutContext
import com.facebook.rendercore.RenderCoreConfig
import com.facebook.rendercore.SizeConstraints
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FontWeightAdjustmentTest {

  private val previousApplyFontWeightAdjustment = RenderCoreConfig.applyFontWeightAdjustment

  @After
  fun tearDown() {
    RenderCoreConfig.applyFontWeightAdjustment = previousApplyFontWeightAdjustment
  }

  @Test
  fun adjust_addsConfigurationAdjustment_andKeepsItalic() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    val italic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    val adjusted =
        checkNotNull(FontWeightAdjustment.adjust(italic, configurationWithAdjustment(300)))

    assertThat(adjusted.weight).isEqualTo(italic.weight + 300)
    assertThat(adjusted.isItalic).isTrue()
  }

  @Test
  fun adjust_adjustsDefaultTypeface_forNullTypeface() {
    RenderCoreConfig.applyFontWeightAdjustment = true

    assertThat(FontWeightAdjustment.adjust(null, configurationWithAdjustment(300))?.weight)
        .isEqualTo(Typeface.DEFAULT.weight + 300)
  }

  @Test
  fun adjust_clampsToMaxWeight() {
    RenderCoreConfig.applyFontWeightAdjustment = true

    assertThat(
        FontWeightAdjustment.adjust(Typeface.DEFAULT_BOLD, configurationWithAdjustment(1000))
            ?.weight,
    )
        .isEqualTo(FontStyle.FONT_WEIGHT_MAX)
  }

  @Test
  fun adjust_returnsInput_whenDisabled() {
    RenderCoreConfig.applyFontWeightAdjustment = false

    assertThat(FontWeightAdjustment.adjust(Typeface.SERIF, configurationWithAdjustment(300)))
        .isSameAs(Typeface.SERIF)
    assertThat(FontWeightAdjustment.adjust(null, configurationWithAdjustment(300))).isNull()
  }

  @Test
  fun adjust_returnsInput_withoutAdjustment() {
    RenderCoreConfig.applyFontWeightAdjustment = true

    assertThat(FontWeightAdjustment.adjust(Typeface.SERIF, configurationWithAdjustment(0)))
        .isSameAs(Typeface.SERIF)
    assertThat(FontWeightAdjustment.adjust(null, configurationWithAdjustment(0))).isNull()
  }

  @Test
  fun adjust_returnsInput_whenUndefined() {
    RenderCoreConfig.applyFontWeightAdjustment = true

    assertThat(
        FontWeightAdjustment.adjust(
            Typeface.SERIF,
            configurationWithAdjustment(Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED),
        ),
    )
        .isSameAs(Typeface.SERIF)
  }

  @Test
  fun layout_usesAdjustedDefaultTypeface_whenEnabled() {
    RenderCoreConfig.applyFontWeightAdjustment = true

    val typeface = layoutTypeface(contextWithAdjustment(300), TextStyle().apply { textSize = 40 })

    assertThat(typeface.weight).isEqualTo(Typeface.DEFAULT.weight + 300)
  }

  @Test
  fun layout_usesCallerTypeface_whenDisabled() {
    RenderCoreConfig.applyFontWeightAdjustment = false
    val style =
        TextStyle().apply {
          textSize = 40
          typeface = Typeface.SERIF
        }

    assertThat(layoutTypeface(contextWithAdjustment(300), style)).isSameAs(Typeface.SERIF)
  }

  @Test
  fun layout_addsAdjustmentOnce_whenStyleIsLaidOutAgain() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    val context = contextWithAdjustment(300)
    val style =
        TextStyle().apply {
          textSize = 40
          typeface = Typeface.SERIF
        }

    layoutTypeface(context, style)
    val typeface = layoutTypeface(context, style)

    assertThat(typeface.weight).isEqualTo(Typeface.SERIF.weight + 300)
    assertThat(style.typeface).isSameAs(Typeface.SERIF)
  }

  @Test
  fun layout_addsAdjustmentOnce_whenTruncatingToCustomEllipsis() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    val style =
        TextStyle().apply {
          textSize = 40
          maxLines = 1
          customEllipsisText = "... more"
        }

    val textLayout =
        TextMeasurementUtils.layout(
                contextWithAdjustment(300),
                View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                LONG_TEXT,
                style,
            )
            .second

    assertThat(textLayout.isExplicitlyTruncated).isTrue()
    assertThat(textLayout.layout.paint.typeface.weight).isEqualTo(Typeface.DEFAULT.weight + 300)
  }

  @Test
  fun minIntrinsicWidth_matchesAdjustedLayout_whenEnabled() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    val style = TextStyle().apply { textSize = 40 }
    val regular = minIntrinsicWidth(contextWithAdjustment(0), style)

    val bold = minIntrinsicWidth(contextWithAdjustment(300), style)

    assertThat(bold).isGreaterThan(regular)
  }

  @Test
  fun precompute_measuresWithAdjustedLayoutPaint_whenEnabled() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    val context = contextWithAdjustment(300)
    val style = TextStyle().apply { textSize = 40 }
    val precomputed =
        checkNotNull(TextMeasurementUtils.precompute(context, style, LONG_TEXT)) as PrecomputedText

    val layout =
        TextMeasurementUtils.layout(
                context,
                View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                precomputed,
                style,
            )
            .second
            .layout

    assertThat(layout.text).isSameAs(precomputed)
    assertThat(precomputed.params.textPaint.equalsForTextMeasurement(layout.paint)).isTrue()
  }

  @Test
  fun desiredWidth_matchesAdjustedLayout_whenEnabled() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    val context = contextWithAdjustment(300)
    val style = TextStyle().apply { textSize = 40 }

    val fromScratch =
        TextMeasurementUtils.layout(
            context,
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            LONG_TEXT,
            style,
        )

    assertThat(TextMeasurementUtils.desiredWidth(context, style, LONG_TEXT))
        .isEqualTo(fromScratch.first.width())
  }

  @Test
  fun minIntrinsicSize_readsResourcesOncePerLayoutPass() {
    RenderCoreConfig.applyFontWeightAdjustment = true
    val context = ResourcesCountingContext(contextWithAdjustment(300))
    val layoutContext = LayoutContext<Any?>(context, null, -1, LayoutCache(), null)
    val primitive = RichTextPrimitive(
        id = 1,
        text = TEXT,
        style = TextStyle().apply { textSize = 40 },
        hasIntrinsicSize = true,
    )

    primitive.calculateMinIntrinsicWidth(layoutContext, unbounded())
    primitive.calculateMinIntrinsicHeight(layoutContext, unbounded())
    primitive.calculateMinIntrinsicWidth(layoutContext, unbounded())

    assertThat(context.resourcesCalls).isEqualTo(1)
  }

  private fun layoutTypeface(context: Context, style: TextStyle): Typeface =
      TextMeasurementUtils.layout(
              context,
              View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.AT_MOST),
              View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
              TEXT,
              style,
          )
          .second
          .layout
          .paint
          .typeface

  private fun minIntrinsicWidth(context: Context, style: TextStyle): Int =
      RichTextPrimitive(id = 1, text = TEXT, style = style, hasIntrinsicSize = true)
          .calculateMinIntrinsicWidth(
              LayoutContext(context, null, -1, LayoutCache(), null),
              unbounded(),
          )

  private fun configurationWithAdjustment(adjustment: Int): Configuration {
    val configuration = Configuration(RuntimeEnvironment.getApplication().resources.configuration)
    configuration.fontWeightAdjustment = adjustment
    return configuration
  }

  private fun contextWithAdjustment(adjustment: Int): Context =
      RuntimeEnvironment.getApplication()
          .createConfigurationContext(configurationWithAdjustment(adjustment))

  private fun unbounded(): SizeConstraints =
      SizeConstraints.fromMeasureSpecs(
          View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
          View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
      )

  private class ResourcesCountingContext(base: Context) : ContextWrapper(base) {
    var resourcesCalls = 0

    override fun getResources(): Resources {
      resourcesCalls++
      return super.getResources()
    }
  }

  private companion object {
    const val TEXT = "Boldtext"
    const val LONG_TEXT = "Bold text that is far too long to fit on one line of this width"
  }
}
