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

package com.facebook.litho.widget.collection

import com.facebook.kotlin.compilerplugins.dataclassgenerate.annotation.DataClassGenerate
import com.facebook.litho.ComponentContext
import com.facebook.litho.ComponentScope
import com.facebook.litho.TreeProp
import com.facebook.litho.TreePropContainer
import com.facebook.litho.TreePropProvidingScope
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.annotations.RunsInOwnHookScope
import com.facebook.litho.widget.CompositeStableId

/**
 * The receiver of a [LazyListChildrenScope.childGroup] body. It is a [ComponentScope], so hooks
 * called in the body belong to the group: the list keeps their state, and an update re-renders the
 * list without re-rendering the component that owns it.
 */
@OptIn(ExperimentalLithoApi::class)
@RunsInOwnHookScope
class LazyListChildGroupScope
internal constructor(host: ComponentScope, inheritedTreeProps: TreePropContainer?) :
    ComponentScope(host), LazyListChildrenScope, TreePropProvidingScope {

  // Null until this group or an enclosing one provides a TreeProp, so other rows keep their path.
  private var treeProps: TreePropContainer? = inheritedTreeProps

  private val effectiveTreeProps: TreePropContainer?
    get() = treeProps ?: context.treePropContainer

  // Factories must read what rows render with, and rows get group TreeProps only with both flags.
  private val providesTreeProps: Boolean =
      with(context.lithoConfiguration.componentsConfig) {
        enableLazyListChildGroups && enableTreePropsRenderScheduling
      }

  private val providedTreeProps: TreePropContainer?
    get() = treeProps.takeIf { providesTreeProps }

  override val children: LazyCollectionChildren =
      LazyCollectionChildren().also { it.treePropsProvider = { providedTreeProps } }

  internal fun createTreePropDeclarationContext(): ComponentContext =
      providedTreeProps?.let(context::withTreePropsForChildDeclaration) ?: context

  /**
   * A TreeProp as this group sees it. Setting it provides the value to the rows and nested groups
   * declared after it in this group, like `@OnCreateTreeProp`, without changing it for sibling
   * groups or the rest of the list. Use `legacyTreePropOf<T>()` for class-based TreeProps.
   */
  override var <T> TreeProp<T>.value: T
    get() {
      val container = effectiveTreeProps
      return if (container != null) container[this] else defaultValue
    }
    set(newValue) {
      // Copy on write: earlier row factories and nested declarations still hold this snapshot.
      treeProps = TreePropContainer.acquire(effectiveTreeProps).also { it.put(this, newValue) }
    }

  /**
   * Called when the group's last row comes within [OnNearCallback.offset] rows of the viewport
   * while some of its rows are visible. It fires once until the group's row count changes or the
   * group's last row moves back outside those rows, including when the group scrolls out of view,
   * so ignore a request already in flight. An empty group never fires it, so load the first page
   * from product code. Group events are not dispatched on circular lists, except [onDataBound] and
   * [onRefresh].
   */
  var onNearEnd: OnNearCallback? = null

  /**
   * Reports the group's visible and fully visible indices and its total row count. Indices count
   * only the group's rows, and -1 means none are visible. After the initial report, it runs again
   * when one of these five values changes or when one of the group's visible rows changes, like
   * `@OnViewportChanged` after a data change, but not for changes elsewhere in the list or to the
   * group's offscreen rows. Circular lists do not dispatch this event.
   */
  var onViewportChanged:
      ((
          firstVisibleIndex: Int,
          lastVisibleIndex: Int,
          totalCount: Int,
          firstFullyVisibleIndex: Int,
          lastFullyVisibleIndex: Int,
      ) -> Unit)? =
      null

  /**
   * Called after an update to the list is drawn, like `@OnDataRendered` on a section, with the
   * group-local indices of its visible rows, or -1 when none is visible.
   */
  var onDataRendered:
      ((
          isDataChanged: Boolean,
          isMounted: Boolean,
          monoTimestampMs: Long,
          firstVisibleIndex: Int,
          lastVisibleIndex: Int,
      ) -> Unit)? =
      null

  /**
   * Called once an update to the list is applied and the RecyclerView can see its rows, like
   * `@OnDataBound` on a section.
   */
  var onDataBound: (() -> Unit)? = null

  /**
   * Called when the list is refreshed, like `@OnRefresh` on a section, even while the group is
   * empty or offscreen. Outer groups are called before the groups nested in them, after the list's
   * own `onPullToRefresh`. Product code owns the request and the refresh indicator; let one
   * callback own each fetch.
   */
  var onRefresh: (() -> Unit)? = null

  internal val hasEvents: Boolean
    get() =
        onNearEnd != null ||
            onViewportChanged != null ||
            onDataRendered != null ||
            onDataBound != null ||
            onRefresh != null

  internal fun rangeOf(
      start: Int,
      rows: LazyCollectionChildren,
      state: ChildGroupEventState,
  ): ChildGroupRange {
    val end = rows.size
    return ChildGroupRange(
        start,
        end,
        state,
        onNearEnd,
        onViewportChanged,
        onDataRendered,
        onDataBound,
        onRefresh,
        rows = if (onViewportChanged != null) rows.rowsBetween(start, end) else emptyList(),
    )
  }
}

/**
 * A group declared with [LazyListChildrenScope.childGroup], after [position] rows, with the
 * [treeProps] an enclosing group provided at that point.
 */
internal class ChildGroup(
    val id: Any,
    val content: LazyListChildGroupScope.() -> Unit,
    val position: Int,
    val treeProps: TreePropContainer?,
)

/**
 * The id of a row declared inside a child group: the row's own id together with the id of the group
 * that declared it. Group ids are unique across the list, so the pair is unique even though a row
 * id only needs to be unique within its group.
 */
@DataClassGenerate
internal data class ChildGroupRowId(
    val groupId: Any,
    val id: Any,
    val hasExplicitId: Boolean = true,
) : CompositeStableId {
  override val stableIdParts: List<Any?>?
    get() = if (hasExplicitId) listOf(groupId, id) else null
}

/** The key of a child group whose id an earlier group in the same list already uses. */
@DataClassGenerate internal data class DuplicateChildGroupId(val id: Any, val occurrence: Int)
