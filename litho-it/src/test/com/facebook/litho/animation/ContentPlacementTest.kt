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

import com.facebook.litho.StringGlobalKey
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.IntSize
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(LithoTestRunner::class)
class ContentPlacementTest {

  // A 300x100 container whose destination fills its content box at rest.
  private val rest = ContainerContent(
      destinationKey = StringGlobalKey("destination"),
      size = IntSize(300, 100),
      insets = IntSize(0, 0),
      destinationSize = IntSize(300, 100),
      destinationStart = 0,
      destinationTop = 0,
  )

  /** The placement a motion started from rest towards [target] under [anchor] has. */
  private fun placement(anchor: TransformOrigin, target: IntSize): ContentPlacement =
      checkNotNull(ContentPlacement.next(null, anchor, target, target, moving = false))

  private fun ContentPlacement.next(
      anchor: TransformOrigin,
      target: IntSize,
      current: IntSize,
      moving: Boolean,
  ): ContentPlacement = checkNotNull(ContentPlacement.next(this, anchor, target, current, moving))

  @Test
  fun anAnchorChangeOnAnAxisWithNoWayLeft_followsTheOtherAxis() {
    // Shrinking out towards the bottom end, the height already there and the width halfway.
    val shrinking = placement(TransformOrigin(1f, 1f), IntSize(0, 0))
    val switchedAt = IntSize(150, 0)
    assertThat(shrinking.offsetY(switchedAt, rest)).isEqualTo(-100)

    val switched = shrinking.next(TransformOrigin(0f, 0f), IntSize(0, 0), switchedAt, moving = true)
    assertThat(switched.offsetY(switchedAt, rest)).isEqualTo(-100)
    // Halfway through the width's way left, the top is halfway through its blend.
    assertThat(switched.offsetY(IntSize(75, 0), rest)).isEqualTo(-50)
    assertThat(switched.offsetY(IntSize(0, 0), rest)).isEqualTo(0)
  }

  @Test
  fun anAnchorChangeWithNoWayLeftOnEitherAxis_keepsTheContentWhereItWas() {
    val shrinking = placement(TransformOrigin(1f, 1f), IntSize(300, 50))
    val atTarget = IntSize(300, 50)
    val before = shrinking.offsetY(atTarget, rest)
    assertThat(before).isEqualTo(-50)

    val switched = shrinking.next(TransformOrigin(0f, 0f), atTarget, atTarget, moving = true)
    assertThat(switched.offsetY(atTarget, rest)).isEqualTo(before)

    // Once the container comes to rest, the new anchor applies.
    val resting = switched.next(TransformOrigin(0f, 0f), atTarget, atTarget, moving = false)
    assertThat(resting.offsetY(atTarget, rest)).isEqualTo(0)
  }

  @Test
  fun atRest_anUnchangedPlacementIsReused_andABlendIsReplaced() {
    val resting = placement(TransformOrigin.TopCenter, IntSize(300, 100))
    val atTarget = IntSize(300, 100)
    assertThat(resting.next(TransformOrigin.TopCenter, atTarget, atTarget, moving = false))
        .isSameAs(resting)

    val blending =
        placement(TransformOrigin.BottomCenter, IntSize(300, 0))
            .next(TransformOrigin.TopCenter, IntSize(300, 0), IntSize(300, 50), moving = true)
    val settled =
        blending.next(TransformOrigin.TopCenter, IntSize(300, 0), IntSize(300, 0), moving = false)
    assertThat(settled).isNotSameAs(blending)
    assertThat(settled.offsetY(IntSize(300, 50), rest)).isEqualTo(0)
  }
}
