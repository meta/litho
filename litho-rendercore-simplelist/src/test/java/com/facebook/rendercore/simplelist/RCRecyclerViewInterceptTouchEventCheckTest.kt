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

package com.facebook.rendercore.simplelist

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * An [RCRecyclerView.InterceptTouchEventCheck] decides whether the list may intercept the drag that
 * a child has started, such as the list inside a sheet inside this list.
 */
@RunWith(RobolectricTestRunner::class)
class RCRecyclerViewInterceptTouchEventCheckTest {

  private lateinit var list: RCRecyclerView
  private var slopPx = 0

  private class Rows : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun getItemCount(): Int = 20

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        object :
            RecyclerView.ViewHolder(
                View(parent.context).apply {
                  layoutParams = RecyclerView.LayoutParams(1000, 100)
                },
            ) {}

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
  }

  @Before
  fun setUp() {
    val context: Context = RuntimeEnvironment.getApplication()
    slopPx = ViewConfiguration.get(context).scaledTouchSlop
    list = RCRecyclerView(context)
    list.layoutManager = LinearLayoutManager(context)
    list.adapter = Rows()
    list.measure(
        View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
    )
    list.layout(0, 0, 1000, 400)
  }

  // A finger lands on the list and drags up past the slop: whether the list intercepts the drag.
  private fun interceptsDrag(): Boolean {
    val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 100f, 300f, 0)
    val move = MotionEvent.obtain(0, 16, MotionEvent.ACTION_MOVE, 100f, 300f - 3 * slopPx, 0)
    try {
      list.onInterceptTouchEvent(down)
      return list.onInterceptTouchEvent(move)
    } finally {
      down.recycle()
      move.recycle()
    }
  }

  @Test
  fun `a list with no check intercepts a drag past the slop`() {
    assertThat(interceptsDrag()).isTrue()
  }

  @Test
  fun `a list does not intercept a drag while the check says no, and is asked with itself and the event`() {
    val asked = ArrayList<Pair<RCRecyclerView, Int>>()
    list.setInterceptTouchEventCheck { checked, event ->
      asked.add(checked to event.actionMasked)
      false
    }

    assertThat(interceptsDrag()).isFalse()
    assertThat(asked).contains(list to MotionEvent.ACTION_MOVE)
  }

  @Test
  fun `a list intercepts a drag when the check says yes`() {
    list.setInterceptTouchEventCheck { _, _ -> true }

    assertThat(interceptsDrag()).isTrue()
  }

  @Test
  fun `a list intercepts again once the check is removed`() {
    list.setInterceptTouchEventCheck { _, _ -> false }
    list.setInterceptTouchEventCheck(null)

    assertThat(interceptsDrag()).isTrue()
  }
}
