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
import com.facebook.litho.Value
import com.facebook.litho.animation.AnimatedContent
import com.facebook.litho.animation.AnimatedVisibility
import com.facebook.litho.animation.SizeTransform
import com.facebook.litho.animation.expandHorizontally
import com.facebook.litho.animation.fadeIn
import com.facebook.litho.animation.fadeOut
import com.facebook.litho.animation.shrinkHorizontally
import com.facebook.litho.animation.transition
import com.facebook.litho.animation.tween
import com.facebook.litho.animation.useAnimatedDimen
import com.facebook.litho.animation.width
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.margin
import com.facebook.litho.core.padding
import com.facebook.litho.core.width
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.kotlin.widget.VerticalScroll
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.useCoroutine
import com.facebook.litho.useState
import com.facebook.litho.view.backgroundColor
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.dp
import com.facebook.rendercore.ms
import com.facebook.rendercore.sp
import kotlinx.coroutines.delay

private val BoxSize = 40.dp
private val ExpandedWidth = 140.dp
private val CollapsedWidth = 20.dp
private val AnimationDuration = 800.ms
private const val TOGGLE_INTERVAL_MS = 2_500L
private const val LEADING_COLOR = 0xFF9E9E9E.toInt()
private const val TRAILING_COLOR = 0xFF34A853.toInt()

class CustomLayoutAnimationsDemo : KComponent() {
  override fun ComponentScope.render(): Component = VerticalScroll { AnimationExamples() }
}

@OptIn(ExperimentalLithoApi::class)
private class AnimationExamples : KComponent() {
  override fun ComponentScope.render(): Component {
    val expanded = useState { false }
    useCoroutine(Unit) {
      while (true) {
        delay(TOGGLE_INTERVAL_MS)
        expanded.update { !it }
      }
    }

    val isExpanded = expanded.value
    val targetWidth = if (isExpanded) ExpandedWidth else CollapsedWidth
    val animatedWidth = useAnimatedDimen(targetWidth, tween(AnimationDuration))
    val animatedGap =
        useAnimatedDimen(if (isExpanded) ExpandedWidth else 0.dp, tween(AnimationDuration))

    return Column(style = Style.padding(all = 12.dp), gap = 4.dp) {
      child(Text(text = "Yoga vs. Custom Layout", textSize = 16.sp))
      child(
          Text(
              text = "Each pair: Yoga Row (top), custom Layout (bottom). Toggles every 2.5 s.",
              textSize = 11.sp,
              includeFontPadding = false,
          ),
      )
      child(
          SizeComparison("1. AnimatedVisibility expand/shrink") {
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandHorizontally(AnimationDuration),
                exit = shrinkHorizontally(AnimationDuration),
            ) {
              Box(0xFF1976D2.toInt(), Style.width(ExpandedWidth))
            }
          },
      )
      child(
          SizeComparison("2. AnimatedContent + SizeTransform") {
            AnimatedContent(
                targetState = targetWidth,
                transitionSpec = {
                  enter = fadeIn(tween(AnimationDuration))
                  exit = fadeOut(tween(AnimationDuration))
                  sizeTransform = SizeTransform { _, _ -> tween(AnimationDuration) }
                },
            ) { width ->
              Box(0xFFFF9800.toInt(), Style.width(width))
            }
          },
      )
      child(
          SizeComparison("3. Style.width(useAnimatedDimen)") {
            Box(0xFF8E44AD.toInt(), Style.width(animatedWidth))
          },
      )
      child(
          SizeComparison("4. Style.transition size(reflow = true)") {
            Box(
                0xFF10A7A0.toInt(),
                Style.width(targetWidth).transition {
                  size(tween(AnimationDuration), reflow = true)
                },
            )
          },
      )
      child(
          SizeComparison("5. Style.transition bounds (visual only)") {
            Box(
                0xFFD63C3C.toInt(),
                Style.width(targetWidth).transition { bounds = tween(AnimationDuration) },
            )
          },
      )
      child(
          Comparison(
              title = "6. Animated value read in the layout function",
              yoga = YogaRow(Row(style = Style.width(animatedGap))),
              custom = CustomRow(gap = animatedGap),
          ),
      )
    }
  }
}

@OptIn(ExperimentalLithoApi::class)
private fun ResourcesScope.SizeComparison(title: String, middle: () -> Component): Component =
    Comparison(title, yoga = YogaRow(middle()), custom = CustomRow(middle()))

private fun ResourcesScope.Comparison(
    title: String,
    yoga: Component,
    custom: Component,
): Component = Column {
  child(Text(text = title, textSize = 12.sp, includeFontPadding = false))
  child(LabelledRow("Yoga", yoga))
  child(LabelledRow("Layout", custom, style = Style.margin(top = 2.dp)))
}

private fun ResourcesScope.LabelledRow(
    label: String,
    row: Component,
    style: Style = Style,
): Component =
    Row(style = style) {
      child(
          Text(
              text = label,
              textSize = 10.sp,
              includeFontPadding = false,
              style = Style.width(44.dp),
          ),
      )
      child(row)
    }

private fun YogaRow(middle: Component): Component = Row {
  child(Box(LEADING_COLOR))
  child(middle)
  child(Box(TRAILING_COLOR))
}

@OptIn(ExperimentalLithoApi::class)
private fun CustomRow(middle: Component? = null, gap: Value<Dimen>? = null): Component {
  val blocks = listOfNotNull(Box(LEADING_COLOR), middle, Box(TRAILING_COLOR))
  return Layout(blocks) { children, constraints ->
    val spacing = gap?.value?.toPixels() ?: 0
    val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
    val boxes = children.map { it.measure(childConstraints) }
    layout(width = boxes.sumOf { it.width } + spacing, height = boxes.maxOf { it.height }) {
      var start = 0
      boxes.forEachIndexed { index, box ->
        box.placeRelative(start = start, top = 0)
        start += box.width
        if (index == 0) start += spacing
      }
    }
  }
}

private fun Box(color: Int, style: Style = Style.width(BoxSize)): Component =
    Row(style = style.height(BoxSize).backgroundColor(color))
