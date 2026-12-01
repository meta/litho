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

import android.graphics.Typeface
import android.widget.ImageView
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Layout
import com.facebook.litho.ResourcesScope
import com.facebook.litho.Style
import com.facebook.litho.accessibility.contentDescription
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.margin
import com.facebook.litho.core.padding
import com.facebook.litho.flexbox.aspectRatio
import com.facebook.litho.kotlin.widget.Image
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.widget.TextAlignment
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.dp
import com.facebook.rendercore.drawableRes
import com.facebook.rendercore.sp
import com.facebook.rendercore.stringRes
import com.facebook.samples.litho.R
import com.facebook.yoga.YogaAlign

// start_example
/**
 * A profile header: [cover] across the whole width, [avatar] centred on the seam between the cover
 * and what's below it, half over each, and [details] centred below the avatar after [gap]. The
 * cover is measured at the full width and takes the height its own size props give it, such as an
 * aspect ratio, and the avatar is placed from that measured height, so it stays on the seam
 * whatever height the cover ends up. With an unbounded width, the header is as wide as the widest
 * of the three.
 */
@OptIn(ExperimentalLithoApi::class)
class ProfileHeaderLayout(
    private val cover: Component,
    private val avatar: Component,
    private val details: Component,
    private val gap: Dimen = 8.dp,
    private val style: Style = Style,
) : KComponent() {
  override fun ComponentScope.render(): Component =
      Layout(cover, avatar, details, style = style) { cover, avatar, details, constraints ->
        val avatarPlaceable = avatar.measure(SizeConstraints.Unspecified)
        // Below the avatar, the details may be as tall as they need.
        val detailsPlaceable =
            details.measure(
                constraints.copy(minWidth = 0, minHeight = 0, maxHeight = SizeConstraints.Infinity),
            )
        val width =
            if (constraints.hasBoundedWidth) constraints.maxWidth
            else maxOf(avatarPlaceable.width, detailsPlaceable.width)
        val coverPlaceable = cover.measure(SizeConstraints(minWidth = width, maxWidth = width))

        // The seam is wherever the cover's measured height puts it.
        val seam = coverPlaceable.height
        val avatarTop = seam - avatarPlaceable.height / 2
        val detailsTop = avatarTop + avatarPlaceable.height + gap.toPixels()

        layout(width = width, height = detailsTop + detailsPlaceable.height) {
          coverPlaceable.placeRelative(start = 0, top = 0)
          // Placed after the cover, so it's drawn over it.
          avatarPlaceable.placeRelative(
              start = (width - avatarPlaceable.width) / 2,
              top = avatarTop,
          )
          detailsPlaceable.placeRelative(
              start = (width - detailsPlaceable.width) / 2,
              top = detailsTop,
          )
        }
      }
}

// end_example

/**
 * Alex Lee's profile header, under a 2.5:1 cover photo of Eilean Donan Castle.
 *
 * Cover photo: Eilean Donan Castle by Diliff, Wikimedia Commons, CC BY-SA 3.0.
 */
class ProfileHeaderLayoutExample : KComponent() {
  override fun ComponentScope.render(): Component = ProfileHeaderLayout(
      cover =
          Image(
              drawable = drawableRes(R.drawable.custom_layout_photo_eilean_donan),
              scaleType = ImageView.ScaleType.CENTER_CROP,
              style =
                  Style.aspectRatio(2.5f)
                      .contentDescription(stringRes(R.string.custom_layout_photo_eilean_donan)),
          ),
      avatar =
          Avatar(
              "AL",
              CustomLayoutTheme.AvatarColors[0],
              size = 96.dp,
              textSize = 32.sp,
          ),
      details =
          ProfileDetails("Alex Lee", "Castles, coastlines and viaducts, one weekend at a time."),
      style = Style.padding(bottom = CustomLayoutTheme.Padding),
  )
}

/** [name] in bold above [bio], both centred. */
private fun ResourcesScope.ProfileDetails(name: String, bio: String): Component = Column(
    alignItems = YogaAlign.CENTER,
    style = Style.padding(horizontal = CustomLayoutTheme.Padding),
) {
  child(
      Text(
          text = name,
          textSize = 20.sp,
          textColor = CustomLayoutTheme.TextPrimary,
          textStyle = Typeface.BOLD,
      ),
  )
  child(
      Text(
          text = bio,
          textSize = CustomLayoutTheme.LabelSize,
          textColor = CustomLayoutTheme.TextSecondary,
          alignment = TextAlignment.CENTER,
          style = Style.margin(top = 4.dp),
      ),
  )
}
