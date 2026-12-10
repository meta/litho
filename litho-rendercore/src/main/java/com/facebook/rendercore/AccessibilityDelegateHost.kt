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

import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat

/** Exposes the delegate mount code can replace without displacing a view's temporary wrapper. */
interface AccessibilityDelegateHost {
  var baseAccessibilityDelegate: AccessibilityDelegateCompat?

  /** Whether this exact delegate is already handling the host's node population outside us. */
  fun isPopulatingAccessibilityNodeThrough(
      delegate: AccessibilityDelegateCompat,
      node: AccessibilityNodeInfoCompat,
  ): Boolean = false

  /** Whether this exact delegate is already handling this action outside us. */
  fun isDispatchingAccessibilityActionThrough(
      delegate: AccessibilityDelegateCompat,
      action: Int,
  ): Boolean = false

  /** Lets the outer item delegate decline before the host offers an inherited action. */
  fun deferInheritedAccessibilityAction(action: Int): Boolean = false
}
