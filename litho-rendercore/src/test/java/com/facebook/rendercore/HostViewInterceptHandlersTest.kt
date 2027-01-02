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
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// "Single handler" is the one set with setInterceptTouchEventHandler; "registered handlers"
// are those added with registerTouchEventHandler.
@RunWith(RobolectricTestRunner::class)
class HostViewInterceptHandlersTest {

  private val context = ApplicationProvider.getApplicationContext<Context>()

  // Asks [host] whether it intercepts a fresh ACTION_DOWN, and recycles the event.
  private fun interceptsDown(host: HostView): Boolean {
    val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
    try {
      return host.onInterceptTouchEvent(event)
    } finally {
      event.recycle()
    }
  }

  // The single intercept handler and every registered handler are each asked exactly once.
  @Test
  fun intercept_everyHandlerIsAskedOnce() {
    val hostView = HostView(context)
    var singleHandlerCalls = 0
    var registeredHandlerCalls = 0
    hostView.setInterceptTouchEventHandler { _, _ ->
      singleHandlerCalls++
      false
    }
    hostView.registerTouchEventHandler { _, _ ->
      registeredHandlerCalls++
      true
    }

    assertThat(interceptsDown(hostView)).isTrue
    assertThat(singleHandlerCalls).isEqualTo(1)
    assertThat(registeredHandlerCalls).isEqualTo(1)
  }

  // The single handler says false and a registered handler says true: the host intercepts.
  @Test
  fun intercept_singleHandlerFalseAndRegisteredHandlerTrue_intercepts() {
    val hostView = HostView(context)
    hostView.setInterceptTouchEventHandler { _, _ -> false }
    hostView.registerTouchEventHandler { _, _ -> true }

    assertThat(interceptsDown(hostView)).isTrue
  }

  // Only the single handler, saying false: the host does not intercept.
  @Test
  fun intercept_onlySingleHandlerFalse_doesNotIntercept() {
    val hostView = HostView(context)
    hostView.setInterceptTouchEventHandler { _, _ -> false }

    assertThat(interceptsDown(hostView)).isFalse
  }

  // Only a registered handler, saying false: the ViewGroup default decides (it does not intercept).
  @Test
  fun intercept_onlyRegisteredHandlerFalse_usesViewGroupDefault() {
    val hostView = HostView(context)
    hostView.registerTouchEventHandler { _, _ -> false }

    assertThat(interceptsDown(hostView)).isFalse
  }

  // The single handler and a registered handler both say false: the host does not intercept.
  @Test
  fun intercept_singleHandlerFalseAndRegisteredHandlerFalse_doesNotIntercept() {
    val hostView = HostView(context)
    hostView.setInterceptTouchEventHandler { _, _ -> false }
    hostView.registerTouchEventHandler { _, _ -> false }

    assertThat(interceptsDown(hostView)).isFalse
  }

  // The single handler says true and a registered handler says false: the host intercepts.
  @Test
  fun intercept_singleHandlerTrueAndRegisteredHandlerFalse_intercepts() {
    val hostView = HostView(context)
    hostView.setInterceptTouchEventHandler { _, _ -> true }
    hostView.registerTouchEventHandler { _, _ -> false }

    assertThat(interceptsDown(hostView)).isTrue
  }

  // The single handler gives no answer and a registered handler says false: the ViewGroup default
  // decides (it does not intercept).
  @Test
  fun intercept_singleHandlerNoAnswerAndRegisteredHandlerFalse_usesViewGroupDefault() {
    val hostView = HostView(context)
    hostView.setInterceptTouchEventHandler { _, _ -> null }
    hostView.registerTouchEventHandler { _, _ -> false }

    assertThat(interceptsDown(hostView)).isFalse
  }

  // Two registered handlers, the first saying true: both are still asked once, and the host
  // intercepts.
  @Test
  fun intercept_registeredHandlersAreAllAskedAfterOneSaysTrue() {
    val hostView = HostView(context)
    var firstCalls = 0
    var secondCalls = 0
    hostView.registerTouchEventHandler { _, _ ->
      firstCalls++
      true
    }
    hostView.registerTouchEventHandler { _, _ ->
      secondCalls++
      false
    }

    assertThat(interceptsDown(hostView)).isTrue
    assertThat(firstCalls).isEqualTo(1)
    assertThat(secondCalls).isEqualTo(1)
  }

  // The single handler gives no answer and a registered handler says true: the host intercepts.
  @Test
  fun intercept_singleHandlerNoAnswerAndRegisteredHandlerTrue_intercepts() {
    val hostView = HostView(context)
    hostView.setInterceptTouchEventHandler { _, _ -> null }
    hostView.registerTouchEventHandler { _, _ -> true }

    assertThat(interceptsDown(hostView)).isTrue
  }

  // Registered handlers are asked before the single handler.
  @Test
  fun intercept_registeredHandlersAreAskedBeforeTheSingleHandler() {
    val hostView = HostView(context)
    val order = mutableListOf<String>()
    hostView.setInterceptTouchEventHandler { _, _ ->
      order.add("single")
      false
    }
    hostView.registerTouchEventHandler { _, _ ->
      order.add("registered")
      false
    }

    interceptsDown(hostView)

    assertThat(order).containsExactly("registered", "single")
  }
}
