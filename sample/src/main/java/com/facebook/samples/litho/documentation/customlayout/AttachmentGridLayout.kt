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

import android.graphics.Color
import android.graphics.Typeface
import android.widget.ImageView
import androidx.core.text.TextDirectionHeuristicsCompat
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
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.view.backgroundColor
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.dp
import com.facebook.rendercore.drawableRes
import com.facebook.rendercore.quantityStringRes
import com.facebook.rendercore.sp
import com.facebook.rendercore.stringRes
import com.facebook.samples.litho.R
import com.facebook.yoga.YogaAlign
import com.facebook.yoga.YogaJustify

// start_example
/**
 * Lays out the photos attached to a post in equal squares across the maximum width: one photo in a
 * square as wide as the grid, two side by side, three in a row, and four in a 2×2 grid. With more
 * than four, a "+N" count of the rest covers the fourth photo, and the rest are never mounted.
 * [spacing] separates the squares. Each photo is measured at exactly its square's size, so give it
 * a scale type that fills, such as `CENTER_CROP`. With an unbounded width, each square is 160 dp.
 */
@OptIn(ExperimentalLithoApi::class)
class AttachmentGridLayout(
    private val photos: List<Component>,
    private val spacing: Dimen = 2.dp,
    private val style: Style = Style,
) : KComponent() {

  init {
    require(photos.isNotEmpty()) { "An AttachmentGridLayout needs at least one photo." }
  }

  override fun ComponentScope.render(): Component {
    val shownCount = minOf(photos.size, 4)
    val hiddenCount = photos.size - shownCount
    // A Layout can't create children while it measures, so the count is declared here, as the last
    // child.
    val children = if (hiddenCount > 0) photos + MoreCount(hiddenCount) else photos
    return Layout(children, style = style) { measurables, constraints ->
      val spacingPx = spacing.toPixels()
      val columns = if (shownCount == 3) 3 else minOf(shownCount, 2)
      val rows = (shownCount + columns - 1) / columns
      val side =
          if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - spacingPx * (columns - 1)) / columns
          } else {
            160.dp.toPixels()
          }
      val stride = side + spacingPx
      val square = SizeConstraints.exact(side, side)
      // The photos past the fourth are neither measured nor placed, so they're never mounted.
      val shown = measurables.take(shownCount) + measurables.drop(photos.size)
      val placeables = shown.map { child -> child.measure(square) }

      layout(width = stride * columns - spacingPx, height = stride * rows - spacingPx) {
        placeables.forEachIndexed { index, placeable ->
          // The count, after the fourth photo, takes the fourth square, so it's drawn over it.
          val slot = minOf(index, 3)
          placeable.placeRelative(start = slot % columns * stride, top = slot / columns * stride)
        }
      }
    }
  }
}

/** "+[hiddenCount]" in white, centred on a translucent black scrim. */
private fun ResourcesScope.MoreCount(hiddenCount: Int): Component = Column(
    alignItems = YogaAlign.CENTER,
    justifyContent = YogaJustify.CENTER,
    style =
        Style.backgroundColor(Color.argb(0x99, 0, 0, 0))
            .contentDescription(
                quantityStringRes(R.plurals.custom_layout_more_items, hiddenCount, hiddenCount),
            ),
) {
  child(
      Text(
          text = "+$hiddenCount",
          textSize = 28.sp,
          textColor = Color.WHITE,
          textStyle = Typeface.BOLD,
          // Keeps "+3" from reading "3+" in a right-to-left layout.
          textDirection = TextDirectionHeuristicsCompat.LTR,
      ),
  )
}

// end_example

/**
 * The first [photoCount] of six photos of sights across the UK, from 1 to 6, in an attachment grid,
 * each cropped at the centre to fill its square.
 *
 * Photos: Wikimedia Commons. Angel of the North by Mike Peel (CC BY-SA 4.0), Eilean Donan Castle by
 * Diliff (CC BY-SA 3.0), Radcliffe Camera by Julian Herzog (CC BY 4.0), St Michael's Mount by
 * ArildV (CC BY-SA 4.0), Glenfinnan Viaduct by Daniel Kraft (CC BY-SA 3.0), Giant's Causeway by
 * Maarlowes (CC BY-SA 4.0).
 */
class AttachmentGridLayoutExample(private val photoCount: Int) : KComponent() {
  override fun ComponentScope.render(): Component = AttachmentGridLayout(
      photos =
          PHOTOS.take(photoCount).map { (drawable, description) ->
            key(drawable.toString()) {
              Image(
                  drawable = drawableRes(drawable),
                  scaleType = ImageView.ScaleType.CENTER_CROP,
                  style = Style.contentDescription(stringRes(description)),
              )
            }
          },
  )
}

/** Each photo's drawable and its screen reader name: portrait, landscape, square, 4:3 and wide. */
private val PHOTOS: List<Pair<Int, Int>> = listOf(
    R.drawable.custom_layout_photo_angel_of_the_north to
        R.string.custom_layout_photo_angel_of_the_north,
    R.drawable.custom_layout_photo_eilean_donan to R.string.custom_layout_photo_eilean_donan,
    R.drawable.custom_layout_photo_radcliffe_camera to
        R.string.custom_layout_photo_radcliffe_camera,
    R.drawable.custom_layout_photo_glenfinnan_viaduct to
        R.string.custom_layout_photo_glenfinnan_viaduct,
    R.drawable.custom_layout_photo_st_michaels_mount to
        R.string.custom_layout_photo_st_michaels_mount,
    R.drawable.custom_layout_photo_giants_causeway to R.string.custom_layout_photo_giants_causeway,
)
