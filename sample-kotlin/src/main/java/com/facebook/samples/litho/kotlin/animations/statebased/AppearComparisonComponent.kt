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

package com.facebook.samples.litho.kotlin.animations.statebased

import android.graphics.Color
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.ResourcesScope
import com.facebook.litho.Style
import com.facebook.litho.Transition
import com.facebook.litho.animation.AnimatedProperties
import com.facebook.litho.animation.AnimatedVisibility
import com.facebook.litho.animation.DimensionValue
import com.facebook.litho.animation.EnterTransition
import com.facebook.litho.animation.compatSpring
import com.facebook.litho.animation.compatTiming
import com.facebook.litho.animation.expandVertically
import com.facebook.litho.animation.fadeIn
import com.facebook.litho.animation.fadeOut
import com.facebook.litho.animation.scaleIn
import com.facebook.litho.animation.slideInVertically
import com.facebook.litho.animation.transition
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.margin
import com.facebook.litho.core.padding
import com.facebook.litho.core.widthPercent
import com.facebook.litho.flexbox.flex
import com.facebook.litho.key
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.transition.transitionKey
import com.facebook.litho.transition.useTransition
import com.facebook.litho.useState
import com.facebook.litho.view.background
import com.facebook.litho.view.onClick
import com.facebook.rendercore.dp
import com.facebook.rendercore.sp
import com.facebook.samples.litho.kotlin.drawable.RoundedRect

/**
 * Compares `AnimatedVisibility` with legacy `useTransition` appear/disappear, side by side.
 *
 * The `useTransition` column exists only for comparison. Don't copy it: use `AnimatedVisibility`
 * for content that enters and exits.
 * - **Remount** replaces both columns with new components. Legacy appear runs for new content, so
 *   the `AnimatedVisibility` cards set `animateInitialEnter = true` to match.
 * - **Initial enter** toggles that flag. It also remounts both columns, because the flag only
 *   applies to a container's first mount. Off shows the `AnimatedVisibility` default: new content
 *   appears at rest.
 * - **Hide all / Show all** toggles every card. `AnimatedVisibility` keeps exiting content in
 *   layout until its exit settles; legacy removes it from layout at once and fades it out on top.
 * - **Below**: `AnimatedVisibility` reflows siblings only through size effects (Expand), so the row
 *   also uses `Style.transition { bounds }` to move smoothly. Legacy moves it with a keyed `Y`
 *   transition.
 */
@OptIn(ExperimentalLithoApi::class)
class AppearComparisonComponent : KComponent() {

  override fun ComponentScope.render(): Component {
    val generation = useState { 0 }
    val visible = useState { true }
    val initialEnter = useState { true }

    return DemoSurface {
      child(SectionTitle("AnimatedVisibility vs useTransition"))
      child(
          Row(style = Style.margin(bottom = 12.dp)) {
            child(
                DemoButton(
                    "Remount",
                    style = Style.margin(end = 8.dp).onClick { generation.update { it + 1 } },
                ),
            )
            child(
                DemoButton(
                    if (visible.value) "Hide all" else "Show all",
                    style = Style.margin(end = 8.dp).onClick { visible.update { !it } },
                ),
            )
            child(
                DemoButton(
                    "Initial enter",
                    selected = initialEnter.value,
                    style =
                        Style.onClick {
                          initialEnter.update { !it }
                          generation.update { it + 1 }
                        },
                ),
            )
          },
      )
      child(StatusRow("Mounts", "${generation.value + 1}"))
      child(
          Row {
            child(
                Column(style = Style.flex(grow = 1f, basis = 0.dp).margin(end = 6.dp)) {
                  child(ColumnTitle("AnimatedVisibility"))
                  // A new key makes new components, which mount for the first time.
                  child(
                      key("av-${generation.value}") { AvCards(visible.value, initialEnter.value) },
                  )
                  child(BelowRow(Style.transition { bounds = compatSpring() }))
                },
            )
            child(
                Column(style = Style.flex(grow = 1f, basis = 0.dp).margin(start = 6.dp)) {
                  child(ColumnTitle("useTransition"))
                  child(
                      key("legacy-${generation.value}") {
                        LegacyCards(visible.value, generation.value)
                      },
                  )
                },
            )
          },
      )
    }
  }
}

/** Fade, scale and slide duration on both sides; sizes and positions use the default spring. */
private const val FADE_MS = 600

private enum class CardKind(val title: String) {
  FADE("Fade"),
  POP("Slide + scale"),
  EXPAND("Expand"),
}

@OptIn(ExperimentalLithoApi::class)
private fun CardKind.enter(): EnterTransition =
    when (this) {
      CardKind.FADE -> fadeIn(compatTiming(FADE_MS))
      CardKind.POP ->
          fadeIn(compatTiming(FADE_MS)) +
              scaleIn(compatTiming(FADE_MS), initialScale = 0.8f) +
              slideInVertically(compatTiming(FADE_MS)) { it / 2 }
      CardKind.EXPAND -> fadeIn(compatTiming(FADE_MS)) + expandVertically(compatSpring())
    }

@OptIn(ExperimentalLithoApi::class)
private class AvCards(private val visible: Boolean, private val initialEnter: Boolean) :
    KComponent() {
  override fun ComponentScope.render(): Component = Column {
    for (kind in CardKind.entries) {
      child(
          AnimatedVisibility(
              visible = visible,
              animateInitialEnter = initialEnter,
              enter = kind.enter(),
              exit = fadeOut(compatTiming(FADE_MS)),
              style = Style.margin(bottom = 10.dp),
          ) {
            CardBody(kind.title)
          },
      )
    }
  }
}

/**
 * The legacy column, for comparison only. Transition keys include [generation], so a remount reads
 * as new content: the old keys leave at once and the new ones appear.
 */
@Suppress("DEPRECATION")
private class LegacyCards(private val visible: Boolean, private val generation: Int) :
    KComponent() {
  override fun ComponentScope.render(): Component {
    fun transitionId(kind: CardKind) = "legacy-${kind.name}-$generation"
    val below = "legacy-below-$generation"
    useTransition(
        Transition.parallel(
            Transition.create(Transition.TransitionKeyType.GLOBAL, transitionId(CardKind.FADE))
                .animate(AnimatedProperties.ALPHA)
                .appearFrom(0f)
                .disappearTo(0f)
                .animator(Transition.timing(FADE_MS)),
            Transition.create(Transition.TransitionKeyType.GLOBAL, transitionId(CardKind.POP))
                .animate(AnimatedProperties.ALPHA)
                .appearFrom(0f)
                .disappearTo(0f)
                .animator(Transition.timing(FADE_MS)),
            Transition.create(Transition.TransitionKeyType.GLOBAL, transitionId(CardKind.POP))
                .animate(AnimatedProperties.SCALE)
                .appearFrom(0.8f)
                .animator(Transition.timing(FADE_MS)),
            Transition.create(Transition.TransitionKeyType.GLOBAL, transitionId(CardKind.POP))
                .animate(AnimatedProperties.Y)
                .appearFrom(DimensionValue.heightPercentageOffset(50f))
                .animator(Transition.timing(FADE_MS)),
            Transition.create(Transition.TransitionKeyType.GLOBAL, transitionId(CardKind.EXPAND))
                .animate(AnimatedProperties.ALPHA)
                .appearFrom(0f)
                .disappearTo(0f)
                .animator(Transition.timing(FADE_MS)),
            Transition.create(Transition.TransitionKeyType.GLOBAL, transitionId(CardKind.EXPAND))
                .animate(AnimatedProperties.HEIGHT)
                .appearFrom(0f)
                .animator(Transition.SPRING_WITH_OVERSHOOT),
            Transition.create(Transition.TransitionKeyType.GLOBAL, below)
                .animate(AnimatedProperties.Y)
                .animator(Transition.SPRING_WITH_OVERSHOOT),
        ),
    )
    return Column {
      if (visible) {
        for (kind in CardKind.entries) {
          child(
              CardBody(
                  kind.title,
                  Style.margin(bottom = 10.dp)
                      .transitionKey(
                          context,
                          transitionId(kind),
                          Transition.TransitionKeyType.GLOBAL,
                      ),
              ),
          )
        }
      }
      child(BelowRow(Style.transitionKey(context, below, Transition.TransitionKeyType.GLOBAL)))
    }
  }
}

private fun ResourcesScope.CardBody(title: String, style: Style = Style): Component = Column(
    style =
        style.widthPercent(100f).padding(all = 14.dp).background(RoundedRect(0xFF102A43, 14.dp)),
) {
  child(Text(title, textSize = 15.sp, textColor = Color.WHITE))
}

private fun ResourcesScope.ColumnTitle(text: String): Component = Text(
    text,
    textSize = 13.sp,
    textColor = 0xFF64748B.toInt(),
    style = Style.margin(bottom = 8.dp),
)

private fun ResourcesScope.BelowRow(style: Style): Component = Column(
    style =
        style.widthPercent(100f).padding(all = 14.dp).background(RoundedRect(0xFFEFF6FF, 14.dp)),
) {
  child(Text("Below", textSize = 13.sp, textColor = 0xFF0F172A.toInt()))
}
