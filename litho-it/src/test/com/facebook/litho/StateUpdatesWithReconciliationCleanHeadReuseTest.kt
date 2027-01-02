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

import com.facebook.litho.LifecycleStep.StepInfo
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.BackgroundLayoutLooperRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.assertj.LithoViewAssert.Companion.assertThat
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.widget.ImmediateLazyStateUpdateDispatchingComponent
import com.facebook.litho.widget.LayoutSpecLifecycleTester
import com.facebook.litho.widget.SimpleStateUpdateEmulator
import com.facebook.litho.widget.SimpleStateUpdateEmulatorSpec
import java.util.ArrayList
import org.assertj.core.api.Assertions
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

/**
 * [StateUpdatesWithReconciliationTest]'s root replacement cases with clean head reuse on: an
 * equivalent new root with a pending update still reconciles, and a root with new props does not.
 */
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class StateUpdatesWithReconciliationCleanHeadReuseTest {

  @JvmField @Rule var backgroundLayoutLooperRule = BackgroundLayoutLooperRule()

  @JvmField
  @Rule
  var lithoViewRule =
      LithoTestRule(ComponentsConfiguration.defaultInstance.copy(reuseCleanHeadComponents = true))

  @Test
  fun `should reuse unaffected part of layout when setRoot happens with pending state update`() {
    val stateUpdater = SimpleStateUpdateEmulatorSpec.Caller()
    val lifecycleSteps: MutableList<StepInfo> = mutableListOf()
    class TestComponent(val dummyProp: Int) : KComponent() {
      override fun ComponentScope.render(): Component {
        return Column {
          child(
              com.facebook.litho.widget.LayoutSpecLifecycleTester.create(context)
                  .steps(lifecycleSteps)
                  .build(),
          )
          child(
              SimpleStateUpdateEmulator.create(context)
                  .caller(stateUpdater)
                  .widthPx(100)
                  .heightPx(100)
                  .prefix("Count: ")
                  .build(),
          )
        }
      }
    }

    val testLithoView = lithoViewRule.render { TestComponent(dummyProp = 0) }

    assertThat(LifecycleStep.getSteps(lifecycleSteps)).contains(LifecycleStep.ON_CREATE_LAYOUT)
    lifecycleSteps.clear()

    stateUpdater.incrementAsync()

    testLithoView.setRoot(TestComponent(dummyProp = 0))

    backgroundLayoutLooperRule.runToEndOfTasksSync()
    ShadowLooper.idleMainLooper()

    assertThat(LifecycleStep.getSteps(lifecycleSteps))
        .doesNotContain(LifecycleStep.ON_CREATE_LAYOUT)

    assertThat(testLithoView.lithoView).hasVisibleText("Count: 2")
  }

  @Test
  fun `should reconcile when setRoot called with delegating Component with pending update`() {
    val c = lithoViewRule.context
    val info: MutableList<StepInfo> = ArrayList()
    val initial: Component = TestWrapperComponent(
        delegate =
            Column.create(c)
                .child(ImmediateLazyStateUpdateDispatchingComponent.create(c))
                .child(LayoutSpecLifecycleTester.create(c).steps(info))
                .build(),
    )

    val testLithoView = lithoViewRule.render { initial }
    val updated: Component = TestWrapperComponent(
        delegate =
            Column.create(c)
                .child(ImmediateLazyStateUpdateDispatchingComponent.create(c))
                .child(LayoutSpecLifecycleTester.create(c).steps(info))
                .build(),
    )

    info.clear()
    testLithoView.setRoot(updated)

    // If the new component's on create layout is not called then it was reconciled.
    assertThat(LifecycleStep.getSteps(info)).doesNotContain(LifecycleStep.ON_CREATE_LAYOUT)
  }

  @Test
  fun `should not reconcile when setRoot with different props with pending update`() {
    val c = lithoViewRule.context
    val child = ImmediateLazyStateUpdateDispatchingComponent.create(c).build()
    val initial: Component = Column.create(c).child(child).build()
    val testLithoView = lithoViewRule.render { initial }
    val info: MutableList<StepInfo> = ArrayList()
    val updated: Component =
        Column.create(c).child(child).child(LayoutSpecLifecycleTester.create(c).steps(info)).build()
    testLithoView.setRoot(updated)

    // If the new component resolves then the root component (column) was not reconciled.
    Assertions.assertThat(LifecycleStep.getSteps(info)).contains(LifecycleStep.ON_CREATE_LAYOUT)
  }

  private class TestWrapperComponent(private val delegate: Component) : KComponent() {
    override fun ComponentScope.render(): Component {
      return delegate
    }
  }
}
