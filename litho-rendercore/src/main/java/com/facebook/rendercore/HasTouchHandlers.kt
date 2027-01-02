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

/**
 * A view that tells whether it has something that handles touches right now. A view above it cannot
 * find that out from the view's class, because the view overrides its touch methods in both cases.
 */
interface HasTouchHandlers {

  /**
   * Whether this view currently has something that handles touches. For example, an `RCTextView`
   * with a link has a touch handler. The same `RCTextView` with plain text has none.
   */
  val hasTouchHandlers: Boolean
}
