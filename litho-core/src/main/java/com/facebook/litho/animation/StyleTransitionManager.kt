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

import androidx.collection.LongObjectMap
import androidx.collection.MutableScatterSet
import androidx.collection.ScatterSet
import androidx.collection.emptyScatterSet
import com.facebook.litho.AnimatableItem
import com.facebook.litho.OutputUnitType

internal fun interface StyleTransitionContentResolver {
  fun getContent(renderUnitId: Long): Any?
}

internal class StyleTransitionManager {
  private val frameAnimation = FrameDrivenAnimation(::onFrame)
  private val runningAnimations = LinkedHashMap<StyleTransitionAnimationKey, RunningAnimation>()
  private var pendingPlans: List<StyleTransitionAnimationPlan> = emptyList()
  private var contentResolver: StyleTransitionContentResolver? = null
  private var pendingPlanKeys: ScatterSet<StyleTransitionAnimationKey> = emptyScatterSet()

  /**
   * Plans the next commit. [committedItems] resolves a running animation's render unit in the
   * committed layout. Undeclared animations settle before mount updates, leaving the final write to
   * the committed binders.
   */
  fun setup(
      previousTargets: List<StyleTransitionTarget>,
      nextTargets: List<StyleTransitionTarget>,
      committedItems: LongObjectMap<AnimatableItem>? = null,
  ) {
    pendingPlans =
        StyleTransitionPlanner.createPlans(previousTargets, nextTargets, runningAnimations.keys)
    pendingPlanKeys =
        if (pendingPlans.isEmpty()) emptyScatterSet()
        else
            MutableScatterSet<StyleTransitionAnimationKey>(pendingPlans.size).apply {
              for (plan in pendingPlans) add(plan.key)
            }
    if (runningAnimations.isNotEmpty() && committedItems != null) {
      snapUnplannedAnimations(committedItems)
    }
  }

  /**
   * Settles undeclared alpha/scale/rotation animations on the currently mounted content. x/y are
   * reset to their layout position in [run]; width/height are left to layout.
   */
  private fun snapUnplannedAnimations(
      committedItems: LongObjectMap<AnimatableItem>,
  ) {
    val iterator = runningAnimations.entries.iterator()
    while (iterator.hasNext()) {
      val (key, running) = iterator.next()
      when (key.property) {
        StyleTransitionProperty.X,
        StyleTransitionProperty.Y,
        StyleTransitionProperty.WIDTH,
        StyleTransitionProperty.HEIGHT -> continue
        else -> Unit
      }
      if (key in pendingPlanKeys) {
        continue
      }
      val item = committedItems[running.plan.renderUnitId] ?: continue
      val targetValue = key.property.animatedProperty.get(item)
      setProperty(running.plan, contentResolver?.getContent(running.plan.renderUnitId), targetValue)
      iterator.remove()
    }
  }

  fun run(contentResolver: StyleTransitionContentResolver) {
    for (plan in pendingPlans) {
      val content = contentResolver.getContent(plan.renderUnitId)
      val previousAnimation = runningAnimations[plan.key]
      if (previousAnimation != null && previousAnimation.shouldKeepRunningFor(plan)) {
        val currentValue = previousAnimation.currentValue()
        previousAnimation.plan = plan
        setProperty(plan, content, currentValue)
        continue
      }
      val animationSpec = plan.animationSpec
      val currentValue = previousAnimation?.currentValue() ?: plan.initialValue

      if (currentValue == plan.targetValue) {
        setProperty(plan, content, plan.targetValue)
        runningAnimations.remove(plan.key)
        continue
      }

      val currentVelocity = previousAnimation?.currentVelocity()
      runningAnimations.remove(plan.key)
      setProperty(plan, content, currentValue)
      runningAnimations[plan.key] =
          RunningAnimation(
              plan = plan,
              animator =
                  when (plan.property) {
                    StyleTransitionProperty.X,
                    StyleTransitionProperty.Y,
                    StyleTransitionProperty.WIDTH,
                    StyleTransitionProperty.HEIGHT ->
                        (animationSpec as? FiniteAnimationSpec<Float>)
                            ?.withDefaultVisibilityThreshold(0.5f) ?: animationSpec
                    else -> animationSpec
                  }.createAnimator(
                      currentValue,
                      plan.targetValue,
                      FloatTypeConverter,
                      currentVelocity,
                  ),
              initialValue = currentValue,
              // When a mid-flight animation is replaced (a genuine retarget), carry its frame clock
              // forward so the replacement's first tick already reflects the elapsed inter-frame
              // time instead of re-emitting the start value for one frame.
              startTimeNanos = previousAnimation?.lastFrameTimeNanos() ?: Long.MIN_VALUE,
          )
    }

    val iterator = runningAnimations.entries.iterator()
    while (iterator.hasNext()) {
      val entry = iterator.next()
      if (entry.key !in pendingPlanKeys) {
        // A dropped x/y animation leaves a stale translation on the view (e.g. a reflow relayout
        // takes over positioning mid-transform); zero it so the node sits at its layout position.
        // Only x/y — alpha/scale hold a meaningful settled value that must not be reset here.
        val property = entry.value.plan.property
        if (property == StyleTransitionProperty.X || property == StyleTransitionProperty.Y) {
          contentResolver.getContent(entry.value.plan.renderUnitId)?.let {
            resetProperty(it, property)
          }
        }
        iterator.remove()
      }
    }

    pendingPlans = emptyList()
    pendingPlanKeys = emptyScatterSet()
    if (runningAnimations.isNotEmpty()) {
      this.contentResolver = contentResolver
      AnimationController.register(frameAnimation)
    } else {
      this.contentResolver = null
      AnimationController.unregister(frameAnimation)
    }
  }

  fun reset() {
    AnimationController.unregister(frameAnimation)
    contentResolver = null
    runningAnimations.clear()
    pendingPlans = emptyList()
    pendingPlanKeys = emptyScatterSet()
  }

  fun resetViewportContent(
      content: Any,
      mountedTarget: StyleTransitionTarget,
      disappearingTarget: StyleTransitionTarget?,
  ) {
    resetDeclaredProperties(content, mountedTarget)
    if (
        disappearingTarget != null &&
            disappearingTarget.data.spec.changes !== mountedTarget.data.spec.changes
    ) {
      resetDeclaredProperties(content, disappearingTarget)
    }
  }

  /**
   * Clears transforms before pooling. A viewport unmount preserves the clock for the remount. A
   * layout removal cancels it unless the pending commit still plans that transition.
   */
  fun onContentReleased(
      renderUnitId: Long,
      content: Any,
      mountedTarget: StyleTransitionTarget?,
      disappearingTarget: StyleTransitionTarget?,
      remainsInLayout: Boolean,
  ) {
    resetDeclaredProperties(content, mountedTarget)
    resetDeclaredProperties(content, disappearingTarget)

    if (runningAnimations.isEmpty()) {
      return
    }
    val iterator = runningAnimations.entries.iterator()
    while (iterator.hasNext()) {
      val entry = iterator.next()
      val animation = entry.value
      if (animation.plan.renderUnitId != renderUnitId) {
        continue
      }
      resetProperty(content, animation.plan.property)
      if (!remainsInLayout && entry.key !in pendingPlanKeys) {
        iterator.remove()
      }
    }
  }

  fun hasRunningAnimations(): Boolean = runningAnimations.isNotEmpty()

  fun hasRunningAnimation(id: StyleTransitionId, property: StyleTransitionProperty): Boolean =
      runningAnimations.isNotEmpty() &&
          runningAnimations.containsKey(StyleTransitionAnimationKey(id, property))

  fun hasRunningAnimationForRenderUnit(renderUnitId: Long): Boolean =
      runningAnimations.values.any { it.plan.renderUnitId == renderUnitId }

  private fun resetDeclaredProperties(content: Any, target: StyleTransitionTarget?) {
    val changes = target?.data?.spec?.changes ?: return
    for ((property, spec) in changes) {
      if (spec != null) {
        resetProperty(content, property)
      }
    }
  }

  private fun resetProperty(content: Any, property: StyleTransitionProperty) {
    try {
      property.animatedProperty.reset(content)
    } catch (e: UnsupportedOperationException) {
      // Some mount content does not support every animated property.
    }
  }

  fun applyCurrentValues(renderUnitId: Long, content: Any) {
    for (animation in runningAnimations.values) {
      if (animation.plan.renderUnitId == renderUnitId) {
        setProperty(animation.plan, content, animation.currentValue())
      }
    }
  }

  private fun onFrame(frameTimeNanos: Long): Boolean {
    val resolver = contentResolver ?: return false
    val snapshot = runningAnimations.entries.toTypedArray()
    for ((key, animation) in snapshot) {
      val value = animation.valueAt(frameTimeNanos)
      val finished = animation.isFinished()
      val plan = animation.plan
      // The mount table stops resolving this render unit before its content returns to the pool.
      setProperty(
          plan,
          resolver.getContent(plan.renderUnitId),
          if (finished) plan.targetValue else value,
      )
      if (finished) {
        runningAnimations.remove(key)
      }
    }
    if (runningAnimations.isEmpty()) {
      contentResolver = null
    }
    return runningAnimations.isNotEmpty()
  }

  private class RunningAnimation(
      var plan: StyleTransitionAnimationPlan,
      private val animator: Animator<Float>,
      initialValue: Float,
      startTimeNanos: Long = Long.MIN_VALUE,
  ) {
    init {
      require(animator.durationNanos >= 0L) {
        "Style transitions require an animator with a finite duration."
      }
    }

    private var startTimeNanos = startTimeNanos
    private var lastPlayTimeNanos = 0L
    // Seeded from the animator's actual start value, which differs from plan.initialValue when this
    // replaces a mid-flight animation, so currentValue() is correct even before the first tick.
    private var lastValue = initialValue

    fun valueAt(frameTimeNanos: Long): Float {
      // Establish the clock on the first tick. Also re-baseline if a carried-over start time would
      // land in the future relative to this frame, which would otherwise yield a negative play
      // time.
      if (startTimeNanos == Long.MIN_VALUE || startTimeNanos > frameTimeNanos) {
        startTimeNanos = frameTimeNanos
      }
      lastPlayTimeNanos =
          if (AnimationController.durationScale == 0f) animator.durationNanos
          else frameTimeNanos - startTimeNanos
      lastValue = animator.getValue(lastPlayTimeNanos)
      return lastValue
    }

    fun currentValue(): Float = lastValue

    fun currentVelocity(): AnimationVector =
        FloatTypeConverter.newVector().also { animator.getVelocity(lastPlayTimeNanos, it) }

    fun isFinished(): Boolean = animator.isFinished(lastPlayTimeNanos)

    /** Frame time of the most recent tick, or [Long.MIN_VALUE] if this has never been ticked. */
    fun lastFrameTimeNanos(): Long =
        if (startTimeNanos == Long.MIN_VALUE) Long.MIN_VALUE else startTimeNanos + lastPlayTimeNanos

    // The key this is stored under already pins the property, so only the target and motion matter.
    fun shouldKeepRunningFor(plan: StyleTransitionAnimationPlan): Boolean =
        this.plan.targetValue == plan.targetValue && this.plan.animationSpec == plan.animationSpec
  }

  private fun setProperty(plan: StyleTransitionAnimationPlan, content: Any?, value: Float) {
    if (content == null) return
    try {
      plan.property.animatedProperty.set(content, value)
    } catch (e: UnsupportedOperationException) {
      // Some mount content does not support every animated property.
    }
  }
}

internal object StyleTransitionPlanner {
  fun createPlans(
      previousTargets: List<StyleTransitionTarget>,
      nextTargets: List<StyleTransitionTarget>,
      runningKeys: Set<StyleTransitionAnimationKey>,
  ): List<StyleTransitionAnimationPlan> {
    val previousById = previousTargets.associateBy { it.styleTransitionId }
    val plans = ArrayList<StyleTransitionAnimationPlan>()

    // A node's own size change never moves its own position, so its x/y is relayout-driven only
    // when
    // a DIFFERENT reflow node resized this commit.
    var resizedReflowCount = 0
    var soleResizedReflowId: StyleTransitionId? = null
    for (nextTarget in nextTargets) {
      if (nextTarget.data.spec.shouldLayout && didReflowResize(previousById, nextTarget)) {
        resizedReflowCount++
        soleResizedReflowId = nextTarget.styleTransitionId
      }
    }

    for (nextTarget in nextTargets) {
      val nextItem = nextTarget.animatableItem ?: continue
      val previousTarget = previousById[nextTarget.styleTransitionId]
      if (previousTarget == null) {
        continue
      }

      val previousItem = previousTarget.animatableItem ?: continue
      val reflowMode = nextTarget.data.spec.reflowMode
      val positionRelayoutDriven =
          reflowMode &&
              (resizedReflowCount > 1 ||
                  (resizedReflowCount == 1 && nextTarget.styleTransitionId != soleResizedReflowId))
      for ((property, animationSpec) in nextTarget.data.spec.changes) {
        if (animationSpec == null) {
          continue
        }
        // A relayout-driven position is emergent from the per-frame relayout, so skip its x/y
        // transform — it would chase the relayout and strand a stale translation. A shift not
        // driven by the relayout still animates.
        //
        // Known limitation: a shift that is PARTLY structural (e.g. a sibling inserted above)
        // while another reflow node resizes is fully suppressed, so the structural part snaps.
        if (
            positionRelayoutDriven &&
                (property == StyleTransitionProperty.X || property == StyleTransitionProperty.Y)
        ) {
          continue
        }
        val id = nextTarget.styleTransitionId
        val initialValue = property.animatedProperty.get(previousItem)
        val targetValue = property.animatedProperty.get(nextItem)
        if (
            !shouldPlanAnimation(property, reflowMode, initialValue, targetValue) {
              runningKeys.isNotEmpty() && StyleTransitionAnimationKey(id, property) in runningKeys
            }
        ) {
          continue
        }
        plans.add(
            StyleTransitionAnimationPlan(
                key = StyleTransitionAnimationKey(id, property),
                renderUnitId = nextItem.getId(),
                outputType = nextItem.getOutputType(),
                property = property,
                initialValue = initialValue,
                targetValue = targetValue,
                animationSpec = animationSpec,
            ),
        )
      }
    }

    return plans
  }

  /**
   * Whether a commit plans an animation for the declared [property] of a target from [initialValue]
   * to [targetValue]: it isn't a size left to the reflow relayout, and its value changes or an
   * animation for it is still running. [createPlans] adds one cross-target rule for x/y under
   * reflow.
   */
  inline fun shouldPlanAnimation(
      property: StyleTransitionProperty,
      reflowMode: Boolean,
      initialValue: Float,
      targetValue: Float,
      isRunning: () -> Boolean,
  ): Boolean {
    // Width/height are always driven by the reflow relayout, not the visual manager.
    if (
        reflowMode &&
            (property == StyleTransitionProperty.WIDTH ||
                property == StyleTransitionProperty.HEIGHT)
    ) {
      return false
    }
    return initialValue != targetValue || isRunning()
  }

  private fun didReflowResize(
      previousById: Map<StyleTransitionId, StyleTransitionTarget>,
      nextTarget: StyleTransitionTarget,
  ): Boolean {
    val nextItem = nextTarget.animatableItem ?: return false
    val previousItem = previousById[nextTarget.styleTransitionId]?.animatableItem ?: return false
    return StyleTransitionProperty.WIDTH.animatedProperty.get(previousItem) !=
        StyleTransitionProperty.WIDTH.animatedProperty.get(nextItem) ||
        StyleTransitionProperty.HEIGHT.animatedProperty.get(previousItem) !=
            StyleTransitionProperty.HEIGHT.animatedProperty.get(nextItem)
  }
}

internal data class StyleTransitionAnimationKey(
    val styleTransitionId: StyleTransitionId,
    val property: StyleTransitionProperty,
)

internal data class StyleTransitionAnimationPlan(
    val key: StyleTransitionAnimationKey,
    val renderUnitId: Long,
    @Suppress("ANNOTATION_WILL_BE_APPLIED_ALSO_TO_PROPERTY_OR_FIELD")
    @OutputUnitType
    val outputType: Int,
    val property: StyleTransitionProperty,
    val initialValue: Float,
    val targetValue: Float,
    val animationSpec: AnimationSpec<Float>,
)
