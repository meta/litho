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

import android.graphics.Paint
import android.view.View
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.testing.unspecified
import com.facebook.litho.view.layerType
import com.facebook.rendercore.ErrorReporter
import com.facebook.rendercore.ErrorReporterDelegate
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(LithoTestRunner::class)
class ComponentHostLayerTypeGuardTest {

  @JvmField @Rule val lithoTestRule = LithoTestRule()

  private val previousErrorReporter: ErrorReporterDelegate = ErrorReporter.instance
  private var previousMax: Int = -1
  private val reports = mutableListOf<Pair<String, String>>()

  @Before
  fun setUp() {
    previousMax = LayerTypeGuard.maxHardwareLayerSizePx
    LayerTypeGuard.resetReportedHostOwnersForTesting()
    ErrorReporter.provide { _, categoryKey, message, _, _, _ -> reports += categoryKey to message }
  }

  @After
  fun tearDown() {
    LayerTypeGuard.maxHardwareLayerSizePx = previousMax
    LayerTypeGuard.resetReportedHostOwnersForTesting()
    ErrorReporter.provide(previousErrorReporter)
  }

  private fun hostOfSize(width: Int, height: Int): ComponentHost =
      ComponentHost(lithoTestRule.context).apply { layout(0, 0, width, height) }

  private fun hostReports(): List<String> =
      reports
          .filter { it.first == LayerTypeGuard.OVERSIZED_HOST_HARDWARE_LAYER_CATEGORY }
          .map { it.second }

  @Test
  fun hardwareLayerWithinCapIsApplied() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    val host = hostOfSize(1080, 1920)

    host.setLayerType(View.LAYER_TYPE_HARDWARE, null)

    assertThat(host.layerType).isEqualTo(View.LAYER_TYPE_HARDWARE)
    assertThat(hostReports()).isEmpty()
  }

  @Test
  fun oversizedHardwareLayerIsDroppedAndReported() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    val host = hostOfSize(1024, 16384)

    host.setLayerType(View.LAYER_TYPE_HARDWARE, Paint())

    assertThat(host.layerType).isEqualTo(View.LAYER_TYPE_NONE)
    assertThat(hostReports()).hasSize(1)
    assertThat(hostReports()[0])
        .contains("size=1024x16384")
        .contains("maxHardwareLayerSizePx=16383")
        .contains("trigger=setLayerType")
        .contains("hasLayerPaint=true")
  }

  @Test
  fun hardwareLayerIsDroppedWhenHostGrowsPastCapAndRestoredWhenItShrinks() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    val host = hostOfSize(1024, 100)
    host.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    assertThat(host.layerType).isEqualTo(View.LAYER_TYPE_HARDWARE)

    host.layout(0, 0, 1024, 16384)
    assertThat(host.layerType).isEqualTo(View.LAYER_TYPE_NONE)
    assertThat(hostReports()).hasSize(1)
    assertThat(hostReports()[0]).contains("trigger=onSizeChanged")

    host.layout(0, 0, 1024, 200)
    assertThat(host.layerType).isEqualTo(View.LAYER_TYPE_HARDWARE)
  }

  @Test
  fun disabledCapLeavesOversizedHardwareLayerUnchanged() {
    LayerTypeGuard.maxHardwareLayerSizePx = -1
    val host = hostOfSize(1024, 16384)

    host.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    host.layout(0, 0, 1024, 20000)

    assertThat(host.layerType).isEqualTo(View.LAYER_TYPE_HARDWARE)
    assertThat(hostReports()).isEmpty()
  }

  @Test
  fun nonHardwareLayerTypesAreAppliedUnchanged() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    val host = hostOfSize(1024, 16384)

    host.setLayerType(View.LAYER_TYPE_SOFTWARE, null)

    assertThat(host.layerType).isEqualTo(View.LAYER_TYPE_SOFTWARE)
    assertThat(hostReports()).isEmpty()
  }

  @Test
  fun reportNamesTheComponentThatAskedForTheLayer() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383

    lithoTestRule.render(widthSpec = unspecified(), heightSpec = unspecified()) {
      Column { child(TallLayeredComponent()) }
    }

    assertThat(hostReports()).hasSize(1)
    assertThat(hostReports()[0])
        .contains("owner=TallLayeredComponent>Row,")
        .contains("size=100x20000")
  }

  @Test
  fun eachOwningComponentIsReportedOnce() {
    LayerTypeGuard.maxHardwareLayerSizePx = 16383
    val host = hostOfSize(1024, 16384)

    host.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    host.setLayerType(View.LAYER_TYPE_HARDWARE, null)

    assertThat(hostReports()).hasSize(1)
  }

  private class TallLayeredComponent : KComponent() {
    override fun ComponentScope.render(): Component =
        Row(style = Style.width(100.px).height(20000.px).layerType(LayerType.LAYER_TYPE_HARDWARE))
  }
}
