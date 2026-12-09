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

import androidx.annotation.RestrictTo
import androidx.collection.ScatterSet
import com.facebook.litho.state.StateId
import com.facebook.litho.state.StateReadRecorder

/**
 * What one block of hook calls left in a render: the hooks it visited, the effects it registered
 * and the states it read. [keepHookOutputs] carries them into a later render without running the
 * block again.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
class HookScopeOutputs
internal constructor(
    internal val treeId: Int,
    internal val ownerKey: GlobalKey,
    internal val scopeKey: HookKey?,
    internal val isLayoutState: Boolean,
    internal val canReplay: Boolean,
    internal val counterAdvances: Map<Int, HookCounterAdvance>?,
    internal val visitedKeys: List<HookKey>,
    internal val useEffectEntries: List<Attachable>?,
    internal val readsRecorded: Boolean,
    internal val stateReads: ScatterSet<StateId>,
    /** Transitions are tied to the render that created them, so they can't be kept. */
    internal val registeredTransitions: Boolean,
)

/**
 * Runs [block], which must be the only recorded block in its hook scope, and records its outputs.
 * Call only when [enableHookOutputReplay] is true for this scope.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
fun <R> ComponentScope.recordHookOutputs(block: () -> R): Pair<R, HookScopeOutputs> {
  check(enableHookOutputReplay) { "Hook output recording requires enableLazyListChildGroups" }
  val scopeKey = currentHookKey
  val isUncachedMeasurement = resolveContext.cache.isUncachedMeasurement
  val readsRecorded = StateReadRecorder.isRecording()
  val visitedStart = visitedHookKeyCount()
  val outerEffects = useEffectEntries
  val transitionCount = transitionCount()
  val recording = beginHookOutputRecording()
  useEffectEntries = null
  var effects: List<Attachable>? = null
  var result: R? = null
  val reads =
      try {
        StateReadRecorder.recordWithin { result = block() }
      } finally {
        endHookOutputRecording(recording)
        effects = useEffectEntries?.toList()
        useEffectEntries = outerEffects
        addEffects(effects)
      }
  @Suppress("UNCHECKED_CAST")
  return (result as R) to
      HookScopeOutputs(
          treeId = resolveContext.treeId,
          ownerKey = context.globalKey,
          scopeKey = scopeKey,
          isLayoutState = context.isContextForLayout,
          canReplay = recording.canReplay && !isUncachedMeasurement,
          counterAdvances = recording.counterAdvances,
          visitedKeys = visitedHookKeysSince(visitedStart),
          useEffectEntries = effects,
          readsRecorded = readsRecorded,
          stateReads = reads,
          registeredTransitions = transitionCount() != transitionCount,
      )
}

/**
 * Whether [outputs] are replayable in this tree, component, hook scope and render phase. Outputs do
 * not cross an uncached measurement. Check inputs and [hasPendingUpdates] separately before
 * keeping.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
fun ComponentScope.canKeepHookOutputs(outputs: HookScopeOutputs): Boolean =
    enableHookOutputReplay &&
        outputs.canReplay &&
        !outputs.registeredTransitions &&
        context.lithoTree != null &&
        !resolveContext.cache.isUncachedMeasurement &&
        outputs.treeId == resolveContext.treeId &&
        outputs.ownerKey == context.globalKey &&
        outputs.scopeKey == currentHookKey &&
        outputs.isLayoutState == context.isContextForLayout &&
        canReplayHookCounters(outputs.counterAdvances) &&
        hasRecordedHookState(outputs.visitedKeys)

/**
 * Carries [outputs] into this render as if their block ran again: their hook state stays alive,
 * their effects stay attached, and an update to a state they read re-renders this component.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
fun ComponentScope.keepHookOutputs(outputs: HookScopeOutputs) {
  check(canKeepHookOutputs(outputs)) { "Hook outputs cannot be replayed in this render" }
  replayHookCounters(outputs.counterAdvances)
  keepVisitedHookKeys(outputs.visitedKeys)
  addEffects(outputs.useEffectEntries)
  StateReadRecorder.addReads(outputs.stateReads)
}

/**
 * Whether a state dependency requires rerunning the block. A queued update to state declared by the
 * block invalidates it, and so does a recorded read of state owned outside the block, which may
 * change in another phase or during render without an update. A block recorded with no read
 * recording active always reruns. Reads the recorder never sees, such as those in an `untracked`
 * region, don't invalidate the block.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
fun ComponentScope.hasPendingUpdates(outputs: HookScopeOutputs): Boolean {
  if (!outputs.readsRecorded || !StateReadRecorder.isRecording()) {
    return true
  }
  if (outputs.stateReads.any { !outputs.owns(it) }) {
    return true
  }
  val pending =
      if (context.isContextForLayout) {
        resolveContext.treeState.getStateIdsForPendingLayoutStateUpdates()
      } else {
        resolveContext.treeState.getStateIdsForPendingResolveStateUpdates()
      }
  if (pending.isEmpty()) {
    return false
  }
  for (state in pending) {
    if (outputs.owns(state)) {
      return true
    }
  }
  return false
}

private val ComponentScope.enableHookOutputReplay: Boolean
  get() = context.lithoConfiguration.componentsConfig.enableLazyListChildGroups

private fun ComponentScope.hasRecordedHookState(keys: List<HookKey>): Boolean {
  if (keys.isEmpty()) return true
  val state = resolveContext.treeState.getState(context.globalKey, context.isContextForLayout)
  val container = state?.value as? KStateContainer ?: return false
  return keys.all { container.getByHookKey(it) != null }
}

private fun HookScopeOutputs.owns(state: StateId): Boolean {
  val hookKey = state.hookGlobalKey.hookKey
  return state.globalKey == ownerKey && hookKey is HookKey && hookKey in visitedKeys
}

private fun ComponentScope.transitionCount(): Int = transitionData.let {
  (it?.transitions?.size ?: 0) + (it?.transitionCreators?.size ?: 0)
}

private fun ComponentScope.addEffects(effects: List<Attachable>?) {
  if (!effects.isNullOrEmpty()) {
    useEffectEntries = (useEffectEntries ?: ArrayList()).apply { addAll(effects) }
  }
}
