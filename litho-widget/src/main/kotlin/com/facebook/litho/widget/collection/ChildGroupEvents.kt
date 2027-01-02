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

import androidx.annotation.UiThread
import com.facebook.kotlin.compilerplugins.dataclassgenerate.annotation.DataClassGenerate
import com.facebook.litho.ThreadUtils
import kotlin.math.max
import kotlin.math.min

/** The rows `[start, end)` of the flattened list that a child group and its nested groups own. */
internal class ChildGroupRange(
    val start: Int,
    val end: Int,
    val state: ChildGroupEventState,
    val onNearEnd: OnNearCallback?,
    val onViewportChanged:
        ((
            firstVisibleIndex: Int,
            lastVisibleIndex: Int,
            totalCount: Int,
            firstFullyVisibleIndex: Int,
            lastFullyVisibleIndex: Int,
        ) -> Unit)? =
        null,
    val onDataRendered:
        ((
            isDataChanged: Boolean,
            isMounted: Boolean,
            monoTimestampMs: Long,
            firstVisibleIndex: Int,
            lastVisibleIndex: Int,
        ) -> Unit)? =
        null,
    val onDataBound: (() -> Unit)? = null,
    val onRefresh: (() -> Unit)? = null,
    val rows: List<CollectionChild> = emptyList(),
)

/**
 * What a child group's events last reported. It is kept in the group's hook state, so it is dropped
 * with the group and starts fresh when the group is added back. It is not synchronized, so it may
 * only be read and written on the main thread.
 */
internal class ChildGroupEventState {
  private var _nearEndFiredAtCount: Int = -1

  // The group's row count when its onNearEnd last fired, or -1 to re-arm it.
  var nearEndFiredAtCount: Int
    get() {
      ThreadUtils.assertMainThread()
      return _nearEndFiredAtCount
    }
    set(value) {
      ThreadUtils.assertMainThread()
      _nearEndFiredAtCount = value
    }

  private var _lastViewport: ChildGroupViewport? = null

  var lastViewport: ChildGroupViewport?
    get() {
      ThreadUtils.assertMainThread()
      return _lastViewport
    }
    set(value) {
      ThreadUtils.assertMainThread()
      _lastViewport = value
    }

  private var lastRows: List<CollectionChild>? = null
  private var lastFirst = -1
  private var lastLast = -1
  private var rowsVersion = 0

  /** Bumped when the group's visible rows `[first, last]` differ from the last ones seen there. */
  fun rowsVersionOf(rows: List<CollectionChild>, first: Int, last: Int): Int {
    ThreadUtils.assertMainThread()
    val previous = lastRows
    if (rows !== previous || first != lastFirst || last != lastLast) {
      if (
          previous != null &&
              first >= 0 &&
              first == lastFirst &&
              last == lastLast &&
              !hasSameRows(previous, rows, first, last)
      ) {
        rowsVersion++
      }
      lastRows = rows
      lastFirst = first
      lastLast = last
    }
    return rowsVersion
  }
}

private fun hasSameRows(
    previous: List<CollectionChild>,
    next: List<CollectionChild>,
    first: Int,
    last: Int,
): Boolean =
    last < previous.size &&
        last < next.size &&
        (first..last).all {
          previous[it].id == next[it].id && isChildEquivalent(previous[it], next[it])
        }

@DataClassGenerate
internal data class ChildGroupViewport(
    val firstVisible: Int,
    val lastVisible: Int,
    val totalCount: Int,
    val firstFullyVisible: Int,
    val lastFullyVisible: Int,
    val rowsVersion: Int,
)

/** Turns a viewport change of the list into the events of each child group. */
@UiThread
internal fun List<ChildGroupRange>.dispatchViewportChanged(
    firstVisibleIndex: Int,
    lastVisibleIndex: Int,
    firstFullyVisibleIndex: Int,
    lastFullyVisibleIndex: Int,
) {
  for (range in this) {
    range.onNearEnd?.let { range.checkNearEnd(it, firstVisibleIndex, lastVisibleIndex) }
    range.onViewportChanged?.let { callback ->
      val first = range.localFirst(firstVisibleIndex, lastVisibleIndex)
      val last = range.localLast(firstVisibleIndex, lastVisibleIndex)
      val viewport = ChildGroupViewport(
          first,
          last,
          range.end - range.start,
          range.localFirst(firstFullyVisibleIndex, lastFullyVisibleIndex),
          range.localLast(firstFullyVisibleIndex, lastFullyVisibleIndex),
          range.state.rowsVersionOf(range.rows, first, last),
      )
      if (viewport != range.state.lastViewport) {
        range.state.lastViewport = viewport
        callback(
            viewport.firstVisible,
            viewport.lastVisible,
            viewport.totalCount,
            viewport.firstFullyVisible,
            viewport.lastFullyVisible,
        )
      }
    }
  }
}

private fun ChildGroupRange.checkNearEnd(
    nearEnd: OnNearCallback,
    firstVisibleIndex: Int,
    lastVisibleIndex: Int,
) {
  val count = end - start
  val isNearEnd =
      count > 0 &&
          firstVisibleIndex >= 0 &&
          lastVisibleIndex >= start &&
          firstVisibleIndex < end &&
          lastVisibleIndex >= end - 1 - nearEnd.offset
  if (!isNearEnd) {
    state.nearEndFiredAtCount = -1
  } else if (state.nearEndFiredAtCount != count) {
    state.nearEndFiredAtCount = count
    nearEnd.callback()
  }
}

@UiThread
internal fun List<ChildGroupRange>.dispatchRefresh() {
  for (range in this) {
    range.onRefresh?.invoke()
  }
}

internal fun List<ChildGroupRange>.dispatchDataBound() {
  for (range in this) {
    range.onDataBound?.invoke()
  }
}

/** Calls each group's onDataRendered with the group-local part of the list's visible rows. */
internal fun List<ChildGroupRange>.dispatchDataRendered(
    isDataChanged: Boolean,
    isMounted: Boolean,
    monoTimestampMs: Long,
    firstVisibleIndex: Int,
    lastVisibleIndex: Int,
) {
  for (range in this) {
    range.onDataRendered?.invoke(
        isDataChanged,
        isMounted,
        monoTimestampMs,
        range.localFirst(firstVisibleIndex, lastVisibleIndex),
        range.localLast(firstVisibleIndex, lastVisibleIndex),
    )
  }
}

private fun ChildGroupRange.overlaps(first: Int, last: Int): Boolean =
    first >= 0 && start < end && first <= last && last >= start && first < end

/** The group-local index of the first of the list's rows `[first, last]` in this group, or -1. */
private fun ChildGroupRange.localFirst(first: Int, last: Int): Int =
    if (overlaps(first, last)) max(first, start) - start else -1

/** The group-local index of the last of the list's rows `[first, last]` in this group, or -1. */
private fun ChildGroupRange.localLast(first: Int, last: Int): Int =
    if (overlaps(first, last)) min(last, end - 1) - start else -1
