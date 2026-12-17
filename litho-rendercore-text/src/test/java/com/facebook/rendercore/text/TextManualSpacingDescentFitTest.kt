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

import android.view.View
import com.facebook.rendercore.testing.RenderCoreTestRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * [TextStyle.fitDescentBelowManualBaselineSpacing]: with manual cap/baseline spacing smaller than
 * the font's descent (a large font, as at a 2x system font size), the last line's descenders must
 * stay inside the measured height when the fit is on, and the measurement is unchanged when it is
 * off or when the spacing already covers the descent.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextManualSpacingDescentFitTest {

  @Rule @JvmField val renderCoreTestRule = RenderCoreTestRule()

  private class Measured(val height: Int, val glyphBottom: Float, val descent: Int)

  private fun measure(
      text: String,
      baselineSpacing: Int,
      fit: Boolean,
      widthPx: Int? = null,
  ): Measured {
    val style =
        TextStyle().apply {
          textSize = TEXT_SIZE_PX
          manualCapSpacing = CAP_SPACING_PX
          manualBaselineSpacing = baselineSpacing
          fitDescentBelowManualBaselineSpacing = fit
        }
    val widthSpec =
        if (widthPx == null) {
          View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        } else {
          View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.AT_MOST)
        }
    val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    val result =
        TextMeasurementUtils.layout(
            renderCoreTestRule.context,
            widthSpec,
            heightSpec,
            text,
            style,
            false,
        )
    val textLayout = result.second
    val layout = textLayout.layout
    val descent = layout.paint.fontMetricsInt.descent
    val lastBaseline = layout.getLineBaseline(layout.lineCount - 1)
    // Where the last line's descenders end, in the measured box's coordinates (RCTextView
    // translates the layout by textLayoutTranslationY before drawing it).
    val glyphBottom = textLayout.textLayoutTranslationY + lastBaseline + descent
    return Measured(result.first.height(), glyphBottom, descent)
  }

  @Test
  fun fitOff_descendersRunPastTheMeasuredHeight() {
    val off = measure(TEXT, SMALL_BASELINE_SPACING_PX, fit = false)

    assertThat(off.descent).isGreaterThan(SMALL_BASELINE_SPACING_PX)
    assertThat(off.glyphBottom).isGreaterThan(off.height.toFloat())
  }

  @Test
  fun fitOn_descendersStayInsideTheMeasuredHeight() {
    val off = measure(TEXT, SMALL_BASELINE_SPACING_PX, fit = false)
    val on = measure(TEXT, SMALL_BASELINE_SPACING_PX, fit = true)

    assertThat(on.glyphBottom).isLessThanOrEqualTo(on.height.toFloat())
    assertThat(on.height - off.height).isEqualTo(on.descent - SMALL_BASELINE_SPACING_PX)
  }

  @Test
  fun fitOn_lastLineOfWrappedTextStaysInside() {
    val off =
        measure(WRAPPING_TEXT, SMALL_BASELINE_SPACING_PX, fit = false, widthPx = WRAP_WIDTH_PX)
    val on = measure(WRAPPING_TEXT, SMALL_BASELINE_SPACING_PX, fit = true, widthPx = WRAP_WIDTH_PX)

    assertThat(off.glyphBottom).isGreaterThan(off.height.toFloat())
    assertThat(on.glyphBottom).isLessThanOrEqualTo(on.height.toFloat())
  }

  @Test
  fun fitOn_spacingThatAlreadyCoversTheDescentIsUnchanged() {
    val off = measure(TEXT, LARGE_BASELINE_SPACING_PX, fit = false)
    val on = measure(TEXT, LARGE_BASELINE_SPACING_PX, fit = true)

    assertThat(LARGE_BASELINE_SPACING_PX).isGreaterThanOrEqualTo(on.descent)
    assertThat(on.height).isEqualTo(off.height)
    assertThat(on.glyphBottom).isEqualTo(off.glyphBottom)
  }

  companion object {
    private const val TEXT = "Inaccurate listing"
    private const val WRAPPING_TEXT = "Selling or promoting restricted items gjyp"
    private const val WRAP_WIDTH_PX = 400
    // About a 17sp label at a 2x font scale on a 2.25 density screen.
    private const val TEXT_SIZE_PX = 76
    private const val CAP_SPACING_PX = 9
    private const val SMALL_BASELINE_SPACING_PX = 9
    private const val LARGE_BASELINE_SPACING_PX = 60
  }
}
