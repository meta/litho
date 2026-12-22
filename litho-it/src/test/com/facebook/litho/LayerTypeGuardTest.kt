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

import com.facebook.litho.testing.testrunner.LithoTestRunner
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(LithoTestRunner::class)
class LayerTypeGuardTest {

  private var previousMax: Int = -1

  @Before
  fun setUp() {
    previousMax = LayerTypeGuard.maxHardwareLayerSizePx
  }

  @After
  fun tearDown() {
    LayerTypeGuard.maxHardwareLayerSizePx = previousMax
  }

  @Test
  fun sizeWithinCapDoesNotExceedIt() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    assertThat(LayerTypeGuard.exceedsMaxHardwareLayerSize(1080, 1920)).isFalse()
    assertThat(LayerTypeGuard.exceedsMaxHardwareLayerSize(16383, 16383)).isFalse()
  }

  @Test
  fun oversizedHeightExceedsCap() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    assertThat(LayerTypeGuard.exceedsMaxHardwareLayerSize(1088, 16384)).isTrue()
  }

  @Test
  fun oversizedWidthExceedsCap() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    assertThat(LayerTypeGuard.exceedsMaxHardwareLayerSize(16384, 1080)).isTrue()
  }

  @Test
  fun unsetCapIsNeverExceeded() {
    LayerTypeGuard.maxHardwareLayerSizePx = -1
    assertThat(LayerTypeGuard.exceedsMaxHardwareLayerSize(1088, 16384)).isFalse()
  }
}
