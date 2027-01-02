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

import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Layout
import android.text.PrecomputedText
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.StyleSpan
import android.view.View
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [TextMeasurementUtils.precompute]: text laid out from its precomputed version has the same lines
 * as text laid out from scratch, and the layout's StaticLayout gets text measured with its own
 * paint, so it uses the precomputed measurement. [TextMeasurementUtils.desiredWidth] is the width
 * text is laid out at from scratch when not given one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class PrecomputedTextLayoutTest {
  private val context = RuntimeEnvironment.getApplication()

  private fun style(): TextStyle =
      TextStyle().apply {
        textSize = 37
        letterSpacing = 0.02f
        typeface = Typeface.DEFAULT_BOLD
      }

  private fun text(): CharSequence = SpannableString(
      "The quick brown fox jumps over the lazy dog, then naps until the dog " +
          "wakes up and the whole story begins again from the very first word.",
  )
      .apply {
        setSpan(StyleSpan(Typeface.ITALIC), 4, 15, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(0xFF336699.toInt()), 20, 40, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }

  private fun layout(
      text: CharSequence,
      widthSpec: Int,
      textStyle: TextStyle = style(),
  ): Layout = checkNotNull(
      TextMeasurementUtils.layout(
              context,
              widthSpec,
              UNSPECIFIED,
              text,
              textStyle,
              false,
          )
          .second
          .layout,
  )

  /** Size, line count and line breaks; line widths separately (float sums of the advances). */
  private fun lines(layout: Layout): List<Int> =
      listOf(layout.width, layout.height, layout.lineCount) +
          (0 until layout.lineCount).flatMap {
            listOf(layout.getLineStart(it), layout.getLineEnd(it))
          }

  private fun lineWidths(layout: Layout): List<Float> =
      (0 until layout.lineCount).map { layout.getLineWidth(it) }

  @Test
  fun `precomputed text lays out with the same lines`() {
    for (widthSpec in
        listOf(
            exactly(301),
            atMost(457),
            exactly(1013),
            UNSPECIFIED,
        )) {
      val precomputed = checkNotNull(TextMeasurementUtils.precompute(context, style(), text()))
      val fromPrecomputed = layout(precomputed, widthSpec)
      val fromScratch = layout(text(), widthSpec)

      assertThat(lines(fromPrecomputed))
          .describedAs(View.MeasureSpec.toString(widthSpec))
          .isEqualTo(lines(fromScratch))
      lineWidths(fromPrecomputed).zip(lineWidths(fromScratch)).forEach { (precomputedWidth, width)
        ->
        assertThat(precomputedWidth).isCloseTo(width, within(0.001f))
      }
    }
  }

  @Test
  fun `the layout is built from the precomputed text, measured with the layout's paint`() {
    val precomputed =
        checkNotNull(TextMeasurementUtils.precompute(context, style(), text())) as PrecomputedText

    val layout = layout(precomputed, exactly(301))

    assertThat(layout.text).isSameAs(precomputed)
    assertThat(precomputed.params.textPaint.equalsForTextMeasurement(layout.paint)).isTrue()
    assertThat(precomputed.params.breakStrategy).isEqualTo(style().breakStrategy)
  }

  /**
   * Texts styled like the Bloks Text binder's (a size span, a colour span on part of the text),
   * whose precomputed advances sum to a different rounded width than from scratch.
   */
  private fun roundingCorpus(): List<CharSequence> = listOf(
      "five Bloks over Ty box Hello fox AVA pack jugs! quick dog office dozen",
      "the fi with world jumps To my 1234567890 brown Wavy Yo, liquor The lazy fl five " +
          "Bloks over Ty box Hello fox",
      "1234567890 brown Wavy Yo, liquor The lazy fl five Bloks over Ty box Hello fox AVA " +
          "pack jugs!",
  )
      .map { text ->
        SpannableString(text).apply {
          setSpan(AbsoluteSizeSpan(37), 0, text.length, 0)
          setSpan(ForegroundColorSpan(0xFF336699.toInt()), 0, text.length / 2, 0)
        }
      }

  private fun roundingStyle(): TextStyle = TextStyle().apply { textSize = 37 }

  @Test
  fun `the desired width is the width text is laid out at from scratch`() {
    val unspecified = mutableListOf<Int>()
    for (text in roundingCorpus()) {
      val fromScratch =
          TextMeasurementUtils.layout(
              context,
              UNSPECIFIED,
              UNSPECIFIED,
              text,
              roundingStyle(),
              false,
          )
      val precomputed =
          checkNotNull(TextMeasurementUtils.precompute(context, roundingStyle(), text))
      val fromPrecomputed =
          TextMeasurementUtils.layout(
              context,
              UNSPECIFIED,
              UNSPECIFIED,
              precomputed,
              roundingStyle(),
              false,
          )
      unspecified += fromPrecomputed.first.width() - fromScratch.first.width()

      val desired = TextMeasurementUtils.desiredWidth(context, roundingStyle(), text)

      assertThat(desired).describedAs(text.toString()).isEqualTo(fromScratch.first.width())
      for (widthSpec in listOf(UNSPECIFIED, atMost(457), atMost(2000))) {
        val width =
            if (View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.AT_MOST) {
              minOf(desired, View.MeasureSpec.getSize(widthSpec))
            } else {
              desired
            }
        val atDesiredWidth = layout(precomputed, exactly(width), roundingStyle())
        assertThat(lines(atDesiredWidth))
            .describedAs("$text at ${View.MeasureSpec.toString(widthSpec)}")
            .isEqualTo(lines(layout(text, widthSpec, roundingStyle())))
      }
    }
    // Why: laid out from the precomputed text without a width, these round to another width.
    assertThat(unspecified).anyMatch { it != 0 }
  }

  @Test
  fun `text with replacement spans and empty text are not precomputed`() {
    val withImage =
        SpannableString("An image: x").apply {
          setSpan(ImageSpan(ColorDrawable()), 10, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    assertThat(TextMeasurementUtils.precompute(context, style(), withImage)).isNull()
    assertThat(TextMeasurementUtils.precompute(context, style(), "")).isNull()
  }

  @Test
  @Config(sdk = [27])
  fun `nothing is precomputed before API 28`() {
    assertThat(TextMeasurementUtils.precompute(context, style(), text())).isNull()
  }

  private companion object {
    val UNSPECIFIED: Int
      get() = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

    fun exactly(size: Int): Int = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    fun atMost(size: Int): Int = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.AT_MOST)
  }
}
