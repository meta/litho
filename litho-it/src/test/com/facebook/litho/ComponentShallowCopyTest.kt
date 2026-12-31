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
import androidx.test.core.app.ApplicationProvider
import com.facebook.litho.LithoTree.Companion.create
import com.facebook.litho.config.LithoDebugConfigurations
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.widget.SimpleMountSpecTester
import com.facebook.litho.widget.Text
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(LithoTestRunner::class)
class ComponentShallowCopyTest {

  @Rule @JvmField val lithoViewRule = LithoTestRule()

  private lateinit var context: ComponentContext

  @Before
  fun setup() {
    context = ComponentContext(ApplicationProvider.getApplicationContext<Context>())
  }

  @Test
  fun testShallowCopyCachedLayoutSameLayoutState() {
    val componentTree = ComponentTree.create(context).build()
    context = fromComponentTree(componentTree)
    val c = ComponentContext(context)
    val resolveContext = c.setRenderStateContextForTests(isInLayout = true)
    val resultCache = resolveContext.cache
    val component = SimpleMountSpecTester()
    component.measure(c, 100, 100, Size())
    assertThat(resultCache.getCachedResult(component)).isNotNull
    val copyComponent = component.makeShallowCopy()
    assertThat(resultCache.getCachedResult(copyComponent)).isNotNull
    assertThat(resultCache.getCachedResult(component))
        .isEqualTo(resultCache.getCachedResult(copyComponent))
  }

  @Test
  fun testShallowCopyCachedLayoutOtherLayoutStateCacheLayoutState() {
    val componentTree = ComponentTree.create(context).build()
    context = fromComponentTree(componentTree)

    val c1 = fromComponentTree(componentTree)
    val c2 = fromComponentTree(componentTree)

    val rsc1 = c1.setRenderStateContextForTests(isInLayout = true)
    val rsc2 = c2.setRenderStateContextForTests()
    val resultCache1 = rsc1.cache
    val resultCache2 = rsc2.cache
    val component = SimpleMountSpecTester()
    component.measure(c1, 100, 100, Size())
    assertThat(resultCache1.getCachedResult(component)).isNotNull
    val copyComponent = component.makeShallowCopy()
    assertThat(resultCache2.getCachedResult(copyComponent)).isNull()
  }

  @Test
  fun shallowCopy_withManualKey_preservesManualKeyInformation() {
    val component = Text.create(context).text("test").key("manual_key").build() as Component
    assertThat(component.key).isEqualTo("manual_key")
    assertThat(component.hasManualKey()).isTrue
    val shallowCopy = component.makeShallowCopy()
    assertThat(shallowCopy.key).isEqualTo("manual_key")
    assertThat(shallowCopy.hasManualKey()).isTrue
  }

  @Test
  fun shallowCopy_invokesDebugListenerAndPropagatesExceptions() {
    val calls = mutableListOf<Pair<Component, Component>>()
    val previous = LithoDebugConfigurations.shallowCopyListener
    try {
      LithoDebugConfigurations.shallowCopyListener = { original, copy ->
        calls.add(original to copy)
      }
      val component = SimpleMountSpecTester()
      val copy = component.makeShallowCopy()
      assertThat(copy).isNotSameAs(component)
      assertThat(calls).containsExactly(component to copy)

      val copyWithNewId = component.makeShallowCopyWithNewId()
      assertThat(copyWithNewId).isNotSameAs(component)
      assertThat(calls).hasSize(2)
      assertThat(calls[1].first).isSameAs(component)
      assertThat(calls[1].second).isSameAs(copyWithNewId)

      LithoDebugConfigurations.shallowCopyListener = { _, _ -> error("boom") }
      assertThatThrownBy { component.makeShallowCopy() }
          .isInstanceOf(IllegalStateException::class.java)
          .hasMessage("boom")
    } finally {
      LithoDebugConfigurations.shallowCopyListener = previous
    }
    SimpleMountSpecTester().makeShallowCopy()
    assertThat(calls).hasSize(2)
  }

  private fun fromComponentTree(componentTree: ComponentTree): ComponentContext {
    val c = componentTree.context
    return ComponentContext(
        c.androidContext,
        c.treePropContainer,
        componentTree.lithoConfiguration,
        create(componentTree, componentTree),
        c.nullableGlobalKey,
        c.lithoVisibilityEventsController,
        null,
        c.parentTreePropContainer,
    )
  }
}
