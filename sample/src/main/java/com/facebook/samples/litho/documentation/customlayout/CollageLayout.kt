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

package com.facebook.samples.litho.documentation.customlayout

import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Layout
import com.facebook.litho.ResourcesScope
import com.facebook.litho.Style
import com.facebook.litho.accessibility.contentDescription
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.key
import com.facebook.litho.kotlin.widget.Image
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.dp
import com.facebook.rendercore.drawableRes
import com.facebook.samples.litho.R
import kotlin.math.abs
import kotlin.math.roundToInt

// start_example
/**
 * Arranges [photos] in rows that fill the maximum width, like a photo collage: each row is scaled
 * so its photos span the width edge to edge. Photos keep their aspect ratios and are never shown
 * larger than their intrinsic size: a row that would scale one up instead takes the height that
 * fits it, and starts at the start edge. [gap] separates the photos from each other and from the
 * edges, and [background], when given, fills the collage behind them and shows through the gaps, so
 * it should be something that scales to any size, such as a colour or a shape drawable.
 *
 * Each row aims for [targetRowHeight] and takes the photos that bring it closest to filling the
 * width; no row is taller than twice that. With an unbounded width, every photo is one row at the
 * target height. The collage fills the maximum width and wraps its rows' height.
 */
@OptIn(ExperimentalLithoApi::class)
class CollageLayout(
    private val photos: List<Component>,
    private val targetRowHeight: Dimen = 120.dp,
    private val gap: Dimen = 4.dp,
    private val background: Component? = null,
    private val style: Style = Style,
) : KComponent() {
  override fun ComponentScope.render(): Component {
    val children = background?.let { listOf(it) + photos } ?: photos
    val photoOffset = children.size - photos.size
    return Layout(children, style = style) { measurables, constraints ->
      val gapPx = gap.toPixels()
      val targetPx = targetRowHeight.toPixels()
      val maxRowPx = 2 * targetPx
      val photoMeasurables = measurables.drop(photoOffset)

      // Unbounded, so each photo reports its intrinsic size, which sets its aspect ratio and the
      // largest it may be shown at.
      val intrinsics = photoMeasurables.map { photo -> photo.measure(SizeConstraints.Unspecified) }
      val aspects = intrinsics.map { intrinsic ->
        if (intrinsic.measuredHeight > 0) {
          intrinsic.measuredWidth.toDouble() / intrinsic.measuredHeight
        } else {
          1.0
        }
      }
      val photoWidth =
          if (constraints.hasBoundedWidth) (constraints.maxWidth - 2 * gapPx).coerceAtLeast(0)
          else 0

      // Each row takes the photos that bring its aspect sum closest to filling the width at the
      // target height.
      val rows = mutableListOf<List<Int>>()
      if (constraints.hasBoundedWidth) {
        val targetRatio = if (targetPx > 0) photoWidth.toDouble() / targetPx else Double.MAX_VALUE
        var first = 0
        while (first < photoMeasurables.size) {
          val row = mutableListOf(first)
          var sum = aspects[first]
          while (
              first + row.size < photoMeasurables.size &&
                  abs(sum + aspects[first + row.size] - targetRatio) < abs(sum - targetRatio)
          ) {
            sum += aspects[first + row.size]
            row.add(first + row.size)
          }
          rows.add(row)
          first += row.size
        }
      } else if (photoMeasurables.isNotEmpty()) {
        rows.add(photoMeasurables.indices.toList())
      }

      val rowOf = IntArray(photoMeasurables.size)
      rows.forEachIndexed { rowIndex, row -> row.forEach { photo -> rowOf[photo] = rowIndex } }
      val rowHeights = IntArray(rows.size)
      val photoWidths = IntArray(photoMeasurables.size)
      rows.forEachIndexed { rowIndex, row ->
        val sum = row.sumOf { aspects[it] }
        // Never larger than intrinsic: the row is at most the shortest photo's height.
        val smallest = row.minOf { intrinsics[it].measuredHeight.coerceAtLeast(1) }
        val gapsWidth = gapPx * (row.size - 1)
        val fitHeight = (photoWidth - gapsWidth).toDouble() / sum
        val cap =
            if (constraints.hasBoundedWidth) minOf(maxRowPx, smallest).toDouble()
            else minOf(targetPx, smallest).toDouble()
        val filled = constraints.hasBoundedWidth && fitHeight <= cap
        val height =
            if (constraints.hasBoundedWidth) minOf(fitHeight, cap).roundToInt().coerceAtLeast(0)
            // Unbounded, fitHeight means nothing: the row keeps the target height.
            else cap.roundToInt().coerceAtLeast(0)
        rowHeights[rowIndex] = height
        if (filled) {
          // Each photo takes its share of the width; the last takes the remainder, so rounding
          // never leaves the row short.
          row.forEachIndexed { position, photo ->
            photoWidths[photo] =
                if (position == row.lastIndex) {
                  (photoWidth - gapsWidth - row.dropLast(1).sumOf { photoWidths[it] })
                      .coerceAtLeast(0)
                } else {
                  (height * aspects[photo]).roundToInt()
                }
          }
        } else {
          row.forEach { photo -> photoWidths[photo] = (height * aspects[photo]).roundToInt() }
        }
      }

      val placeables = photoMeasurables.mapIndexed { photo, measurable ->
        measurable.measure(SizeConstraints.exact(photoWidths[photo], rowHeights[rowOf[photo]]))
      }
      val width =
          if (constraints.hasBoundedWidth) constraints.maxWidth
          else 2 * gapPx + rows.maxOfOrNull { rowWidth(it, photoWidths, gapPx) }.orZero()
      val height = if (rows.isEmpty()) 0 else 2 * gapPx + rowHeights.sum() + gapPx * (rows.size - 1)
      val backgroundPlaceable = background?.let {
        measurables[0].measure(SizeConstraints.exact(width, height))
      }

      layout(width, height) {
        // Placed first, so the photos draw over it.
        backgroundPlaceable?.place(x = 0, y = 0)
        var top = gapPx
        rows.forEachIndexed { rowIndex, row ->
          var start = gapPx
          row.forEach { photo ->
            placeables[photo].placeRelative(start = start, top = top)
            start += photoWidths[photo] + gapPx
          }
          top += rowHeights[rowIndex] + gapPx
        }
      }
    }
  }
}

private fun rowWidth(row: List<Int>, photoWidths: IntArray, gapPx: Int): Int =
    row.sumOf { photoWidths[it] } + gapPx * (row.size - 1)

private fun Int?.orZero(): Int = this ?: 0

// end_example

/**
 * Eight sights across the UK, from Tower Bridge to Durdle Door.
 *
 * Photos: Wikimedia Commons. Tower Bridge by Diliff (CC BY-SA 3.0), Elizabeth Tower by Colin (CC
 * BY-SA 4.0), Stonehenge by Diego Delso (CC BY-SA 4.0), Edinburgh Castle by Daniel Kraft (CC BY-SA
 * 3.0), The Shard by Colin (CC BY-SA 4.0), Roman Baths by Diliff (CC BY 2.5), red telephone box by
 * Christoph Braun (CC0), Durdle Door by Saffron Blaze (CC BY-SA 3.0).
 */
class CollageLayoutExample : KComponent() {
  override fun ComponentScope.render(): Component = CollageLayout(
      photos = PHOTOS.map { (res, name) -> key(name) { Photo(res, name) } },
      background = Image(drawable = drawableRes(R.drawable.collage_backdrop)),
  )
}

private fun ResourcesScope.Photo(res: Int, name: String): Component =
    Image(drawable = drawableRes(res), style = Style.contentDescription(name))

private val PHOTOS: List<Pair<Int, String>> = listOf(
    R.drawable.collage_tower_bridge to "Tower Bridge",
    R.drawable.collage_big_ben to "Elizabeth Tower",
    R.drawable.collage_stonehenge to "Stonehenge",
    R.drawable.collage_edinburgh_castle to "Edinburgh Castle",
    R.drawable.collage_shard to "The Shard",
    R.drawable.collage_roman_baths to "Roman Baths",
    R.drawable.collage_phone_box to "Red telephone box",
    R.drawable.collage_durdle_door to "Durdle Door",
)
