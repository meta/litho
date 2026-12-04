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
import com.facebook.litho.animation.ReflowGeneration
import com.facebook.litho.animation.ReflowReadView
import com.facebook.litho.state.StateId
import com.facebook.rendercore.IntSize

/**
 * The reflow state of one layout pass: what it reads, the tree's [readView] and the [frameUpdates]
 * that make it an animation frame, and what it captures for the mount ([captures]).
 */
internal class ReflowPass(
    readView: ReflowReadView = ReflowGeneration.EMPTY,
    frameUpdates: Set<StateId>? = null,
) {

  /**
   * The tree's reflow read view as the pass started. Every reflow read in the pass goes through it,
   * never the store directly.
   */
  var readView: ReflowReadView = readView
    private set

  /**
   * The state updates that triggered this pass, or null when it has something to re-measure and so
   * can't be an animation frame for any node. Read through [isAnimationFrameFor].
   */
  var frameUpdates: Set<StateId>? = frameUpdates
    private set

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
   * Whether this pass is an animation frame for the reflow node owning [stateId]. Per node, not per
   * pass: a node whose natural size moved because a different value ticked must still capture it.
   */
  fun isAnimationFrameFor(stateId: StateId): Boolean = frameUpdates?.contains(stateId) == true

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
  fun nested(): ReflowPass = ReflowPass(readView, frameUpdates)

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
    mutableCaptures = null
    walkResults = null
  }
}

/** What a layout pass captured for the mount to reconcile its reflow animations with. */
internal interface ReflowCaptures {
  /**
   * The natural size of every reflow node the pass collected, changed or not, keyed by
   * [LithoNode.transitionGlobalKey]. The pass held each at its previous or in-flight size; the
   * mount reconciles each against the live store's target, so a background pass that read a stale
   * one can't make the wrong decision.
   */
  val targetSizes: ScatterMap<GlobalKey, IntSize>
}

/** The [ReflowCaptures] a layout pass adds to as it captures. */
internal class MutableReflowCaptures : ReflowCaptures {
  private val targets = MutableScatterMap<GlobalKey, IntSize>(2)

  override val targetSizes: ScatterMap<GlobalKey, IntSize>
    get() = targets

  /** Records [target] as reflow node [key]'s target. */
  fun add(key: GlobalKey, target: IntSize) {
    targets[key] = target
  }

  /** Adds what [other] captured to these captures, over any capture of the same key. */
  fun mergeFrom(other: MutableReflowCaptures) {
    other.targets.forEach { key, target -> targets[key] = target }
  }
}
