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

import android.view.KeyEvent
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * Whether the AndroidX SwipeRefreshLayout on the classpath refreshes on an unclaimed Refresh key-up
 * itself, as 1.2.0 does. 1.1.0 only passes it to the focused child.
 */
internal val stockTakesRefreshKeyUp: Boolean =
    SwipeRefreshLayout::class
        .java
        .getMethod("dispatchKeyEvent", KeyEvent::class.java)
        .declaringClass == SwipeRefreshLayout::class.java
