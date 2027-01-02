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

import android.graphics.Point
import android.util.Pair
import androidx.collection.MutableScatterSet
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.state.DirtyScopeIndex
import com.facebook.rendercore.LayoutCache

/**
 * Wraps objects which should only be available for the duration of a LayoutState, to access them in
 * other classes such as ComponentContext during layout state calculation. When the layout
 * calculation finishes, the LayoutState reference is nullified. Using a wrapper instead of passing
 * the instances directly helps with clearing out the reference from all objects that hold on to it,
 * without having to keep track of all these objects to clear out the references.
 */
class LithoLayoutContext
@JvmOverloads
constructor(
    override val treeId: Int,
    override val cache: MeasuredResultCache,
    rootContext: ComponentContext?,
    treeState: TreeState?,
    override val layoutVersion: Int,
    override val rootComponentId: Int,
    override val isAccessibilityEnabled: Boolean,
    val layoutCache: LayoutCache,
    currentDiffTree: DiffNode?,
    layoutStateFuture: TreeFuture<*>?,
    override val scopesToUpdate: DirtyScopeIndex = DirtyScopeIndex.EMPTY,
) : CalculationContext {

  private var _treeState: TreeState? = treeState
  private var _future: TreeFuture<*>? = layoutStateFuture
  private var _rootContext: ComponentContext? = rootContext
  private var _currentDiffTree: DiffNode? = currentDiffTree

  private var _eventHandlers: MutableList<Pair<GlobalKey, EventHandler<*>>>? = null
  private var _currentDiffNodeForDeferredNode: DiffNode? = null

  var rootOffset: Point = Point(0, 0)

  // Made on first read: a layout that sets its own pass before anything reads it makes no other.
  private var _reflow: ReflowPass? = null

  /** This pass's reflow state: what it reads and what it captures for the mount. */
  internal var reflow: ReflowPass
    get() = _reflow ?: ReflowPass().also { _reflow = it }
    set(value) {
      _reflow = value
    }

  /**
   * The roots of the subtrees this pass copied whole from the last pass's layout cache, kept only
   * with shadow validation on, which checks the layouts holding them.
   */
  internal var wholeSubtreeCopies: MutableScatterSet<LithoLayoutResult>? = null

  /** Adds [copy] to [wholeSubtreeCopies], with shadow validation on. */
  internal fun addWholeSubtreeCopy(copy: LithoLayoutResult) {
    if (ComponentsConfiguration.customLayoutShadowValidation) {
      (wholeSubtreeCopies
              ?: MutableScatterSet<LithoLayoutResult>().also { wholeSubtreeCopies = it })
          .add(copy)
    }
  }

  internal fun hasReflowFrameUpdateIn(scope: GlobalKey): Boolean =
      _reflow?.frameUpdates != null && scopesToUpdate.containsOrHasDescendant(scope)

  /**
   * The tree id reflow [com.facebook.litho.state.StateId]s are built from: the tree's own id, which
   * is what `ReflowAnimationStore` mints values with, so a layout read matches their invalidation.
   */
  internal val reflowTreeId: Int
    get() = _rootContext?.lithoTree?.id ?: treeId

  override val treeFuture: TreeFuture<*>?
    get() {
      return _future
    }

  override val isFutureReleased: Boolean
    get() {
      val future = _future
      return future != null && future.isReleased
    }

  override val treeState: TreeState
    get() = checkNotNull(_treeState)

  override val eventHandlers: List<Pair<GlobalKey, EventHandler<*>>>?
    get() = _eventHandlers

  override fun recordEventHandler(globalKey: GlobalKey, eventHandler: EventHandler<*>) {
    (_eventHandlers ?: ArrayList()).apply {
      _eventHandlers = this
      add(Pair(globalKey, eventHandler))
    }
  }

  val rootComponentContext: ComponentContext?
    get() = _rootContext

  val currentDiffTree: DiffNode?
    get() = _currentDiffTree

  var isReleased: Boolean = false
    private set

  fun setDiffNodeForDeferredNode(diff: DiffNode?) {
    _currentDiffNodeForDeferredNode = diff
  }

  fun hasDiffNodeSetForDeferredNode(): Boolean {
    return _currentDiffNodeForDeferredNode != null
  }

  fun consumeDiffNodeForDeferredNode(): DiffNode? {
    return _currentDiffNodeForDeferredNode.apply { _currentDiffNodeForDeferredNode = null }
  }

  fun release() {
    _treeState = null
    _future = null
    _currentDiffTree = null
    _rootContext = null
    _reflow?.release()
    wholeSubtreeCopies = null
    isReleased = true
  }
}
