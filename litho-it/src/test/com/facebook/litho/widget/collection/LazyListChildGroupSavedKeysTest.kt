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

import android.os.Bundle
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.LithoSaveableStateRegistry
import com.facebook.litho.State
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useSaveableState
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LazyListChildGroupSavedKeysTest {
  @get:Rule val rule = LithoTestRule()

  @Test
  fun `nested groups keep their pre-skipping saved keys on both engines`() {
    for (newEngine in listOf(false, true)) {
      for (skip in listOf(false, true)) {
        val restored = LithoSaveableStateRegistry(
            Bundle().apply { putBundle(SAVED_KEY, Bundle().apply { putInt("value", 7) }) },
        )
        val state = AtomicReference<State<Int>>()
        val runs = ChildGroupRuns()
        val config =
            ComponentsConfiguration.defaultInstance.copy(
                enableNewCollection = newEngine,
                enableLazyListChildGroups = true,
                enableTreePropsRenderScheduling = true,
                skipUnchangedChildGroups = skip,
            )
        val view = render(restored, state, runs, config)
        try {
          assertThat(state.get().value).isEqualTo(7)
          assertThat(runs["outer"]).isEqualTo(1)
          state.get().updateSync(8)
          rule.idle()
          assertThat(runs["outer"]).isEqualTo(if (skip) 1 else 2)
          val snapshot = restored.snapshot()
          assertThat(snapshot.keySet()).containsExactly(SAVED_KEY)
          assertThat(snapshot.getBundle(SAVED_KEY)?.getInt("value")).isEqualTo(8)
        } finally {
          view.release()
          restored.close()
        }
      }
    }
  }

  private fun render(
      registry: LithoSaveableStateRegistry,
      state: AtomicReference<State<Int>>,
      runs: ChildGroupRuns,
      config: ComponentsConfiguration,
  ) =
      rule
          .createTestLithoView(
              componentTree =
                  ComponentTree.create(rule.context, SaveOwner(state, runs))
                      .componentsConfiguration(config)
                      .withRetainedSaveableStateRegistryForTreeReplacement(registry)
                      .build(),
              widthPx = 500,
              heightPx = 1000,
          )
          .attachToWindow()
          .measure()
          .layout()

  private class SaveOwner(
      private val seen: AtomicReference<State<Int>>,
      private val runs: ChildGroupRuns,
  ) : KComponent() {
    // The packaged Android Lint flags hooks in groups nested under childGroup(id, deps) until it
    // ships this diff's KComponentHooksMisuseDetector fix; drop this suppression once it does.
    @Suppress("KComponentHookInDeferredLambda")
    override fun ComponentScope.render(): Component = LazyList {
      childGroup(id = "outer", deps = arrayOf()) {
        runs.ran("outer")
        childGroup(id = "inner", deps = arrayOf()) {
          val state = useSaveableState { 0 }
          seen.set(state)
          child(id = "count:${state.value}", component = Text("value"))
        }
      }
    }
  }

  private companion object {
    // Captured from the pre-skipping implementation. Deriving this from the code under test would
    // let a saved-key change pass a same-build round trip.
    const val SAVED_KEY =
        "23:litho-saveable-state-v114:component-path9:component78:" +
            "com.facebook.litho.widget.collection.LazyListChildGroupSavedKeysTest\$SaveOwner" +
            "1:09:component51:com.facebook.litho.widget.collection.LazyCollection" +
            "1:09:hook-path15:structural-hook1:39:8368521011:010:14314539871:0" +
            "10:20880443521:015:no-explicit-key"
  }
}
