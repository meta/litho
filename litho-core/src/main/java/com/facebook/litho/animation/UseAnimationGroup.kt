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

import com.facebook.litho.ComponentScope
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.annotations.Hook
import com.facebook.litho.getUpdatedState
import com.facebook.litho.onCleanup
import com.facebook.litho.useEffect

/**
 * Coordinates multiple animated properties that respond to a shared [targetState].
 *
 * This is the Litho equivalent of Compose's `updateTransition`. The returned [AnimationGroup]
 * provides [animateFloat][AnimationGroup.animateFloat], [animateInt][AnimationGroup.animateInt],
 * [animateColor][AnimationGroup.animateColor], and [animateDimen][AnimationGroup.animateDimen]
 * methods for adding animations that all retarget together when [targetState] changes.
 *
 * ```kotlin
 * val transition = useAnimationGroup(expanded)
 *
 * val height = transition.animateDimen(
 *     transitionSpec = {
 *         when {
 *             false.isTransitioningTo(true) -> spring(stiffness = Stiffness.Low)
 *             else -> tween(200.ms)
 *         }
 *     },
 * ) { state -> if (state) 200.dp else 56.dp }
 *
 * val alpha = transition.animateFloat { state -> if (state) 1f else 0f }
 * ```
 *
 * @param targetState The state to animate toward. Changes trigger retargeting of all animations.
 * @param label Optional label for debugging/tracing.
 * @param playback Optional durable pause/resume control for this group.
 * @param onSettled Receives the latest committed target once all slots settle. Initial composition
 *   is silent; superseded or unmounted generations do not notify. Uses the latest callback.
 * @return An [AnimationGroup] for adding animations.
 * @see AnimationGroup
 * @see AnimationGroupRecord
 * @see AnimationGroupState
 * @see Segment
 */
@ExperimentalLithoApi
@Hook
fun <S> ComponentScope.useAnimationGroup(
    targetState: S,
    label: String = "transition",
    playback: AnimationPlayback? = null,
    onSettled: ((S) -> Unit)? = null,
): AnimationGroup<S> =
    useAnimationGroup(targetState, initialState = targetState, label, playback, onSettled)

/**
 * Like the public [useAnimationGroup], but the first commit starts at [initialState] and animates
 * to [targetState] when they differ.
 */
@ExperimentalLithoApi
@Hook
internal fun <S> ComponentScope.useAnimationGroup(
    targetState: S,
    initialState: S,
    label: String,
    playback: AnimationPlayback?,
    onSettled: ((S) -> Unit)?,
): AnimationGroup<S> {
  val baseHookKey = animationHookKey()
  val lithoTree = context.lithoTree ?: error("useAnimationGroup must be called within a LithoTree")

  val groupState = getUpdatedState {
    AnimationGroupState<S>(
        initialState = targetState,
        treeId = lithoTree.id,
        globalKey = context.globalKey,
        baseHookKey = baseHookKey,
        isLayoutContext = context.isContextForLayout,
        stateUpdater = lithoTree.stateUpdater,
        label = label,
    )
  }

  val group = AnimationGroup(groupState, targetState, resourceResolver, initialState)
  val completionContext = context

  // Commit this render's immutable declaration into the runtime, creating the long-lived
  // AnimatedValues on the main thread. Runs every render (group is fresh each time) and before the
  // retarget effect below, so retarget reads the just-committed declaration.
  useEffect(group) {
    groupState.driver.bind(playback)
    groupState.commit(group.createRecord(), onSettled, completionContext)
    null
  }

  useEffect(targetState) {
    groupState.retarget()
    null
  }

  // Clean up on unmount
  useEffect(Unit) {
    onCleanup { groupState.unmount() }
  }

  return group
}
