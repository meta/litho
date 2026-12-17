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

import androidx.annotation.MainThread
import androidx.collection.ScatterMap
import com.facebook.kotlin.compilerplugins.dataclassgenerate.annotation.DataClassGenerate
import com.facebook.litho.ComponentHost
import com.facebook.litho.ComponentScope
import com.facebook.litho.GlobalKey
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.annotations.Hook
import com.facebook.litho.binders.onBindViewWithDescription
import com.facebook.litho.getUpdatedState
import com.facebook.rendercore.IntSize
import kotlin.math.roundToInt

/**
 * Makes this node a reflow container: its laid-out size animates, so parent and siblings reflow
 * every frame, while its content keeps the size it would have at rest. The caller handles clipping.
 *
 * Each child keeps a size of its own while the container is held at a size other than the one it
 * would lay out at:
 * - The first child is the destination: it decides where the container is headed, and is laid out
 *   at the size it would lay out at. With a [ContainerSizeSpec.contentAnchor] it is placed against
 *   that anchor, unless it declares its own position type or position; otherwise the container
 *   places it. The anchor assumes the container lays its destination out at the start of its main
 *   axis, as a single-child row or column does.
 * - Each later child is content the container retains, such as content on its way out. It keeps the
 *   size it last had as the destination, and the container places it. One never laid out as the
 *   destination is laid out as any child.
 *
 * Children are told apart by their keys. A child that is a reflow node itself keeps the size its
 * own animation gives it.
 *
 * The container animates to its natural size, adjusted by [ContainerSizeSpec.targetContentSize]:
 * its content box's natural size maps to the size it animates to, and the container follows by the
 * same amount, keeping its padding and border.
 */
internal fun Style.containerSize(spec: ContainerSizeSpec): Style =
    this + TransitionStyleItem(StyleTransitionSpec(emptyMap(), reflowMode = true, container = spec))

/**
 * How a reflow container ([containerSize]) sizes itself around its content.
 *
 * @property transform The animation between the container's committed size and its new target, and
 *   whether the container crops its content.
 * @property targetContentSize Maps the content box's natural size to the size it animates to;
 *   `null` keeps it. A negative size counts as 0.
 * @property initialContentSize Maps the content box's natural size to the size a container first
 *   laid out animates from; `null` lays it out at its target. Consulted only while no animation
 *   exists for the container, so pass it only for an actual entrance.
 * @property animatesContentChanges Whether a target change the [token] doesn't explain (the content
 *   resized while the container was at rest under the same token) animates, or the container
 *   follows it at once.
 * @property token The reason for the current target, compared across commits and reported back to
 *   [observer].
 * @property observer Told when the container's size mounts and settles.
 * @property playback Pauses and resumes the size animation with the owner's other animations.
 * @property contentAnchor Which point of a held destination stays put against the container, as
 *   fractions of the container's change in size from the start and top edges; `null` leaves it to
 *   the container. See [ContentPlacement] for a change of anchor mid-motion.
 */
@DataClassGenerate
internal data class ContainerSizeSpec(
    val transform: SizeTransform,
    val targetContentSize: ((contentSize: IntSize) -> IntSize)? = null,
    val initialContentSize: ((contentSize: IntSize) -> IntSize)? = null,
    val animatesContentChanges: Boolean = true,
    val token: Any? = null,
    val observer: ContainerSizeObserver? = null,
    val playback: AnimationPlayback? = null,
    val contentAnchor: TransformOrigin? = null,
) {

  /**
   * The container's target: its natural size [size], moved by how much [targetContentSize] moves
   * its content box, the size inside [insets].
   */
  fun targetOf(size: IntSize, insets: IntSize): IntSize =
      targetContentSize?.let { mapped(size, insets, it) } ?: size

  /** The size a container first laid out animates from, or `null` to lay it out at its target. */
  fun initialOf(size: IntSize, insets: IntSize): IntSize? {
    val initial = initialContentSize ?: return null
    // A layout after detach can reuse a spec resolved before the entrance mounted.
    if (observer?.isEntering == false) return null
    return mapped(size, insets, initial)
  }

  private fun mapped(size: IntSize, insets: IntSize, map: (IntSize) -> IntSize): IntSize {
    val to = map(IntSize(size.width - insets.width, size.height - insets.height))
    return IntSize(
        insets.width + to.width.coerceAtLeast(0),
        insets.height + to.height.coerceAtLeast(0),
    )
  }
}

/** A [SizeTransform] that always animates with [spec]; equal to another for the same spec. */
@DataClassGenerate
internal data class FixedSizeTransform(
    val spec: FiniteAnimationSpec<IntSize>,
    override val clip: Boolean,
) : SizeTransform {
  override fun createAnimationSpec(
      initialSize: IntSize,
      targetSize: IntSize,
  ): FiniteAnimationSpec<IntSize> = spec
}

/**
 * How a reflow container's children laid out at rest, as a layout captured it before holding the
 * container: the container at [size], inside [insets] (its padding and border, across and down);
 * its destination, [destinationKey], at [destinationSize], [destinationStart] and [destinationTop]
 * into its content box past the destination's margins; and the size each child it retains keeps.
 */
@DataClassGenerate
internal data class ContainerContent(
    val destinationKey: GlobalKey,
    val size: IntSize,
    val insets: IntSize,
    val destinationSize: IntSize,
    val destinationStart: Int,
    val destinationTop: Int,
    private val retained: ScatterMap<GlobalKey, IntSize>? = null,
) {
  /** The size child [key] lays out at, as the destination or retained; `null` if it has none. */
  fun sizeOf(key: GlobalKey): IntSize? =
      if (key == destinationKey) destinationSize else retained?.get(key)
}

/**
 * Where a reflow container places its anchored destination while its size moves towards [target]:
 * on each axis, where it sits at rest, moved by a fraction of how much the container is held off
 * its natural size, measured from the start or top edge. On an axis the container isn't held on, it
 * sits where it does at rest.
 *
 * At rest, and through any motion started from rest, that fraction is [anchor]'s. When the anchor
 * or the target changes mid-motion, the content would jump; instead the fraction carries on from
 * where the content was ([Blend]) and blends into the anchor's as the size covers the rest of the
 * way to [target]. An axis with no way left to go blends as far as the other has come; with
 * neither, the content stays where it was until the container comes to rest. The content stays put
 * at the change, and arrives where the anchor puts it.
 */
internal class ContentPlacement
private constructor(
    val anchor: TransformOrigin,
    val target: IntSize,
    private val blend: Blend?,
) {

  /** The fractions the destination was placed at, [fromX] and [fromY], when the size was [at]. */
  private class Blend(val fromX: Float, val fromY: Float, val at: IntSize)

  /** The start offset of the destination in its content box, while the container is [held]. */
  fun offsetX(held: IntSize, content: ContainerContent): Int =
      offset(fractionX(held), held.width - content.size.width, content.destinationStart)

  /** As [offsetX], down from the top. */
  fun offsetY(held: IntSize, content: ContainerContent): Int =
      offset(fractionY(held), held.height - content.size.height, content.destinationTop)

  private fun fractionX(held: IntSize): Float {
    val to = anchor.pivotFractionX
    val blend = blend ?: return to
    return blend.fromX + (to - blend.fromX) * progress(blend, held, horizontal = true)
  }

  private fun fractionY(held: IntSize): Float {
    val to = anchor.pivotFractionY
    val blend = blend ?: return to
    return blend.fromY + (to - blend.fromY) * progress(blend, held, horizontal = false)
  }

  /** How much of the way from [blend]'s size to [target] the size at [held] has come on an axis. */
  private fun progress(blend: Blend, held: IntSize, horizontal: Boolean): Float {
    val acrossLeft = target.width - blend.at.width
    val downLeft = target.height - blend.at.height
    val across = acrossLeft != 0 && (horizontal || downLeft == 0)
    return when {
      across -> ((held.width - blend.at.width).toFloat() / acrossLeft).coerceIn(0f, 1f)
      downLeft != 0 -> ((held.height - blend.at.height).toFloat() / downLeft).coerceIn(0f, 1f)
      else -> 0f
    }
  }

  private fun offset(fraction: Float, change: Int, rest: Int): Int =
      rest + (fraction * change).roundToInt()

  companion object {
    /**
     * The placement for moving towards [target] under [anchor], carried on from [previous] now that
     * the container is at [current], still [moving] or not; `null` without an anchor.
     */
    fun next(
        previous: ContentPlacement?,
        anchor: TransformOrigin?,
        target: IntSize,
        current: IntSize,
        moving: Boolean,
    ): ContentPlacement? {
      anchor ?: return null
      previous ?: return ContentPlacement(anchor, target, blend = null)
      val same = anchor == previous.anchor && target == previous.target
      return when {
        !moving ->
            if (same && previous.blend == null) previous
            else ContentPlacement(anchor, target, blend = null)
        same -> previous
        else ->
            ContentPlacement(
                anchor,
                target,
                Blend(previous.fractionX(current), previous.fractionY(current), current),
            )
      }
    }
  }
}

/** The [ContainerSizeSettlement] a component's animated container reports its size to. */
@Hook
internal fun ComponentScope.useContainerSizeSettlement(entered: Boolean): ContainerSizeSettlement =
    getUpdatedState {
      ContainerSizeSettlement(entered)
    }

/** Observes a reflow container's size. Callbacks run on the main thread. */
internal interface ContainerSizeObserver {

  /** Whether the entrance hasn't mounted yet. Also read from layout threads. */
  val isEntering: Boolean

  /**
   * A layout carrying [token] mounted. [animating] tracks the animator; [atTargetSize] tracks the
   * mounted size, which can lag the animator's completion.
   */
  @MainThread fun onSizeMounted(token: Any?, animating: Boolean, atTargetSize: Boolean)

  /** The size animation reached its target. */
  @MainThread fun onSizeSettled()

  /** The container left the tree, or its tree let go of its animations. */
  @MainThread fun onSizeReleased()
}

/**
 * The [ContainerSizeObserver] an animated container waits on before it calls a transition done:
 * [isSettledFor] a token once a layout carrying it mounted and its size stopped moving. An owner
 * consults it only while it declares a size, so a size that hasn't mounted yet, or was let go and
 * not mounted again, is still to come.
 *
 * It also tells its owner whether the container still [isEntering]. Entry ends when the first size
 * mounts, or is skipped by the initial policy set at creation or [commitInitialState]. [reenter]
 * starts another entrance. An owner declares the entrance's initial size until then, so it holds
 * even when a later render commits before the entering layout mounts.
 */
internal class ContainerSizeSettlement(entered: Boolean) : ContainerSizeObserver {
  private var mountedToken: Any? = NotMounted
  private var isAnimating = false
  private var atTargetSize = true
  private var contentTransitionActive = false
  private var clipBinding: ClipBinding? = null

  // Read during resolve and layout.
  @Volatile private var hasEntered = entered
  @Volatile private var initialStateCommitted = false

  /** Whether the entrance's initial size is still needed. */
  override val isEntering: Boolean
    get() = !hasEntered

  /**
   * Uses this render's initial policy until the owner commits, preserving any size already mounted.
   *
   * Reads [initialStateCommitted] first because [commitInitialState] writes it last.
   */
  fun isEnteringForInitialState(initiallyEntered: Boolean): Boolean =
      (initialStateCommitted || !initiallyEntered) && isEntering

  /** Commits the owner's initial entry policy once; later calls do nothing. */
  @MainThread
  fun commitInitialState(initiallyEntered: Boolean) {
    if (initialStateCommitted) return
    if (initiallyEntered) hasEntered = true
    initialStateCommitted = true
  }

  /** Starts a new entrance, once the content has left. */
  @MainThread
  fun reenter() {
    hasEntered = false
  }

  /** Called whenever [isSettledFor] may have changed. */
  var onChanged: (() -> Unit)? = null

  /** Whether a layout carrying [token] mounted the container's size, and it is at rest. */
  @MainThread fun isSettledFor(token: Any?): Boolean = mountedToken == token && !isAnimating

  /** Whether a layout carrying [token] mounted the container's size, and it is still moving. */
  @MainThread fun isAnimatingFor(token: Any?): Boolean = mountedToken == token && isAnimating

  fun applySizeStyle(
      base: Style,
      spec: ContainerSizeSpec?,
      hasOutgoingContent: Boolean = false,
  ): Style {
    if (spec == null) return base
    val style = base.containerSize(spec)
    if (!spec.transform.clip) return style
    // Outgoing content can still draw after its removal commits. Update the clip with the mount.
    return style.onBindViewWithDescription(
        { "clipMountedContent" },
        this,
        hasOutgoingContent,
    ) { view ->
      if (view !is ComponentHost) return@onBindViewWithDescription onUnbind {}
      val binding = ClipBinding(view, hasOutgoingContent)
      clipBinding = binding
      updateClip()
      onUnbind {
        if (clipBinding === binding) clipBinding = null
        binding.reset()
      }
    }
  }

  @MainThread
  fun setContentTransitionActive(active: Boolean) {
    if (contentTransitionActive == active) return
    contentTransitionActive = active
    updateClip()
  }

  @MainThread
  private fun updateClip() {
    // Size completion can come before the layout at the target size actually mounts.
    clipBinding?.update(contentTransitionActive || isAnimating || !atTargetSize)
  }

  override fun onSizeMounted(token: Any?, animating: Boolean, atTargetSize: Boolean) {
    hasEntered = true
    val changed = mountedToken != token || isAnimating != animating
    if (!changed && this.atTargetSize == atTargetSize) return
    mountedToken = token
    isAnimating = animating
    this.atTargetSize = atTargetSize
    updateClip()
    if (changed) onChanged?.invoke()
  }

  override fun onSizeSettled() {
    if (!isAnimating) return
    isAnimating = false
    updateClip()
    onChanged?.invoke()
  }

  override fun onSizeReleased() {
    if (mountedToken === NotMounted) return
    mountedToken = NotMounted
    isAnimating = false
    atTargetSize = true
    updateClip()
    onChanged?.invoke()
  }

  private class ClipBinding(
      private val host: ComponentHost,
      private val hasOutgoingContent: Boolean,
  ) {
    fun update(clip: Boolean) {
      host.clipsMountedContentToBounds = clip || hasOutgoingContent
    }

    fun reset() {
      host.clipsMountedContentToBounds = false
    }
  }

  private object NotMounted
}
