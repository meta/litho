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
import android.view.MotionEvent.PointerCoords
import android.view.MotionEvent.PointerProperties
import android.view.View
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
 * [RCRecyclerView.TouchTargetObserver] is called only for pointer-downs that a view handled, and
 * says whether the list is the touch target itself and whether it intercepted the pointer.
 */
@RunWith(RobolectricTestRunner::class)
class RCRecyclerViewTouchTargetObserverTest {

  private class CountingList(context: Context) : RCRecyclerView(context) {
    var touchCount = 0

    override fun onTouchEvent(e: MotionEvent): Boolean {
      touchCount++
      return super.onTouchEvent(e)
    }
  }

  private lateinit var list: CountingList
  private val observed = ArrayList<Pair<RCRecyclerView, MotionEvent>>()
  private val touchTargets = ArrayList<RCRecyclerView.TouchTargetSource>()

  // Rows 300 px wide, five of them, so the list can scroll. A clickable row handles a pointer-down
  // that lands on it.
  private class Rows(
      private val rowsAreClickable: Boolean,
      private val rowOnTouch: View.OnTouchListener?,
      private val rowCount: Int,
  ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun getItemCount(): Int = rowCount

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        object :
            RecyclerView.ViewHolder(
                View(parent.context).apply {
                  layoutParams = RecyclerView.LayoutParams(300, 400)
                  isClickable = rowsAreClickable
                  setOnTouchListener(rowOnTouch)
                },
            ) {}

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
  }

  private fun layOutRows(
      rowsAreClickable: Boolean,
      rowOnTouch: View.OnTouchListener? = null,
      rowCount: Int = 5,
  ) {
    list.adapter = Rows(rowsAreClickable, rowOnTouch, rowCount)
    list.measure(
        View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
    )
    list.layout(0, 0, 1000, 400)
  }

  @Before
  fun setUp() {
    val context: Context = RuntimeEnvironment.getApplication()
    list = CountingList(context)
    list.layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
    list.measure(
        android.view.View.MeasureSpec.makeMeasureSpec(1000, android.view.View.MeasureSpec.EXACTLY),
        android.view.View.MeasureSpec.makeMeasureSpec(400, android.view.View.MeasureSpec.EXACTLY),
    )
    list.layout(0, 0, 1000, 400)
    list.setTouchTargetObserver { view, event, touchTarget ->
      observed.add(view to event)
      touchTargets.add(touchTarget)
    }
  }

  private fun dispatch(event: MotionEvent): Boolean =
      try {
        list.dispatchTouchEvent(event)
      } finally {
        event.recycle()
      }

  private fun down(x: Float = 100f, y: Float = 100f): MotionEvent =
      MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0)

  private fun pointerDown(secondX: Float, secondY: Float): MotionEvent {
    val properties = arrayOf(
        PointerProperties().apply { id = 0 },
        PointerProperties().apply { id = 1 },
    )
    val coords = arrayOf(
        PointerCoords().apply {
          x = 100f
          y = 100f
        },
        PointerCoords().apply {
          x = secondX
          y = secondY
        },
    )
    return MotionEvent.obtain(
        0,
        0,
        MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
        2,
        properties,
        coords,
        0,
        0,
        1f,
        1f,
        0,
        0,
        0,
        0,
    )
  }

  @Test
  fun handledDown_notifiesOnceWithListAndEvent_andSuperRanOnce() {
    var seenAction = -1
    list.setTouchTargetObserver { view, event, _ ->
      assertThat(view).isSameAs(list)
      seenAction = event.actionMasked
      observed.add(view to event)
    }

    val handled = dispatch(down())

    assertThat(handled).isTrue()
    assertThat(observed).hasSize(1)
    assertThat(seenAction).isEqualTo(MotionEvent.ACTION_DOWN)
    assertThat(list.touchCount).isEqualTo(1)
  }

  @Test
  fun downOnAPlainRow_listIsTouchTarget_andNotIntercepted() {
    layOutRows(rowsAreClickable = false)

    assertThat(dispatch(down(x = 100f))).isTrue()

    assertThat(touchTargets).containsExactly(RCRecyclerView.TouchTargetSource.SELF)
  }

  @Test
  fun downOnAClickableRow_rowIsTouchTarget_andNotList() {
    layOutRows(rowsAreClickable = true)

    assertThat(dispatch(down(x = 100f))).isTrue()

    assertThat(observed).hasSize(1)
    assertThat(touchTargets).containsExactly(RCRecyclerView.TouchTargetSource.CHILD)
  }

  @Test
  fun downOnAListThatIsStillMoving_isInterceptedByTheList() {
    layOutRows(rowsAreClickable = true)
    // A list that is catching a fling asks its parent not to intercept, so it needs one.
    android.widget.FrameLayout(list.context).addView(list)
    list.smoothScrollBy(600, 0)
    assertThat(list.scrollState).isEqualTo(RecyclerView.SCROLL_STATE_SETTLING)

    assertThat(dispatch(down(x = 100f))).isTrue()

    assertThat(touchTargets).containsExactly(RCRecyclerView.TouchTargetSource.SELF_BY_INTERCEPT)
  }

  @Test
  fun secondPointerDownThatTheListIntercepts_listIsTouchTarget_andIntercepted() {
    layOutRows(rowsAreClickable = true)
    list.addOnItemTouchListener(
        object : RecyclerView.SimpleOnItemTouchListener() {
          override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean =
              e.actionMasked == MotionEvent.ACTION_POINTER_DOWN
        },
    )
    // A clickable row handles the first pointer, then the list intercepts the second.
    dispatch(down())
    dispatch(pointerDown(300f, 200f))

    assertThat(touchTargets)
        .containsExactly(
            RCRecyclerView.TouchTargetSource.CHILD,
            RCRecyclerView.TouchTargetSource.SELF_BY_INTERCEPT,
        )
  }

  @Test
  fun secondPointerDownThatTheListIntercepts_isReportedWhenTheCancelledChildDeclinesTheCancel() {
    // The row handles the first pointer, and answers false to the cancel the list's intercept
    // sends.
    layOutRows(
        rowsAreClickable = false,
        rowOnTouch = View.OnTouchListener { _, e -> e.actionMasked == MotionEvent.ACTION_DOWN },
    )
    list.addOnItemTouchListener(
        object : RecyclerView.SimpleOnItemTouchListener() {
          override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean =
              e.actionMasked == MotionEvent.ACTION_POINTER_DOWN
        },
    )
    dispatch(down())
    dispatch(pointerDown(300f, 200f))

    assertThat(touchTargets)
        .containsExactly(
            RCRecyclerView.TouchTargetSource.CHILD,
            RCRecyclerView.TouchTargetSource.SELF_BY_INTERCEPT,
        )
  }

  @Test
  fun firstPointerDownThatTheListInterceptsButDoesNotKeep_isNotReported() {
    // The list does not scroll, and scrolling is disabled, so its own touch handling answers false
    // to a pointer-down that an item touch listener intercepts.
    layOutRows(rowsAreClickable = false, rowCount = 1)
    list.setIsScrollEnabled(false)
    list.addOnItemTouchListener(
        object : RecyclerView.SimpleOnItemTouchListener() {
          override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean = true
        },
    )

    assertThat(dispatch(down())).isFalse()
    assertThat(observed).isEmpty()
  }

  @Test
  fun declinedDown_doesNotNotify_andReturnsFalse() {
    list.setIsScrollEnabled(false)

    val handled = dispatch(down())

    assertThat(handled).isFalse()
    assertThat(observed).isEmpty()
  }

  @Test
  fun pointerDownInsideList_notifies() {
    val handled = dispatch(pointerDown(300f, 200f))

    assertThat(handled).isTrue()
    assertThat(observed).hasSize(1)
  }

  @Test
  fun pointerDownOutsideList_doesNotNotify_butStillReturnsSuperResult() {
    val handled = dispatch(pointerDown(1200f, 200f))

    assertThat(handled).isTrue()
    assertThat(observed).isEmpty()
    assertThat(list.touchCount).isEqualTo(1)
  }

  @Test
  fun moveAndUp_doNotNotify() {
    dispatch(MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, 100f, 100f, 0))
    dispatch(MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, 100f, 100f, 0))

    assertThat(observed).isEmpty()
  }

  @Test
  fun noObserver_returnValueUnchanged() {
    list.setTouchTargetObserver(null)

    assertThat(dispatch(down())).isTrue()
    assertThat(observed).isEmpty()
    assertThat(list.touchCount).isEqualTo(1)
  }
}
