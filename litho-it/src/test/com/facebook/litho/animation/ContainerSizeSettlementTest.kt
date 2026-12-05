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

import com.facebook.litho.testing.testrunner.LithoTestRunner
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(LithoTestRunner::class)
class ContainerSizeSettlementTest {

  @Test
  fun aTokenSettlesOnceItsSizeMountsAndStopsMoving() {
    val settlement = ContainerSizeSettlement(entered = true)
    assertThat(settlement.isSettledFor(TOKEN)).isFalse()
    assertThat(settlement.isAnimatingFor(TOKEN)).isFalse()

    settlement.onSizeMounted(TOKEN, animating = false, atTargetSize = true)
    assertThat(settlement.isSettledFor(TOKEN)).isTrue()

    settlement.onSizeMounted(OTHER, animating = true, atTargetSize = false)
    assertThat(settlement.isSettledFor(TOKEN)).isFalse()
    assertThat(settlement.isSettledFor(OTHER)).isFalse()
    assertThat(settlement.isAnimatingFor(TOKEN)).isFalse()
    assertThat(settlement.isAnimatingFor(OTHER)).isTrue()

    settlement.onSizeSettled()
    assertThat(settlement.isSettledFor(OTHER)).isTrue()
    assertThat(settlement.isAnimatingFor(OTHER)).isFalse()
    assertThat(settlement.isSettledFor(TOKEN)).isFalse()

    // A released size is still to come until it mounts again.
    settlement.onSizeReleased()
    assertThat(settlement.isSettledFor(OTHER)).isFalse()
    settlement.onSizeMounted(OTHER, animating = false, atTargetSize = true)
    assertThat(settlement.isSettledFor(OTHER)).isTrue()
  }

  @Test
  fun onChanged_runsOnlyWhenTheAnswerMayChange() {
    val settlement = ContainerSizeSettlement(entered = true)
    var changes = 0
    settlement.onChanged = { changes++ }

    settlement.onSizeMounted(TOKEN, animating = true, atTargetSize = false)
    settlement.onSizeMounted(TOKEN, animating = true, atTargetSize = false)
    assertThat(changes).isEqualTo(1)
    settlement.onSizeSettled()
    settlement.onSizeSettled()
    settlement.onSizeMounted(TOKEN, animating = false, atTargetSize = true)
    assertThat(changes).isEqualTo(2)
    settlement.onSizeReleased()
    settlement.onSizeReleased()
    assertThat(changes).isEqualTo(3)
  }

  @Test
  fun anEntranceLastsUntilASizeMounts_andRestartsOnReenter() {
    val settlement = ContainerSizeSettlement(entered = false)
    assertThat(settlement.isEntering).isTrue()

    settlement.onSizeMounted(TOKEN, animating = true, atTargetSize = false)
    assertThat(settlement.isEntering).isFalse()
    // Letting the size go, as an unmounted tree does, isn't a new entrance.
    settlement.onSizeReleased()
    assertThat(settlement.isEntering).isFalse()

    settlement.reenter()
    assertThat(settlement.isEntering).isTrue()
    assertThat(ContainerSizeSettlement(entered = true).isEntering).isFalse()
  }

  private companion object {
    const val TOKEN = "token"
    const val OTHER = "other"
  }
}
