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

import com.facebook.litho.testing.testrunner.LithoTestRunner
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ChildGroupEventsTest {

  private var nearEndCalls = 0

  private val viewports = mutableListOf<List<Int>>()

  private fun viewportRange(
      start: Int,
      end: Int,
      state: ChildGroupEventState,
      rows: List<CollectionChild> = emptyList(),
  ) = listOf(
      ChildGroupRange(
          start,
          end,
          state,
          onNearEnd = null,
          onViewportChanged = { first, last, total, firstFully, lastFully ->
            viewports.add(listOf(first, last, total, firstFully, lastFully))
          },
          rows = rows,
      ),
  )

  private fun rows(vararg contents: Pair<Any, String>) = contents.map { (id, content) ->
    CollectionChild(id, deps = arrayOf(content))
  }

  @Test
  fun onViewportChanged_reportsAgain_whenAVisibleRowIsReplacedAtTheSameViewport() {
    val state = ChildGroupEventState()

    viewportRange(10, 12, state, rows(0 to "a", 1 to "b")).dispatchViewportChanged(8, 12, 9, 11)
    viewportRange(10, 12, state, rows(2 to "c", 1 to "b")).dispatchViewportChanged(8, 12, 9, 11)

    assertThat(viewports).containsExactly(listOf(0, 1, 2, 0, 1), listOf(0, 1, 2, 0, 1))
  }

  @Test
  fun onViewportChanged_reportsAgain_whenARowsContentChangesAtTheSameViewport() {
    val state = ChildGroupEventState()

    viewportRange(10, 12, state, rows(0 to "a", 1 to "b")).dispatchViewportChanged(8, 12, 9, 11)
    viewportRange(10, 12, state, rows(0 to "updated", 1 to "b"))
        .dispatchViewportChanged(8, 12, 9, 11)

    assertThat(viewports).containsExactly(listOf(0, 1, 2, 0, 1), listOf(0, 1, 2, 0, 1))
  }

  @Test
  fun onViewportChanged_reportsAgain_whenTheRowCountChanges() {
    val state = ChildGroupEventState()

    viewportRange(10, 12, state, rows(0 to "a", 1 to "b")).dispatchViewportChanged(8, 11, 9, 10)
    viewportRange(10, 13, state, rows(0 to "a", 1 to "b", 2 to "c"))
        .dispatchViewportChanged(8, 11, 9, 10)

    assertThat(viewports).containsExactly(listOf(0, 1, 2, 0, 0), listOf(0, 1, 3, 0, 0))
  }

  @Test
  fun onViewportChanged_doesNotReport_whenOnlyAnOffscreenRowChanges() {
    val state = ChildGroupEventState()

    viewportRange(10, 14, state, rows(0 to "a", 1 to "b", 2 to "c", 3 to "d"))
        .dispatchViewportChanged(8, 11, 9, 10)
    viewportRange(10, 14, state, rows(0 to "a", 1 to "b", 2 to "c", 3 to "updated"))
        .dispatchViewportChanged(8, 11, 9, 10)

    assertThat(viewports).containsExactly(listOf(0, 1, 4, 0, 0))
  }

  @Test
  fun onViewportChanged_doesNotReport_forRowsInsertedAboveTheGroup() {
    val state = ChildGroupEventState()

    viewportRange(10, 12, state, rows(0 to "a", 1 to "b")).dispatchViewportChanged(8, 12, 9, 11)
    viewportRange(11, 13, state, rows(0 to "a", 1 to "b")).dispatchViewportChanged(9, 13, 10, 12)

    assertThat(viewports).containsExactly(listOf(0, 1, 2, 0, 1))
  }

  @Test
  fun onViewportChanged_reportsGroupLocalIndices_andSkipsUnchangedValues() {
    val state = ChildGroupEventState()

    viewportRange(10, 20, state).dispatchViewportChanged(8, 12, 9, 11)
    viewportRange(10, 20, state).dispatchViewportChanged(8, 12, 9, 11)

    assertThat(viewports).containsExactly(listOf(0, 2, 10, 0, 1))
  }

  @Test
  fun onViewportChanged_reportsMinusOne_forAnEmptyGroupInsideTheViewport() {
    viewportRange(5, 5, ChildGroupEventState()).dispatchViewportChanged(0, 10, 0, 10)

    assertThat(viewports).containsExactly(listOf(-1, -1, 0, -1, -1))
  }

  @Test
  fun onViewportChanged_reportsAgain_forAGroupAddedBackWithFreshState() {
    viewportRange(10, 20, ChildGroupEventState()).dispatchViewportChanged(8, 12, 9, 11)
    viewportRange(10, 20, ChildGroupEventState()).dispatchViewportChanged(8, 12, 9, 11)

    assertThat(viewports).hasSize(2)
  }

  private fun nearEndRange(start: Int, end: Int, state: ChildGroupEventState) =
      listOf(ChildGroupRange(start, end, state, OnNearCallback { nearEndCalls++ }))

  @Test
  fun onNearEnd_firesOnce_whileTheGroupsEndStaysInView() {
    val state = ChildGroupEventState()

    nearEndRange(10, 20, state).dispatchViewportChanged(15, 19, 15, 19)
    nearEndRange(10, 20, state).dispatchViewportChanged(16, 21, 16, 21)

    assertThat(nearEndCalls).isEqualTo(1)
  }

  @Test
  fun onNearEnd_doesNotFire_whenTheViewportIsPastTheGroup() {
    nearEndRange(10, 20, ChildGroupEventState()).dispatchViewportChanged(30, 35, 30, 35)

    assertThat(nearEndCalls).isEqualTo(0)
  }

  @Test
  fun onNearEnd_doesNotFire_whenTheFirstIndexIsMinusOne() {
    nearEndRange(0, 5, ChildGroupEventState()).dispatchViewportChanged(-1, 4, -1, 4)

    assertThat(nearEndCalls).isEqualTo(0)
  }

  @Test
  fun onNearEnd_neverFires_forAnEmptyGroup() {
    nearEndRange(5, 5, ChildGroupEventState()).dispatchViewportChanged(0, 10, 0, 10)

    assertThat(nearEndCalls).isEqualTo(0)
  }

  @Test
  fun onNearEnd_firesAgain_forAGroupAddedBackWithFreshState() {
    nearEndRange(10, 20, ChildGroupEventState()).dispatchViewportChanged(15, 19, 15, 19)
    nearEndRange(10, 20, ChildGroupEventState()).dispatchViewportChanged(15, 19, 15, 19)

    assertThat(nearEndCalls).isEqualTo(2)
  }

  @Test
  fun viewportChanges_areOnlyDispatchedOnTheMainThread() {
    val failure = AtomicReference<Throwable?>()
    val thread = Thread {
      try {
        nearEndRange(10, 20, ChildGroupEventState()).dispatchViewportChanged(15, 19, 15, 19)
      } catch (t: Throwable) {
        failure.set(t)
      }
    }
    thread.start()
    thread.join()

    assertThat(failure.get()).isInstanceOf(IllegalStateException::class.java)
    assertThat(nearEndCalls).isEqualTo(0)
  }

  @Test
  fun eventState_isOnlyAccessedOnTheMainThread() {
    val state = ChildGroupEventState()
    val failures = mutableListOf<Throwable>()
    val thread = Thread {
      runCatching { state.nearEndFiredAtCount }.exceptionOrNull()?.let { failures.add(it) }
      runCatching { state.nearEndFiredAtCount = 3 }.exceptionOrNull()?.let { failures.add(it) }
      runCatching { state.lastViewport }.exceptionOrNull()?.let { failures.add(it) }
      runCatching { state.lastViewport = ChildGroupViewport(0, 0, 1, 0, 0, 0) }
          .exceptionOrNull()
          ?.let { failures.add(it) }
      runCatching { state.rowsVersionOf(emptyList(), -1, -1) }
          .exceptionOrNull()
          ?.let { failures.add(it) }
    }
    thread.start()
    thread.join()

    assertThat(failures).hasSize(5).allMatch { it is IllegalStateException }
    assertThat(state.nearEndFiredAtCount).isEqualTo(-1)
    assertThat(state.lastViewport).isNull()
  }

  @Test
  fun onViewportChanged_reportsNone_whenTheFirstIndexIsMinusOne() {
    viewportRange(0, 5, ChildGroupEventState()).dispatchViewportChanged(-1, 3, -1, 2)

    assertThat(viewports).containsExactly(listOf(-1, -1, 5, -1, -1))
  }
}
