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

package com.facebook.litho

import androidx.collection.MutableScatterMap
import com.facebook.litho.YogaLayoutOutput.Companion.getYogaNode
import com.facebook.litho.YogaLayoutOutput.Companion.layoutDirection
import com.facebook.litho.YogaLayoutOutput.Companion.yogaLayoutOutput
import com.facebook.litho.animation.ContainerContent
import com.facebook.litho.animation.ContainerSizeSpec
import com.facebook.litho.animation.ContentPlacement
import com.facebook.litho.animation.ReflowReadView
import com.facebook.litho.layout.LayoutDirection
import com.facebook.rendercore.FastMath
import com.facebook.rendercore.IntSize
import com.facebook.yoga.YogaAlign
import com.facebook.yoga.YogaConstants
import com.facebook.yoga.YogaEdge
import com.facebook.yoga.YogaUnit
import com.facebook.yoga.YogaValue

/**
 * What a layout pass captures for a reflow node before holding it: the [target] it animates
 * towards, and for a reflow container with a destination, how its children laid out ([content]).
 */
internal class ReflowCapture(val target: IntSize, val content: ContainerContent?)

/**
 * Lays out reflow containers (`Style.containerSize`): reads how a container laid out at rest, and
 * holds its children at the sizes they keep while the container is held at another size. Shared by
 * Yoga trees and by `Layout`s laying out a Yoga tree as a child.
 */
internal object ReflowContainerLayout {

  /** Whether [result] is a reflow container with a destination. */
  fun hasDestination(result: LithoLayoutResult): Boolean =
      result.childCount > 0 && result.node.styleTransitionData?.spec?.container != null

  /**
   * What reflow node [result], laid out at its natural [size], captures: its target, and for a
   * container with a destination, its content. A container's target is
   * [ContainerSizeSpec.targetOf].
   */
  fun captureOf(
      result: LithoLayoutResult,
      size: IntSize,
      reflowView: ReflowReadView,
  ): ReflowCapture {
    if (!hasDestination(result)) return ReflowCapture(size, null)
    val container = checkNotNull(result.node.styleTransitionData?.spec?.container)
    val previous = reflowView.containerContent(result.node.tailComponentKey)
    val content = contentOf(result, size, previous)
    return ReflowCapture(container.targetOf(size, content.insets), content)
  }

  /**
   * How reflow container [result]'s children laid out at its natural [size]: where its destination,
   * its first child, sits in its content box, past its margins, from the start edge; and the size
   * each later child keeps, as [previous], the content last captured, has it.
   */
  private fun contentOf(
      result: LithoLayoutResult,
      size: IntSize,
      previous: ContainerContent?,
  ): ContainerContent {
    val destination = result.getChildAt(0)
    val yogaNode = destination.getYogaNode()
    val start =
        if (result.layoutDirection == LayoutDirection.RTL) {
          result.width -
              result.paddingRight -
              result.borderRight -
              result.getXForChildAtIndex(0) -
              destination.width -
              FastMath.round(yogaNode.getLayoutMargin(YogaEdge.RIGHT))
        } else {
          result.getXForChildAtIndex(0) -
              result.paddingLeft -
              result.borderLeft -
              FastMath.round(yogaNode.getLayoutMargin(YogaEdge.LEFT))
        }
    val top =
        result.getYForChildAtIndex(0) -
            result.paddingTop -
            result.borderTop -
            FastMath.round(yogaNode.getLayoutMargin(YogaEdge.TOP))
    var retained: MutableScatterMap<GlobalKey, IntSize>? = null
    for (i in 1 until result.childCount) {
      val key = result.getChildAt(i).node.headComponentKey
      val keeps = previous?.sizeOf(key) ?: continue
      val sizes =
          retained
              ?: MutableScatterMap<GlobalKey, IntSize>(result.childCount - 1).also { retained = it }
      sizes[key] = keeps
    }
    return ContainerContent(
        destinationKey = destination.node.headComponentKey,
        size = size,
        insets =
            IntSize(
                result.paddingLeft + result.paddingRight + result.borderLeft + result.borderRight,
                result.paddingTop + result.paddingBottom + result.borderTop + result.borderBottom,
            ),
        destinationSize = IntSize(destination.width, destination.height),
        destinationStart = start,
        destinationTop = top,
        retained = retained,
    )
  }

  /**
   * Where reflow container [key], headed for [target], places its anchored destination in this
   * layout: the placement last mounted, carried on to [target] and [spec]'s anchor from where the
   * container is now ([ContentPlacement.next]). `null` when [spec] leaves placement to the
   * container.
   */
  fun placementFor(
      reflowView: ReflowReadView,
      key: GlobalKey,
      spec: ContainerSizeSpec,
      target: IntSize,
  ): ContentPlacement? {
    val anchor = spec.contentAnchor ?: return null
    val animatedSize = reflowView.sizeToPin(key)
    val current = animatedSize ?: reflowView.currentSize(key) ?: target
    return ContentPlacement.next(
        reflowView.contentPlacement(key),
        anchor,
        target,
        current,
        animatedSize != null,
    )
  }

  /**
   * Holds reflow container [destination] as it laid out in [content] while its container is [held],
   * so it neither shrinks nor grows with the container, placed by [placement] if the container
   * anchors it. A destination that is a reflow node keeps the size its own animation gives it, and
   * one that declares its own position is left where the container places it.
   */
  fun holdDestination(
      destination: LithoLayoutResult,
      content: ContainerContent,
      placement: ContentPlacement?,
      held: IntSize,
  ) {
    if (!isReflowNode(destination)) pin(destination, content.destinationSize)
    if (placement == null || destination.yogaLayoutOutput.positionsItself) return
    val yogaNode = destination.getYogaNode()
    yogaNode.alignSelf = YogaAlign.FLEX_START
    yogaNode.setPosition(YogaEdge.START, placement.offsetX(held, content).toFloat())
    yogaNode.setPosition(YogaEdge.TOP, placement.offsetY(held, content).toFloat())
  }

  /** Undoes [holdDestination] on [destination]. */
  fun releaseDestination(destination: LithoLayoutResult) {
    if (!isReflowNode(destination)) release(destination)
    val output = destination.yogaLayoutOutput
    if (output.positionsItself) return
    val yogaNode = destination.getYogaNode()
    if (yogaNode.alignSelf != output.declaredAlignSelf)
        yogaNode.alignSelf = output.declaredAlignSelf
    if (!yogaNode.getPosition(YogaEdge.START).isUndeclared()) {
      yogaNode.setPosition(YogaEdge.START, YogaConstants.UNDEFINED)
    }
    if (!yogaNode.getPosition(YogaEdge.TOP).isUndeclared()) {
      yogaNode.setPosition(YogaEdge.TOP, YogaConstants.UNDEFINED)
    }
  }

  /** Holds child [retained] at the [size] it keeps, or undoes that when it keeps none. */
  fun holdRetained(retained: LithoLayoutResult, size: IntSize?) {
    if (isReflowNode(retained)) return
    if (size != null) pin(retained, size) else release(retained)
  }

  private fun isReflowNode(result: LithoLayoutResult): Boolean =
      result.node.styleTransitionData?.spec?.shouldLayout == true

  /** Lays [result] out at exactly [size], in place of its declared size. */
  private fun pin(result: LithoLayoutResult, size: IntSize) {
    val yogaNode = result.getYogaNode()
    val width = size.width.toFloat()
    val height = size.height.toFloat()
    yogaNode.setWidth(width)
    yogaNode.setHeight(height)
    yogaNode.setMinWidth(width)
    yogaNode.setMinHeight(height)
    yogaNode.setMaxWidth(width)
    yogaNode.setMaxHeight(height)
  }

  /**
   * Undoes [pin] on [result]: its declared size, min and max sizes. As in [restoreDeclaredSize], an
   * undeclared value is only written when it isn't one.
   */
  private fun release(result: LithoLayoutResult) {
    result.restoreDeclaredSize()
    val output = result.yogaLayoutOutput
    val yogaNode = result.getYogaNode()
    restoreBound(output.minWidthFromStyle, yogaNode.minWidth, yogaNode::setMinWidth) {
      yogaNode.setMinWidthPercent(it)
    }
    restoreBound(output.minHeightFromStyle, yogaNode.minHeight, yogaNode::setMinHeight) {
      yogaNode.setMinHeightPercent(it)
    }
    restoreBound(output.maxWidthFromStyle, yogaNode.maxWidth, yogaNode::setMaxWidth) {
      yogaNode.setMaxWidthPercent(it)
    }
    restoreBound(output.maxHeightFromStyle, yogaNode.maxHeight, yogaNode::setMaxHeight) {
      yogaNode.setMaxHeightPercent(it)
    }
  }

  private inline fun restoreBound(
      declared: YogaValue,
      current: YogaValue,
      setPoints: (Float) -> Unit,
      setPercent: (Float) -> Unit,
  ) {
    when (declared.unit) {
      YogaUnit.POINT -> setPoints(declared.value)
      YogaUnit.PERCENT -> setPercent(declared.value)
      else -> if (!current.isUndeclared()) setPoints(YogaConstants.UNDEFINED)
    }
  }
}

/**
 * Rewrites the declared width and height onto this result's Yoga node, undoing a size an earlier
 * pass forced onto a node this one is reusing.
 *
 * Point and percent are rewritten unconditionally — Yoga's setters already no-op, dirty propagation
 * included, when the value is unchanged, so reading the current value back to compare would only
 * cost a JNI round trip and a [YogaValue] allocation per axis. An undeclared dimension has to check
 * first: it can only be handed back as auto, and Yoga compares unit as well as value, so rewriting
 * an already-undefined dimension would dirty the node and propagate on every pass.
 */
internal fun LithoLayoutResult.restoreDeclaredSize() {
  val yogaNode = getYogaNode()
  val declaredWidth = yogaLayoutOutput.widthFromStyle
  when (declaredWidth.unit) {
    YogaUnit.POINT -> yogaNode.setWidth(declaredWidth.value)
    YogaUnit.PERCENT -> yogaNode.setWidthPercent(declaredWidth.value)
    else -> if (!yogaNode.width.isUndeclared()) yogaNode.setWidthAuto()
  }
  val declaredHeight = yogaLayoutOutput.heightFromStyle
  when (declaredHeight.unit) {
    YogaUnit.POINT -> yogaNode.setHeight(declaredHeight.value)
    YogaUnit.PERCENT -> yogaNode.setHeightPercent(declaredHeight.value)
    else -> if (!yogaNode.height.isUndeclared()) yogaNode.setHeightAuto()
  }
}

/**
 * Whether this Yoga dimension carries no size of its own. Yoga defaults a dimension to undefined
 * and `widthAuto()`/`heightAuto()` records no style metadata, so an undeclared dimension reads as
 * either; the two are interchangeable in layout, where every dimension check pairs `isAuto()` with
 * `isUndefined()`.
 */
private fun YogaValue.isUndeclared(): Boolean = unit == YogaUnit.AUTO || unit == YogaUnit.UNDEFINED
