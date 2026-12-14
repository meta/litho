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
import android.text.Annotation
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import kotlin.math.ceil

/**
 * A mounted text input's hint cut to one ellipsized line, for `isHintOnOneLine`. Main thread only:
 * it keeps its last cut and cuts again only when the width, the hint, the text size or the typeface
 * changes.
 */
internal class OneLineHint {
  private var hint: CharSequence? = null
  private var availableWidth = 0
  private var textSize = 0f
  private var typeface: Typeface? = null
  private var cut: CharSequence? = null

  /** Sets [view]'s hint to [hint] cut to one line at [width], the width [view] is laid out at. */
  fun applyTo(view: TextView, hint: CharSequence, width: Int) {
    val paint = view.paint
    val availableWidth = width - view.compoundPaddingLeft - view.compoundPaddingRight
    if (
        availableWidth != this.availableWidth ||
            paint.textSize != textSize ||
            paint.typeface != typeface ||
            hint != this.hint
    ) {
      this.hint = hint
      this.availableWidth = availableWidth
      textSize = paint.textSize
      typeface = paint.typeface
      cut = cutToOneLine(hint, view, width)
    }
    if (!view.hint.contentEquals(cut)) {
      view.hint = cut
    }
  }
}

/**
 * Key of an [Annotation] that marks the part of a one-line hint to ellipsize first, such as a name
 * inside a sentence, so the rest of the hint stays readable when the whole hint does not fit.
 */
const val ONE_LINE_HINT_ELLIPSIZE_ANNOTATION_KEY: String = "oneLineHintEllipsize"

/**
 * [hint] ellipsized to fit one line of [view] at [width], the width [view] is laid out at, less its
 * compound padding. A part marked with [ONE_LINE_HINT_ELLIPSIZE_ANNOTATION_KEY] is ellipsized
 * first, then replaced by an ellipsis alone, and dropped when even that ellipsis does not fit
 * beside the rest; the rest is then ellipsized at its end if it alone does not fit. A hint without
 * that part is ellipsized at its end. TextView keeps a hint on one line only when its width,
 * rounded up, fits, so a cut that measures a fraction of a pixel over is cut again a pixel
 * narrower.
 */
internal fun cutToOneLine(hint: CharSequence, view: TextView, width: Int): CharSequence {
  val availableWidth = width - view.compoundPaddingLeft - view.compoundPaddingRight
  if (availableWidth <= 0) {
    return hint
  }
  val paint = view.paint
  if (ceil(Layout.getDesiredWidth(hint, paint)) <= availableWidth) {
    return hint
  }
  return cutAnnotatedPart(hint, paint, availableWidth)
      ?: ellipsizeAtEnd(hint, paint, availableWidth)
}

private const val ELLIPSIS = "…"

private fun fits(text: CharSequence, paint: TextPaint, availableWidth: Int): Boolean =
    ceil(Layout.getDesiredWidth(text, paint)) <= availableWidth

private fun ellipsizeAtEnd(
    text: CharSequence,
    paint: TextPaint,
    availableWidth: Int,
): CharSequence {
  var budget = availableWidth.toFloat()
  var cut = TextUtils.ellipsize(text, paint, budget, TextUtils.TruncateAt.END)
  while (cut.isNotEmpty() && !fits(cut, paint, availableWidth)) {
    budget -= 1f
    cut = TextUtils.ellipsize(text, paint, budget, TextUtils.TruncateAt.END)
  }
  return cut
}

private fun cutAnnotatedPart(
    hint: CharSequence,
    paint: TextPaint,
    availableWidth: Int,
): CharSequence? {
  if (hint !is Spanned) {
    return null
  }
  val annotation =
      hint.getSpans(0, hint.length, Annotation::class.java).firstOrNull {
        it.key == ONE_LINE_HINT_ELLIPSIZE_ANNOTATION_KEY
      } ?: return null
  val start = hint.getSpanStart(annotation)
  val end = hint.getSpanEnd(annotation)
  if (start < 0 || start >= end) {
    return null
  }
  val part = hint.subSequence(start, end)
  val rest = SpannableStringBuilder(hint).delete(start, end)
  var budget = availableWidth - Layout.getDesiredWidth(rest, paint)
  while (budget > 0f) {
    val cutPart = TextUtils.ellipsize(part, paint, budget, TextUtils.TruncateAt.END)
    if (cutPart.isEmpty()) {
      break
    }
    val cut = SpannableStringBuilder(hint).replace(start, end, cutPart)
    if (fits(cut, paint, availableWidth)) {
      return cut
    }
    budget -= 1f
  }
  // TextUtils.ellipsize returns an empty string when the first character and the ellipsis do not
  // fit, even when the ellipsis alone would.
  val ellipsisOnly = SpannableStringBuilder(hint).replace(start, end, ELLIPSIS)
  if (fits(ellipsisOnly, paint, availableWidth)) {
    return ellipsisOnly
  }
  return if (fits(rest, paint, availableWidth)) rest
  else ellipsizeAtEnd(rest, paint, availableWidth)
}

/** Gives [info] the whole [hint], where the input shows it cut. */
internal fun describeWholeHint(
    info: AccessibilityNodeInfo,
    hint: CharSequence,
    isShowingHint: Boolean,
) {
  val node = AccessibilityNodeInfoCompat.wrap(info)
  if (isShowingHint) {
    node.text = hint
  }
  node.hintText = hint
}
