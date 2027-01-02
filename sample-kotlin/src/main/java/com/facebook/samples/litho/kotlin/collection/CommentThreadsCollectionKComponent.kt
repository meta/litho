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

package com.facebook.samples.litho.kotlin.collection

import com.facebook.litho.ClickEvent
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.core.padding
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.useCallback
import com.facebook.litho.useState
import com.facebook.litho.view.onClick
import com.facebook.litho.widget.collection.LazyList
import com.facebook.litho.widget.collection.LazyListChildrenScope
import com.facebook.litho.widget.collection.OnNearCallback
import com.facebook.litho.widget.collection.useLazyCollectionController
import com.facebook.rendercore.dp

// start_comment_threads_example
/** Each thread is a child group that owns its expanded state and pages its own replies. */
class CommentThreadsCollectionKComponent : KComponent() {

  override fun ComponentScope.render(): Component {
    val controller = useLazyCollectionController()
    // Every thread names its first row "comment": a row id only needs to be unique in its group.
    val jumpToYourComment = useCallback { _: ClickEvent ->
      controller.scrollToIdInGroup(YOUR_COMMENT_ID, "comment")
    }
    return LazyList(lazyCollectionController = controller) {
      child(
          id = "jump",
          component =
              Text("Jump to your comment", style = Style.onClick(action = jumpToYourComment)),
      )
      threads.forEach { commentThread(it, depth = 0) }
    }
  }
}

private fun LazyListChildrenScope.commentThread(thread: CommentThread, depth: Int) {
  childGroup(id = thread.id) {
    val expanded = useState { false }
    val shownReplies = useState { REPLY_PAGE_SIZE }
    val expand = useCallback { _: ClickEvent -> expanded.update(true) }

    child(
        id = "comment",
        component = Text(thread.text, style = Style.padding(start = indent(depth))),
    )
    if (thread.replies.isEmpty()) {
      return@childGroup
    }
    if (!expanded.value) {
      child(
          id = "view-replies",
          component =
              Text(
                  "View ${thread.replies.size} replies",
                  style = Style.padding(start = indent(depth + 1)).onClick(action = expand),
              ),
      )
    } else {
      // Stands in for product code fetching the next page of replies.
      if (shownReplies.value < thread.replies.size) {
        onNearEnd = OnNearCallback { shownReplies.update { it + REPLY_PAGE_SIZE } }
      }
      thread.replies.take(shownReplies.value).forEach { commentThread(it, depth + 1) }
    }
  }
}

// end_comment_threads_example

private class CommentThread(val id: String, val text: String, val replies: List<CommentThread>)

private const val REPLY_PAGE_SIZE = 3
private const val YOUR_COMMENT_ID = "comment:8"

private fun indent(depth: Int) = (16 * depth).dp

private fun thread(id: String, depth: Int): CommentThread = CommentThread(
    id = "comment:$id",
    text = "Comment $id",
    replies = if (depth < 2) (1..8).map { thread("$id.$it", depth + 1) } else emptyList(),
)

private val threads = (1..10).map { thread("$it", depth = 0) }
