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

import android.graphics.Typeface
import com.facebook.litho.ClickEvent
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Style
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.useCallback
import com.facebook.litho.useState
import com.facebook.litho.view.onClick
import com.facebook.litho.widget.collection.LazyList
import com.facebook.litho.widget.collection.LazyListChildrenScope

// start_child_groups_example
/**
 * Each post is a child group that owns its expanded state, so a tap changes only that post's rows.
 */
class ChildGroupsCollectionKComponent : KComponent() {

  override fun ComponentScope.render(): Component = LazyList {
    posts.forEach { post -> postGroup(post) }
  }
}

// end_child_groups_example

private class Post(val id: String, val title: String, val paragraphs: List<String>)

private val posts =
    (1..20).map { index ->
      Post(
          id = "post:$index",
          title = "Post $index",
          paragraphs = (1..3).map { "Paragraph $it of post $index." },
      )
    }

// start_child_group_helper_example
private fun LazyListChildrenScope.postGroup(post: Post) {
  childGroup(id = post.id) {
    val expanded = useState { false }
    val toggle = useCallback { _: ClickEvent -> expanded.update { !it } }
    val shown = if (expanded.value) post.paragraphs else post.paragraphs.take(1)

    child(id = "title", component = Text(post.title, textStyle = Typeface.BOLD))
    children(items = shown, id = { it }) { Text(it) }
    child(
        id = "toggle",
        component =
            Text(
                if (expanded.value) "Show less" else "Show more",
                style = Style.onClick(action = toggle),
            ),
    )
  }
}
// end_child_group_helper_example
