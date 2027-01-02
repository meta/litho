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

import android.graphics.Color
import android.util.Log
import android.view.View
import androidx.annotation.ColorInt
import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentUtils
import com.facebook.litho.Handle
import com.facebook.litho.HookScopeOutputs
import com.facebook.litho.KComponent
import com.facebook.litho.LithoStartupLogger
import com.facebook.litho.Style
import com.facebook.litho.TreePropContainer
import com.facebook.litho.annotations.Hook
import com.facebook.litho.canKeepHookOutputs
import com.facebook.litho.config.LithoDebugConfigurations
import com.facebook.litho.debug.DebugInfoReporter
import com.facebook.litho.eventHandlerWithReturn
import com.facebook.litho.handle
import com.facebook.litho.hasPendingUpdates
import com.facebook.litho.keepHookOutputs
import com.facebook.litho.kotlinStyle
import com.facebook.litho.recordHookOutputs
import com.facebook.litho.renderCachedValueInScope
import com.facebook.litho.sections.Children
import com.facebook.litho.sections.Section
import com.facebook.litho.sections.SectionContext
import com.facebook.litho.sections.common.DataDiffSection
import com.facebook.litho.sections.common.OnCheckIsSameContentEvent
import com.facebook.litho.sections.common.OnCheckIsSameItemEvent
import com.facebook.litho.useEffect
import com.facebook.litho.useRowTreePropSnapshot
import com.facebook.litho.useSaveableState
import com.facebook.litho.useState
import com.facebook.litho.widget.ComponentRenderInfo
import com.facebook.litho.widget.LazyCollectionItemAnimator
import com.facebook.litho.widget.LithoRecyclerView
import com.facebook.litho.widget.LithoRecyclerView.OnAfterLayoutListener
import com.facebook.litho.widget.LithoRecyclerView.OnBeforeLayoutListener
import com.facebook.litho.widget.RecyclerBinder
import com.facebook.litho.widget.RenderInfo
import com.facebook.litho.widget.TreePropsWrappedRenderInfo
import com.facebook.litho.withNewScope
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.LogLevel
import com.facebook.rendercore.utils.areObjectsEquivalent

class LazyCollection(
    private val layout: CollectionLayout,
    private val itemAnimator: RecyclerView.ItemAnimator?,
    private val itemDecoration: RecyclerView.ItemDecoration? = null,
    private val clipToPadding: Boolean? = null,
    private val clipChildren: Boolean? = null,
    private val startPadding: Dimen? = null,
    private val endPadding: Dimen? = null,
    private val topPadding: Dimen? = null,
    private val bottomPadding: Dimen? = null,
    private val nestedScrollingEnabled: Boolean? = null,
    private val scrollBarStyle: Int? = null,
    private val recyclerViewId: Int? = null,
    private val overScrollMode: Int? = null,
    @param:ColorInt private val refreshProgressBarBackgroundColor: Int? = null,
    @param:ColorInt private val refreshProgressBarColor: Int? = null,
    private val touchInterceptor: LithoRecyclerView.TouchInterceptor? = null,
    private val itemTouchListener: RecyclerView.OnItemTouchListener? = null,
    private val sectionTreeTag: String? = null,
    private val startupLogger: LithoStartupLogger? = null,
    private val style: Style = Style,
    private val onViewportChanged:
        ((
            firstVisibleIndex: Int,
            lastVisibleIndex: Int,
            totalCount: Int,
            firstFullyVisibleIndex: Int,
            lastFullyVisibleIndex: Int,
        ) -> Unit)? =
        null,
    handle: Handle? = null,
    private val onPullToRefresh: (() -> Unit)? = null,
    private val onNearEnd: OnNearCallback? = null,
    private val onScrollListener: RecyclerView.OnScrollListener? = null,
    private val onScrollListeners: List<RecyclerView.OnScrollListener?>? = null,
    private val lazyCollectionController: LazyCollectionController? = null,
    private val onDataRendered:
        ((
            isDataChanged: Boolean,
            isMounted: Boolean,
            monoTimestampMs: Long,
            firstVisibleIndex: Int,
            lastVisibleIndex: Int,
        ) -> Unit)? =
        null,
    private val onDataBound: (() -> Unit)? = null,
    private val alwaysDetectDuplicates: Boolean = false,
    private val isLeftFadingEnabled: Boolean = true,
    private val isRightFadingEnabled: Boolean = true,
    private val isTopFadingEnabled: Boolean = true,
    private val isBottomFadingEnabled: Boolean = true,
    private val fadingEdgeLength: Dimen? = null,
    private val shouldExcludeFromIncrementalMount: Boolean = false,
    private val onBeforeLayout: OnBeforeLayoutListener? = null,
    private val onAfterLayout: OnAfterLayoutListener? = null,
    /** Selects which collection infra backs this collection. Defaults to the global config. */
    private val infraOverride: CollectionInfraOverride = CollectionInfraOverride.DEFAULT,
    private val lazyCollectionChildren: LazyCollectionChildren,
    private val saveScrollPosition: Boolean = false,
    private val useCommittedLayoutOnBind: Boolean? = null,
) : KComponent() {

  // There's a conflict with Component.handle, so use a different name
  private val recyclerHandle: Handle? = handle

  override fun ComponentScope.render(): Component {
    val childTracker = useState { ChildVisibilityTracker() }.value
    val appliesRowTreeProps =
        with(context.lithoConfiguration.componentsConfig) {
          enableLazyListChildGroups && enableTreePropsRenderScheduling
        }
    val children = useFlattenedChildGroups(lazyCollectionChildren, appliesRowTreeProps)
    val resolvedItemAnimator =
        when {
          itemAnimator !== CollectionRecyclerSpec.itemAnimator -> itemAnimator
          !context.lithoConfiguration.componentsConfig.useDefaultItemAnimatorInLazyCollections ->
              null
          // Generated ids are positional, so animations would play on the wrong rows.
          children.hasGeneratedIds -> null
          else -> LazyCollectionItemAnimator.Default
        }
    val useNewInfra =
        when (infraOverride) {
          CollectionInfraOverride.FORCE_NEW -> true
          CollectionInfraOverride.FORCE_LEGACY -> false
          CollectionInfraOverride.DEFAULT ->
              context.lithoConfiguration.componentsConfig.enableNewCollection
        }
    val reportsAfterDraw =
        useNewInfra &&
            context.lithoConfiguration.componentsConfig.enableOnDataRenderedAfterDrawInNewCollection
    val isCircular =
        layout.recyclerConfiguration.recyclerBinderConfiguration.recyclerBinderConfig.isCircular
    // A circular list shows virtual positions, which don't map back to its children.
    val childGroupRanges = children.childGroupRanges.takeUnless { isCircular }
    // Data-bound and refresh take no positions, so they reach groups on circular lists too.
    val allChildGroupRanges = children.childGroupRanges
    val combinedOnDataBound: (() -> Unit)? =
        if (allChildGroupRanges?.any { it.onDataBound != null } != true) {
          onDataBound
        } else {
          {
            allChildGroupRanges.dispatchDataBound()
            onDataBound?.invoke()
          }
        }
    val combinedOnPullToRefresh: (() -> Unit)? =
        if (allChildGroupRanges?.any { it.onRefresh != null } != true) {
          onPullToRefresh
        } else {
          {
            onPullToRefresh?.invoke()
            allChildGroupRanges.dispatchRefresh()
          }
        }
    val savesScrollPosition = saveScrollPosition && useNewInfra && !isCircular
    val scrollPosition =
        if (savesScrollPosition) {
          useSaveableState(saver = SavedScrollPosition.saver) { SavedScrollPosition() }.value
        } else {
          null
        }
    val controller =
        lazyCollectionController ?: if (savesScrollPosition) useLazyCollectionController() else null
    if (scrollPosition != null && controller != null) {
      val childrenSize = children.collectionChildren.size
      // A restore after the first render replaces the holder, which then applies its own position.
      useEffect(scrollPosition, childrenSize > 0) {
        scrollPosition.restore(controller, childrenSize)
        null
      }
    }

    val combinedOnViewportChanged:
        ((
            firstVisibleIndex: Int,
            lastVisibleIndex: Int,
            totalCount: Int,
            firstFullyVisibleIndex: Int,
            lastFullyVisibleIndex: Int,
        ) -> Unit) =
        {
            firstVisibleIndex,
            lastVisibleIndex,
            totalCount,
            firstFullyVisibleIndex,
            lastFullyVisibleIndex ->
          if (scrollPosition != null) {
            controller?.recyclerView?.let { scrollPosition.record(it) }
          }
          childTracker.onScrollOrUpdated(
              children.effectiveIndexToId,
              children.idToChild,
              firstVisibleIndex,
              lastVisibleIndex,
          )
          childGroupRanges?.dispatchViewportChanged(
              firstVisibleIndex,
              lastVisibleIndex,
              firstFullyVisibleIndex,
              lastFullyVisibleIndex,
          )
          if (!useNewInfra) {
            onNearEnd?.let {
              if (lastVisibleIndex >= totalCount - 1 - it.offset) {
                it.callback()
              }
            }
          }

          onViewportChanged?.invoke(
              firstVisibleIndex,
              lastVisibleIndex,
              totalCount,
              firstFullyVisibleIndex,
              lastFullyVisibleIndex,
          )
        }

    val combinedOnDataRendered =
        object : ViewportRestoringDataRendered {
          override fun invoke(
              isDataChanged: Boolean,
              isMounted: Boolean,
              monoTimestampMs: Long,
              firstVisibleIndex: Int,
              lastVisibleIndex: Int,
          ) {
            // After draw, the collection tracks rows only from a drawn report of its latest rows.
            if (!reportsAfterDraw) {
              onViewportRestored(firstVisibleIndex, lastVisibleIndex)
            }
            childGroupRanges?.dispatchDataRendered(
                isDataChanged,
                isMounted,
                monoTimestampMs,
                firstVisibleIndex,
                lastVisibleIndex,
            )
            onDataRendered?.invoke(
                isDataChanged,
                isMounted,
                monoTimestampMs,
                firstVisibleIndex,
                lastVisibleIndex,
            )
          }

          override fun onViewportRestored(firstVisibleIndex: Int, lastVisibleIndex: Int) {
            childTracker.onScrollOrUpdated(
                children.effectiveIndexToId,
                children.idToChild,
                firstVisibleIndex,
                lastVisibleIndex,
            )
          }
        }

    if (useNewInfra) {
      val combinedScrollListeners =
          if (onScrollListeners == null && onScrollListener == null && scrollPosition == null) {
            null
          } else {
            val listeners = mutableListOf<RecyclerView.OnScrollListener>()
            onScrollListeners?.filterNotNullTo(listeners)
            onScrollListener?.let { listeners.add(it) }
            scrollPosition?.scrollListener?.let { listeners.add(it) }
            listeners
          }
      val combinedOnAfterLayout =
          if (onAfterLayout != null && scrollPosition != null) {
            OnAfterLayoutListener { recyclerView ->
              onAfterLayout.onAfterLayout(recyclerView)
              scrollPosition.layoutListener.onAfterLayout(recyclerView)
            }
          } else {
            onAfterLayout ?: scrollPosition?.layoutListener
          }
      val fadingEdgeLengthPx = fadingEdgeLength?.toPixels() ?: 0
      val component = CollectionRecyclerComponent(
          children = children.collectionChildren,
          recyclerConfiguration = layout.recyclerConfiguration,
          idComparator = { previousItem, nextItem -> previousItem.id == nextItem.id },
          contentComparator = { previousItem, nextItem ->
            isChildEquivalent(previousItem, nextItem)
          },
          itemAnimator = resolvedItemAnimator,
          itemDecoration = itemDecoration,
          clipToPadding = clipToPadding ?: true,
          clipChildren = clipToPadding ?: true,
          startPadding = startPadding?.toPixels(resourceResolver) ?: 0,
          endPadding = endPadding?.toPixels(resourceResolver) ?: 0,
          topPadding = topPadding?.toPixels(resourceResolver) ?: 0,
          bottomPadding = bottomPadding?.toPixels(resourceResolver) ?: 0,
          pullToRefreshEnabled = combinedOnPullToRefresh != null,
          onPullToRefresh = combinedOnPullToRefresh,
          nestedScrollingEnabled = nestedScrollingEnabled != false,
          scrollBarStyle = scrollBarStyle ?: View.SCROLLBARS_INSIDE_OVERLAY,
          recyclerViewId = recyclerViewId ?: View.NO_ID,
          overScrollMode = overScrollMode ?: View.OVER_SCROLL_ALWAYS,
          horizontalFadingEdgeEnabled = fadingEdgeLengthPx > 0 && !layout.isVertical,
          verticalFadingEdgeEnabled = fadingEdgeLengthPx > 0 && layout.isVertical,
          isLeftFadingEnabled = if (fadingEdgeLengthPx > 0) isLeftFadingEnabled else false,
          isRightFadingEnabled = if (fadingEdgeLengthPx > 0) isRightFadingEnabled else false,
          isTopFadingEnabled = if (fadingEdgeLengthPx > 0) isTopFadingEnabled else false,
          isBottomFadingEnabled = if (fadingEdgeLengthPx > 0) isBottomFadingEnabled else false,
          refreshProgressBarColor = refreshProgressBarColor ?: Color.BLACK,
          touchInterceptor = touchInterceptor,
          itemTouchListener = itemTouchListener,
          startupLogger = startupLogger,
          onDataBound = combinedOnDataBound,
          onDataRendered = combinedOnDataRendered,
          onNearEnd = onNearEnd,
          onScrollListeners = combinedScrollListeners,
          onViewportChanged = combinedOnViewportChanged,
          lazyCollectionController = controller,
          shouldExcludeFromIncrementalMount = shouldExcludeFromIncrementalMount,
          onBeforeLayoutListener = onBeforeLayout,
          onAfterLayoutListener = combinedOnAfterLayout,
          useCommittedLayoutOnBind = useCommittedLayoutOnBind,
          componentRenderer = { _: Int, model: CollectionChild ->
            val component: Component? = model.component ?: model.componentFunction?.invoke()
            if (component != null) {
              ComponentRenderInfo.create()
                  .apply {
                    isSticky(model.isSticky)
                    isFullSpan(model.isFullSpan)
                    model.spanSize?.let { spanSize(it) }
                    customAttribute(RecyclerBinder.ID_CUSTOM_ATTR_KEY, model.id)
                    model.customAttributes?.forEach { entry ->
                      customAttribute(entry.key, entry.value)
                    }
                    if (model.parentWidthPercent in 0.0f..100.0f) {
                      parentWidthPercent(model.parentWidthPercent)
                    }
                    if (model.parentHeightPercent in 0.0f..100.0f) {
                      parentHeightPercent(model.parentHeightPercent)
                    }
                  }
                  .component(component)
                  .build()
                  .withTreeProps(model, appliesRowTreeProps)
            } else {
              ComponentRenderInfo.createEmpty()
            }
          },
          style = style,
      )

      return if (recyclerHandle != null) {
        handle(recyclerHandle, componentLambda = { component })
      } else {
        component
      }
    } else {

      val sectionContext = SectionContext(context)
      val section =
          CollectionGroupSection.create(sectionContext)
              .childrenBuilder { context ->
                Children.create()
                    .child(
                        createDataDiffSection(
                            context,
                            children.collectionChildren,
                            alwaysDetectDuplicates,
                            appliesRowTreeProps,
                        ),
                    )
              }
              .apply { combinedOnDataBound?.let { onDataBound(it) } }
              .onViewportChanged(combinedOnViewportChanged)
              .onPullToRefresh(combinedOnPullToRefresh)
              .onDataRendered(combinedOnDataRendered)
              .build()

      return CollectionRecycler.create(context)
          .section(section)
          .recyclerConfiguration(layout.recyclerConfiguration)
          .itemAnimator(resolvedItemAnimator)
          .itemDecoration(itemDecoration)
          .clipToPadding(clipToPadding)
          .clipChildren(clipChildren)
          .startPaddingPx(startPadding?.toPixels(resourceResolver) ?: 0)
          .endPaddingPx(endPadding?.toPixels(resourceResolver) ?: 0)
          .topPaddingPx(topPadding?.toPixels(resourceResolver) ?: 0)
          .bottomPaddingPx(bottomPadding?.toPixels(resourceResolver) ?: 0)
          .pullToRefreshEnabled(combinedOnPullToRefresh != null)
          .nestedScrollingEnabled(nestedScrollingEnabled)
          .scrollBarStyle(scrollBarStyle)
          .recyclerViewId(recyclerViewId)
          .overScrollMode(overScrollMode)
          .refreshProgressBarBackgroundColor(refreshProgressBarBackgroundColor)
          .refreshProgressBarColor(refreshProgressBarColor)
          .touchInterceptor(touchInterceptor)
          .itemTouchListener(itemTouchListener)
          .sectionTreeTag(sectionTreeTag)
          .startupLogger(startupLogger)
          .handle(recyclerHandle)
          .onScrollListener(onScrollListener)
          .onScrollListeners(onScrollListeners)
          .lazyCollectionController(lazyCollectionController)
          .shouldExcludeFromIncrementalMount(shouldExcludeFromIncrementalMount)
          .onBeforeLayoutListener(onBeforeLayout)
          .onAfterLayoutListener(onAfterLayout)
          .apply {
            val fadingEdgeLengthPx = fadingEdgeLength?.toPixels()
            if (fadingEdgeLengthPx != null && fadingEdgeLengthPx > 0) {
              fadingEdgeLengthPx(fadingEdgeLengthPx)
              if (layout.isVertical) {
                verticalFadingEdgeEnabled(true)
              } else {
                horizontalFadingEdgeEnabled(true)
              }
              isLeftFadingEnabled(isLeftFadingEnabled)
              isRightFadingEnabled(isRightFadingEnabled)
              isTopFadingEnabled(isTopFadingEnabled)
              isBottomFadingEnabled(isBottomFadingEnabled)
            }
          }
          .kotlinStyle(style)
          .build()
    }
  }

  private fun createDataDiffSection(
      sectionContext: SectionContext,
      children: List<CollectionChild>,
      alwaysDetectDuplicates: Boolean,
      appliesRowTreeProps: Boolean,
  ): Section {
    return DataDiffSection.create<CollectionChild>(sectionContext)
        .alwaysDetectDuplicates(alwaysDetectDuplicates)
        .data(children)
        .renderEventHandler(
            eventHandlerWithReturn { renderEvent ->
              val item = renderEvent.model
              val component =
                  item.component
                      ?: item.componentFunction?.invoke()
                      ?: return@eventHandlerWithReturn null
              ComponentRenderInfo.create()
                  .apply {
                    if (item.isSticky) {
                      isSticky(item.isSticky)
                    }
                    if (item.isFullSpan) {
                      isFullSpan(item.isFullSpan)
                    }
                    item.spanSize?.let { spanSize(it) }
                    customAttribute(RecyclerBinder.ID_CUSTOM_ATTR_KEY, item.id)
                    item.customAttributes?.forEach { entry ->
                      customAttribute(entry.key, entry.value)
                    }
                    if (item.parentWidthPercent in 0.0f..100.0f) {
                      parentWidthPercent(item.parentWidthPercent)
                    }
                    if (item.parentHeightPercent in 0.0f..100.0f) {
                      parentHeightPercent(item.parentHeightPercent)
                    }
                  }
                  .component(component)
                  .build()
                  .withTreeProps(item, appliesRowTreeProps)
            },
        )
        .onCheckIsSameItemEventHandler(eventHandlerWithReturn(::isSameID))
        .onCheckIsSameContentEventHandler(eventHandlerWithReturn(::isChildEquivalent))
        .build()
  }

  private fun isSameID(event: OnCheckIsSameItemEvent<CollectionChild>): Boolean {
    return event.previousItem.id == event.nextItem.id
  }

  private fun isChildEquivalent(event: OnCheckIsSameContentEvent<CollectionChild>): Boolean =
      isChildEquivalent(event.previousItem, event.nextItem)
}

/**
 * Runs the body of every child group in [children], each under a hook scope keyed by its id, and
 * returns the list with each group replaced by its rows. Lists that have never declared groups
 * retain the default row transport.
 */
@Hook
private fun ComponentScope.useFlattenedChildGroups(
    children: LazyCollectionChildren,
    appliesRowTreeProps: Boolean,
): LazyCollectionChildren {
  val hasGroups = children.childGroups != null
  // Only rows inside groups carry TreeProps, so top-level rows render as in a list without groups.
  val listTreeProps = if (appliesRowTreeProps) useRowTreePropSnapshot(hasGroups) else null
  if (!hasGroups) return children
  if (!appliesRowTreeProps && LithoDebugConfigurations.isDebugModeEnabled) {
    Log.e(
        "LazyCollection",
        "LazyList child groups require ComponentsConfiguration.enableLazyListChildGroups and " +
            "enableTreePropsRenderScheduling; with either off, their rows ignore group TreeProps.",
    )
  }
  val canMemoiseGroups =
      appliesRowTreeProps && context.lithoConfiguration.componentsConfig.skipUnchangedChildGroups
  val into = LazyCollectionChildren()
  val groupIds = HashSet<Any>()
  // Every group enters its hook scope from this loop, not from its parent's, so a group that moves
  // to another parent keeps its state.
  val levels = ArrayDeque<GroupLevel>()
  levels.addLast(GroupLevel(children, groupId = null, callbacks = null, onEnd = null))
  val trackedLevels = if (canMemoiseGroups) levels else null
  into.inheritGeneratedIds(children)
  while (levels.isNotEmpty()) {
    val level = levels.last()
    val group = level.appendRowsUntilNextGroup(into, listTreeProps)
    if (group == null) {
      levels.removeLast()
      level.onEnd?.invoke()
      continue
    }
    val key = uniqueGroupKey(group.id) { it in groupIds }
    groupIds.add(key)
    val start = into.size
    // Ranges are kept parent-before-child, the order Sections dispatches its events in.
    val rangeIndex = into.childGroupRangeCount
    val nextLevel =
        withNewScope(key) {
          val run =
              if (canMemoiseGroups && group.deps !== NO_GROUP_DEPS) childGroupRun(group, levels)
              else null
          val scope =
              if (run == null) {
                LazyListChildGroupScope(this, group.treeProps).runBody(group.content, trackedLevels)
              } else {
                null
              }
          val hasEvents = run?.hasEvents ?: checkNotNull(scope).hasEvents
          val state = if (hasEvents) useState { ChildGroupEventState() }.value else null
          GroupLevel(
              run?.children ?: checkNotNull(scope).children,
              key,
              run?.callbacks ?: checkNotNull(scope).callbacks,
          ) {
            if (state != null) {
              // Read the callbacks only now, after the nested groups ran: one can replace a
              // callback through the parent's scope, with or without deps. It can't add the
              // parent's first callback, since the event state above is kept only for groups
              // whose own body set one.
              val range =
                  run?.rangeOf(start, into, state)
                      ?: checkNotNull(scope).rangeOf(start, into, state)
              into.addChildGroupRange(rangeIndex, range)
            }
          }
        }
    into.inheritGeneratedIds(nextLevel.children)
    levels.addLast(nextLevel)
  }
  return into
}

/** A group's rows and nested groups, appended in order as the flattening loop reaches them. */
private class GroupLevel(
    val children: LazyCollectionChildren,
    private val groupId: Any?,
    val callbacks: ChildGroupCallbacks?,
    val onEnd: (() -> Unit)?,
) {
  init {
    callbacks?.groupKey = groupId
  }

  private val rows = children.collectionChildren
  private var nextRow = 0
  private var nextGroup = 0

  /** Appends the rows before the next group and returns that group, or appends the rest. */
  fun appendRowsUntilNextGroup(
      into: LazyCollectionChildren,
      listTreeProps: TreePropContainer?,
  ): ChildGroup? {
    val group = children.childGroups?.getOrNull(nextGroup)
    val end = group?.position ?: rows.size
    while (nextRow < end) into.addResolved(rows[nextRow++].inGroup(groupId, listTreeProps))
    if (group != null) nextGroup++
    return group
  }
}

/**
 * Runs [group]'s body, or keeps its last run when skipping is enabled and its deps, inherited
 * TreeProps and hook state are unchanged. Only the body is skipped: the caller still visits the
 * groups the run declared, so a nested group whose state changed runs on its own.
 */
private fun ComponentScope.childGroupRun(
    group: ChildGroup,
    levels: ArrayDeque<GroupLevel>,
): ChildGroupRun {
  val treeProps = group.treeProps ?: context.treePropContainer
  return checkNotNull(
      renderCachedValueInScope<ChildGroupRecord?>(
          ChildGroupCacheSlot,
          initialValue = null,
      ) { previous ->
        if (
            previous != null &&
                previous.canSkip(group, treeProps) &&
                canKeepHookOutputs(previous.outputs) &&
                !hasPendingUpdates(previous.outputs)
        ) {
          keepHookOutputs(previous.outputs)
          previous
        } else {
          val (run, outputs) =
              recordHookOutputs {
                LazyListChildGroupScope(this, group.treeProps)
                    .runBody(group.content, levels)
                    .toRun()
              }
          ChildGroupRecord(
              group.deps,
              group.content.javaClass,
              TreePropContainer.copy(treeProps),
              run,
              outputs,
          )
        }
      },
  )
      .run
}

private object ChildGroupCacheSlot

private class RunningChildGroup(
    val callbacks: ChildGroupCallbacks,
    val enclosing: ArrayDeque<GroupLevel>,
)

private val runningChildGroup = ThreadLocal<RunningChildGroup?>()

/** Runs [content], tracking callback writes when [enclosing], the open group levels, is given. */
private fun LazyListChildGroupScope.runBody(
    content: LazyListChildGroupScope.() -> Unit,
    enclosing: ArrayDeque<GroupLevel>?,
): LazyListChildGroupScope {
  if (enclosing == null) return apply(content)
  val previous = runningChildGroup.get()
  runningChildGroup.set(RunningChildGroup(callbacks, enclosing))
  try {
    content()
  } finally {
    runningChildGroup.set(previous)
  }
  return this
}

/**
 * Called after [set] set [target]'s callbacks. When another group's body sets them, neither group
 * nor any group between them can be kept: a kept writer would miss the holder of a [target] that
 * runs again, and a kept [target] would keep a callback the writer stops setting. A body declared
 * by a kept group can still capture an enclosing group's previous scope, so [set] is applied again
 * to that group's current holder.
 */
internal fun onChildGroupCallbackSet(
    target: ChildGroupCallbacks,
    set: ChildGroupCallbacks.() -> Unit,
) {
  val writer = runningChildGroup.get() ?: return
  if (writer.callbacks === target) return
  target.crossGroupWrite = true
  writer.callbacks.crossGroupWrite = true
  for (level in writer.enclosing.asReversed()) {
    val callbacks = level.callbacks
    if (callbacks == null || callbacks === target) break
    callbacks.crossGroupWrite = true
    if (target.groupKey != null && callbacks.groupKey == target.groupKey) {
      callbacks.set()
      break
    }
  }
}

private class ChildGroupRecord(
    private val deps: Array<Any?>,
    private val contentClass: Class<*>,
    private val treeProps: TreePropContainer?,
    val run: ChildGroupRun,
    val outputs: HookScopeOutputs,
) {
  fun canSkip(group: ChildGroup, treeProps: TreePropContainer?): Boolean =
      contentClass == group.content.javaClass &&
          depsEquivalent(group.deps) &&
          this.treeProps == treeProps &&
          !run.callbacks.crossGroupWrite

  private fun depsEquivalent(other: Array<Any?>): Boolean =
      try {
        areObjectsEquivalent(deps, other)
      } catch (_: NullPointerException) {
        // `SpannableStringInternal.equals` can throw on API 34+ through a dep's own `equals`, e.g.
        // a data class with a `CharSequence` field.
        false
      }
}

/**
 * [id], or a [DuplicateChildGroupId] that tells this group apart when another group in the list
 * already uses [id]. A duplicate is reported, not thrown.
 */
private inline fun uniqueGroupKey(id: Any, isUsed: (Any) -> Boolean): Any {
  if (!isUsed(id)) {
    return id
  }
  var occurrence = 1
  while (isUsed(DuplicateChildGroupId(id, occurrence))) {
    occurrence++
  }
  DebugInfoReporter.report(category = "LazyList:DuplicateChildGroupId", level = LogLevel.WARNING) {
    put("occurrence", occurrence)
  }
  return DuplicateChildGroupId(id, occurrence)
}

private fun CollectionChild.inGroup(
    groupId: Any?,
    listTreeProps: TreePropContainer?,
): CollectionChild =
    if (groupId == null) this
    else
        copy(
            id = ChildGroupRowId(groupId, id, hasExplicitId),
            treePropContainer = treePropContainer ?: listTreeProps,
        )

private fun RenderInfo.withTreeProps(child: CollectionChild, enabled: Boolean): RenderInfo =
    child.treePropContainer
        ?.takeIf { enabled }
        ?.let {
          TreePropsWrappedRenderInfo(this, it.asReadOnlyRowTreeProps(), fromChildGroup = true)
        } ?: this

internal fun isChildEquivalent(previous: CollectionChild, next: CollectionChild): Boolean {
  // These end up in the row's render info, not its component, and the render info is only
  // rebuilt for rows that compare as changed. A deferred factory may also read the TreeProps
  // of its declaration, so matching explicit deps can't suppress a TreeProp change.
  if (
      previous.treePropContainer != next.treePropContainer ||
          previous.isSticky != next.isSticky ||
          previous.isFullSpan != next.isFullSpan ||
          previous.spanSize != next.spanSize ||
          previous.parentWidthPercent != next.parentWidthPercent ||
          previous.parentHeightPercent != next.parentHeightPercent ||
          previous.customAttributes != next.customAttributes
  ) {
    return false
  }
  if (previous.deps != null || next.deps != null) {
    return previous.deps?.contentDeepEquals(next.deps) == true
  }

  return componentsEquivalent(previous.component, next.component)
}

private fun componentsEquivalent(first: Component?, second: Component?): Boolean {
  if (first == null && second == null) {
    return true
  }
  return ComponentUtils.isEquivalent(first, second)
}

/**
 * Track which children are visible after an update or scroll, and trigger any necessary callbacks.
 */
private class ChildVisibilityTracker {

  private var previouslyVisibleIds: Set<Any> = setOf()

  fun onScrollOrUpdated(
      effectiveIndexToId: Map<Int, MutableSet<Any>>,
      idToChild: Map<Any, CollectionChild>,
      firstVisibleIndex: Int,
      lastVisibleIndex: Int,
  ) {
    val visibleIds =
        mutableSetOf<Any>()
            .apply {
              (firstVisibleIndex..lastVisibleIndex).forEach { visibleIndex ->
                effectiveIndexToId[visibleIndex]?.let { ids -> addAll(ids) }
              }
            }
            .toSet()

    val enteredIds = visibleIds - previouslyVisibleIds
    enteredIds.forEach { id -> idToChild[id]?.onNearViewport?.callback?.invoke() }

    previouslyVisibleIds = visibleIds
  }
}
