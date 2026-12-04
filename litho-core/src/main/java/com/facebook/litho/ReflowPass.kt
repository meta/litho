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
import androidx.collection.ScatterMap
import com.facebook.litho.animation.ContainerContent
import com.facebook.litho.animation.ReflowGeneration
import com.facebook.litho.animation.ReflowReadView
import com.facebook.litho.animation.isReflowStateId
import com.facebook.litho.state.StateId
import com.facebook.rendercore.IntSize

/**
 * The reflow state of one layout pass: what it reads, the tree's [readView] and the [frameUpdates]
 * that make it an animation frame, and what it captures for the mount ([captures]).
 */
internal class ReflowPass
private constructor(
    readView: ReflowReadView,
    frameUpdates: Set<StateId>?,
    frameSizes: ScatterMap<GlobalKey, IntSize>?,
) {

  /** A pass reading [readView], an animation frame for the reflow nodes in [frameUpdates]. */
  constructor(
      readView: ReflowReadView = ReflowGeneration.EMPTY,
      frameUpdates: Set<StateId>? = null,
  ) : this(readView, frameUpdates, frameSizesOf(readView, frameUpdates))

  /**
   * The tree's reflow read view as the pass started. Every reflow read in the pass goes through it,
   * never the store directly.
   */
  var readView: ReflowReadView = readView
    private set

  /**
   * The state updates that triggered this pass, or null when it has something to re-measure and so
   * can't be an animation frame for any node.
   */
  var frameUpdates: Set<StateId>? = frameUpdates
    private set

  // The interpolated size of each reflow node this pass is the animation frame of, read once as the
  // pass starts: values tick on the main thread while it runs, and every read in it must agree.
  private var frameSizes: ScatterMap<GlobalKey, IntSize>? = frameSizes

  /** What this pass captured for the mount; null until it captures anything ([capturing]). */
  val captures: ReflowCaptures?
    get() = mutableCaptures

  private var mutableCaptures: MutableReflowCaptures? = null

  /**
   * The reflow nodes the current walk ([walking]) collected that didn't drive the pass, to pin and
   * capture once their tree has laid out; null when it collected none.
   *
   * Scoped to one walk, not to the pass: a deferred node re-enters
   * `LithoYogaLayoutFunction.calculateLayout` in the same pass, and a `Layout`'s child tree is
   * walked on its own, and each walk must only pin and capture the nodes it collected.
   */
  val results: List<LithoLayoutResult>?
    get() = walkResults

  // Set only by [collect] and [walking].
  @PublishedApi internal var walkResults: MutableList<LithoLayoutResult>? = null

  /**
   * Reflow node [key]'s interpolated size if this pass is its animation's frame, or null: when it
   * isn't, or the animation ended before the pass started.
   */
  fun frameSize(key: GlobalKey): IntSize? = frameSizes?.get(key)

  /** Adds reflow node [result] to the current walk's [results]. */
  fun collect(result: LithoLayoutResult) {
    (walkResults ?: ArrayList<LithoLayoutResult>(2).also { walkResults = it }).add(result)
  }

  /**
   * Runs [walk] with [results] of its own, empty as it starts, and gives the enclosing walk's back
   * once it ends. [walk] reads what it collected from [results] before it returns.
   */
  inline fun <T> walking(walk: () -> T): T {
    val enclosing = walkResults
    walkResults = null
    try {
      return walk()
    } finally {
      walkResults = enclosing
    }
  }

  /** This pass's captures, to add to, made the first time it captures anything. */
  fun capturing(): MutableReflowCaptures =
      mutableCaptures ?: MutableReflowCaptures().also { mutableCaptures = it }

  /** A pass for a layout nested in this one: the same inputs, captures of its own. */
  fun nested(): ReflowPass = ReflowPass(readView, frameUpdates, frameSizes)

  /**
   * Adds what [nested], a pass made by [nested], captured to this pass's captures. With none of its
   * own yet, this pass takes [nested]'s instance rather than copying it, so [nested] mustn't be
   * read after the merge.
   */
  fun mergeCapturesFrom(nested: ReflowPass) {
    val theirs = nested.mutableCaptures ?: return
    val ours = mutableCaptures
    if (ours == null) mutableCaptures = theirs else ours.mergeFrom(theirs)
  }

  /** Lets go of everything the pass read and captured. */
  fun release() {
    readView = ReflowGeneration.EMPTY
    frameUpdates = null
    frameSizes = null
    mutableCaptures = null
    walkResults = null
  }
}

/** What a layout pass captured for the mount to reconcile its reflow animations with. */
internal interface ReflowCaptures {
  /**
   * The target of every reflow node the pass collected, changed or not, keyed by
   * [LithoNode.transitionGlobalKey]. The pass held each at its current size; the mount reconciles
   * each against the live store's target, so a background pass that read a stale one can't make the
   * wrong decision.
   */
  val targetSizes: ScatterMap<GlobalKey, IntSize>

  /**
   * Whether a captured size isn't settled where the pass put it: a target the store doesn't have
   * yet, or a container whose size isn't at rest under its token. Only a mount moves it on, and the
   * size may be what leaves nothing visible, so the layout is mounted even then.
   */
  val hasUnsettledSize: Boolean

  /** What reflow container [key]'s children laid out at, if the pass captured it. */
  fun contentOf(key: GlobalKey): ContainerContent?
}

/** The [ReflowCaptures] a layout pass adds to as it captures. */
internal class MutableReflowCaptures : ReflowCaptures {
  private val targets = MutableScatterMap<GlobalKey, IntSize>(2)
  private var contents: MutableScatterMap<GlobalKey, ContainerContent>? = null

  override val targetSizes: ScatterMap<GlobalKey, IntSize>
    get() = targets

  override var hasUnsettledSize: Boolean = false
    private set

  override fun contentOf(key: GlobalKey): ContainerContent? = contents?.get(key)

  /** Records reflow node [key]'s [capture], [settled] if its size is already at rest there. */
  fun add(key: GlobalKey, capture: ReflowCapture, settled: Boolean) {
    targets[key] = capture.target
    capture.content?.let { content -> putContent(key, content) }
    if (!settled) hasUnsettledSize = true
  }

  /** Adds what [other] captured to these captures, over any capture of the same key. */
  fun mergeFrom(other: MutableReflowCaptures) {
    other.targets.forEach { key, target -> targets[key] = target }
    other.contents?.forEach { key, content -> putContent(key, content) }
    if (other.hasUnsettledSize) hasUnsettledSize = true
  }

  private fun putContent(key: GlobalKey, content: ContainerContent) {
    (contents ?: MutableScatterMap<GlobalKey, ContainerContent>(2).also { contents = it })[key] =
        content
  }
}

/**
 * The interpolated size of each running reflow value [frameUpdates] ticked, read from [readView].
 */
private fun frameSizesOf(
    readView: ReflowReadView,
    frameUpdates: Set<StateId>?,
): ScatterMap<GlobalKey, IntSize>? {
  frameUpdates ?: return null
  var sizes: MutableScatterMap<GlobalKey, IntSize>? = null
  for (stateId in frameUpdates) {
    if (!stateId.isReflowStateId()) continue
    val key = stateId.globalKey
    val size = readView.currentSizeIfRunning(key) ?: continue
    val frameSizes =
        sizes ?: MutableScatterMap<GlobalKey, IntSize>(frameUpdates.size).also { sizes = it }
    frameSizes[key] = size
  }
  return sizes
}
