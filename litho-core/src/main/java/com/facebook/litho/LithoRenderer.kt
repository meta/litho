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

package com.facebook.litho

import android.content.Context
import android.os.Looper
import android.view.View
import androidx.annotation.AnyThread
import androidx.annotation.GuardedBy
import androidx.annotation.UiThread
import com.facebook.litho.NestedLithoTree.cleanup
import com.facebook.litho.NestedLithoTree.commit
import com.facebook.litho.NestedLithoTree.enqueue
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.config.RunnableHandlerProvider
import com.facebook.litho.debug.DebugInfoReporter
import com.facebook.litho.effects.EffectContext
import com.facebook.litho.state.StateId
import com.facebook.litho.state.TreeStateProvider
import com.facebook.rendercore.Host
import com.facebook.rendercore.RunnableHandler
import com.facebook.rendercore.RunnableHandler.DefaultHandler
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.utils.equals
import java.util.concurrent.atomic.AtomicReference

/** A renderer for Litho components that handles RESOLVE and LAYOUT. */
class LithoRenderer(
    val context: Context,
    val id: Int = LithoTree.generateComponentTreeId(),
    val componentsConfig: ComponentsConfiguration = ComponentsConfiguration.defaultInstance,
    val renderUnitIdGenerator: RenderUnitIdGenerator = RenderUnitIdGenerator(id),
    treeState: TreeState? = TreeState(),
    val parentTreePropContainer: TreePropContainer? = TreePropContainer(),
    val treePropContainer: TreePropContainer? = TreePropContainer(),
    runnableHandlerProvider: RunnableHandlerProvider = ComponentTree.DefaultLayoutHandlerProvider(),
    val visibilityController: LithoVisibilityEventsController? = null,
    /* this is only set by the containers for child renderers */
    val synchronizer: UpdateSynchronizer? = null,
) :
    TreeStateProvider,
    StateUpdater,
    StateUpdateRequester,
    MountedViewReference,
    ErrorComponentReceiver {

  // todo Rename this class to LithoTreeContext
  private val lithoConfiguration: LithoConfiguration = LithoConfiguration(
      context = context,
      componentsConfig = componentsConfig,
      renderUnitIdGenerator = renderUnitIdGenerator,
  )
  private val treePropsScheduling = componentsConfig.enableTreePropsRenderScheduling
  private val baseTreePropContainer: TreePropContainer =
      if (treePropsScheduling) {
        TreePropContainer.acquire(parentTreePropContainer).apply { putAll(treePropContainer) }
      } else {
        mergeTreePropContainersIfNeeded(parentTreePropContainer, treePropContainer)
      }
  // The owned effective environment after the first TreeProps change; null uses the legacy base.
  @GuardedBy("this") private var effectiveRenderTreeProps: TreePropContainer? = null
  // A rollback may reuse a committed layout but not an older in-flight calculation.
  @GuardedBy("this") private var firstResolveVersionForTreeProps: Int = 0
  @GuardedBy("this") private var firstLayoutVersionForTreeProps: Int = 0
  private val treeLifecycleProvider = NestedLithoTreeLifecycleProvider()
  private val lithoTree: LithoTree = LithoTree(
      id = id,
      treeStateProvider = this,
      stateUpdater = this,
      rootHost = this,
      errorComponentReceiver = this,
      treeLifecycle = treeLifecycleProvider,
      uiStateReadRecordsProvider = {
        val host =
            rootHost as? BaseMountingView
                ?: error("Trying to get UI state read records without a set host")
        host.uiStateReadRecords
      },
  )
  private val errorComponentRef = AtomicReference<Component?>(null)
  private val renderHandler = runnableHandlerProvider.getRunnableHandler()

  /** The tree's state. Dropped by [release]. */
  @Volatile
  var treeState: TreeState? = treeState
    private set

  /**
   * Read only where [release] has to be ordered against: input writes and commits under this
   * renderer's monitor, scheduling under [runnableLock], and [bindTo] and [onErrorComponent].
   */
  private val isReleased: Boolean
    get() = treeLifecycleProvider.isReleased

  init {
    treeState?.clearResolveUpdates()
  }

  /** The root component that this renderer is responsible for rendering. */
  @GuardedBy("this") @Volatile private var root: Component = EmptyComponent()
  /** The size constraints used for layout calculations. */
  @GuardedBy("this")
  @Volatile
  var sizeConstraints: SizeConstraints? = null
    private set

  @GuardedBy("this")
  @Volatile
  private var currentLifecycle: LithoRendererLifecycle = LithoRendererLifecycle.INITIALIZED

  private val resolveFutureLock = Any()
  @GuardedBy("resolveFutureLock")
  private val resolveTreeFutures = arrayListOf<LithoResolveTreeFuture>()

  private val layoutFutureLock = Any()
  @GuardedBy("layoutFutureLock")
  private val layoutTreeFutures = arrayListOf<LithoLayoutTreeFuture>()

  // The resolve effects of the committed resolve result, and of the trees resolved while laying out
  // the committed layout.
  private val committedResolveEffects = CommittedEffects()
  private val committedLayoutEffects = CommittedEffects()

  private val runnableLock = Any()
  @GuardedBy("runnableLock") private var currentLayoutRunnable: DoLayoutRunnable? = null
  @GuardedBy("runnableLock") private var currentResolveRunnable: DoResolveRunnable? = null
  @GuardedBy("runnableLock") private var currentRebindRunnable: Runnable? = null

  @GuardedBy("this") private var nextResolveVersionCounter: Int = 0
  @GuardedBy("this") private var nextLayoutVersionCounter: Int = 0

  @GuardedBy("this") @Volatile private var currentResolveResult: ResolveResult? = null
  @GuardedBy("this") @Volatile var currentLayoutState: LayoutState? = null

  private var rootHost: Host? = null

  // This is written to only by the main thread with the lock held, read from the main thread with
  // no lock held, or read from any other thread with the lock held.
  private var uiThreadLayoutState: LayoutState? = null

  // Whether [uiThreadLayoutState] was bound without attaching its effects. Main thread only.
  private var uiThreadLayoutStateEffectsSkipped: Boolean = false
  private var skippedEffectUpdates: Set<StateId> = emptySet()

  /**
   * Whether effects are being updated. Effect callbacks can call back into this renderer, but
   * nothing may change its effects while the effect handler is still attaching an update's effects.
   * Until the update is done:
   * - a newer layout waits in [deferredLayoutState]; only the newest one is kept;
   * - a cleanup waits in [isCleanupDeferred], and runs after that layout.
   *
   * ```
   * promote(L1)                                         isUpdatingEffects = true
   *   effect attaches -> renders L2                     deferredLayoutState = L2
   *   effect attaches -> scrolls -> cleanupDetachedEffects()   isCleanupDeferred = true
   * promote(L1) done                                    isUpdatingEffects = false
   *   -> promote(L2), then cleanupDetachedEffects()
   * ```
   *
   * Main thread only.
   */
  private var isUpdatingEffects: Boolean = false
  private var deferredLayoutState: LayoutState? = null
  private var deferredLayoutStateRunsEffects: Boolean = false
  private var isCleanupDeferred: Boolean = false

  // region Public APIs

  /**
   * Initiates an asynchronous resolution process for a component.
   *
   * @param root The root component to resolve.
   */
  fun resolve(root: Component) {
    if (!updateInputs(newRoot = root)) {
      return
    }

    resolveAsync(RenderMode.SetRoot)
  }

  /**
   * Performs an asynchronous layout calculation with the given constraints. Uses the current
   * resolve result if available, otherwise performs an async resolve first.
   *
   * @param constraints The size constraints to use for layout.
   */
  fun layout(constraints: SizeConstraints) {
    if (!updateInputs(newConstraints = constraints)) {
      return
    }

    val canReuseResolve =
        synchronized(this) { currentResolveResult?.let(::matchesRequestedTreeProps) == true }
    if (canReuseResolve) {
      layoutAsync(RenderMode.SetConstraints)
    } else {
      resolveAsync(RenderMode.SetConstraints)
    }
  }

  /**
   * Performs a synchronous layout calculation with the given constraints. Uses the current resolve
   * result if it matches the requested TreeProps, otherwise performs an inline resolve.
   *
   * @param constraints The size constraints to use for layout.
   * @return The resulting layout state.
   */
  fun layoutSync(constraints: SizeConstraints): LayoutState {

    val resolveInputs =
        captureResolveInputs(RenderMode.SetConstraintsSync, constraints = constraints)

    val resolveResult =
        resolveInputs.currentResolveResult?.takeIf { resolveInputs.matchesTreeProps(it) }
            ?: resolveSync(resolveInputs)

    val layoutInputs = deriveFromResolveInputs(resolveInputs, resolveResult)

    return layoutSync(layoutInputs)
  }

  /**
   * Performs an asynchronous resolution and layout in one call, which is a non-blocking operation.
   *
   * @param root The root component to render.
   * @param constraints The size constraints to use.
   */
  @JvmOverloads
  fun render(root: Component, constraints: SizeConstraints, treeProps: TreePropContainer? = null) {
    if (!updateInputs(newRoot = root, newConstraints = constraints, newTreeProps = treeProps)) {
      return
    }

    resolveAsync(RenderMode.SetRoot)
  }

  /**
   * Performs a synchronous resolution and layout in one call. This is a blocking operation that
   * completes the entire rendering pipeline.
   *
   * @param root The root component to render.
   * @param constraints The size constraints to use.
   * @return The resulting layout state.
   */
  @JvmOverloads
  fun renderSync(
      root: Component,
      constraints: SizeConstraints,
      treeProps: TreePropContainer? = null,
  ): LayoutState {

    val resolveInputs = captureResolveInputs(RenderMode.SetRootSync, root, constraints, treeProps)

    val resolveResult = resolveSync(resolveInputs)

    val layoutInputs = deriveFromResolveInputs(resolveInputs, resolveResult)

    return layoutSync(layoutInputs)
  }

  /**
   * Releases the renderer for good: like [cleanup], and also drops the tree's state and releases
   * the tree's lifecycle, so nothing the rendered components or their hooks reference is kept. A
   * state handle that outlives the renderer, e.g. one captured by a pooled view, keeps only an
   * empty renderer. From then on nothing is committed or kept: asynchronous renders and state
   * updates are dropped, [bindTo] is ignored, and a synchronous render returns a layout that isn't
   * stored.
   */
  @UiThread
  fun release() {
    try {
      // Marked first, so a background render that commits from now on is dropped.
      treeLifecycleProvider.release()
    } finally {
      // Cleanup must still drop the inputs if a bound effect throws while unbinding.
      try {
        unbind()
      } finally {
        try {
          cleanup()
        } finally {
          synchronized(this) { treeState = null }
        }
      }
    }
  }

  /** Cleans up any pending resolve or layout operations and resets the renderer state. */
  @AnyThread
  fun cleanup() {
    synchronized(runnableLock) {
      currentResolveRunnable?.let { runnable ->
        renderHandler.remove(runnable)
        currentResolveRunnable = null
      }
    }
    synchronized(runnableLock) {
      currentLayoutRunnable?.let { runnable ->
        renderHandler.remove(runnable)
        currentLayoutRunnable = null
      }
    }
    synchronized(runnableLock) {
      currentRebindRunnable?.let { runnable ->
        uiThreadHandler.remove(runnable)
        currentRebindRunnable = null
      }
    }
    synchronized(this) {
      currentLifecycle = LithoRendererLifecycle.INITIALIZED
      currentResolveResult = null
      currentLayoutState = null
      root = EmptyComponent()
      sizeConstraints = null
      errorComponentRef.set(null)
      if (isReleased) {
        effectiveRenderTreeProps = null
      }
    }
    committedResolveEffects.detachAll(release = false)
    committedLayoutEffects.detachAll(release = false)
    try {
      committedResolveEffects.drain()
    } finally {
      committedLayoutEffects.drain()
    }
  }

  @UiThread
  @JvmOverloads
  fun renderSyncWithCompatibilityChecks(
      root: Component,
      sizeConstraint: SizeConstraints,
      treeProps: TreePropContainer? = null,
  ) {
    if (this.sizeConstraints != null && sizeConstraint != this.sizeConstraints) {
      DebugInfoReporter.report(category = "Collection") {
        this["event"] = "InvalidSizeConstraints"
        this["originalConstraints"] = "${this@LithoRenderer.sizeConstraints}"
        this["newConstraints"] = "$sizeConstraint"
        this["component"] = root.simpleName
      }
    }
    rebind(renderSync(root, sizeConstraint, treeProps))
  }

  /**
   * Shows the last committed layout if it was computed for [constraints] and renders [root] in the
   * background, unless that layout is already for [root]. Returns false when nothing compatible can
   * be shown, in which case the caller must render synchronously.
   *
   * @param postAtFront posts the background render ahead of other queued work. Only safe on a
   *   handler the caller owns: on a shared layout thread it would jump ahead of other trees.
   */
  @UiThread
  @JvmOverloads
  fun renderAsyncKeepingCommittedLayout(
      root: Component,
      constraints: SizeConstraints,
      postAtFront: Boolean = false,
      treeProps: TreePropContainer? = null,
  ): Boolean {
    val committed = currentLayoutState
    if (committed == null || committed.sizeConstraints != constraints) {
      return false
    }
    val requestedTreeProps = treeProps.takeIf { treePropsScheduling }
    val committedIsCurrent = isLayoutFor(committed, root, requestedTreeProps)
    // A layout for an older root is only shown until [root] commits, so its effects aren't
    // attached:
    // they'd run for a component that is being replaced, and ones with unchanged deps would outlive
    // it.
    rebind(
        committed,
        runEffects = committedIsCurrent,
        perCallTreeProps = requestedTreeProps != null,
    )
    if (uiThreadLayoutState?.sizeConstraints != constraints) {
      return false
    }
    // A rollback to the displayed layout can attach effects without another layout pass.
    fun attachIfRolledBack() {
      if (
          committedIsCurrent &&
              committed === uiThreadLayoutState &&
              uiThreadLayoutStateEffectsSkipped
      ) {
        attachSkippedEffects(committed)
      }
    }
    if (!treePropsScheduling) attachIfRolledBack()
    val inputsChanged =
        updateInputs(newRoot = root, newConstraints = constraints, newTreeProps = treeProps)
    if (inputsChanged || !committedIsCurrent) {
      // Always re-post: a previously queued render may never commit.
      resolveAsync(RenderMode.SetRoot, atFront = postAtFront)
    }
    if (treePropsScheduling) attachIfRolledBack()
    return true
  }

  /** Whether [layout] was resolved for [root] and the effective TreeProps of this request. */
  fun isLayoutFor(layout: LayoutState, root: Component, treeProps: TreePropContainer?): Boolean {
    if (!ComponentUtils.isEquivalent(layout.rootComponent, root)) return false
    if (!treePropsScheduling) return true
    if (treeProps != null) {
      val base = baseTreePropContainer.takeUnless { treeProps.replacesInheritedTreeProps }
      return treeProps.matchesOverlay(base, layout.resolveResult.context.treePropContainer)
    }
    val expected = synchronized(this) { effectiveRenderTreeProps ?: baseTreePropContainer }
    return expected == layout.resolveResult.context.treePropContainer
  }

  @UiThread
  fun bindTo(host: Host) {
    if (isReleased) {
      return
    }
    rootHost = host
    synchronized(this) { currentLifecycle = LithoRendererLifecycle.STARTED }
  }

  /** Unbinds from the host and cleans up the effects of the bound layout. */
  @UiThread
  fun unbind() {
    detachFromHost()
    synchronized(this) { currentLifecycle = LithoRendererLifecycle.PAUSED }
    cleanupDetachedEffects()
  }

  /**
   * Unbinds from the host but keeps the effects of the bound layout attached, and keeps applying
   * state updates, as a tree does while its view is recycled. The bound layout stays the one whose
   * effects are attached: layouts committed without a host update them as with one, and the next
   * host gets it. [cleanupDetachedEffects] or [unbind] cleans them up.
   */
  @UiThread
  fun detachFromHost() {
    rootHost = null
  }

  /**
   * Cleans up the effects of the bound layout and stops applying state updates, if no host is
   * bound. Does nothing while a host is bound, or when no layout is bound. Requested while effects
   * are being updated, it runs once that update is done.
   */
  @UiThread
  fun cleanupDetachedEffects() {
    if (rootHost != null) {
      return
    }
    if (isUpdatingEffects) {
      isCleanupDeferred = true
      return
    }
    val bound = uiThreadLayoutState ?: return
    synchronized(this) {
      currentLifecycle = LithoRendererLifecycle.PAUSED
      // Released before the cleanup callbacks run, so a layout they bind isn't dropped here.
      uiThreadLayoutState = null
      uiThreadLayoutStateEffectsSkipped = false
      skippedEffectUpdates = emptySet()
    }
    bound.cleanup()
  }

  // endregion

  @UiThread
  @Synchronized
  private fun attachSkippedEffects(layoutState: LayoutState) {
    if (!treePropsScheduling) {
      uiThreadLayoutStateEffectsSkipped = false
      with(layoutState.treeState.effectsHandler) {
            EffectContext(id, emptySet()).updateEffects(layoutState.attachables)
          }
          .run()
      return
    }
    if (isUpdatingEffects || isReleased) return
    uiThreadLayoutStateEffectsSkipped = false
    val effectContext = EffectContext(id, skippedEffectUpdates)
    skippedEffectUpdates = emptySet()
    isUpdatingEffects = true
    try {
      with(layoutState.treeState.effectsHandler) {
            effectContext.updateEffects(layoutState.attachables)
          }
          .run()
    } finally {
      isUpdatingEffects = false
    }
    finishEffectUpdate()
    bindPromotedLayout()
  }

  private fun commitAndRunEffects(layoutState: LayoutState, updatedStates: Set<StateId>) {
    val effectContext = EffectContext(id, updatedStates)
    var effectRunnable: Runnable? = null
    try {
      with(layoutState.treeState.effectsHandler) {
        effectRunnable = effectContext.updateEffects(layoutState.attachables)
      }
      layoutState.commit()
    } finally {
      effectRunnable?.run()
    }
  }

  /**
   * Rebinds the layout state to the UI by promoting it to the UI thread and invoking the view
   * binder. This method ensures the layout state is properly committed and then triggers the view
   * binding process.
   *
   * @param layoutState The layout state to rebind to the UI
   */
  @UiThread
  private fun rebind(layoutState: LayoutState) {
    if (!treePropsScheduling) {
      rebind(layoutState, runEffects = true)
      return
    }
    while (true) {
      val (props, firstVersion) =
          synchronized(this) { effectiveRenderTreeProps to firstLayoutVersionForTreeProps }
      // A committed layout can be reused on rollback even though its version is from a prior epoch.
      val compatible =
          props == null ||
              layoutState.version >= firstVersion ||
              props == layoutState.resolveResult.context.treePropContainer
      synchronized(this) {
        if (isReleased) return
        // The requested TreeProps may have changed while checking compatibility.
        if (effectiveRenderTreeProps !== props) return@synchronized
        if (!compatible || layoutState !== currentLayoutState) return
        if (layoutState === uiThreadLayoutState && uiThreadLayoutStateEffectsSkipped) {
          // Effects skipped for a root that has since been replaced stay detached.
          if (ComponentUtils.isEquivalent(layoutState.rootComponent, root)) {
            attachSkippedEffects(layoutState)
          }
        } else {
          rebind(layoutState, runEffects = true)
        }
        return
      }
    }
  }

  @UiThread
  @Synchronized
  private fun rebind(
      layoutState: LayoutState,
      runEffects: Boolean,
      perCallTreeProps: Boolean = false,
  ) {
    val host = rootHost
    if (host != null && host !is LithoRenderTreeView) {
      return
    }
    // Without a host, only a tree that was bound keeps its effects up to date: one that was never
    // shown has none attached yet. A released renderer has neither.
    if (host == null && uiThreadLayoutState == null) {
      return
    }

    promote(layoutState, runEffects, perCallTreeProps)
    // The outer rebind sets the host once the update and any deferred layout are done.
    bindPromotedLayout()
  }

  @UiThread
  @GuardedBy("this")
  private fun bindPromotedLayout() {
    if (isUpdatingEffects) return
    val host = rootHost
    val bound = uiThreadLayoutState
    if (host is LithoRenderTreeView && bound != null && bound !== host.layoutState) {
      host.setLayoutState(bound, bound.treeState)
    }
  }

  /** Makes [layoutState] the bound layout and updates the effects, with or without a host. */
  @UiThread
  @Synchronized
  private fun promote(
      layoutState: LayoutState,
      runEffects: Boolean,
      perCallTreeProps: Boolean = false,
  ) {
    if (isUpdatingEffects) {
      val deferred = deferredLayoutState
      if (deferred == null || layoutState.version > deferred.version) {
        deferredLayoutState = layoutState
        deferredLayoutStateRunsEffects = runEffects
      }
      return
    }
    if (layoutState === uiThreadLayoutState) {
      return
    }
    val previousUiThreadLayoutState = uiThreadLayoutState
    if (
        LayoutState.isNullOrEmpty(previousUiThreadLayoutState) &&
            LayoutState.isNullOrEmpty(layoutState)
    ) {
      return
    }
    if (
        previousUiThreadLayoutState != null &&
            layoutState.version <= previousUiThreadLayoutState.version
    ) {
      return
    }
    uiThreadLayoutState = layoutState
    uiThreadLayoutStateEffectsSkipped = !runEffects
    isUpdatingEffects = true
    try {
      commitWithPromotedUpdates(
          layoutState,
          previousUiThreadLayoutState,
          runEffects,
          perCallTreeProps,
      )
    } finally {
      isUpdatingEffects = false
    }
    finishEffectUpdate()
  }

  @UiThread
  @GuardedBy("this")
  private fun finishEffectUpdate() {
    val deferred = deferredLayoutState
    if (deferred != null) {
      deferredLayoutState = null
      promote(
          deferred,
          deferredLayoutStateRunsEffects && matchesRequestedTreeProps(deferred.resolveResult),
      )
    }
    if (isCleanupDeferred) {
      isCleanupDeferred = false
      cleanupDetachedEffects()
    }
  }

  /**
   * Commits [layoutState] and, if [runEffects], updates its effects. The state updates it applied
   * move from the main tree state to it, so effects that read those states run again.
   */
  @UiThread
  @Synchronized
  private fun commitWithPromotedUpdates(
      layoutState: LayoutState,
      previousLayoutState: LayoutState?,
      runEffects: Boolean,
      perCallTreeProps: Boolean,
  ) {
    // Compute effective updates
    val mainState = treeState
    val effectiveSnapshot = mainState?.getUpdatesForPromotion(layoutState.treeState) ?: emptyMap()
    val updatedStates = effectiveSnapshot.keys

    if (runEffects) {
      val dirtyEffects =
          if (skippedEffectUpdates.isEmpty()) updatedStates
          else updatedStates + skippedEffectUpdates
      skippedEffectUpdates = emptySet()
      commitAndRunEffects(layoutState, dirtyEffects)
    } else {
      if (perCallTreeProps || treePropsScheduling) {
        skippedEffectUpdates = skippedEffectUpdates + updatedStates
      }
      layoutState.commit()
    }

    // Carry forward unconsumed mount updates from previous layout
    val previousUnconsumed = previousLayoutState?.treeState?.consumeMountUpdates() ?: emptySet()
    layoutState.treeState.addMountUpdates(updatedStates + previousUnconsumed)

    // Subtract from main TreeState
    if (effectiveSnapshot.isNotEmpty()) {
      mainState?.subtractPromotedUpdates(effectiveSnapshot)
    }
  }

  /**
   * Stores the given inputs if either differs from the current one; a null input is left as is.
   *
   * @return true if the inputs were stored and a render is needed, false if they are unchanged or
   *   the renderer is released.
   */
  @Synchronized
  private fun updateInputs(
      newRoot: Component? = null,
      newConstraints: SizeConstraints? = null,
      newTreeProps: TreePropContainer? = null,
  ): Boolean {
    if (isReleased) return false
    val rootChanged = newRoot != null && !ComponentUtils.isEquivalent(root, newRoot)
    val constraintsChanged = newConstraints != null && sizeConstraints != newConstraints
    val treePropsChanged = updateTreeProps(newTreeProps)
    if (!rootChanged && !constraintsChanged && !treePropsChanged) return false
    newRoot?.let { root = it }
    newConstraints?.let { sizeConstraints = it }
    return true
  }

  @GuardedBy("this")
  private fun updateTreeProps(override: TreePropContainer?): Boolean {
    if (override == null || !treePropsScheduling) return false
    val current = effectiveRenderTreeProps ?: baseTreePropContainer
    val base = baseTreePropContainer.takeUnless { override.replacesInheritedTreeProps }
    effectiveRenderTreeProps = override.mergeOverIfChanged(base, current) ?: return false
    firstResolveVersionForTreeProps = nextResolveVersionCounter
    firstLayoutVersionForTreeProps = nextLayoutVersionCounter
    return true
  }

  @GuardedBy("this")
  private fun matchesRequestedTreeProps(result: ResolveResult): Boolean =
      effectiveRenderTreeProps?.let { it == result.context.treePropContainer } ?: true

  /**
   * Runs [schedule] under the lock [cleanup] removes scheduled work with, unless the renderer is
   * released, so nothing is scheduled after [release].
   */
  private inline fun scheduleUnlessReleased(schedule: () -> Unit) {
    synchronized(runnableLock) {
      if (!isReleased) {
        schedule()
      }
    }
  }

  /** Creates a new [ComponentContext] for the resolution. */
  private fun createComponentContext(
      treePropContainer: TreePropContainer?,
  ): ComponentContext = ComponentContext(
      context,
      treePropContainer,
      lithoConfiguration,
      lithoTree,
      StringGlobalKey(ROOT_KEY),
      visibilityController,
      null,
      parentTreePropContainer,
  )

  /** Performs a synchronous state update. */
  private fun updateStateSync() {
    val resolveInputs = captureResolveInputs(RenderMode.StateUpdateSync)

    val resolveResult = resolveSync(resolveInputs)

    val layoutInputs = deriveFromResolveInputs(resolveInputs, resolveResult)

    layoutSync(layoutInputs)
  }

  /** Performs an asynchronous state update. */
  private fun updateState() {
    resolveAsync(RenderMode.StateUpdate)
  }

  /** Applies any pending state updates that have been enqueued. */
  private fun applyPendingUpdates(isAsync: Boolean) {
    if (isAsync) {
      updateState()
    } else {
      updateStateSync()
    }
  }

  /** Initiates a resolve for the given component in an async way. */
  private fun resolveAsync(renderMode: RenderMode, atFront: Boolean = false) {
    scheduleUnlessReleased {
      // clear pending resolve runnable
      currentResolveRunnable?.let { runnable ->
        renderHandler.remove(runnable)
        currentResolveRunnable = null
      }

      val runnable = DoResolveRunnable(renderMode, atFront).also { currentResolveRunnable = it }
      var tag = EMPTY_STRING
      if (renderHandler.isTracing()) {
        tag = "doResolve ${root.simpleName}"
      }
      if (atFront) {
        renderHandler.postAtFront(runnable, tag)
      } else {
        renderHandler.post(runnable, tag)
      }
    }
  }

  /** Initiates a resolve for the given component in a sync way. */
  private fun resolveSync(resolveInputs: ResolveInputs): ResolveResult {
    val resolveResult = requestResolve(resolveInputs)
    return checkNotNull(resolveResult) { "We should always have a result for sync resolve!" }
  }

  /** Requests a component resolution with a new version number. */
  private fun requestResolve(resolveInputs: ResolveInputs): ResolveResult? {
    val isSameRoot =
        (resolveInputs.currentResolveResult != null) &&
            ComponentUtils.isEquivalent(
                resolveInputs.rootComponent,
                resolveInputs.currentResolveResult.component,
            )
    val noPendingStateUpdate = resolveInputs.localTreeState.keysForPendingStateUpdates.isEmpty()

    // The current root and tree-props are the same as the committed resolved result, and there is
    // no pending state update. Therefore, there is no need to calculate the resolved result again,
    // and we can proceed straight to layout.
    //
    // Comparing two tree-prop containers walks the map and runs arbitrary value equals, so it has
    // to stay behind the cheaper checks instead of being hoisted into its own val.
    if (
        isSameRoot &&
            noPendingStateUpdate &&
            equals(
                resolveInputs.treePropContainer,
                resolveInputs.currentResolveResult?.context?.treePropContainer,
            )
    ) {
      return resolveInputs.currentResolveResult
    }
    return resolve(resolveInputs, MAX_RESOLVE_TIMES)
  }

  /** Initiates an async layout with the latest resolve result and size constraints. */
  private fun layoutAsync(renderMode: RenderMode, atFront: Boolean = false) {
    scheduleUnlessReleased {
      // clear pending layout runnable
      currentLayoutRunnable?.let { runnable ->
        renderHandler.remove(runnable)
        currentLayoutRunnable = null
      }
      val runnable = DoLayoutRunnable(renderMode).also { currentLayoutRunnable = it }
      var tag = EMPTY_STRING
      if (renderHandler.isTracing()) {
        tag = "doLayout ${root.simpleName}"
      }
      if (atFront) {
        renderHandler.postAtFront(runnable, tag)
      } else {
        renderHandler.post(runnable, tag)
      }
    }
  }

  /** Initiates a layout for the given resolve result in a sync way. */
  private fun layoutSync(layoutInputs: LayoutInputs): LayoutState {
    val layoutState = requestLayout(layoutInputs)
    return checkNotNull(layoutState) { "We should always have a result for sync layout!" }
  }

  /** Initiates a layout with a new version number. */
  private fun requestLayout(layoutInputs: LayoutInputs): LayoutState? {
    layoutInputs.currentResolveResult ?: return null
    layoutInputs.constraints ?: return null

    val isSameResolveResult =
        (layoutInputs.currentResolveResult == layoutInputs.currentLayoutState?.resolveResult)
    val areSizeConstraintsCompatible =
        (layoutInputs.constraints == layoutInputs.currentLayoutState?.sizeConstraints)
    if (isSameResolveResult && areSizeConstraintsCompatible) {
      // If the resolve result and size constraints are the same as the committed layout state, we
      // can reuse the committed layout state.
      val reused = layoutInputs.currentLayoutState
      if (layoutInputs.shouldRebindReusedLayout && reused != null) {
        scheduleRebind(reused)
      }
      return reused
    }

    return layout(layoutInputs)
  }

  /** Performs a resolve future for the given component. */
  private fun resolve(resolveInputs: ResolveInputs, retryTimes: Int): ResolveResult? {
    val componentContext = createComponentContext(resolveInputs.treePropContainer)
    val initialStateScope = InitialStateScope.forResolve(resolveInputs.localTreeState)
    val future = LithoResolveTreeFuture(
        componentContext = componentContext,
        treeId = id,
        component = resolveInputs.rootComponent,
        treeState = resolveInputs.localTreeState,
        previousResult =
            resolveInputs.currentResolveResult?.takeIf { resolveInputs.matchesTreeProps(it) },
        version = resolveInputs.resolveVersion,
        useCancellableFutures = resolveInputs.renderMode.isAsync(),
    )

    val treeFutureResult =
        TreeFuture.trackRunAndCommit(
            future,
            resolveTreeFutures,
            resolveInputs.renderMode.toRenderSource(),
            resolveFutureLock,
            null,
            initialStateScope,
        ) { result ->
          commitResolveResult(result)
          committedResolveEffects.drain()
        }

    return if (treeFutureResult.result != null) {
      treeFutureResult.result
    } else {
      // To check if this is the latest resolve request because we don't want to leave render in
      // flight.
      val isLatestRequest: Boolean =
          synchronized(this) { (resolveInputs.resolveVersion == (nextResolveVersionCounter - 1)) }

      val isWaitingButInterrupted = (TreeFuture.FutureState.WAITING == treeFutureResult.state)
      return if (isWaitingButInterrupted && isLatestRequest && retryTimes > 0) {
        resolve(resolveInputs, retryTimes - 1)
      } else {
        null
      }
    }
  }

  /**
   * Commits the given resolve result if it is newer than the committed resolve result, and reports
   * it to the committed resolve effects under the same lock, so they see results in commit order.
   */
  @Synchronized
  private fun commitResolveResult(resolveResult: ResolveResult) {
    if (isReleased) {
      return
    }
    val committedResolveResult = currentResolveResult
    val outcome =
        when {
          committedResolveResult === resolveResult -> CommitOutcome.ALREADY_COMMITTED
          resolveResult.version < firstResolveVersionForTreeProps ||
              !matchesRequestedTreeProps(resolveResult) -> CommitOutcome.REJECTED
          committedResolveResult == null ||
              committedResolveResult.version < resolveResult.version -> CommitOutcome.COMMITTED
          else -> CommitOutcome.REJECTED
        }
    committedResolveEffects.report(
        resolveResult.outputs?.resolveEffects,
        resolveResult.discardCallbacks,
        resolveResult.outputs?.discardKeys,
        outcome,
        resolveResult.version,
        resolveTreeFutures,
        resolveFutureLock,
    )
    if (outcome == CommitOutcome.COMMITTED) {
      currentResolveResult = resolveResult
      treeState?.commitResolveState(
          resolveResult.treeState,
          trackForPromotion = true,
          resolveVersion = resolveResult.version,
      )
    }
  }

  /** Performs a layout future for the given resolve result. */
  private fun layout(layoutInputs: LayoutInputs): LayoutState? {
    val resolveResult = requireNotNull(layoutInputs.currentResolveResult)
    val constraints = requireNotNull(layoutInputs.constraints)
    val initialStateScope = InitialStateScope.forLayout(layoutInputs.localTreeState)
    val future = LithoLayoutTreeFuture(
        treeId = id,
        version = layoutInputs.layoutVersion,
        resolveResult = resolveResult,
        sizeConstraints = constraints,
        previousLayoutState = layoutInputs.currentLayoutState,
        treeState = layoutInputs.localTreeState,
        treePropsEpoch = layoutInputs.treePropsEpoch,
    )

    val treeFutureResult =
        TreeFuture.trackRunAndCommit(
            future,
            layoutTreeFutures,
            layoutInputs.renderMode.toRenderSource(),
            layoutFutureLock,
            null,
            initialStateScope,
        ) { layoutState ->
          layoutState.toRenderTree()

          val committed = commitLayoutState(layoutState)
          committedLayoutEffects.drain()
          if (committed) {
            scheduleRebind(layoutState)
          }
        }

    return treeFutureResult.result
  }

  private fun scheduleRebind(layoutState: LayoutState) {
    scheduleUnlessReleased {
      if (treePropsScheduling && currentLayoutState !== layoutState) {
        return@scheduleUnlessReleased
      }
      currentRebindRunnable?.let(uiThreadHandler::remove)
      val runnable = Runnable { rebind(layoutState) }
      currentRebindRunnable = runnable
      uiThreadHandler.post(runnable, TAG_STATE_UPDATE)
    }
  }

  /**
   * Commits the given layout state if it is newer than the committed layout state and if the
   * constraints are still compatible, and reports it to the committed layout effects under the same
   * lock.
   */
  @Synchronized
  private fun commitLayoutState(layoutState: LayoutState): Boolean {
    if (isReleased) {
      return false
    }
    val currentVersion = currentLayoutState?.version ?: com.facebook.rendercore.RenderState.UNSET
    val outcome =
        when {
          (layoutState.version > currentVersion) &&
              (layoutState.version >= firstLayoutVersionForTreeProps) &&
              (layoutState.sizeConstraints == sizeConstraints) &&
              (layoutState.resolveResult == currentResolveResult) -> CommitOutcome.COMMITTED
          currentLayoutState === layoutState -> CommitOutcome.ALREADY_COMMITTED
          else -> CommitOutcome.REJECTED
        }
    committedLayoutEffects.report(
        layoutState.resolveEffects,
        layoutState.discardCallbacks,
        layoutState.discardKeys,
        outcome,
        layoutState.version,
        layoutTreeFutures,
        layoutFutureLock,
    )
    if (outcome == CommitOutcome.COMMITTED) {
      currentLayoutState = layoutState
      treeState?.commitLayoutState(
          layoutState.treeState,
          trackForPromotion = true,
          resolveVersion = layoutState.resolveResult.version,
      )
      return true
    }
    return false
  }

  /** [source] over a copy of [destination], or [source] itself when the copy equals it. */
  private fun mergeTreePropContainersIfNeeded(
      destination: TreePropContainer?,
      source: TreePropContainer?,
  ): TreePropContainer {
    val treePropContainer = TreePropContainer.copy(destination) ?: TreePropContainer()
    if (source != null) {
      treePropContainer.putAll(source)
    }
    return if (source != null && treePropContainer == source) source else treePropContainer
  }

  override val uiTreeState: TreeState?
    @Synchronized get() = treeState

  override val isBoundToHost: Boolean
    @Synchronized get() = rootHost != null

  // region StateUpdater
  override var isFirstMount: Boolean
    get() = treeState?.mountInfo?.isFirstMount == true
    set(value) {
      treeState?.mountInfo?.isFirstMount = value
    }

  override fun updateStateSync(
      globalKey: GlobalKey,
      stateUpdate: StateContainer.StateUpdate,
      attribution: String?,
      isLayoutState: Boolean,
  ) {
    request(
        PendingStateUpdate(
            stateId = StateId.forSpec(id, globalKey),
            updater = stateUpdate,
            isLayoutState = isLayoutState,
            isAsync = false,
            attribution = attribution,
        ),
    )
  }

  override fun updateStateAsync(
      globalKey: GlobalKey,
      stateUpdate: StateContainer.StateUpdate,
      attribution: String?,
      isLayoutState: Boolean,
  ) {
    request(
        PendingStateUpdate(
            stateId = StateId.forSpec(id, globalKey),
            updater = stateUpdate,
            isLayoutState = isLayoutState,
            isAsync = true,
            attribution = attribution,
        ),
    )
  }

  override fun updateStateLazy(
      globalKey: GlobalKey,
      stateUpdate: StateContainer.StateUpdate,
      isLayoutState: Boolean,
  ) {
    request(
        PendingStateUpdate(
            stateId = StateId.forSpec(id, globalKey),
            updater = stateUpdate,
            isLayoutState = isLayoutState,
            isAsync = false,
            isLazy = true,
        ),
    )
  }

  override fun updateHookStateAsync(
      stateId: StateId,
      updateBlock: HookUpdater,
      attribution: String?,
      isLayoutState: Boolean,
  ) {
    request(
        PendingStateUpdate(
            stateId = stateId,
            updater = updateBlock,
            isLayoutState = isLayoutState,
            isAsync = true,
            attribution = attribution,
        ),
    )
  }

  override fun updateHookStateSync(
      stateId: StateId,
      updateBlock: HookUpdater,
      attribution: String?,
      isLayoutState: Boolean,
  ) {
    request(
        PendingStateUpdate(
            stateId = stateId,
            updater = updateBlock,
            isLayoutState = isLayoutState,
            isAsync = false,
            attribution = attribution,
        ),
    )
  }

  @Synchronized
  override fun applyLazyStateUpdatesForContainer(
      globalKey: GlobalKey,
      container: StateContainer,
      isLayoutState: Boolean,
  ): StateContainer {
    return treeState?.applyLazyStateUpdatesForContainer(
        StateId.forSpec(id, globalKey),
        container,
        isLayoutState,
    ) ?: container
  }

  @Synchronized
  override fun getCachedValue(
      cacheKey: HookGlobalKey,
      cachedValueInputs: Any,
      isLayoutState: Boolean,
  ): Any? {
    return treeState?.getCachedValue(cacheKey, cachedValueInputs, isLayoutState)
  }

  @Synchronized
  override fun putCachedValue(
      cacheKey: HookGlobalKey,
      cachedValueInputs: Any,
      cachedValue: Any?,
      isLayoutState: Boolean,
  ) {
    treeState?.putCachedValue(cacheKey, cachedValueInputs, cachedValue, isLayoutState)
  }

  override fun removePendingStateUpdate(key: GlobalKey, isLayoutState: Boolean) {
    throw UnsupportedOperationException(
        """
        |This API should not be invoked. Nested Litho Tree updates will
        |be cleared when nested layout state is committed.
        """
            .trimMargin(),
    )
  }

  override fun <T> canSkipStateUpdate(
      stateId: StateId,
      newValue: T?,
      isLayoutState: Boolean,
  ): Boolean {
    return treeState?.canSkipStateUpdate(stateId, newValue, isLayoutState) == true
  }

  override fun <T> canSkipStateUpdate(
      newValueFunction: (T) -> T,
      stateId: StateId,
      isLayoutState: Boolean,
  ): Boolean {
    return treeState?.canSkipStateUpdate(
        newValueFunction,
        stateId,
        isLayoutState,
    ) == true
  }

  override fun getEventTrigger(key: Any): EventTrigger<*>? {
    return treeState?.getEventTrigger(triggerKey = key)
  }

  override fun getEventTrigger(handle: Handle, id: Int): EventTrigger<*>? {
    return treeState?.getEventTrigger(handle = handle, methodId = id)
  }

  // endregion

  // region StateUpdateRequester
  override fun request(update: PendingStateUpdate) {
    if (currentLifecycle != LithoRendererLifecycle.STARTED) {
      // When the current view is out of the preparation range, we don't want to apply any state
      // updates.
      return
    }
    synchronized(this) { treeState?.enqueue(update) }

    if (update.isLazy) {
      // todo: figure out how to handle lazy updates properly
      return
    }

    if (synchronizer != null) {
      synchronizer.request(update.isAsync)
    } else {
      applyPendingUpdates(update.isAsync)
    }
  }

  // endregion

  // region ErrorComponentReceiver
  override fun onErrorComponent(component: Component?) {
    if (isReleased) {
      return
    }
    errorComponentRef.compareAndSet(null, component)
  }

  // endregion

  // region MountedViewReference
  override val mountedView: View?
    get() = rootHost

  // endregion

  /**
   * A runnable that executes the resolve operation on a background thread. This class encapsulates
   * the parameters needed for component resolution and delegates to the doResolve method when
   * executed.
   *
   * @param renderMode The mode that determines if the operation is synchronous or asynchronous
   */
  private inner class DoResolveRunnable(
      private val renderMode: RenderMode,
      private val atFront: Boolean = false,
  ) : ThreadTracingRunnable() {

    override fun tracedRun() {
      val result = requestResolve(captureResolveInputs(renderMode))
      if (result != null) {
        // Resolve operation may be interrupted by cancellation or errors.
        // Verify the result is valid before proceeding to the layout phase.
        layoutAsync(renderMode, atFront)
      }
    }
  }

  /**
   * A runnable that executes the layout operation on a background thread, using the latest resolve
   * result and size constraints.
   *
   * @param renderMode The mode that determines if the operation is synchronous or asynchronous
   */
  private inner class DoLayoutRunnable(
      private val renderMode: RenderMode,
  ) : ThreadTracingRunnable() {

    override fun tracedRun() {
      requestLayout(captureLayoutInputs(renderMode))
    }
  }

  /** Captures all inputs for Resolve. */
  private fun captureResolveInputs(
      renderMode: RenderMode,
      rootComponent: Component? = null,
      constraints: SizeConstraints? = null,
      treeProps: TreePropContainer? = null,
  ): ResolveInputs {
    return synchronized(this) {
      if (!isReleased) {
        rootComponent?.let { root = it }
        constraints?.let { sizeConstraints = it }
        updateTreeProps(treeProps)
      }
      ResolveInputs(
          resolveVersion = nextResolveVersionCounter++,
          layoutVersion = nextLayoutVersionCounter++,
          rootComponent = errorComponentRef.getAndSet(null) ?: rootComponent ?: root,
          constraints = constraints ?: sizeConstraints,
          localTreeState = TreeState(treeState),
          currentResolveResult = currentResolveResult,
          treePropContainer = effectiveRenderTreeProps ?: baseTreePropContainer,
          hasRenderTreeProps = effectiveRenderTreeProps != null,
          shouldRebindReusedLayout = treePropsScheduling,
          treePropsEpoch = firstLayoutVersionForTreeProps,
          renderMode = renderMode,
      )
    }
  }

  /** Captures all inputs for Layout. */
  private fun captureLayoutInputs(renderMode: RenderMode): LayoutInputs {
    return synchronized(this) {
      val resolveResult = currentResolveResult?.takeIf(::matchesRequestedTreeProps)
      val layoutState = currentLayoutState
      LayoutInputs(
          layoutVersion = nextLayoutVersionCounter++,
          currentResolveResult = resolveResult,
          currentLayoutState = layoutState,
          // Same resolve, new constraints: continue from the last committed layout, which holds
          // layout-scoped state created since the resolve snapshot was taken.
          localTreeState =
              if (layoutState != null && layoutState.resolveResult === resolveResult) {
                TreeState.forLayoutOnlyPass(layoutState.treeState, resolveResult?.treeState)
              } else {
                TreeState(resolveResult?.treeState)
              },
          constraints = sizeConstraints,
          treePropsEpoch = firstLayoutVersionForTreeProps,
          shouldRebindReusedLayout = treePropsScheduling,
          renderMode = renderMode,
      )
    }
  }

  /** Derive layout inputs from a resolve inputs. */
  private fun deriveFromResolveInputs(
      resolveInputs: ResolveInputs,
      resolveResult: ResolveResult,
  ): LayoutInputs {
    return synchronized(this) {
      LayoutInputs(
          layoutVersion = resolveInputs.layoutVersion,
          currentResolveResult = resolveResult,
          currentLayoutState = currentLayoutState,
          localTreeState = TreeState(resolveResult.treeState),
          constraints = resolveInputs.constraints ?: sizeConstraints,
          treePropsEpoch = resolveInputs.treePropsEpoch,
          shouldRebindReusedLayout = resolveInputs.shouldRebindReusedLayout,
          renderMode = resolveInputs.renderMode,
      )
    }
  }

  /** A class that captures all inputs for Resolve. */
  private class ResolveInputs(
      val resolveVersion: Int,
      val layoutVersion: Int,
      val rootComponent: Component,
      val constraints: SizeConstraints?,
      val localTreeState: TreeState,
      val currentResolveResult: ResolveResult?,
      val treePropContainer: TreePropContainer?,
      val hasRenderTreeProps: Boolean,
      val shouldRebindReusedLayout: Boolean,
      val treePropsEpoch: Int,
      val renderMode: RenderMode,
  ) {
    fun matchesTreeProps(result: ResolveResult): Boolean =
        !hasRenderTreeProps || treePropContainer == result.context.treePropContainer
  }

  /** A class that captures all inputs for Layout. */
  private class LayoutInputs(
      val layoutVersion: Int,
      val currentResolveResult: ResolveResult?,
      val currentLayoutState: LayoutState?,
      val localTreeState: TreeState,
      val constraints: SizeConstraints?,
      val treePropsEpoch: Int,
      val shouldRebindReusedLayout: Boolean,
      val renderMode: RenderMode,
  )

  companion object {
    private val uiThreadHandler: RunnableHandler = DefaultHandler(Looper.getMainLooper())

    // The max number of times we will retry a failed resolve request.
    private const val MAX_RESOLVE_TIMES: Int = 2

    private const val EMPTY_STRING: String = ""
    private const val ROOT_KEY: String = "TreeRoot"
    private const val TAG_STATE_UPDATE: String = "StateUpdate"
  }
}

@JvmInline
value class LithoRendererLifecycle(val value: Int) {
  companion object {
    val INITIALIZED: LithoRendererLifecycle = LithoRendererLifecycle(0)
    val STARTED: LithoRendererLifecycle = LithoRendererLifecycle(1)
    val PAUSED: LithoRendererLifecycle = LithoRendererLifecycle(2)
  }
}

fun interface UpdateSynchronizer {
  fun request(isAsync: Boolean)
}

/** A class that represents the trigger type of the render call. */
@JvmInline
value class RenderMode private constructor(val value: Int) {

  /** Returns true if the given source is an asynchronous operation. */
  fun isAsync(): Boolean {
    return this == SetRoot || this == SetConstraints || this == StateUpdate || this == Measure
  }

  fun toRenderSource(): Int {
    return when (this) {
      SetRootSync -> RenderSource.SET_ROOT_SYNC
      SetRoot -> RenderSource.SET_ROOT_ASYNC
      SetConstraintsSync -> RenderSource.SET_SIZE_SPEC_SYNC
      SetConstraints -> RenderSource.SET_SIZE_SPEC_ASYNC
      StateUpdateSync -> RenderSource.UPDATE_STATE_SYNC
      StateUpdate -> RenderSource.UPDATE_STATE_ASYNC
      MeasureSync -> RenderSource.MEASURE_SET_SIZE_SPEC
      Measure -> RenderSource.MEASURE_SET_SIZE_SPEC_ASYNC
      else -> throw IllegalArgumentException("Unknown render mode: $this")
    }
  }

  companion object {
    val SetRootSync: RenderMode = RenderMode(0)
    val SetRoot: RenderMode = RenderMode(1)
    val SetConstraintsSync: RenderMode = RenderMode(2)
    val SetConstraints: RenderMode = RenderMode(3)
    val StateUpdateSync: RenderMode = RenderMode(4)
    val StateUpdate: RenderMode = RenderMode(5)
    val MeasureSync: RenderMode = RenderMode(6)
    val Measure: RenderMode = RenderMode(7)
  }
}
