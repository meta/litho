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

import android.text.Annotation
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import kotlin.math.ceil
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OneLineHintTest {

  private val view =
      EditText(ApplicationProvider.getApplicationContext()).apply {
        textSize = 16f
        setPadding(0, 0, 0, 0)
      }

  @Test
  fun `a hint that fits is kept whole`() {
    val hint = annotatedHint("Audi", "님에게 답장하기")

    assertThat(cutToOneLine(hint, view, widthOf(hint) + 10).toString()).isEqualTo(hint.toString())
  }

  @Test
  fun `the annotated part is ellipsized before the rest of the hint`() {
    val name = "Kunal (Primary test)"
    val suffix = "님에게 답장하기"
    val hint = annotatedHint(name, suffix)
    val width = widthOf(SpannableString("Kunal$suffix"))

    val cut = cutToOneLine(hint, view, width).toString()

    assertThat(cut).endsWith(suffix).contains("…").doesNotContain(name)
    assertThat(ceil(Layout.getDesiredWidth(cut, view.paint)).toInt()).isLessThanOrEqualTo(width)
  }

  @Test
  fun `the annotated part is replaced by an ellipsis when only the ellipsis fits beside the rest`() {
    val suffix = "님에게 답장하기"
    val hint = annotatedHint("Kunal (Primary test)", suffix)
    val width = widthOf(SpannableString("…$suffix"))

    assertThat(cutToOneLine(hint, view, width).toString()).isEqualTo("…$suffix")
  }

  @Test
  fun `the annotated part is dropped when its ellipsis does not fit beside the rest`() {
    val suffix = "님에게 답장하기"
    val hint = annotatedHint("Kunal (Primary test)", suffix)
    val width = widthOf(SpannableString(suffix))

    assertThat(cutToOneLine(hint, view, width).toString()).isEqualTo(suffix)
  }

  @Test
  fun `the rest is ellipsized at its end when it alone does not fit`() {
    val suffix = "님에게 답장하기"
    val hint = annotatedHint("Kunal (Primary test)", suffix)
    val width = widthOf(SpannableString(suffix)) - 1

    val cut = cutToOneLine(hint, view, width).toString()

    assertThat(cut).startsWith("님").endsWith("…").doesNotContain("Kunal")
    assertThat(ceil(Layout.getDesiredWidth(cut, view.paint)).toInt()).isLessThanOrEqualTo(width)
  }

  @Test
  fun `a hint without the annotation is ellipsized at its end`() {
    val hint = "Kunal (Primary test)님에게 답장하기"
    val width = widthOf(SpannableString("Kunal (Primary"))

    assertThat(cutToOneLine(hint, view, width).toString()).startsWith("Kunal").endsWith("…")
  }

  private fun annotatedHint(name: String, suffix: String): SpannableString =
      SpannableString("$name$suffix").apply {
        setSpan(
            Annotation(ONE_LINE_HINT_ELLIPSIZE_ANNOTATION_KEY, ""),
            0,
            name.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
      }

  private fun widthOf(text: CharSequence): Int =
      ceil(Layout.getDesiredWidth(text, view.paint)).toInt()
}
