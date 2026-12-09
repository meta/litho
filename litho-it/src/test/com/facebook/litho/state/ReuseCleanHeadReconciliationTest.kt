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

package com.facebook.litho.state

import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.KStateContainer
import com.facebook.litho.RenderResult
import com.facebook.litho.State
import com.facebook.litho.TreePropContainer
import com.facebook.litho.TreePropProvider
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.onCleanup
import com.facebook.litho.stateupdates.DismissibleContent
import com.facebook.litho.stateupdates.DismissibleContentSpec
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.exactly
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.treePropOf
import com.facebook.litho.useEffect
import com.facebook.litho.useState
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class ReuseCleanHeadReconciliationTest {

  @get:Rule val lithoTestRule = LithoTestRule()

  @Test fun `rebuilt root preserves state forwarding`() = assertRootStateForwarding()

  @Test fun `fresh root TreeProps reach dirty child`() = assertFreshTreeProps(nested = false)

  @Test fun `fresh nonroot TreeProps reach dirty child`() = assertFreshTreeProps(nested = true)

  @Test fun `root willRender selects fallback`() = assertWillRenderFallback(nested = false)

  @Test fun `nonroot willRender selects fallback`() = assertWillRenderFallback(nested = true)

  @Test
  fun `willRender selects fallback when a Spec child's state hides it`() =
      assertSpecChildWillRenderFallback(reuse = true)

  @Test
  fun `willRender Spec child reuse disabled control`() =
      assertSpecChildWillRenderFallback(reuse = false)

  @Test fun `both dirty scopes keep parent update`() = assertBothDirtyScopes()

  @Test fun `root forwarding reuse disabled control`() = assertRootStateForwarding(reuse = false)

  @Test
  fun `disabled reuse renders clean root heads even with retained metadata`() {
    for (retainMetadata in listOf(false, true)) {
      assertDisabledCleanHeadReuse(nested = false, retainMetadata = retainMetadata)
    }
  }

  @Test
  fun `disabled reuse renders clean nonroot heads even with retained metadata`() {
    for (retainMetadata in listOf(false, true)) {
      assertDisabledCleanHeadReuse(nested = true, retainMetadata = retainMetadata)
    }
  }

  private fun assertDisabledCleanHeadReuse(nested: Boolean, retainMetadata: Boolean) {
    lateinit var label: State<String>
    val parentRenders = AtomicInteger()
    val childRenders = AtomicInteger()
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        childRenders.incrementAndGet()
        label = useState { "before" }
        return Text(label.value)
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        parentRenders.incrementAndGet()
        return Child()
      }
    }
    val view = render(Parent(), nested = nested, reuse = false)
    val root = checkNotNull(checkNotNull(view.committedLayoutState).resolveResult.node)
    val node = if (nested) root.getChildAt(0) else root
    val head = node.scopedComponentInfos.last()
    assertThat(head.renderResult).isNull()
    assertThat(head.stateReads).isNotNull()
    if (retainMetadata) {
      head.renderResult = RenderResult(Child())
    }
    lithoTestRule.act(view) { label.update("after") }
    assertThat(view.findViewWithTextOrNull("after")).isNotNull()
    assertThat(parentRenders.get()).isEqualTo(2)
    assertThat(childRenders.get()).isEqualTo(2)
    view.release()
  }

  @Test
  fun `TreeProps reuse disabled keeps existing reconciliation`() {
    for (nested in listOf(true, false)) assertFreshTreeProps(nested, reuse = false)
  }

  @Test
  fun `willRender reuse disabled controls`() {
    for (nested in listOf(true, false)) assertWillRenderFallback(nested, reuse = false)
  }

  @Test fun `dual dirty reuse disabled control`() = assertBothDirtyScopes(reuse = false)

  @Test fun `retained root keeps scoped TreeProp override`() = assertScopedOverride(nested = false)

  @Test
  fun `retained nonroot keeps scoped TreeProp override`() = assertScopedOverride(nested = true)

  @Test fun `clean root mount effects live until removal`() = assertRetainedEffects(nested = false)

  @Test
  fun `clean nonroot mount effects live until removal`() = assertRetainedEffects(nested = true)

  private fun render(
      component: Component,
      nested: Boolean = false,
      reuse: Boolean = true,
  ): TestLithoView {
    val tree =
        ComponentTree.create(lithoTestRule.context)
            .componentsConfiguration(
                ComponentsConfiguration.defaultInstance.copy(
                    reuseCleanHeadComponents = reuse,
                ),
            )
            .build()
    return lithoTestRule.render(componentTree = tree, widthPx = 100, heightPx = 100) {
      wrap(component, nested)
    }
  }

  private fun wrap(component: Component, nested: Boolean): Component =
      if (nested) Column { child(component) } else component

  private fun assertRootStateForwarding(reuse: Boolean = true) {
    lateinit var label: State<String>
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "before" }
        return Text(label.value)
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component = Child()
    }
    val view = render(Parent(), reuse = reuse)
    val before = checkNotNull(view.committedLayoutState).resolveResult.node!!
    val oldHead = before.scopedComponentInfos.last()
    assertThat(before.isDuplicateParentStateEnabled).isTrue()
    lithoTestRule.act(view) { label.update("after") }
    val after = checkNotNull(view.committedLayoutState).resolveResult.node!!
    assertThat(view.findViewWithTextOrNull("after")).isNotNull()
    assertThat(after.isDuplicateParentStateEnabled).isTrue()
    assertThat(after.headComponent.instanceId)
        .isEqualTo(checkNotNull(view.componentTree.root).instanceId)
    assertThat(after.headComponentContext.componentScope).isSameAs(after.headComponent)
    assertThat(after.scopedComponentInfos.last()).isNotSameAs(oldHead)
    assertThat(before.scopedComponentInfos.last()).isSameAs(oldHead)
    assertThat(oldHead.context.componentScope).isSameAs(oldHead.component)
    view.release()
  }

  private fun assertFreshTreeProps(nested: Boolean, reuse: Boolean = true) {
    val theme = treePropOf { "none" }
    lateinit var label: State<String>
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "before" }
        return Text("${theme.value}:${label.value}")
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component = Child()
    }
    val view = render(Parent(), nested, reuse)
    val oldProps = TreePropContainer().apply { put(theme, "old") }
    val newProps = TreePropContainer().apply { put(theme, "new") }
    lithoTestRule.act(view) {
      view.componentTree.setRootAndSizeSpecSync(
          wrap(Parent(), nested),
          exactly(100),
          exactly(100),
          null,
          oldProps,
      )
      view.measure().layout()
    }
    assertThat(view.findViewWithTextOrNull("old:before")).isNotNull()
    lithoTestRule.act(view) {
      label.update("after")
      view.componentTree.setRootAndSizeSpecSync(
          wrap(Parent(), nested),
          exactly(100),
          exactly(100),
          null,
          newProps,
      )
      view.measure().layout()
    }
    val expectedTheme = if (nested && !reuse) "old" else "new"
    assertThat(view.findViewWithTextOrNull("$expectedTheme:after")).isNotNull()
    view.release()
  }

  private fun assertWillRenderFallback(nested: Boolean, reuse: Boolean = true) {
    lateinit var shown: State<Boolean>
    class Child : KComponent() {
      override fun ComponentScope.render(): Component? {
        shown = useState { true }
        return if (shown.value) Text("child") else null
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        val candidate = Child()
        return if (Component.willRender(context, candidate)) candidate else Text("fallback")
      }
    }
    val view = render(Parent(), nested, reuse)
    assertThat(view.findViewWithTextOrNull("child")).isNotNull()
    lithoTestRule.act(view) { shown.update(false) }
    assertThat(view.findViewWithTextOrNull("fallback")).isNotNull()
    assertThat(view.findViewWithTextOrNull("child")).isNull()
    view.release()
  }

  // A Spec child's @State reads aren't charged to the parent that asked whether it renders.
  private fun assertSpecChildWillRenderFallback(reuse: Boolean) {
    for (nested in listOf(true, false)) {
      val caller = DismissibleContentSpec.Caller()
      class Parent : KComponent() {
        override fun ComponentScope.render(): Component {
          val candidate = DismissibleContent.create(context).caller(caller).build()
          return if (Component.willRender(context, candidate)) candidate else Text("fallback")
        }
      }
      val view = render(Parent(), nested, reuse)
      assertThat(view.findViewWithTextOrNull("content")).isNotNull()
      lithoTestRule.act(view) { caller.dismiss() }
      assertThat(view.findViewWithTextOrNull("fallback")).describedAs("nested=$nested").isNotNull()
      view.release()
    }
  }

  private fun assertBothDirtyScopes(reuse: Boolean = true) {
    lateinit var childLabel: State<String>
    lateinit var parentLabel: State<String>
    val renders = AtomicInteger()
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        childLabel = useState { "before" }
        return Text(childLabel.value)
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        renders.incrementAndGet()
        parentLabel = useState { "before" }
        return if (parentLabel.value == "before") Child() else Text(parentLabel.value)
      }
    }
    val view = render(Parent(), reuse = reuse)
    lithoTestRule.act(view) {
      childLabel.update("child-after")
      parentLabel.update("parent-after")
    }
    assertThat(view.findViewWithTextOrNull("parent-after")).isNotNull()
    assertThat(renders.get()).isEqualTo(2)
    view.release()
  }

  private fun assertScopedOverride(nested: Boolean) {
    val theme = treePropOf { "none" }
    val ambient = treePropOf { "ambient" }
    lateinit var label: State<String>
    val renders = AtomicInteger()
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "before" }
        return Text("${theme.value}:${ambient.value}:${label.value}")
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        renders.incrementAndGet()
        return TreePropProvider(theme to "scoped") { Child() }
      }
    }
    val oldProps =
        TreePropContainer().apply {
          put(theme, "external")
          put(ambient, "old")
        }
    val newProps =
        TreePropContainer().apply {
          put(theme, "external")
          put(ambient, "new")
        }
    val view = render(Parent(), nested = nested)
    lithoTestRule.act(view) {
      view.componentTree.setRootAndSizeSpecSync(
          wrap(Parent(), nested),
          exactly(100),
          exactly(100),
          null,
          oldProps,
      )
      view.measure().layout()
    }
    assertThat(view.findViewWithTextOrNull("scoped:old:before")).isNotNull()
    val beforeUpdate = renders.get()
    lithoTestRule.act(view) { label.update("after") }
    assertThat(view.findViewWithTextOrNull("scoped:old:after")).isNotNull()
    assertThat(renders.get()).isEqualTo(beforeUpdate)
    lithoTestRule.act(view) {
      label.update("latest")
      view.componentTree.setRootAndSizeSpecSync(
          wrap(Parent(), nested),
          exactly(100),
          exactly(100),
          null,
          newProps,
      )
      view.measure().layout()
    }
    assertThat(view.findViewWithTextOrNull("scoped:new:latest")).isNotNull()
    view.release()
  }

  @Test
  fun `owner of an updated state renders again when only its dirty root child reads it`() =
      assertUpdatedStateOwnerRendersAgain(nested = false)

  @Test
  fun `owner of an updated state renders again when only its dirty nonroot child reads it`() =
      assertUpdatedStateOwnerRendersAgain(nested = true)

  /**
   * The owner never reads its state, but it is not kept: a child could have taken its previous
   * [State] object as a dependency, see [ReuseCleanHeadPendingOwnerTest].
   */
  private fun assertUpdatedStateOwnerRendersAgain(nested: Boolean) {
    lateinit var label: State<String>
    val renders = AtomicInteger()
    class Child(private val getLabel: () -> String) : KComponent() {
      override fun ComponentScope.render(): Component = Text(getLabel())
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        renders.incrementAndGet()
        label = useState { "before" }
        val state = label
        return Child { state.value }
      }
    }
    val view = render(Parent(), nested = nested)
    val originalNode = checkNotNull(checkNotNull(view.committedLayoutState).resolveResult.node)
    val originalOwner =
        (if (nested) originalNode.getChildAt(0) else originalNode).scopedComponentInfos.last()
    repeat(2) { i ->
      lithoTestRule.act(view) { label.update("after-$i") }
      assertThat(view.findViewWithTextOrNull("after-$i")).isNotNull()
      assertThat(renders.get()).isEqualTo(i + 2)
      val layout = checkNotNull(view.committedLayoutState)
      val resolveResult = layout.resolveResult
      val root = checkNotNull(resolveResult.node)
      val node = if (nested) root.getChildAt(0) else root
      val owner = node.scopedComponentInfos.last()
      val state = owner.stateContainer as KStateContainer
      assertThat(state.states.single().value).isEqualTo("after-$i")
      assertThat((originalOwner.stateContainer as KStateContainer).states.single().value)
          .isEqualTo("before")
      val outputs = checkNotNull(resolveResult.outputs)
      assertThat(outputs.stateReads[label.stateId]?.size).isEqualTo(1)
    }
    view.release()
  }

  @Test
  fun `root head without state read metadata is recreated`() =
      assertMissingReadMetadata(nested = false)

  @Test
  fun `nonroot head without state read metadata is recreated`() =
      assertMissingReadMetadata(nested = true)

  private fun assertMissingReadMetadata(nested: Boolean) {
    lateinit var label: State<String>
    val renders = AtomicInteger()
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "before" }
        return Text(label.value)
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        renders.incrementAndGet()
        return Child()
      }
    }
    val view = render(Parent(), nested = nested)
    val root = checkNotNull(checkNotNull(view.committedLayoutState).resolveResult.node)
    val node = if (nested) root.getChildAt(0) else root
    node.scopedComponentInfos.last().stateReads = null
    lithoTestRule.act(view) { label.update("after") }
    assertThat(view.findViewWithTextOrNull("after")).isNotNull()
    assertThat(renders.get()).isEqualTo(2)
    view.release()
  }

  private fun assertRetainedEffects(nested: Boolean) {
    lateinit var label: State<String>
    val renders = AtomicInteger()
    val events = mutableListOf<String>()
    class Child : KComponent() {
      override fun ComponentScope.render(): Component {
        label = useState { "before" }
        return Text(label.value)
      }
    }
    class Parent : KComponent() {
      override fun ComponentScope.render(): Component {
        renders.incrementAndGet()
        useEffect(Unit) {
          events.add("attach")
          onCleanup { events.add("detach") }
        }
        return Child()
      }
    }
    val view = render(Parent(), nested = nested)
    assertThat(events).containsExactly("attach")
    repeat(2) { i ->
      lithoTestRule.act(view) { label.update("after-$i") }
      assertThat(view.findViewWithTextOrNull("after-$i")).isNotNull()
      assertThat(events).containsExactly("attach")
      assertThat(renders.get()).isOne()
    }
    lithoTestRule.act(view) { view.setRoot { Text("removed") } }
    assertThat(events).containsExactly("attach", "detach")
    view.release()
    assertThat(events).containsExactly("attach", "detach")
  }
}
