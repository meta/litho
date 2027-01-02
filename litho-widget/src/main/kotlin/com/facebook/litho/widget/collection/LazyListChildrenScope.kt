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

import com.facebook.litho.Component
import com.facebook.litho.ComponentContext
import com.facebook.litho.ContainerDsl
import com.facebook.litho.ResourcesScope
import com.facebook.litho.TreePropContainer

@PublishedApi
internal fun ResourcesScope.lazyListDeclarationContext(): ComponentContext =
    (this as? LazyListChildGroupScope)?.createTreePropDeclarationContext() ?: context

/**
 * The functions that declare the rows of a [LazyList]. Write reusable helpers as extensions of this
 * interface so they work both at the top level of a list and inside a [childGroup].
 */
@ContainerDsl
interface LazyListChildrenScope : ResourcesScope {

  val children: LazyCollectionChildren

  /**
   * Adds a group of rows. The rows [content] declares are placed where the group is declared, so
   * the list stays one flat list of rows, and the group adds no view.
   *
   * [content] runs during the list's render and may call hooks; their state belongs to the group. A
   * row id only needs to be unique within its group, and [id] must be unique across the list.
   *
   * It runs on every render. To skip it while nothing it uses changes, pass `deps`.
   */
  fun childGroup(id: Any, content: LazyListChildGroupScope.() -> Unit) {
    children.addChildGroup(id, NO_GROUP_DEPS, content)
  }

  /**
   * Add a child [Component] to the Lazy Collection.
   *
   * @param component The component to add
   * @param id A unique identifier for the child
   * @param isSticky Fix the child to the top of the collection if it is scrolled out of view
   * @param onNearViewport A callback that will be invoked when the child is close to or enters the
   *   visible area.
   * @param parentWidthPercent Percentage value(0-100) of the width of the parent container to fill
   * @param parentHeightPercent Percentage value(0-100) of the height of the parent container to
   *   fill
   */
  fun child(
      component: Component?,
      id: Any? = null,
      isSticky: Boolean = false,
      onNearViewport: OnNearCallback? = null,
      parentWidthPercent: Float = -1f,
      parentHeightPercent: Float = -1f,
  ) =
      children.add(
          component,
          id,
          isSticky,
          onNearViewport = onNearViewport,
          parentWidthPercent = parentWidthPercent,
          parentHeightPercent = parentHeightPercent,
      )

  /**
   * Add a child [Component] created by the provided [componentFunction] function to the Lazy
   * Collection.
   *
   * The [Component] will be created by invoking [componentFunction] when the child is first
   * rendered. Include any props or state used by [componentFunction] in [deps]. Changes to row
   * metadata or to the captured TreeProps in a list with child groups can recreate the component
   * even when [deps] are unchanged.
   *
   * @param id A unique identifier for the child
   * @param isSticky Fix the child to the top of the collection if it is scrolled out of view
   * @param onNearViewport A callback that will be invoked when the child is close to or enters the
   *   visible area.
   * @param parentWidthPercent Percentage value(0-100) of the width of the parent container to fill
   * @param parentHeightPercent Percentage value(0-100) of the height of the parent container to
   *   fill
   * @param deps An array of prop and state values used by [componentFunction] to create the
   *   [Component]. A change to one of these values will cause [componentFunction] to recreate the
   *   [Component].
   * @param componentFunction A function that returns a [Component]
   */
  fun child(
      id: Any? = null,
      isSticky: Boolean = false,
      onNearViewport: OnNearCallback? = null,
      deps: Array<Any?>,
      parentWidthPercent: Float = -1f,
      parentHeightPercent: Float = -1f,
      componentFunction: ComponentCreationScope.() -> Component?,
  ) {
    val declaringContext = context
    val rowChildren = children
    val treeProps = rowChildren.treePropsProvider?.invoke()
    val rowContext = declaringContext.forRowFactory(treeProps)
    rowChildren.addDeferredWithTreeProps(
        id,
        isSticky,
        deps,
        parentWidthPercent,
        parentHeightPercent,
        treeProps,
        onNearViewport,
    ) {
      ComponentCreationScope(rowContext).componentFunction()
    }
  }

  /**
   * Add a list of children generated by applying [componentFunction] to each item in a list of
   * models.
   *
   * @param items Data models to be rendered as children
   * @param id A function to create a unique id from each data model
   * @param isSticky A function that indicates if the child should fix to the top of the collection
   *   when it is scrolled out of view
   * @param parentWidthPercent A function that sets the fill width of the child based on the parent
   *   container's size
   * @param parentHeightPercent A function that sets the fill height of the child based on the
   *   parent container's size
   * @param componentFunction A function that generates a [Component] from a data model
   */
  fun <T> children(
      items: Iterable<T>,
      id: (T) -> Any,
      isSticky: Predicate<T>? = null,
      parentWidthPercent: FloatMapper<T>? = null,
      parentHeightPercent: FloatMapper<T>? = null,
      componentFunction: ComponentCreationScope.(T) -> Component?,
  ) {
    val declaringContext = context
    var lastScope: ComponentCreationScope? = null
    items.forEach { item ->
      children.addFromFactory(
          id = id(item),
          isSticky = isSticky?.test(item) ?: false,
          parentWidthPercent = parentWidthPercent?.map(item) ?: -1f,
          parentHeightPercent = parentHeightPercent?.map(item) ?: -1f,
      ) { treeProps ->
        val scope = declaringContext.rowFactoryScope(lastScope, treeProps)
        lastScope = scope
        scope.componentFunction(item)
      }
    }
  }

  /**
   * Add a list of children generated by applying [componentFunction] to each item in a list of
   * models.
   *
   * @param items Data models to be rendered as children
   * @param id A function to create a unique id from each data model
   * @param deps A function to create a list of deps from each data model. Changes to row metadata
   *   or to captured TreeProps in a list with child groups can invalidate the factory
   *   independently.
   * @param isSticky A function that indicates if the child should fix to the top of the collection
   *   when it is scrolled out of view
   * @param parentWidthPercent A function that sets the fill width of the child based on the parent
   *   container's size
   * @param parentHeightPercent A function that sets the fill height of the child based on the
   *   parent container's size
   * @param componentFunction A function that generates a [Component] from a data model
   */
  fun <T> children(
      items: Iterable<T>,
      id: (T) -> Any,
      deps: (T) -> Array<Any?>,
      isSticky: Predicate<T>? = null,
      parentWidthPercent: FloatMapper<T>? = null,
      parentHeightPercent: FloatMapper<T>? = null,
      componentFunction: ComponentCreationScope.(T) -> Component?,
  ) {
    val declaringContext = context
    var lastScope: ComponentCreationScope? = null
    items.forEach { item ->
      val rowChildren = children
      val rowId = id(item)
      val rowDeps = deps(item)
      val sticky = isSticky?.test(item) ?: false
      val width = parentWidthPercent?.map(item) ?: -1f
      val height = parentHeightPercent?.map(item) ?: -1f
      val treeProps = rowChildren.treePropsProvider?.invoke()
      val scope = declaringContext.rowFactoryScope(lastScope, treeProps)
      lastScope = scope
      rowChildren.addDeferredWithTreeProps(rowId, sticky, rowDeps, width, height, treeProps) {
        scope.componentFunction(item)
      }
    }
  }

  /**
   * Add a list of children generated by applying [componentFunction] to each item in a list of
   * models, providing the index of each item.
   *
   * This is the indexed variant of [children], useful for patterns like spacer-before where the
   * first item needs special handling, or when the child id needs to incorporate position. Prefer
   * this over manual `forEachIndexed { ... child() }` loops for better diffing — see R27.
   *
   * @param items Data models to be rendered as children
   * @param id A function to create a unique id from index and data model. The id must identify the
   *   data model, not its index: index ids break diffing and item animations when items move
   * @param isSticky A function that indicates if the child should fix to the top of the collection
   *   when it is scrolled out of view
   * @param parentWidthPercent A function that sets the fill width of the child based on the parent
   *   container's size
   * @param parentHeightPercent A function that sets the fill height of the child based on the
   *   parent container's size
   * @param componentFunction A function that generates a [Component] from index and data model
   */
  fun <T> childrenIndexed(
      items: Iterable<T>,
      id: (Int, T) -> Any,
      isSticky: IndexedPredicate<T>? = null,
      parentWidthPercent: IndexedFloatMapper<T>? = null,
      parentHeightPercent: IndexedFloatMapper<T>? = null,
      componentFunction: ComponentCreationScope.(Int, T) -> Component?,
  ) {
    val declaringContext = context
    var lastScope: ComponentCreationScope? = null
    items.forEachIndexed { index, item ->
      children.addFromFactory(
          id = id(index, item),
          isSticky = isSticky?.test(index, item) ?: false,
          parentWidthPercent = parentWidthPercent?.map(index, item) ?: -1f,
          parentHeightPercent = parentHeightPercent?.map(index, item) ?: -1f,
      ) { treeProps ->
        val scope = declaringContext.rowFactoryScope(lastScope, treeProps)
        lastScope = scope
        scope.componentFunction(index, item)
      }
    }
  }

  /**
   * Add a list of children generated by applying [componentFunction] to each item in a list of
   * models, providing the index of each item.
   *
   * @param items Data models to be rendered as children
   * @param id A function to create a unique id from index and data model. The id must identify the
   *   data model, not its index: index ids break diffing and item animations when items move
   * @param deps A function to create a list of deps from index and data model. Changes to row
   *   metadata or to captured TreeProps in a list with child groups can invalidate the factory
   *   independently.
   * @param isSticky A function that indicates if the child should fix to the top of the collection
   *   when it is scrolled out of view
   * @param parentWidthPercent A function that sets the fill width of the child based on the parent
   *   container's size
   * @param parentHeightPercent A function that sets the fill height of the child based on the
   *   parent container's size
   * @param componentFunction A function that generates a [Component] from index and data model
   */
  fun <T> childrenIndexed(
      items: Iterable<T>,
      id: (Int, T) -> Any,
      deps: (Int, T) -> Array<Any?>,
      isSticky: IndexedPredicate<T>? = null,
      parentWidthPercent: IndexedFloatMapper<T>? = null,
      parentHeightPercent: IndexedFloatMapper<T>? = null,
      componentFunction: ComponentCreationScope.(Int, T) -> Component?,
  ) {
    val declaringContext = context
    var lastScope: ComponentCreationScope? = null
    items.forEachIndexed { index, item ->
      val rowChildren = children
      val rowId = id(index, item)
      val rowDeps = deps(index, item)
      val sticky = isSticky?.test(index, item) ?: false
      val width = parentWidthPercent?.map(index, item) ?: -1f
      val height = parentHeightPercent?.map(index, item) ?: -1f
      val treeProps = rowChildren.treePropsProvider?.invoke()
      val scope = declaringContext.rowFactoryScope(lastScope, treeProps)
      lastScope = scope
      rowChildren.addDeferredWithTreeProps(rowId, sticky, rowDeps, width, height, treeProps) {
        scope.componentFunction(index, item)
      }
    }
  }

  /**
   * Add the [item] by applying [componentFunction] to it. Similar to [children] but for a single
   * element
   *
   * @param item Data model to be rendered as child
   * @param id A function to create a unique id from data model
   * @param deps A function to create a list of deps from data model. Changes to row metadata or to
   *   captured TreeProps in a list with child groups can invalidate the factory independently.
   * @param isSticky A function that indicates if the child should fix to the top of the collection
   *   when it is scrolled out of view
   * @param parentWidthPercent A function that sets the fill width of the child based on the parent
   *   container's size
   * @param parentHeightPercent A function that sets the fill height of the child based on the
   *   parent container's size
   * @param componentFunction A function that generates a [Component] from a data model
   */
  fun <T> child(
      item: T,
      id: (T) -> Any,
      deps: (T) -> Array<Any?>,
      isSticky: Predicate<T>? = null,
      parentWidthPercent: FloatMapper<T>? = null,
      parentHeightPercent: FloatMapper<T>? = null,
      componentFunction: ComponentCreationScope.(T) -> Component?,
  ) {
    val declaringContext = context
    val rowChildren = children
    val rowId = id(item)
    val rowDeps = deps(item)
    val sticky = isSticky?.test(item) ?: false
    val width = parentWidthPercent?.map(item) ?: -1f
    val height = parentHeightPercent?.map(item) ?: -1f
    val treeProps = rowChildren.treePropsProvider?.invoke()
    val scope = ComponentCreationScope(declaringContext.forRowFactory(treeProps))
    rowChildren.addDeferredWithTreeProps(rowId, sticky, rowDeps, width, height, treeProps) {
      scope.componentFunction(item)
    }
  }
}

private fun ComponentContext.forRowFactory(treeProps: TreePropContainer?): ComponentContext =
    if (treeProps == null) this else withTreePropsForChildDeclaration(treeProps)

/** Group writes replace the container; reuse the previous scope while its snapshot is current. */
private fun ComponentContext.rowFactoryScope(
    previous: ComponentCreationScope?,
    treeProps: TreePropContainer?,
): ComponentCreationScope {
  if (previous != null) {
    val previousContext = previous.context
    val matches =
        if (treeProps == null) previousContext === this
        else previousContext !== this && previousContext.treePropContainer === treeProps
    if (matches) return previous
  }
  return ComponentCreationScope(forRowFactory(treeProps))
}

/**
 * Adds a [LazyListChildrenScope.childGroup] that, while `skipUnchangedChildGroups` is on, keeps its
 * last output instead of running [content] when [deps] (compared like `useCached` inputs), its
 * inherited TreeProps and its hook state are unchanged. A kept group also keeps the nested groups
 * it declared, with their old deps and bodies, so [deps] must cover everything its nested groups
 * use. A group that sets another group's callbacks, or whose callbacks a nested group sets, always
 * runs, and so does any group between them.
 */
fun LazyListChildrenScope.childGroup(
    id: Any,
    deps: Array<Any?>,
    content: LazyListChildGroupScope.() -> Unit,
) {
  children.addChildGroup(id, deps, content)
}

/** Marks a group declared without deps, which always runs. */
internal val NO_GROUP_DEPS: Array<Any?> = arrayOf()
