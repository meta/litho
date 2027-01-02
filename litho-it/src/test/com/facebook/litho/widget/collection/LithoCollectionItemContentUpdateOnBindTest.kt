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

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.Component
import com.facebook.litho.ComponentContext
import com.facebook.litho.ComponentScope
import com.facebook.litho.EmptyComponent
import com.facebook.litho.KComponent
import com.facebook.litho.LithoConfiguration
import com.facebook.litho.LithoRenderTreeView
import com.facebook.litho.Style
import com.facebook.litho.TreePropContainer
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.config.RunnableHandlerProvider
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.onCleanup
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.treePropOf
import com.facebook.litho.useEffect
import com.facebook.litho.widget.ComponentRenderInfo
import com.facebook.litho.widget.LinearLayoutInfo
import com.facebook.litho.widget.RenderInfo
import com.facebook.litho.widget.TreePropsWrappedRenderInfo
import com.facebook.rendercore.IntSize
import com.facebook.rendercore.RunnableHandler
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * What happens when a collection item whose component changed (a diff UPDATE) is bound again.
 *
 * Without [ComponentsConfiguration.useCommittedLayoutOnCollectionBind], [LithoCollectionItem]
 * resolves and lays out the new component synchronously inside onBindView (the main thread), even
 * though a layout for the previous component is committed at the same constraints and an async
 * render of the new one is already queued. With the flag, bind shows the committed layout and the
 * new component is rendered in the background.
 *
 * Async render work goes through a [FakeRunnableHandler] that only runs when drained, so
 * "synchronous" means the component's render() ran inside the onBindView call itself.
 */
@RunWith(LithoTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class LithoCollectionItemContentUpdateOnBindTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  private val handler = FakeRunnableHandler()
  private val handlerProvider =
      object : RunnableHandlerProvider {
        override fun getRunnableHandler(): RunnableHandler = handler
      }
  private val counter = RenderCounter()
  private val layoutInfo by lazy {
    LinearLayoutInfo(LinearLayoutManager(lithoTestRule.context.androidContext))
  }

  @After
  fun tearDown() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = false
  }

  @Test
  fun `bind without a content change reuses the prepared layout`() {
    val item = createItem(CountingRow(LABEL_A, HEIGHT_A, counter))
    val scope = createScope(item)
    item.prepareAsync(childConstraints(scope, item))
    handler.drain()

    val view = newView()
    with(item) { scope.onBindView(view) }

    assertThat(counter.countFor(LABEL_A)).isEqualTo(1)
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_A)
  }

  @Test
  fun `null item override with global false renders a content-only update synchronously`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = false
    val (item, scope, view) = boundItemShowingA()
    updateToB(item, scope)

    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(view) } }

    assertThat(bRendersDuringBind)
        .describedAs(
            "the issue: B is resolved and laid out inside onBindView even though A's layout is " +
                "committed at the same constraints and B is already queued",
        )
        .isEqualTo(1)
  }

  @Test
  fun `null item override with global true keeps the committed layout and renders in the background`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, scope, view) = boundItemShowingA()
    updateToB(item, scope)

    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(view) } }

    assertThat(bRendersDuringBind).describedAs("B must not render inside onBindView").isEqualTo(0)
    assertThat(view.layoutState?.height)
        .describedAs("A is shown until B commits")
        .isEqualTo(HEIGHT_A)
    drainAndIdle()
    assertShowsB(item, view)
  }

  @Test
  fun `item override true with global false keeps the committed layout on a content-only update`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = false
    val (item, scope, view) = boundItemShowingA(useCommittedLayoutOnBind = true)
    updateToB(item, scope)

    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(view) } }

    assertThat(bRendersDuringBind).describedAs("B must not render inside onBindView").isEqualTo(0)
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_A)
    drainAndIdle()
    assertShowsB(item, view)
  }

  @Test
  fun `item override false with global true renders a content-only update synchronously`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, scope, view) = boundItemShowingA(useCommittedLayoutOnBind = false)
    updateToB(item, scope)

    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(view) } }

    assertThat(bRendersDuringBind).isEqualTo(1)
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_B)
    drainAndIdle()
    assertShowsB(item, view)
  }

  @Test
  fun `bind to a new view after a content-only update keeps the committed layout`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, scope, oldView) = boundItemShowingA()
    item.onViewRecycled(oldView)
    updateToB(item, scope)

    val newView = newView()
    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(newView) } }

    assertThat(bRendersDuringBind).describedAs("B must not render inside onBindView").isEqualTo(0)
    assertThat(newView.layoutState?.height)
        .describedAs("A is shown until B commits")
        .isEqualTo(HEIGHT_A)
    drainAndIdle()
    assertShowsB(item, newView)
  }

  @Test
  fun `bind after an update that was never prepared renders the new component in the background`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, scope, view) = boundItemShowingA()
    // No prepareAsync: e.g. the item is out of the prepared range, or the changeset swapped the
    // component before the range was recomputed. Bind itself must queue B.
    item.renderInfo = renderInfoOf(CountingRow(LABEL_B, HEIGHT_B, counter))

    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(view) } }

    assertThat(bRendersDuringBind).isEqualTo(0)
    assertThat(handler.pendingCount).describedAs("bind must queue B itself").isGreaterThan(0)
    drainAndIdle()
    assertShowsB(item, view)
  }

  @Test
  fun `bind re-renders the new component when its queued render never committed`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, scope, view) = boundItemShowingA()
    // The renderer has B as its requested root, but the queued work never commits (e.g. an
    // interrupted resolve). A is still the committed layout and nothing is queued.
    updateToB(item, scope)
    handler.dropAll()

    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(view) } }

    assertThat(bRendersDuringBind).isEqualTo(0)
    drainAndIdle()
    assertThat(view.layoutState?.height)
        .describedAs("the row is stuck on A: bind showed A and queued nothing for B")
        .isEqualTo(HEIGHT_B)
    assertShowsB(item, view)
  }

  @Test
  fun `bind with different constraints than the committed layout renders synchronously`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, _, view) = boundItemShowingA()
    item.renderInfo = renderInfoOf(CountingRow(LABEL_B, HEIGHT_B, counter))
    val narrowerScope = createScope(item, collectionWidth = NARROW_WIDTH)

    val bRendersDuringBind = rendersOfBDuring { with(item) { narrowerScope.onBindView(view) } }

    assertThat(bRendersDuringBind).isEqualTo(1)
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_B)
  }

  @Test
  fun `bind to a second view during a change animation renders synchronously`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, scope, _) = boundItemShowingA()
    updateToB(item, scope)

    // The first view is still the item's bound view, as when RecyclerView cross-fades to a new one.
    val secondView = newView()
    val bRendersDuringBind = rendersOfBDuring { with(item) { scope.onBindView(secondView) } }

    assertThat(bRendersDuringBind).isEqualTo(1)
    assertThat(secondView.layoutState?.height).isEqualTo(HEIGHT_B)
  }

  @Test
  fun `bind in a dynamically sized collection renders synchronously`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val (item, scope, view) = boundItemShowingA()
    updateToB(item, scope)
    val dynamicScope = createScope(item, crossAxisWrapMode = CrossAxisWrapMode.Dynamic)

    val bRendersDuringBind = rendersOfBDuring { with(item) { dynamicScope.onBindView(view) } }

    assertThat(bRendersDuringBind).isEqualTo(1)
  }

  @Test
  fun `bound rows render first only when the collection owns the handler`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    for (prioritizeBoundRows in listOf(true, false)) {
      handler.dropAll()
      val (item, scope, view) = boundItemShowingA(prioritizeBoundRows = prioritizeBoundRows)
      val other = createItem(CountingRow("other-$prioritizeBoundRows", HEIGHT_A, counter))
      other.prepareAsync(childConstraints(scope, other))
      item.renderInfo = renderInfoOf(CountingRow(LABEL_B, HEIGHT_B, counter))
      val bRendersBefore = counter.countFor(LABEL_B)
      with(item) { scope.onBindView(view) }

      handler.runOne()

      val bRendered = counter.countFor(LABEL_B) - bRendersBefore
      if (prioritizeBoundRows) {
        assertThat(bRendered).describedAs("B's resolve runs before other queued work").isEqualTo(1)
        handler.runOne()
        ShadowLooper.idleMainLooper()
        assertThat(view.layoutState?.height)
            .describedAs("B's layout also runs before other queued work")
            .isEqualTo(HEIGHT_B)
      } else {
        assertThat(bRendered)
            .describedAs("on a shared handler B waits behind earlier work")
            .isEqualTo(0)
      }
      handler.drain()
      counter.reset(LABEL_B)
    }
  }

  @Test
  fun `bind after recycle keeps the effects whose deps didn't change while the row updates`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val log = mutableListOf<String>()
    val (item, scope, oldView) = boundItemShowingA(effectLog = log)
    item.onViewRecycled(oldView)
    item.renderInfo = renderInfoOf(CountingRow(LABEL_B, HEIGHT_B, counter, log))
    item.prepareAsync(childConstraints(scope, item))

    val newView = newView()
    with(item) { scope.onBindView(newView) }
    drainAndIdle()

    assertThat(newView.layoutState?.height).isEqualTo(HEIGHT_B)
    // A recycled view doesn't detach the row's effects, and B's effect has A's deps.
    assertThat(log).containsExactly("attach:A")
  }

  @Test
  fun `bind after a rolled-back change keeps the effects attached`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val log = mutableListOf<String>()
    val (item, scope, oldView) = boundItemShowingA(effectLog = log)
    item.onViewRecycled(oldView)
    item.renderInfo = renderInfoOf(CountingRow(LABEL_B, HEIGHT_B, counter, log))
    item.prepareAsync(childConstraints(scope, item))
    val newView = newView()
    // Scrolls back in: shows A's layout while B is queued.
    with(item) { scope.onBindView(newView) }

    // Rolled back to A before the background work runs, then rebound for the update.
    item.renderInfo = renderInfoOf(CountingRow(LABEL_A, HEIGHT_A, counter, log))
    item.prepareAsync(childConstraints(scope, item))
    with(item) { scope.onBindView(newView) }
    drainAndIdle()

    assertThat(newView.layoutState?.height).isEqualTo(HEIGHT_A)
    assertThat(log)
        .describedAs("A is on screen and its effect never left")
        .containsExactly("attach:A")
  }

  @Test
  fun `bind after recycle keeps the effects of an unchanged row`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val log = mutableListOf<String>()
    val (item, scope, oldView) = boundItemShowingA(effectLog = log)
    item.onViewRecycled(oldView)

    val newView = newView()
    with(item) { scope.onBindView(newView) }
    drainAndIdle()

    assertThat(newView.layoutState?.height).isEqualTo(HEIGHT_A)
    assertThat(log).containsExactly("attach:A")
  }

  @Test
  fun `a range pass cleans up the effects of a recycled row outside the range`() {
    val log = mutableListOf<String>()
    val (item, scope, view) = boundItemShowingA(effectLog = log)
    // scenario: the row is outside the prepared range while its view is still bound, e.g. kept in
    // RecyclerView's view cache.
    with(item) { scope.unprepare() }
    assertThat(log).describedAs("the view is still bound").containsExactly("attach:A")

    // scenario: its view is recycled, then the next range pass finds it outside the range.
    item.onViewRecycled(view)
    assertThat(log).describedAs("recycling keeps the effects").containsExactly("attach:A")
    with(item) { scope.unprepare() }

    assertThat(log).containsExactly("attach:A", "detach:A")
  }

  @Test
  fun `binding a recycled row that became empty cleans up its effects`() {
    val log = mutableListOf<String>()
    val (item, scope, oldView) = boundItemShowingA(effectLog = log)
    item.onViewRecycled(oldView)
    // scenario: the row is emptied, then bound before any render of the new component runs.
    item.renderInfo = renderInfoOf(EmptyComponent())

    with(item) { scope.onBindView(newView()) }

    assertThat(log).containsExactly("attach:A", "detach:A")
  }

  @Test
  fun `bind with no committed layout renders synchronously`() {
    ComponentsConfiguration.useCommittedLayoutOnCollectionBind = true
    val item = createItem(CountingRow(LABEL_A, HEIGHT_A, counter))
    val scope = createScope(item)
    val view = newView()

    with(item) { scope.onBindView(view) }

    assertThat(counter.countFor(LABEL_A)).isEqualTo(1)
    assertThat(handler.pendingCount).isEqualTo(0)
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_A)
  }

  @Test
  fun `a nested list shown before its effects run keeps working once they run`() {
    // scenario: the row is prepared with a nested horizontal list, then changes before it is bound.
    // Bind shows the prepared layout without its effects, so the nested list's RecyclerView takes
    // its adapter before the nested list's layout effects run for the first time.
    val item = createItem(RowWithNestedList(label = LABEL_A), useCommittedLayoutOnBind = true)
    val scope = createScope(item)
    item.prepareAsync(childConstraints(scope, item))
    handler.drain()
    item.renderInfo = renderInfoOf(RowWithNestedList(label = LABEL_B))
    val view = newView()
    with(item) { scope.onBindView(view) }
    layOut(view)
    val nestedList = recyclerViews(view).single()
    assertThat(nestedList.adapter).describedAs("the nested list is attached").isNotNull()

    // expectation: the new layout commits and its effects run with the nested list still attached.
    drainAndIdle()
    layOut(view)

    assertThat(recyclerViews(view).single().adapter?.itemCount)
        .describedAs("the nested list shows its items")
        .isEqualTo(NESTED_ITEM_INDEXES.size)
  }

  @Test
  fun `ordinary RenderInfo wrapper does not override row TreeProps`() {
    val row = TreePropSizedRow()
    val item = createItem(row)
    item.renderInfo = TreePropsWrappedRenderInfo(renderInfoOf(row), rowProps(HEIGHT_B))

    val size = IntArray(2)
    item.measure(childConstraints(createScope(item), item), size)

    assertThat(size[1]).isEqualTo(HEIGHT_A)
  }

  @Test
  fun `measure uses TreeProps from the same RenderInfo as the component`() {
    val row = TreePropSizedRow()
    val item = createItem(row)
    val nextInfo = childGroupRowInfo(renderInfoOf(TreePropSizedRow()), HEIGHT_B)
    val oldInfo =
        object : RenderInfo by renderInfoOf(row) {
          override val component: Component
            get() {
              item.renderInfo = nextInfo
              return row
            }
        }
    item.renderInfo = childGroupRowInfo(oldInfo, HEIGHT_A)
    val constraints = childConstraints(createScope(item), item)
    val size = IntArray(2)

    item.measure(constraints, size)
    assertThat(size[1]).isEqualTo(HEIGHT_A)
    assertThat(item.renderInfo).isSameAs(nextInfo)

    item.measure(constraints, size)
    assertThat(size[1]).isEqualTo(HEIGHT_B)
  }

  @Test
  fun `bind keeps the row snapshot when RenderInfo changes during constraint calculation`() {
    val row = TreePropSizedRow()
    val item = createItem(row, useCommittedLayoutOnBind = false)
    val oldInfo = childGroupRowInfo(renderInfoOf(row), HEIGHT_A)
    val nextInfo = childGroupRowInfo(renderInfoOf(TreePropSizedRow()), HEIGHT_B)
    item.renderInfo = oldInfo
    val updatingLayoutInfo =
        object : LinearLayoutInfo(LinearLayoutManager(lithoTestRule.context.androidContext)) {
          override fun getChildWidthSpec(widthSpec: Int, renderInfo: RenderInfo): Int {
            assertThat(renderInfo).isSameAs(oldInfo)
            item.renderInfo = nextInfo
            return super.getChildWidthSpec(widthSpec, renderInfo)
          }

          override fun getChildHeightSpec(heightSpec: Int, renderInfo: RenderInfo): Int {
            assertThat(renderInfo).isSameAs(oldInfo)
            return super.getChildHeightSpec(heightSpec, renderInfo)
          }
        }
    val scope = createScope(item, layoutInfo = updatingLayoutInfo)
    val view = newView()

    with(item) { scope.onBindView(view) }

    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_A)
    assertThat(item.renderInfo).isSameAs(nextInfo)
  }

  @Test
  fun `a grouped row without a registry owns its input and clears it when unwrapped`() {
    val row = TreePropSizedRow()
    val item = createItem(row, useCommittedLayoutOnBind = true)
    val baseInfo = renderInfoOf(row)
    val props = rowProps(HEIGHT_B).copyAsRowTreeProps()
    item.renderInfo = TreePropsWrappedRenderInfo(baseInfo, props, fromChildGroup = true)
    val scope = createScope(item)
    val view = newView()
    with(item) { scope.onBindView(view) }
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_B)

    props.put(rowHeight, HEIGHT_A)
    with(item) { scope.onBindView(view) }
    assertThat(handler.pendingCount).isEqualTo(0)
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_B)

    item.renderInfo = baseInfo
    item.prepareAsync(childConstraints(scope, item))
    assertThat(handler.pendingCount).isGreaterThan(0)
    drainAndIdle()
    with(item) { scope.onBindView(view) }
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_A)
  }

  @Test
  fun `prepare again for changed child-group TreeProps at equal constraints`() {
    val row = TreePropSizedRow()
    val item = createItem(row)
    val constraints = childConstraints(createScope(item), item)
    item.renderInfo = childGroupRowInfo(renderInfoOf(row), HEIGHT_A)
    item.prepareAsync(constraints)
    handler.drain()
    assertThat(item.size.height).isEqualTo(HEIGHT_A)

    item.renderInfo = childGroupRowInfo(renderInfoOf(row), HEIGHT_B)
    item.prepareAsync(constraints)
    handler.drain()

    assertThat(item.size.height).isEqualTo(HEIGHT_B)
  }

  /** Item prepared in the background with component A and bound to a view that shows A. */
  private fun boundItemShowingA(
      prioritizeBoundRows: Boolean = false,
      effectLog: MutableList<String>? = null,
      useCommittedLayoutOnBind: Boolean? = null,
  ): Triple<LithoCollectionItem, CollectionLayoutScope, LithoRenderTreeView> {
    val item = createItem(
        CountingRow(LABEL_A, HEIGHT_A, counter, effectLog),
        prioritizeBoundRows = prioritizeBoundRows,
        useCommittedLayoutOnBind = useCommittedLayoutOnBind,
    )
    val scope = createScope(item)
    val view = newView()
    item.prepareAsync(childConstraints(scope, item))
    handler.drain()
    with(item) { scope.onBindView(view) }
    assertThat(view.layoutState?.height).isEqualTo(HEIGHT_A)
    return Triple(item, scope, view)
  }

  /** A diff UPDATE: same item, new non-equivalent component, range re-prepare queues it. */
  private fun updateToB(item: LithoCollectionItem, scope: CollectionLayoutScope) {
    item.renderInfo = renderInfoOf(CountingRow(LABEL_B, HEIGHT_B, counter))
    item.prepareAsync(childConstraints(scope, item))
    assertThat(handler.pendingCount).describedAs("B must be queued before bind").isGreaterThan(0)
  }

  private fun rendersOfBDuring(block: () -> Unit): Int {
    val before = counter.countFor(LABEL_B)
    block()
    return counter.countFor(LABEL_B) - before
  }

  private fun drainAndIdle() {
    handler.drain()
    ShadowLooper.idleMainLooper()
  }

  private fun assertShowsB(item: LithoCollectionItem, view: LithoRenderTreeView) {
    assertThat(counter.countFor(LABEL_B)).describedAs("B renders exactly once").isEqualTo(1)
    assertThat(item.size.height).describedAs("committed layout is B").isEqualTo(HEIGHT_B)
    assertThat(view.layoutState?.height).describedAs("view shows B").isEqualTo(HEIGHT_B)
  }

  private fun createItem(
      component: Component,
      prioritizeBoundRows: Boolean = false,
      useCommittedLayoutOnBind: Boolean? = null,
  ): LithoCollectionItem = LithoCollectionItem(
      ComponentContext(
          lithoTestRule.context.androidContext,
          LithoConfiguration(
              lithoTestRule.context.androidContext,
              ComponentsConfiguration.defaultInstance.copy(enableTreePropsRenderScheduling = true),
          ),
      ),
      renderInfo = renderInfoOf(component),
      runnableHandlerProvider = handlerProvider,
      prioritizeBoundRows = prioritizeBoundRows,
      useCommittedLayoutOnBind = useCommittedLayoutOnBind,
  )

  private fun createScope(
      item: LithoCollectionItem,
      collectionWidth: Int = COLLECTION_WIDTH,
      crossAxisWrapMode: CrossAxisWrapMode = CrossAxisWrapMode.NoWrap,
      layoutInfo: LinearLayoutInfo = this.layoutInfo,
  ): CollectionLayoutScope = CollectionLayoutScope(
      layoutInfo = layoutInfo,
      collectionConstraints = SizeConstraints.exact(collectionWidth, COLLECTION_HEIGHT),
      collectionSize = IntSize(collectionWidth, COLLECTION_HEIGHT),
      collectionItems = listOf(item),
      isVertical = true,
      wrapInMainAxis = false,
      crossAxisWrapMode = crossAxisWrapMode,
      firstVisiblePosition = 0,
      lastVisiblePosition = 0,
  )

  private fun childConstraints(
      scope: CollectionLayoutScope,
      item: LithoCollectionItem,
  ): SizeConstraints = with(scope) { getChildSizeConstraints(item) }

  private fun renderInfoOf(component: Component) =
      ComponentRenderInfo.create().component(component).build()

  private fun childGroupRowInfo(info: RenderInfo, height: Int): RenderInfo =
      TreePropsWrappedRenderInfo(info, rowProps(height), fromChildGroup = true)

  private fun rowProps(height: Int): TreePropContainer =
      TreePropContainer().apply { put(rowHeight, height) }

  private class TreePropSizedRow : KComponent() {
    override fun ComponentScope.render(): Component =
        Column(style = Style.height(rowHeight.value.px))
  }

  private fun newView() = LithoRenderTreeView(lithoTestRule.context.androidContext)

  /** Lays [view] out in an activity window, which mounts what its layout state holds. */
  private fun layOut(view: LithoRenderTreeView) {
    if (view.parent == null) {
      Robolectric.buildActivity(Activity::class.java)
          .setup()
          .get()
          .setContentView(view, ViewGroup.LayoutParams(COLLECTION_WIDTH, NESTED_ROW_HEIGHT))
    }
    view.measure(
        View.MeasureSpec.makeMeasureSpec(COLLECTION_WIDTH, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(NESTED_ROW_HEIGHT, View.MeasureSpec.EXACTLY),
    )
    view.layout(0, 0, COLLECTION_WIDTH, NESTED_ROW_HEIGHT)
    ShadowLooper.idleMainLooper()
  }

  private fun recyclerViews(root: View): List<RecyclerView> {
    val found = mutableListOf<RecyclerView>()
    val queue = ArrayDeque<View>().apply { add(root) }
    while (queue.isNotEmpty()) {
      val view = queue.removeFirst()
      if (view is RecyclerView) {
        found += view
      }
      if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
          queue.add(view.getChildAt(i))
        }
      }
    }
    return found
  }

  private class RenderCounter {
    private val counts = mutableMapOf<String, Int>()

    fun increment(label: String) {
      counts[label] = countFor(label) + 1
    }

    fun countFor(label: String): Int = counts[label] ?: 0

    fun reset(label: String) {
      counts.remove(label)
    }
  }

  private class CountingRow(
      private val label: String,
      private val heightPx: Int,
      private val counter: RenderCounter,
      private val effectLog: MutableList<String>? = null,
  ) : KComponent() {
    override fun ComponentScope.render(): Component {
      counter.increment(label)
      if (effectLog != null) {
        useEffect(Unit) {
          effectLog.add("attach:$label")
          onCleanup { effectLog.add("detach:$label") }
        }
      }
      return Column(style = Style.height(heightPx.px))
    }
  }

  private class RowWithNestedList(private val label: String) : KComponent() {
    override fun ComponentScope.render(): Component = LazyList(
        orientation = RecyclerView.HORIZONTAL,
        infraOverride = CollectionInfraOverride.FORCE_NEW,
        style = Style.width(COLLECTION_WIDTH.px).height(NESTED_ROW_HEIGHT.px),
    ) {
      children(items = NESTED_ITEM_INDEXES, id = { index -> "nested_$index" }) { index ->
        NestedItem(label = "$label-$index")
      }
    }
  }

  private class NestedItem(private val label: String) : KComponent() {
    override fun ComponentScope.render(): Component = Column(
        style = Style.width(NESTED_ITEM_WIDTH.px).height((NESTED_ROW_HEIGHT - label.length).px),
    )
  }

  private class FakeRunnableHandler : RunnableHandler {
    private val queue = ArrayDeque<Runnable>()

    val pendingCount: Int
      get() = queue.size

    override fun isTracing(): Boolean = false

    override fun post(runnable: Runnable, tag: String) {
      queue.addLast(runnable)
    }

    override fun postAtFront(runnable: Runnable, tag: String) {
      queue.addFirst(runnable)
    }

    override fun remove(runnable: Runnable) {
      queue.removeAll { it === runnable }
    }

    fun dropAll() {
      queue.clear()
    }

    fun runOne() {
      queue.removeFirstOrNull()?.run()
    }

    fun drain() {
      var iterations = 0
      while (queue.isNotEmpty()) {
        check(iterations++ < MAX_DRAIN_ITERATIONS) { "FakeRunnableHandler did not settle" }
        queue.removeFirst().run()
      }
    }
  }

  private companion object {
    val rowHeight = treePropOf { HEIGHT_A }
    const val LABEL_A = "A"
    const val LABEL_B = "B"
    const val HEIGHT_A = 50
    const val HEIGHT_B = 70
    const val COLLECTION_WIDTH = 400
    const val NARROW_WIDTH = 300
    const val COLLECTION_HEIGHT = 800
    const val MAX_DRAIN_ITERATIONS = 100
    const val NESTED_ROW_HEIGHT = 100
    const val NESTED_ITEM_WIDTH = 100
    val NESTED_ITEM_INDEXES = (0 until 10).toList()
  }
}
