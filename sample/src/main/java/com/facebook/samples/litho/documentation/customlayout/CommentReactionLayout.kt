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
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.view.Shape
import com.facebook.litho.view.background
import com.facebook.litho.view.elevation
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.dp
import com.facebook.rendercore.quantityStringRes
import com.facebook.rendercore.sp
import com.facebook.samples.litho.R
import com.facebook.yoga.YogaAlign

// start_example
/**
 * A comment: [avatar] at the start, [bubble] beside it after [gap], and [reaction] straddling the
 * bubble's bottom-end corner, centred on its bottom edge and overhanging its end by [overhang]. The
 * bubble is as wide as its content, up to the room left beside the avatar, and the reaction follows
 * wherever the bubble ends. A reaction wider than the bubble starts where the bubble does. The row
 * is as wide as what it holds; with an unbounded width, the bubble is as wide as its content.
 */
@OptIn(ExperimentalLithoApi::class)
class CommentReactionLayout(
    private val avatar: Component,
    private val bubble: Component,
    private val reaction: Component,
    private val gap: Dimen = 8.dp,
    private val overhang: Dimen = 4.dp,
    private val style: Style = Style,
) : KComponent() {
  override fun ComponentScope.render(): Component =
      Layout(avatar, bubble, reaction, style = style) { avatar, bubble, reaction, constraints ->
        val overhangPx = overhang.toPixels()
        // The avatar and the reaction keep their own sizes.
        val avatarPlaceable = avatar.measure(SizeConstraints.Unspecified)
        val reactionPlaceable = reaction.measure(SizeConstraints.Unspecified)

        // The bubble wraps its text within what's left of the row, keeping room for the overhang.
        val bubbleStart = avatarPlaceable.width + gap.toPixels()
        val bubbleRoom =
            if (constraints.hasBoundedWidth) {
              (constraints.maxWidth - bubbleStart - overhangPx).coerceAtLeast(0)
            } else {
              SizeConstraints.Infinity
            }
        val bubblePlaceable = bubble.measure(SizeConstraints(maxWidth = bubbleRoom))

        // The reaction is placed from the bubble's measured size: its end past the bubble's end,
        // and its middle on the bubble's bottom edge.
        val bubbleEnd = bubbleStart + bubblePlaceable.width
        val reactionStart = maxOf(bubbleStart, bubbleEnd + overhangPx - reactionPlaceable.width)
        val reactionTop = bubblePlaceable.height - reactionPlaceable.height / 2

        layout(
            width = maxOf(bubbleEnd, reactionStart + reactionPlaceable.width),
            height = maxOf(avatarPlaceable.height, reactionTop + reactionPlaceable.height),
        ) {
          avatarPlaceable.placeRelative(start = 0, top = 0)
          bubblePlaceable.placeRelative(start = bubbleStart, top = 0)
          // Placed last, so it's drawn over the bubble.
          reactionPlaceable.placeRelative(start = reactionStart, top = reactionTop)
        }
      }
}

// end_example

/** A comment by Alex Lee of [length], with 24 reactions on it. */
class CommentReactionLayoutExample(private val length: CommentLength) : KComponent() {
  override fun ComponentScope.render(): Component = CommentReactionLayout(
      avatar = Avatar("AL", CustomLayoutTheme.AvatarColors[0]),
      bubble = CommentBubble("Alex Lee", length.text),
      reaction = ReactionPill("👍❤️😆", 24),
  )
}

/** The comments the demo picks from: a word, a sentence and a paragraph. */
enum class CommentLength(val label: String, val text: String) {
  SHORT("Short", "Stunning!"),
  MEDIUM("Medium", "We went last summer and the view from the top was worth every step."),
  LONG(
      "Long",
      "We went last summer and the view from the top was worth every step. Go early in the " +
          "morning, before the coaches arrive, and bring a coat: the wind up there is something " +
          "else, even in August.",
  ),
}

/** [name] in bold above [text], in a rounded grey bubble. */
private fun ResourcesScope.CommentBubble(name: String, text: String): Component = Column(
    style =
        Style.padding(horizontal = 12.dp, vertical = 8.dp)
            .background(
                CustomLayoutTheme.BubbleIncoming,
                Shape.RoundedRectangle(18.dp),
            ),
) {
  child(
      Text(
          text = name,
          textSize = CustomLayoutTheme.LabelSize,
          textColor = CustomLayoutTheme.TextPrimary,
          textStyle = Typeface.BOLD,
      ),
  )
  child(
      Text(
          text = text,
          textSize = CustomLayoutTheme.LabelSize,
          textColor = CustomLayoutTheme.TextPrimary,
      ),
  )
}

/** [emoji] and [count] in a raised white pill. */
private fun ResourcesScope.ReactionPill(emoji: String, count: Int): Component = Row(
    alignItems = YogaAlign.CENTER,
    style =
        Style.padding(horizontal = 6.dp, vertical = 2.dp)
            .background(
                CustomLayoutTheme.Surface,
                Shape.RoundedRectangle(CustomLayoutTheme.PillRadius),
            )
            .elevation(2.dp)
            .contentDescription(
                quantityStringRes(R.plurals.custom_layout_reactions, count, count),
            ),
) {
  child(Text(text = emoji, textSize = 12.sp))
  child(
      Text(
          text = "$count",
          textSize = CustomLayoutTheme.MetaSize,
          textColor = CustomLayoutTheme.TextSecondary,
          style = Style.margin(start = 4.dp),
      ),
  )
}
