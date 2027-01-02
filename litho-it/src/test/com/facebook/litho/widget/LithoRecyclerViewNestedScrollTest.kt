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

package com.facebook.litho.widget

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.NestedScrollingParent3
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.GraphicsMode

@RunWith(LithoTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class LithoRecyclerViewNestedScrollTest {
  private val activityController = Robolectric.buildActivity(Activity::class.java).setup()
  @field:SuppressLint("ActivityStoredInField") private val activity = activityController.get()

  @After
  fun tearDown() {
    activityController.pause().stop().destroy()
  }

  @Test
  fun `nested scroll dispatch clears stale offsetInWindow when no parent is active`() {
    val recyclerView = LithoRecyclerView(activity)
    activity.setContentView(recyclerView)

    val preScrollOffset = intArrayOf(12, -40)
    assertThat(recyclerView.dispatchNestedPreScroll(0, 10, intArrayOf(0, 0), preScrollOffset))
        .isFalse()
    assertThat(preScrollOffset).containsExactly(0, 0)

    val preScrollTypedOffset = intArrayOf(-7, -80)
    assertThat(
        recyclerView.dispatchNestedPreScroll(
            0,
            10,
            intArrayOf(0, 0),
            preScrollTypedOffset,
            ViewCompat.TYPE_TOUCH,
        ),
    )
        .isFalse()
    assertThat(preScrollTypedOffset).containsExactly(0, 0)

    val scrollOffset = intArrayOf(5, -25)
    assertThat(recyclerView.dispatchNestedScroll(0, 0, 0, 10, scrollOffset)).isFalse()
    assertThat(scrollOffset).containsExactly(0, 0)

    val scrollTypedOffset = intArrayOf(-3, -60)
    assertThat(
        recyclerView.dispatchNestedScroll(
            0,
            0,
            0,
            10,
            scrollTypedOffset,
            ViewCompat.TYPE_TOUCH,
        ),
    )
        .isFalse()
    assertThat(scrollTypedOffset).containsExactly(0, 0)
  }

  @Test
  fun `active nested scrolling parent still reports window offset`() {
    val parent =
        ShiftingNestedScrollingParent(activity, shiftOnPreScroll = -15, shiftOnScroll = -20)
    val recyclerView = LithoRecyclerView(activity)
    parent.addView(
        recyclerView,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    activity.setContentView(parent)
    measureAndLayout(parent, 500, 1000)

    assertThat(
        recyclerView.startNestedScroll(ViewCompat.SCROLL_AXIS_VERTICAL, ViewCompat.TYPE_TOUCH),
    )
        .isTrue()

    val preOffset = intArrayOf(99, 99)
    recyclerView.dispatchNestedPreScroll(
        0,
        20,
        intArrayOf(0, 0),
        preOffset,
        ViewCompat.TYPE_TOUCH,
    )
    assertThat(preOffset).containsExactly(0, -15)

    val scrollOffset = intArrayOf(99, 99)
    recyclerView.dispatchNestedScroll(
        0,
        0,
        0,
        20,
        scrollOffset,
        ViewCompat.TYPE_TOUCH,
    )
    assertThat(scrollOffset).containsExactly(0, -20)
  }

  @Test
  fun `recycled view does not drag backward after prior nested scroll window shift`() {
    val recyclerView = createScrollableReverseList()
    var lastFlingVelocityY = 0
    recyclerView.onFlingListener =
        object : RecyclerView.OnFlingListener() {
          override fun onFling(velocityX: Int, velocityY: Int): Boolean {
            lastFlingVelocityY = velocityY
            return true
          }
        }
    val nestedParent =
        ShiftingNestedScrollingParent(activity, shiftOnPreScroll = 0, shiftOnScroll = -40)
    nestedParent.addView(
        recyclerView,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    activity.setContentView(nestedParent)
    measureAndLayout(nestedParent, 500, 1000)

    // Swipe up at the bottom so nestedParent shifts recyclerView upward during onNestedScroll,
    // writing a non-zero value into RecyclerView's private mScrollOffset[1].
    val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    dispatchVerticalDrag(
        recyclerView,
        startY = 800f,
        deltas = listOf(-(touchSlop + 20f), -40f, -40f),
    )
    assertThat(nestedParent.nestedScrollCount).isGreaterThan(0)

    // Reparent the same LithoRecyclerView into a container with no NestedScrollingParent
    // (as happens via Litho's MountContentPool across surfaces).
    nestedParent.removeView(recyclerView)
    val plainParent = FrameLayout(activity)
    plainParent.addView(
        recyclerView,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    activity.setContentView(plainParent)
    measureAndLayout(plainParent, 500, 1000)

    // Scroll into message history (in reverseLayout, negative dy scrolls toward older items / lower
    // computeVerticalScrollOffset).
    recyclerView.scrollBy(0, -800)
    val offsetBeforeDrag = recyclerView.computeVerticalScrollOffset()

    // Drag finger downward (scrolling further UP into older history) in small steps (+20px).
    // With a stale mScrollOffset[1] = -40, each move injects +80px downward scroll and drags
    // the list back toward the bottom instead of up into history.
    dispatchVerticalDrag(
        recyclerView,
        startY = 400f,
        deltas = listOf(touchSlop + 20f, 20f, 20f, 20f, 20f, 20f, 20f),
    )
    val offsetAfterDrag = recyclerView.computeVerticalScrollOffset()

    assertThat(offsetAfterDrag).isLessThan(offsetBeforeDrag)
    assertThat(lastFlingVelocityY).isLessThanOrEqualTo(0)
  }

  private fun createScrollableReverseList(): LithoRecyclerView {
    return LithoRecyclerView(activity).apply {
      layoutManager = LinearLayoutManager(activity, RecyclerView.VERTICAL, true)
      adapter = FixedHeightAdapter(itemCount = 50, itemHeightPx = 120)
    }
  }

  private fun measureAndLayout(view: View, width: Int, height: Int) {
    view.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    view.layout(0, 0, width, height)
  }

  private fun dispatchVerticalDrag(target: View, startY: Float, deltas: List<Float>) {
    var time = 1000L
    var y = startY
    val down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, 250f, y, 0)
    target.dispatchTouchEvent(down)
    down.recycle()

    for (delta in deltas) {
      time += 16L
      y += delta
      val move = MotionEvent.obtain(1000L, time, MotionEvent.ACTION_MOVE, 250f, y, 0)
      target.dispatchTouchEvent(move)
      move.recycle()
    }

    time += 16L
    val up = MotionEvent.obtain(1000L, time, MotionEvent.ACTION_UP, 250f, y, 0)
    target.dispatchTouchEvent(up)
    up.recycle()
  }

  private class FixedHeightAdapter(private val itemCount: Int, private val itemHeightPx: Int) :
      RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
      val view =
          View(parent.context).apply {
            layoutParams =
                RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, itemHeightPx)
          }
      return object : RecyclerView.ViewHolder(view) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit

    override fun getItemCount(): Int = itemCount
  }

  private class ShiftingNestedScrollingParent(
      context: Context,
      private val shiftOnPreScroll: Int,
      private val shiftOnScroll: Int,
  ) : FrameLayout(context), NestedScrollingParent3 {
    var nestedScrollCount: Int = 0

    override fun onStartNestedScroll(child: View, target: View, axes: Int, type: Int): Boolean =
        axes and ViewCompat.SCROLL_AXIS_VERTICAL != 0

    override fun onNestedScrollAccepted(child: View, target: View, axes: Int, type: Int) = Unit

    override fun onStopNestedScroll(target: View, type: Int) = Unit

    override fun onNestedPreScroll(
        target: View,
        dx: Int,
        dy: Int,
        consumed: IntArray,
        type: Int,
    ) {
      if (shiftOnPreScroll != 0 && childCount > 0) {
        ViewCompat.offsetTopAndBottom(getChildAt(0), shiftOnPreScroll)
      }
    }

    override fun onNestedScroll(
        target: View,
        dxConsumed: Int,
        dyConsumed: Int,
        dxUnconsumed: Int,
        dyUnconsumed: Int,
        type: Int,
        consumed: IntArray,
    ) {
      nestedScrollCount++
      if (shiftOnScroll != 0 && childCount > 0) {
        ViewCompat.offsetTopAndBottom(getChildAt(0), shiftOnScroll)
        consumed[1] += dyUnconsumed
      }
    }

    override fun onNestedScroll(
        target: View,
        dxConsumed: Int,
        dyConsumed: Int,
        dxUnconsumed: Int,
        dyUnconsumed: Int,
        type: Int,
    ) = Unit
  }
}
