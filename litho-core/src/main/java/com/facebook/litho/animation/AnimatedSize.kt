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

@file:OptIn(ExperimentalLithoApi::class)

package com.facebook.litho.animation

import com.facebook.litho.Style
import com.facebook.litho.Value
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.IntSize
import com.facebook.rendercore.px
import kotlin.math.roundToInt

/*
 * Internal [IntSize] helpers: the layout binding for an animated size, and the type converter that
 * animates one.
 */

/**
 * Drives the host's layout width and height from a single animated [size]. Each axis is read lazily
 * at layout time (via [IntSizeAxisValue], which forwards the underlying animated value straight
 * through), so it stays phase-correct: a per-frame update re-runs only layout, not resolve.
 */
internal fun Style.size(size: Value<IntSize>): Style =
    width(IntSizeAxisValue(size, isWidth = true)).height(IntSizeAxisValue(size, isWidth = false))

/**
 * A lazy [Dimen] projection of one axis of an animated [IntSize] — width when [isWidth], else
 * height. Reads [source] on every access (never caches) so the underlying animation's read-tracking
 * and per-frame freshness are preserved when consumed at layout time.
 *
 * Equality is by ([source], [isWidth]) — both stable across renders ([source] is the hook-state
 * animated value, equal by `stateId`) — so a fresh instance allocated each render stays
 * prop-equivalent to the previous one, preserving Litho's layout caching across incidental
 * re-renders. (A general `Value.map` is a deferred follow-up.)
 */
private class IntSizeAxisValue(
    private val source: Value<IntSize>,
    private val isWidth: Boolean,
) : Value<Dimen> {
  override val value: Dimen
    get() = (if (isWidth) source.value.width else source.value.height).px

  override fun equals(other: Any?): Boolean =
      other is IntSizeAxisValue && isWidth == other.isWidth && source == other.source

  override fun hashCode(): Int = 31 * source.hashCode() + isWidth.hashCode()
}

/**
 * [TypeConverter] for [IntSize]: width and height are two independent channels, so a spring drives
 * and settles each axis on its own — two sizes that share a diagonal no longer collide.
 */
internal object IntSizeTypeConverter : TypeConverter<IntSize> {
  override fun getMinimumVisibleChange(component: Int): Float = 0.5f

  override fun newVector(): AnimationVector = AnimationVector2D()

  override fun toVector(value: IntSize, vector: AnimationVector) {
    vector[0] = value.width.toFloat()
    vector[1] = value.height.toFloat()
  }

  override fun fromVector(vector: AnimationVector): IntSize =
      IntSize(vector[0].roundToInt(), vector[1].roundToInt())
}
