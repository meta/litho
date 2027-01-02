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

package com.facebook.litho.testing

import android.annotation.SuppressLint
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

// Test-only threads owned and torn down by this class; Litho can't depend on FB thread factories.
@SuppressLint(
    "BadMethodUse-android.os.HandlerThread._Constructor",
    "BadMethodUse-java.util.concurrent.Executors.newSingleThreadExecutor",
    "BadMethodUse-java.util.concurrent.ExecutorService.shutdownNow",
)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [36, 37])
@RunWith(RobolectricTestRunner::class)
class ThreadLooperControllerIdleTest {

  private lateinit var layoutThread: HandlerThread
  private lateinit var controller: ThreadLooperController
  private val releaseTask = CountDownLatch(1)
  private val caller = Executors.newSingleThreadExecutor()

  @Before
  fun setUp() {
    layoutThread = HandlerThread("ThreadLooperControllerIdleTest").apply { start() }
    controller = ThreadLooperController(layoutThread.looper)
  }

  @After
  fun tearDown() {
    releaseTask.countDown()
    caller.shutdownNow()
    layoutThread.quit()
  }

  @Test
  fun `isIdle returns promptly while an unpaused looper is held inside a task`() {
    val taskStarted = CountDownLatch(1)
    Handler(layoutThread.looper).post {
      taskStarted.countDown()
      releaseTask.await()
    }
    assertThat(taskStarted.await(5, TimeUnit.SECONDS)).isTrue()

    val idle = caller.submit<Boolean> { controller.isIdle() }

    assertThat(idle.get(5, TimeUnit.SECONDS)).isFalse()
  }

  @Test
  fun `isIdle reports idle once a released task returns`() {
    val taskStarted = CountDownLatch(1)
    Handler(layoutThread.looper).post {
      taskStarted.countDown()
      releaseTask.await()
    }
    assertThat(taskStarted.await(5, TimeUnit.SECONDS)).isTrue()
    releaseTask.countDown()

    val idle = caller.submit<Boolean> { controller.isIdle() }

    assertThat(idle.get(5, TimeUnit.SECONDS)).isTrue()
  }

  // Mirrors LithoTestRule.drainTasks(): a busy read only costs another drain, and it fails after
  // MAX_IDLE_PASSES busy passes in a row, so a rare slow settle on a loaded host is tolerated.
  @Test
  fun `isIdle reads idle within the drain pass limit after each drain`() {
    controller.init()
    try {
      repeat(DRAINS) { drain ->
        var passes = 0
        var idle: Boolean
        do {
          controller.runToEndOfTasksSync()
          passes++
          idle = controller.isIdle()
        } while (!idle && passes < MAX_IDLE_PASSES)
        assertThat(idle).describedAs("after drain %d (%d passes)", drain, passes).isTrue()
      }
    } finally {
      controller.clean()
    }
  }

  private companion object {
    const val DRAINS = 5_000
    const val MAX_IDLE_PASSES = 10
  }
}
