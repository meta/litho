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

package com.facebook.rendercore

import android.content.Context
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

// Pins how finger-down travels through nested RenderCore hosts today: the order
// containers see DOWN, what happens when nothing takes the touch, and where an extra
// finger goes.
@RunWith(RobolectricTestRunner::class)
class TouchDispatchPinTest {

  private val context: Context = RuntimeEnvironment.getApplication()

  // A host that writes its name down every time a touch passes through it.
  // Child drawing order is turned off: these children are added with plain
  // addView instead of going through mount(), so the host has no mount items
  // to order. ViewGroup builds its touch dispatch list from the drawing order
  // whenever ordering is on (RenderCore turns it on in production), so this
  // pins the fallback order: back to front by child index.
  private class LoggingHost(
      context: Context,
      private val name: String,
      private val log: MutableList<String>,
  ) : HostView(context) {
    init {
      isChildrenDrawingOrderEnabled = false
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
      log.add(name)
      return super.dispatchTouchEvent(event)
    }
  }

  private fun plainHost(): HostView = LoggingHost(context, "plain", mutableListOf())

  private fun downAt(x: Float, y: Float): MotionEvent =
      MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0)

  private fun secondFingerDownAt(
      firstX: Float = 10f,
      firstY: Float = 10f,
      secondX: Float = 20f,
      secondY: Float = 20f,
  ): MotionEvent {
    val properties = arrayOf(
        MotionEvent.PointerProperties().apply {
          id = 0
          toolType = MotionEvent.TOOL_TYPE_FINGER
        },
        MotionEvent.PointerProperties().apply {
          id = 1
          toolType = MotionEvent.TOOL_TYPE_FINGER
        },
    )
    val coords = arrayOf(
        MotionEvent.PointerCoords().apply {
          x = firstX
          y = firstY
        },
        MotionEvent.PointerCoords().apply {
          x = secondX
          y = secondY
        },
    )
    return MotionEvent.obtain(
        0L,
        0L,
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
        InputDevice.SOURCE_TOUCHSCREEN,
        0,
    )
  }

  // The host's own layout step is a no-op (production bounds come from the
  // mount step), so lay out every level by hand, the way mounting would.
  private fun layOutFull(view: View, left: Int = 0, top: Int = 0, size: Int = 1000) {
    view.measure(
        View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
    )
    view.layout(left, top, left + size, top + size)
    if (view is ViewGroup) {
      for (i in 0 until view.childCount) {
        layOutFull(view.getChildAt(i), left, top, size)
      }
    }
  }

  private fun place(view: View, l: Int, t: Int, r: Int, b: Int) {
    view.measure(
        View.MeasureSpec.makeMeasureSpec(r - l, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(b - t, View.MeasureSpec.EXACTLY),
    )
    view.layout(l, t, r, b)
  }

  @Test
  fun `down passes through every container in order and reaches the deepest view`() {
    val log = mutableListOf<String>()
    val root = LoggingHost(context, "root", log)
    val child = LoggingHost(context, "child", log)
    val leafTouches = mutableListOf<Int>()
    val leaf =
        object : View(context) {
          override fun onTouchEvent(event: MotionEvent): Boolean {
            leafTouches.add(event.actionMasked)
            return true
          }
        }
    root.addView(
        child,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    child.addView(
        leaf,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    layOutFull(root)

    val down = downAt(10f, 10f)
    try {
      val handled = root.dispatchTouchEvent(down)

      assertThat(handled).isTrue()
      assertThat(log).containsExactly("root", "child")
      assertThat(leafTouches).containsExactly(MotionEvent.ACTION_DOWN)
    } finally {
      down.recycle()
    }
  }

  @Test
  fun `dispatch returns false when nothing takes the touch`() {
    val root = plainHost()
    val leaf = View(context)
    root.addView(
        leaf,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    layOutFull(root)

    val down = downAt(10f, 10f)
    try {
      assertThat(root.dispatchTouchEvent(down)).isFalse()
    } finally {
      down.recycle()
    }
  }

  @Test
  fun `extra finger on the same child goes to the view that took the first finger`() {
    val root = plainHost()
    val leafTouches = mutableListOf<Int>()
    val leaf =
        object : View(context) {
          override fun onTouchEvent(event: MotionEvent): Boolean {
            leafTouches.add(event.actionMasked)
            return true
          }
        }
    root.addView(
        leaf,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    layOutFull(root)

    val down = downAt(10f, 10f)
    val pointerDown = secondFingerDownAt()
    try {
      assertThat(root.dispatchTouchEvent(down)).isTrue()
      assertThat(root.dispatchTouchEvent(pointerDown)).isTrue()
      assertThat(leafTouches)
          .containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN)
    } finally {
      down.recycle()
      pointerDown.recycle()
    }
  }

  @Test
  fun `extra finger on another sibling starts its own touch there`() {
    val root = LoggingHost(context, "root", mutableListOf())
    val leftTouches = mutableListOf<Int>()
    val rightTouches = mutableListOf<Int>()
    val left =
        object : View(context) {
          override fun onTouchEvent(event: MotionEvent): Boolean {
            leftTouches.add(event.actionMasked)
            return true
          }
        }
    val right =
        object : View(context) {
          override fun onTouchEvent(event: MotionEvent): Boolean {
            rightTouches.add(event.actionMasked)
            return true
          }
        }
    root.addView(
        left,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    root.addView(
        right,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    layOutFull(root, size = 1000)
    place(left, 0, 0, 500, 1000)
    place(right, 500, 0, 1000, 1000)

    val down = downAt(100f, 500f)
    val pointerDown = secondFingerDownAt(100f, 500f, 900f, 500f)
    try {
      assertThat(root.dispatchTouchEvent(down)).isTrue()
      assertThat(root.dispatchTouchEvent(pointerDown)).isTrue()
      // Split delivery: the first child keeps its own touch and sees the extra
      // finger as movement, while the new sibling sees it as its own
      // finger-down.
      assertThat(leftTouches).containsExactly(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE)
      assertThat(rightTouches).containsExactly(MotionEvent.ACTION_DOWN)
    } finally {
      down.recycle()
      pointerDown.recycle()
    }
  }
}
