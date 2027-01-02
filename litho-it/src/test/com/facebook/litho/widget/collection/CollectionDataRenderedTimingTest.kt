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

package com.facebook.litho.widget.collection

import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

/**
 * The new collection engine reports onDataRendered synchronously when it commits an update while
 * enableOnDataRenderedAfterDrawInNewCollection is off, and posts it to run after the list draws
 * while it is on.
 */
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(ParameterizedRobolectricTestRunner::class)
class CollectionDataRenderedTimingTest(private val reportAfterDraw: Boolean) {

  companion object {
    @JvmStatic
    @ParameterizedRobolectricTestRunner.Parameters(name = "reportAfterDraw={0}")
    fun settings(): Collection<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
  }

  @Rule
  @JvmField
  val lithoTestRule = LithoTestRule(
      ComponentsConfiguration.defaultInstance.copy(
          enableNewCollection = true,
          enableOnDataRenderedAfterDrawInNewCollection = reportAfterDraw,
      ),
  )

  @Test
  fun onDataRendered_isReportedWhenTheUpdateIsCommitted_onlyWhileReportingAfterDrawIsOff() {
    val reports = mutableListOf<Boolean>()

    ShadowLooper.pauseMainLooper()
    try {
      lithoTestRule.render(widthPx = 100, heightPx = 300) {
        LazyList(onDataRendered = { _, isMounted, _, _, _ -> reports.add(isMounted) }) {
          child(id = 0, component = Text("row"))
        }
      }
      if (reportAfterDraw) {
        assertThat(reports).isEmpty()
      } else {
        assertThat(reports).containsExactly(true)
      }
    } finally {
      ShadowLooper.unPauseMainLooper()
    }

    assertThat(reports).containsExactly(true)
  }

  @Test
  @Suppress("LazyCollectionUnboundedSizeDetector")
  fun anUpdateAfterTheFirstMount_keepsTheDispatcherMounted() {
    val reports = mutableListOf<Boolean>()
    val testLithoView =
        lithoTestRule.render(widthPx = 100, heightPx = 300) {
          LazyList(onDataRendered = { _, isMounted, _, _, _ -> reports.add(isMounted) }) {
            child(id = 0, component = Text("row"))
          }
        }
    ShadowLooper.runUiThreadTasks()
    assertThat(reports).containsExactly(true)
    reports.clear()

    lithoTestRule.act(testLithoView) {
      testLithoView.setRoot {
        LazyList(onDataRendered = { _, isMounted, _, _, _ -> reports.add(isMounted) }) {
          child(id = 0, component = Text("updated row"))
        }
      }
    }

    assertThat(reports).containsExactly(true)
  }
}
