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
import android.os.Looper
import android.os.SystemClock
import com.facebook.litho.ComponentTree
import java.time.Duration
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.BlockingQueue
import java.util.concurrent.TimeUnit
import org.robolectric.Shadows
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

/**
 * Helper class extracting looper functionality from [BackgroundLayoutLooperRule] that can be reused
 * in other TestRules
 */
class ThreadLooperController(
    private val looper: Looper =
        Whitebox.invokeMethod<Any>(ComponentTree::class.java, "getDefaultLayoutThreadLooper")
            as Looper,
) : BaseThreadLooperController {
  val layoutLooper: ShadowLooper = Shadows.shadowOf(looper)
  private lateinit var messageQueue: BlockingQueue<Message>
  private var isInitialized = false

  override fun init() {
    messageQueue = ArrayBlockingQueue(100)
    val layoutLooperThread = LayoutLooperThread(layoutLooper, messageQueue)
    layoutLooperThread.start()

    isInitialized = true
  }

  override fun clean() {
    if (!isInitialized) {
      return
    }

    quitSync()
    if (ShadowLooper.looperMode() != LooperMode.Mode.PAUSED) {
      layoutLooper.quitUnchecked()
    }
    isInitialized = false
  }

  private fun quitSync() {
    val semaphore = TimeOutSemaphore(0)
    messageQueue.add(Message(MessageType.QUIT, semaphore))
    semaphore.acquire()
  }

  /**
   * Runs one task on the background thread, blocking until it completes successfully or throws an
   * exception.
   */
  override fun runOneTaskSync() {
    val semaphore = TimeOutSemaphore(0)
    messageQueue.add(Message(MessageType.DRAIN_ONE, semaphore))
    semaphore.acquire()
  }

  /**
   * Runs through all tasks on the background thread, blocking until it completes successfully or
   * throws an exception.
   */
  override fun runToEndOfTasksSync() {
    val semaphore = TimeOutSemaphore(0)
    messageQueue.add(Message(MessageType.DRAIN_ALL, semaphore))
    semaphore.acquire()
  }

  override fun isIdle(): Boolean =
      !hasTaskDueByMainClock() && (layoutLooper.isIdle || awaitIdleWithNothingScheduled())

  // In PAUSED mode, an unpaused looper read from another thread is only idle once its thread is
  // back polling. Right after a drain the thread may still be returning from it, which reads as
  // busy even with nothing scheduled; under CPU contention that can outlast every pass of
  // LithoTestRule.idle(). Give the thread a moment to settle before reporting work that isn't
  // there. Only nonblocking reads are allowed here: on SDK 36+ nextScheduledTaskTime acquires a
  // TestLooperManager, which waits for the looper thread and so hangs while a task holds it or the
  // looper is paused. MessageQueue.isIdle() reads the queue without waiting on that thread.
  @SuppressLint("NewApi") // Robolectric SDK images start at API 23.
  private fun awaitIdleWithNothingScheduled(): Boolean {
    if (ShadowLooper.looperMode() != LooperMode.Mode.PAUSED) {
      return false
    }
    val queue = looper.queue
    val deadlineNanos = System.nanoTime() + IDLE_SETTLE_TIMEOUT_NANOS
    while (queue.isIdle) {
      if (layoutLooper.isIdle) {
        return true
      }
      if (System.nanoTime() >= deadlineNanos) {
        return false
      }
      Thread.sleep(1)
    }
    return false
  }

  // In LEGACY mode a task posted from the main thread is scheduled at the main looper's time, which
  // can be ahead of this looper's own clock, and isIdle() doesn't count it until this clock catches
  // up. Treat it as pending, or idle() can return with a state update still queued.
  @SuppressLint("NewApi") // Only runs under Robolectric on the JVM, where java.time is available.
  private fun hasTaskDueByMainClock(): Boolean {
    if (ShadowLooper.looperMode() != LooperMode.Mode.LEGACY) {
      return false
    }
    // Duration.ZERO means nothing is scheduled.
    val nextTaskTime = layoutLooper.nextScheduledTaskTime
    return nextTaskTime != Duration.ZERO && nextTaskTime.toMillis() <= SystemClock.uptimeMillis()
  }

  override fun runToEndOfTasksAsync(): TimeOutSemaphore? {
    val semaphore = TimeOutSemaphore(0)
    messageQueue.add(Message(MessageType.DRAIN_ALL, semaphore))
    return semaphore
  }
}

private val IDLE_SETTLE_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(100)

enum class MessageType {
  DRAIN_ONE,
  DRAIN_ALL,
  QUIT,
}

class Message constructor(val messageType: MessageType, val semaphore: TimeOutSemaphore)

@SuppressWarnings("CatchGeneralException")
private class LayoutLooperThread(layoutLooper: ShadowLooper, messages: BlockingQueue<Message>) :
    Thread(
        Runnable {
          var keepGoing = true
          while (keepGoing) {
            val message: Message =
                try {
                  messages.take()
                } catch (e: InterruptedException) {
                  throw RuntimeException(e)
                }
            try {
              when (message.messageType) {
                MessageType.DRAIN_ONE -> {
                  layoutLooper.runOneTask()
                  message.semaphore.release()
                }
                MessageType.DRAIN_ALL -> {
                  layoutLooper.runToEndOfTasks()
                  message.semaphore.release()
                }
                MessageType.QUIT -> {
                  keepGoing = false
                  message.semaphore.release()
                }
              }
            } catch (e: Exception) {
              message.semaphore.setException(e)
              message.semaphore.release()
            }
          }
        },
    )
