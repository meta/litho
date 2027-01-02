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
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.SizeConstraints
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LithoRendererRowTreePropModeTest {
  @Test
  fun `equal maps can switch between additive and authoritative without changing omitted calls`() {
    val context: Context = ApplicationProvider.getApplicationContext()
    val inherited = treePropOf { "missing" }
    val row = treePropOf { "missing" }
    val renderer = LithoRenderer(
        context = context,
        componentsConfig =
            ComponentsConfiguration.create().enableTreePropsRenderScheduling(true).build(),
        treePropContainer = TreePropContainer().apply { put(inherited, "base") },
    )
    val constraints =
        SizeConstraints(minWidth = 100, maxWidth = 100, minHeight = 100, maxHeight = 100)
    val component =
        object : KComponent() {
          override fun ComponentScope.render(): Component = EmptyComponent()
        }
    val input = TreePropContainer().apply { put(row, "row") }
    val additive = renderer.renderSync(component, constraints, input)
    assertThat(additive.resolveResult.context.getTreeProp(inherited)).isEqualTo("base")
    val authoritativeInput = input.copyAsRowTreeProps()
    assertThat(renderer.isLayoutFor(additive, component, authoritativeInput)).isFalse()

    val authoritative = renderer.renderSync(component, constraints, authoritativeInput)
    assertThat(authoritative.resolveResult.context.getTreeProp(inherited)).isEqualTo("missing")
    assertThat(authoritative.resolveResult.context.getTreeProp(row)).isEqualTo("row")
    val omitted = renderer.renderSync(component, constraints)
    assertThat(omitted.resolveResult.context.getTreeProp(inherited)).isEqualTo("missing")
    assertThat(omitted.resolveResult.context.getTreeProp(row)).isEqualTo("row")

    val additiveAgain = renderer.renderSync(component, constraints, input)
    assertThat(additiveAgain.resolveResult.context.getTreeProp(inherited)).isEqualTo("base")
    assertThat(additiveAgain.resolveResult.context.getTreeProp(row)).isEqualTo("row")
  }
}
