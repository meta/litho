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

import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.fonts.FontStyle
import android.os.Build
import com.facebook.rendercore.RenderCoreConfig

/**
 * The system Bold text setting ([Configuration.fontWeightAdjustment], API 31+), which text layout
 * and measurement add to the typeface their caller chose, as `TextView` does. Off unless
 * [RenderCoreConfig.applyFontWeightAdjustment] is set.
 */
object FontWeightAdjustment {

  /**
   * [typeface] (the default typeface when null) with the font weight adjustment of [configuration]
   * added to its weight, or [typeface] itself when there is none to apply. Apply it once, to the
   * typeface the caller chose: the result already carries the adjustment.
   */
  @JvmStatic
  fun adjust(typeface: Typeface?, configuration: Configuration): Typeface? {
    if (
        !RenderCoreConfig.applyFontWeightAdjustment || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
    ) {
      return typeface
    }
    val adjustment = configuration.fontWeightAdjustment
    if (adjustment == 0 || adjustment == Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED) {
      return typeface
    }
    val base = typeface ?: Typeface.DEFAULT
    val weight =
        (base.weight + adjustment).coerceIn(FontStyle.FONT_WEIGHT_MIN, FontStyle.FONT_WEIGHT_MAX)
    return Typeface.create(base, weight, base.isItalic)
  }
}
