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

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Point
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.widget.LithoRecyclerView
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class CollectionDataRenderedDispatcherTest {

  private val view = LithoRecyclerView(ApplicationProvider.getApplicationContext<Context>())
  private val dispatcher = CollectionDataRenderedDispatcher()
  private val reports = mutableListOf<Boolean>()

  private fun addUpdate() {
    dispatcher.add(isDataChanged = false) { isMounted, _, _ -> reports.add(isMounted) }
  }

  @Test
  fun anUpdateBeforeTheFirstMount_isReportedOnMount() {
    addUpdate()
    ShadowLooper.runUiThreadTasks()
    assertThat(reports).isEmpty()

    dispatcher.bind(view)
    ShadowLooper.runUiThreadTasks()

    assertThat(reports).containsExactly(true)
  }

  @Test
  fun anUpdateOnADetachedView_isReportedRightAway_asMounted() {
    dispatcher.bind(view)

    addUpdate()
    ShadowLooper.runUiThreadTasks()

    assertThat(reports).containsExactly(true)
  }

  @Test
  fun anUpdateWithPendingAdapterChanges_waitsForTheNextDraw() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val shown = PendingUpdatesRecyclerView(activity)
    activity.setContentView(shown)
    dispatcher.bind(shown)

    addUpdate()
    ShadowLooper.runUiThreadTasks()
    assertThat(reports).isEmpty()

    shown.pendingUpdates = false
    shown.draw(Canvas(createBitmap(10, 10)))
    ShadowLooper.runUiThreadTasks()

    assertThat(reports).containsExactly(true)
  }

  private class PendingUpdatesRecyclerView(context: Context) : LithoRecyclerView(context) {
    var pendingUpdates = true

    override fun hasPendingAdapterUpdates(): Boolean = pendingUpdates

    override fun getWindowVisibility(): Int = VISIBLE

    override fun getGlobalVisibleRect(r: Rect, globalOffset: Point?): Boolean = true
  }

  @Test
  fun anUpdateAfterUnmount_isReportedAsNotMounted() {
    dispatcher.bind(view)
    dispatcher.unbind(view)

    addUpdate()
    ShadowLooper.runUiThreadTasks()

    assertThat(reports).containsExactly(false)
  }

  @Test
  fun updatesBeforeFirstMountKeepEveryCallbackInOrder() {
    val delivered = mutableListOf<Int>()
    repeat(51) { index -> dispatcher.add(false) { _, _, _ -> delivered.add(index) } }
    ShadowLooper.runUiThreadTasks()
    assertThat(delivered).isEmpty()

    dispatcher.bind(view)
    ShadowLooper.runUiThreadTasks()
    assertThat(delivered).containsExactlyElementsOf(0..50)
  }

  @Test
  fun boundBeforeMount_trimsToTheLimitAndKeepsTheLatestDataChange() {
    val bounded = CollectionDataRenderedDispatcher(boundBeforeMount = true)
    val delivered = mutableListOf<Int>()
    repeat(25) { index -> bounded.add(index == 0) { _, _, _ -> delivered.add(index) } }

    bounded.bind(view)
    ShadowLooper.runUiThreadTasks()

    assertThat(delivered).containsExactlyElementsOf(listOf(0) + (6..24))
  }

  @Test
  fun removalBeforeFirstMountCompletesWaitingReports() {
    addUpdate()
    dispatcher.release()
    ShadowLooper.runUiThreadTasks()
    assertThat(reports).containsExactly(false)

    dispatcher.bind(view)
    ShadowLooper.runUiThreadTasks()
    assertThat(reports).containsExactly(false)
  }
}
