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

package com.facebook.rendercore;

/**
 * An accessibility delegate whose {@code performAccessibilityAction} already offers inherited
 * actions to the nearest {@link AccessibilityActionProvider}. A node owner that wraps one returns
 * the wrapped result for an inherited action instead of offering the action again.
 *
 * <p><b>Honoured on {@code androidx.core.view.AccessibilityDelegateCompat} owners only.</b> A
 * delegate installed as a raw {@code android.view.View.AccessibilityDelegate} is not recognised,
 * even when it implements this interface: AndroidX exposes such a delegate only as a freshly
 * created, unmarked {@code AccessibilityDelegateCompat} wrapper holding the original in a private
 * field, so the marker is invisible to every node owner and is lost again on any later re-wrap. An
 * unrecognised owner is treated as an ordinary delegate — it is still offered the action, but its
 * decline is not terminal and the nearest provider may then be offered the action as well.
 *
 * <p>Implement this interface on an {@code AccessibilityDelegateCompat} subclass and install it
 * through {@code androidx.core.view.ViewCompat#setAccessibilityDelegate}. AndroidX restricts the
 * constructor that takes a raw platform delegate to its library-group prefix. If adapting a raw
 * delegate, explicitly forward its callbacks from the Compat subclass, including node population
 * (using {@code info.unwrap()}), action dispatch, node providers and events as needed. Use a Compat
 * node-provider adapter when forwarding a platform node provider. Calling the raw action callback
 * directly bypasses Compat's registered-action and clickable-span handling; preserve that handling
 * if the view relies on it.
 *
 * <p>This interface deliberately stays free of AndroidX types so it can live in an SDK-only target;
 * the AndroidX classes above are named in prose rather than linked for that reason.
 */
public interface InheritedAccessibilityActionOwner {}
