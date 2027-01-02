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

package com.facebook.litho.animation

import android.view.View
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.Value
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.annotations.Hook
import com.facebook.litho.binders.onBindViewWithDescription
import com.facebook.litho.flexbox.alignSelf
import com.facebook.litho.getUpdatedState
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.onCleanup
import com.facebook.litho.useEffect
import com.facebook.litho.useState
import com.facebook.rendercore.IntSize
import com.facebook.yoga.YogaAlign
import kotlin.math.abs

/**
 * A container that animates its [content] entering and exiting the render tree.
 *
 * When [visible] transitions `false -> true`, the content is mounted and the [enter] animation
 * plays. When [visible] transitions `true -> false`, the [exit] animation plays and the content is
 * kept mounted (in this container's own subtree) until the animation settles, then unmounted. This
 * is the "container-owned retention" model — the same one Jetpack Compose uses by keeping exiting
 * content in composition. No `DisappearingHost` / rendercore machinery is involved.
 *
 * Content that is visible from the start appears at rest, unless [animateInitialEnter] is set.
 *
 * ```kotlin
 * child(AnimatedVisibility(visible = show) { Text(text = "Hello") })
 *
 * child(
 *     AnimatedVisibility(
 *         visible = expanded,
 *         enter = fadeIn(tween(300.ms)) + slideInVertically { -it },
 *         exit = fadeOut(tween(200.ms)) + slideOutVertically { it },
 *     ) { ExpandedContent() })
 * ```
 *
 * @param visible Whether the content should be visible.
 * @param enter The enter animation. Defaults to [fadeIn].
 * @param exit The exit animation. Defaults to [fadeOut].
 * @param style Style applied to the animation wrapper.
 * @param label Debug label for the underlying transition.
 * @param onSettled Called asynchronously for the latest committed [visible] value after owned
 *   effects settle. For hidden content, removal is requested first. Initial content reports only
 *   when [visible] and [animateInitialEnter] are both true. With no enter effects, the initial
 *   enter settles when the content commits. Uses the latest committed callback; nested animations
 *   are excluded. Does not guarantee unmount or draw.
 * @param playback Optional durable control of all retained enter and exit animations.
 * @param animateInitialEnter Whether the [enter] animation plays when content that is visible from
 *   the start first mounts. The first committed render chooses this policy. Defaults to false:
 *   initial content appears at rest. Content laid out before it is shown, such as a prefetched list
 *   item, animates once it mounts. Applies to the initial mount of each container lifetime:
 *   removing the container and adding a new one replays [enter] when enabled. Later entrances
 *   always animate; changing this after mount has no effect. If the first commit is visible and
 *   [content] returns `null`, a child that arrives while [visible] stays true appears at rest. To
 *   animate its arrival, set [visible] when the content is ready.
 * @param content Builder for the child component to animate.
 */
@ExperimentalLithoApi
class AnimatedVisibility(
    private val visible: Boolean,
    private val enter: EnterTransition = fadeIn(),
    private val exit: ExitTransition = fadeOut(),
    private val style: Style = Style,
    private val label: String = "AnimatedVisibility",
    private val onSettled: ((Boolean) -> Unit)? = null,
    private val playback: AnimationPlayback? = null,
    private val animateInitialEnter: Boolean = false,
    private val content: ComponentScope.() -> Component?,
) : KComponent() {

  override fun ComponentScope.render(): Component? {
    // Set to true only by a committed visible render, or when its held entrance starts: an earlier
    // resolve may be discarded.
    val keepMounted = useState { false }
    val visibilityState = useVisibilityState(visible)
    val settlement = visibilityState.settlement
    val entersInitially = animateInitialEnter && visible
    val initiallyEntered = visible && !entersInitially
    // Initial size-entry policy belongs to the first committed render.
    val sizeSettlement = visibilityState.sizeSettlement

    // Map the Boolean `visible` prop to the three-state lifecycle:
    // - BeforeEnter: hidden, with no retained content (keepMounted false, visible false)
    // - Visible: currently visible
    // - AfterExit: was visible, now exiting (keepMounted still true from enter)
    val targetState =
        when {
          visible -> EnterExitState.Visible
          keepMounted.value -> EnterExitState.AfterExit
          else -> EnterExitState.BeforeEnter
        }

    val transition = useAnimationGroup(
        targetState,
        initialState = if (entersInitially) EnterExitState.BeforeEnter else targetState,
        label = label,
        playback = playback,
        onSettled = null,
    )
    val driver = transition.state.driver
    val releaseHeldEnter =
        if (visibilityState.initialEnterHeld == false) null
        else
            fun() {
              if (visibilityState.initialEnterHeld != true) return
              visibilityState.initialEnterHeld = false
              driver.release()
              keepMounted.update(true)
            }

    // Allocate effect slots unconditionally (before the unmount guard) so the slot count is stable.
    val progresses = buildEnterExitProgresses(transition, enter.data, exit.data)

    val hasDrawEffect = enter.data.hasDrawEffect || exit.data.hasDrawEffect
    val hasExitAnimation = exit.data.hasEffects

    val child = if (visible || keepMounted.value) content() else null

    // Content shown since creation without an initial enter, or re-shown mid-exit, doesn't expand
    // from the enter transition's initial size; content entering does, until its first size mounts.
    // Only content laid out in a container has a size to wait on.
    val size =
        if (child == null) null
        else
            enterExitSizeSpec(
                target = targetState,
                enterData = enter.data,
                exitData = exit.data,
                entering = visible && sizeSettlement.isEnteringForInitialState(initiallyEntered),
                observer = sizeSettlement,
                playback = playback,
            )
    val bindsHeldEnter = releaseHeldEnter != null && hasDrawEffect
    val canPlayHeldEnter = child != null && (bindsHeldEnter || size != null)

    useEffect(Unit) { onCleanup { settlement.unmount() } }

    // Public generations follow visible; the internal AfterExit -> BeforeEnter reset is silent.
    useEffect(transition) {
      sizeSettlement.commitInitialState(initiallyEntered || (visible && child == null))
      val initialCommit = settlement.commit(visible, onSettled, context)
      // An opted-in initial enter is a real generation, reported like any later one.
      if (initialCommit) {
        // A layout's effects can run before its tree attaches, so its motion waits for the mount.
        val holds = entersInitially && transition.state.hasAnimator
        if (holds) driver.hold()
        visibilityState.initialEnterHeld = holds
        if (entersInitially) settlement.restart()
      }
      // Render snapshots exclude queued updates; committed intent must override them. A held enter
      // hasn't shown anything to retain.
      if (visibilityState.initialEnterHeld != true) {
        if (visible) keepMounted.update(true)
      } else if (!visible) {
        // Hidden before it played: drop it rather than exit content that never showed.
        visibilityState.initialEnterHeld = false
        driver.release()
      } else if (!canPlayHeldEnter) {
        transition.state.finish()
        releaseHeldEnter?.invoke()
      }
      val reportSettled = report@{
        if (transition.state.targetState != targetState) return@report
        val drawSettled =
            targetState == EnterExitState.BeforeEnter ||
                (!visible && !hasExitAnimation) ||
                !transition.state.hasAnimator
        // An exiting child can still overflow after settling, until its removal mounts.
        sizeSettlement.setContentTransitionActive(
            size != null && (targetState == EnterExitState.AfterExit || !drawSettled),
        )
        if (!drawSettled || (size != null && !sizeSettlement.isSettledFor(targetState))) {
          return@report
        }
        if (!visible) {
          keepMounted.update(false)
          sizeSettlement.reenter()
        }
        settlement.complete()
      }
      transition.state.onStateSettled = reportSettled
      sizeSettlement.onChanged =
          if (releaseHeldEnter != null && visibilityState.initialEnterHeld == true) {
            {
              releaseHeldEnter()
              reportSettled()
            }
          } else reportSettled
      reportSettled()
      onCleanup {
        transition.state.onStateSettled = null
        sizeSettlement.onChanged = null
      }
    }

    if (child == null) {
      return null
    }
    val wrapperStyle =
        sizeSettlement.applySizeStyle(Style.alignSelf(YogaAlign.FLEX_START) + style, size)
    return applyEnterExitContent(
        progresses,
        transition,
        enter.data,
        exit.data,
        if (bindsHeldEnter) {
          wrapperStyle.onMount("releaseHeldEnter", driver, releaseHeldEnter)
        } else {
          wrapperStyle
        },
        child,
    )
  }
}

/** Runs [block] each time the view mounts, and again when [key] changes. */
@ExperimentalLithoApi
private fun Style.onMount(name: String, key: Any, block: () -> Unit): Style =
    onBindViewWithDescription({ name }, key) {
      block()
      onUnbind {}
    }

@ExperimentalLithoApi
private val TransitionData.hasDrawEffect: Boolean
  get() = fade != null || scale != null || slide != null

@ExperimentalLithoApi
private val TransitionData.hasEffects: Boolean
  get() = hasDrawEffect || changeSize != null

@Hook
private fun ComponentScope.useVisibilityState(visible: Boolean): VisibilityState = getUpdatedState {
  VisibilityState(visible)
}

private class VisibilityState(initiallyVisible: Boolean) {
  val settlement = AnimationSettlement(initiallyVisible)
  val sizeSettlement = ContainerSizeSettlement(entered = false)

  /**
   * Whether the initial enter waits for its content to mount. Layouts resolved before the first
   * commit (`null`) also carry its release signal. Also read during resolve.
   */
  @Volatile var initialEnterHeld: Boolean? = null
}

/**
 * The size of an animated container's enter/exit content, or null when neither [enterData] nor
 * [exitData] changes size. Headed for [target]: an exit animates to the exit's target size; an
 * enter to the content's full size, from the enter's initial size while [entering]. A content size
 * change while the size is at rest is followed at once.
 */
@ExperimentalLithoApi
internal fun enterExitSizeSpec(
    target: EnterExitState,
    enterData: TransitionData,
    exitData: TransitionData,
    entering: Boolean,
    observer: ContainerSizeObserver,
    playback: AnimationPlayback?,
): ContainerSizeSpec? {
  val enterSize = enterData.changeSize
  val exitSize = exitData.changeSize
  if (enterSize == null && exitSize == null) return null
  val exiting = target == EnterExitState.AfterExit
  val spec = (if (exiting) exitSize?.spec else enterSize?.spec) ?: defaultSizeSpec
  val active = activeChangeSize(exiting, enterData, exitData)
  return ContainerSizeSpec(
      transform = FixedSizeTransform(spec, active.clip),
      targetContentSize = if (exiting) exitSize?.size else null,
      initialContentSize = if (entering) enterSize?.size else null,
      animatesContentChanges = false,
      token = target,
      observer = observer,
      playback = playback,
      contentAnchor = active.anchor,
  )
}

/** The size effect in play: the exit's while [exiting], else the enter's, or the other if unset. */
@ExperimentalLithoApi
private fun activeChangeSize(
    exiting: Boolean,
    enterData: TransitionData,
    exitData: TransitionData,
): ChangeSizeData = checkNotNull(
    if (exiting) exitData.changeSize ?: enterData.changeSize
    else enterData.changeSize ?: exitData.changeSize,
)

/**
 * The per-effect animated progress values for an enter/exit transition (null when not declared).
 */
@ExperimentalLithoApi
internal class EnterExitProgresses(
    val fade: Value<Float>?,
    val scale: Value<Float>?,
    val slide: Value<Float>?,
)

/**
 * Allocates the animation slots for the enter/exit effects, driven by [transition].
 *
 * **Must be called unconditionally on every render** (before any early `return null`): the group's
 * slot count/order must be invariant across renders, which `useAnimationGroup` enforces. Building
 * these after an early return (e.g. while unmounted) would change the slot count and trip the
 * stable-snapshot check.
 */
@ExperimentalLithoApi
internal fun buildEnterExitProgresses(
    transition: AnimationGroup<EnterExitState>,
    enterData: TransitionData,
    exitData: TransitionData,
): EnterExitProgresses {
  // Claim all three slots every render, in a fixed order, so the group's count/order is invariant.
  // Each effect is exposed for binding only when actually declared; an absent effect keeps its
  // resting slot but is returned as null, so no binder runs for it. Size isn't a slot: it animates
  // through layout ([enterExitSizeSpec]).
  val fade = createFadeAnimation(transition, enterData.fade, exitData.fade)
  val scale = createScaleAnimation(transition, enterData.scale, exitData.scale)
  val slide = createSlideAnimation(transition, enterData.slide, exitData.slide)
  return EnterExitProgresses(
      fade = if (enterData.fade != null || exitData.fade != null) fade else null,
      scale = if (enterData.scale != null || exitData.scale != null) scale else null,
      slide = if (enterData.slide != null || exitData.slide != null) slide else null,
  )
}

/**
 * Wraps [child] in a [Row] with the [progresses] applied as bind-phase view-property binders.
 * Shared by [AnimatedVisibility] and `AnimatedContent`'s slots. Call after content has been
 * resolved.
 *
 * Adding or dropping a size style preserves [child]'s state.
 */
@ExperimentalLithoApi
internal fun applyEnterExitContent(
    progresses: EnterExitProgresses,
    transition: AnimationGroup<EnterExitState>,
    enterData: TransitionData,
    exitData: TransitionData,
    baseStyle: Style,
    child: Component,
): Component {
  var style = baseStyle
  progresses.fade?.let { style = style.alpha(it) }
  progresses.scale?.let { scale ->
    val isExiting = transition.targetState == EnterExitState.AfterExit
    val origin =
        if (isExiting) {
          exitData.scale?.transformOrigin
              ?: enterData.scale?.transformOrigin
              ?: TransformOrigin.Center
        } else {
          enterData.scale?.transformOrigin
              ?: exitData.scale?.transformOrigin
              ?: TransformOrigin.Center
        }
    style = style.scaleWithOriginBinder(scale, origin)
  }
  progresses.slide?.let { style = style.slideBinder(it, enterData.slide, exitData.slide) }
  return Row(style = style) { child(child) }
}

// ── Per-effect animation builders ──
//
// Each maps an EnterExitState to a target value. Fade and scale map each state to a direct value.
// Slide uses signed encoding (BeforeEnter = -1, Visible = 0, AfterExit = 1) so the
// bind-time binder can tell enter from exit and pick the right offset.

@ExperimentalLithoApi
private fun createFadeAnimation(
    transition: AnimationGroup<EnterExitState>,
    enterFade: FadeData?,
    exitFade: FadeData?,
): Value<Float> =
    transition.animateFloat(
        label = "fade",
        transitionSpec = {
          when {
            EnterExitState.BeforeEnter.isTransitioningTo(EnterExitState.Visible) ->
                enterFade?.spec ?: defaultSpec
            EnterExitState.AfterExit.isTransitioningTo(EnterExitState.Visible) ->
                enterFade?.spec ?: defaultSpec
            EnterExitState.Visible.isTransitioningTo(EnterExitState.AfterExit) ->
                exitFade?.spec ?: defaultSpec
            else -> defaultSpec
          }
        },
    ) { state ->
      when (state) {
        EnterExitState.BeforeEnter -> enterFade?.alpha ?: 1f
        EnterExitState.Visible -> 1f
        EnterExitState.AfterExit -> exitFade?.alpha ?: 1f
      }
    }

@ExperimentalLithoApi
private fun createScaleAnimation(
    transition: AnimationGroup<EnterExitState>,
    enterScale: ScaleData?,
    exitScale: ScaleData?,
): Value<Float> =
    transition.animateFloat(
        label = "scale",
        transitionSpec = {
          when {
            EnterExitState.BeforeEnter.isTransitioningTo(EnterExitState.Visible) ->
                enterScale?.spec ?: defaultSpec
            EnterExitState.AfterExit.isTransitioningTo(EnterExitState.Visible) ->
                enterScale?.spec ?: defaultSpec
            EnterExitState.Visible.isTransitioningTo(EnterExitState.AfterExit) ->
                exitScale?.spec ?: defaultSpec
            else -> defaultSpec
          }
        },
    ) { state ->
      when (state) {
        EnterExitState.BeforeEnter -> enterScale?.scale ?: 1f
        EnterExitState.Visible -> 1f
        EnterExitState.AfterExit -> exitScale?.scale ?: 1f
      }
    }

@ExperimentalLithoApi
private fun createSlideAnimation(
    transition: AnimationGroup<EnterExitState>,
    enterSlide: SlideData?,
    exitSlide: SlideData?,
): Value<Float> =
    transition.animateFloat(
        label = "slide",
        transitionSpec = {
          when {
            EnterExitState.BeforeEnter.isTransitioningTo(EnterExitState.Visible) ->
                enterSlide?.spec ?: defaultSpec
            EnterExitState.AfterExit.isTransitioningTo(EnterExitState.Visible) ->
                enterSlide?.spec ?: defaultSpec
            EnterExitState.Visible.isTransitioningTo(EnterExitState.AfterExit) ->
                exitSlide?.spec ?: defaultSpec
            else -> defaultSpec
          }.withDefaultVisibilityThreshold(0.001f)
        },
    ) { state ->
      when (state) {
        EnterExitState.BeforeEnter -> if (enterSlide == null) 0f else -1f
        EnterExitState.Visible -> 0f
        EnterExitState.AfterExit -> if (exitSlide == null) 0f else 1f
      }
    }

/** Lazily-initialized default spec (a snap) for effect slots that don't specify their own. */
@ExperimentalLithoApi private val defaultSpec: FiniteAnimationSpec<Float> by lazy { snap() }

/** As [defaultSpec], for a size. */
@ExperimentalLithoApi private val defaultSizeSpec: FiniteAnimationSpec<IntSize> by lazy { snap() }

// ── Bind-time binders (mount-content view-property writes) ──

/** Applies scale + pivot, resolving the pivot from [origin] against the view's measured size. */
@ExperimentalLithoApi
private fun Style.scaleWithOriginBinder(scale: Value<Float>, origin: TransformOrigin): Style =
    onBindViewWithValue(name = { "scale" }, value = scale, defaultValue = 1f) { s: Float ->
      this.pivotX = this.width * origin.pivotFractionX
      this.pivotY = this.height * origin.pivotFractionY
      this.scaleX = s
      this.scaleY = s
    }

/**
 * Applies translation from signed progress: negative (entering) uses the enter offset, positive
 * (exiting) the exit offset. The magnitude is the interpolation fraction.
 */
@ExperimentalLithoApi
private fun Style.slideBinder(
    progress: Value<Float>,
    enterSlide: SlideData?,
    exitSlide: SlideData?,
): Style =
    onBindViewWithValue(name = { "slide" }, value = progress, defaultValue = 0f) { p: Float ->
      val fraction = abs(p)
      val slide = if (p < 0f) enterSlide else exitSlide
      if (fraction < 0.001f || slide == null) {
        this.translationX = 0f
        this.translationY = 0f
      } else {
        // Container-relative offsets measure across the parent (container host) bounds;
        // content-relative ones across the view's own size.
        val parentView = this.parent as? View
        val widthBasis =
            if (slide.relativeToContainer) (parentView?.width ?: this.width) else this.width
        val heightBasis =
            if (slide.relativeToContainer) (parentView?.height ?: this.height) else this.height
        this.translationX = (slide.offsetX?.invoke(widthBasis) ?: 0) * fraction
        this.translationY = (slide.offsetY?.invoke(heightBasis) ?: 0) * fraction
      }
    }
