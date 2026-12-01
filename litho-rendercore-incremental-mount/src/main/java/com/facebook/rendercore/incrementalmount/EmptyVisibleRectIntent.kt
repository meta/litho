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

package com.facebook.rendercore.incrementalmount

import androidx.annotation.RestrictTo

/**
 * What an empty visible rect means to the caller of a mount pass. Set on a tree with
 * [IncrementalMountExtension.setEmptyVisibleRectIntent] for one pass only. A rect that is not empty
 * is unaffected.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
enum class EmptyVisibleRectIntent {
  /** The caller did not say: the reason and the premount registration decide. */
  UNSPECIFIED,

  /**
   * Mount only what is excluded from incremental mount and release nothing, e.g. a list premounting
   * a row at bind. The row may be on screen, so the empty rect does not mean "nothing is visible".
   */
  MOUNT_EXCLUDED_ONLY,

  /**
   * Nothing is visible, e.g. the view was detached: release what a measured pass with an empty rect
   * would release, plus what was mounted ahead of the screen and never shown, whatever the reason
   * and the rect of the previous pass. Within the tree's release cap these are queued for the gap
   * worker, beyond it released at once; an unregister releases what is still queued, and a root
   * attached again keeps it. Nothing is recorded as released by scrolling, so the tree is
   * premounted again once it is back.
   */
  NOTHING_VISIBLE,
}
