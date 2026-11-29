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

package com.facebook.litho.binders

import android.view.View
import com.facebook.litho.Style
import com.facebook.litho.StyleItem
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.RenderUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Covers the value-propagation wiring in `BinderStyles.kt` that `BinderStylesTest` does not assert:
 * custom descriptions on the view variant, deps forwarded as the binder model, models preserved by
 * the `viewBinder` overloads, and field ordering when all three binder types are chained.
 */
@RunWith(LithoTestRunner::class)
class BinderStylesPropagationTest {

  @Test
  fun onBindViewWithDescription_usesCustomDescription() {
    val style = Style.onBindViewWithDescription({ "test-binder" }, Unit) { onUnbind {} }

    val items = styleItemsOf(style)
    assertThat(items).hasSize(1)
    assertThat(items[0].field.toString()).isEqualTo("VIEW_MOUNT_BINDER")
    val delegate = items[0].value as RenderUnit.DelegateBinder<*, *, *>
    assertThat(delegate.binder.description).isEqualTo("binder:test-binder")
  }

  @Test
  fun onBind_propagatesDepsAsModel() {
    val style = Style.onBind("dep-a", 42) { onUnbind {} }

    val items = styleItemsOf(style)
    assertThat(items).hasSize(1)
    val delegate = items[0].value as RenderUnit.DelegateBinder<*, *, *>
    assertThat((delegate.model as Array<*>).toList()).isEqualTo(listOf("dep-a", 42))
  }

  @Test
  fun onBindView_propagatesDepsAsModel() {
    val style = Style.onBindView("dep-a", 42) { onUnbind {} }

    val items = styleItemsOf(style)
    assertThat(items).hasSize(1)
    val delegate = items[0].value as RenderUnit.DelegateBinder<*, *, *>
    assertThat((delegate.model as Array<*>).toList()).isEqualTo(listOf("dep-a", 42))
  }

  @Test
  fun viewBinder_withModel_preservesModel() {
    val fake = FakeViewBinder<String>()
    val style = Style.viewBinder(fake, "model")

    val items = styleItemsOf(style)
    assertThat(items).hasSize(1)
    val delegate = items[0].value as RenderUnit.DelegateBinder<*, *, *>
    assertThat(delegate.binder).isSameAs(fake)
    assertThat(delegate.model).isEqualTo("model")
  }

  @Test
  fun viewBinder_withoutModel_usesUnitModel() {
    val fake = FakeViewBinder<Unit>()
    val style = Style.viewBinder(fake)

    val items = styleItemsOf(style)
    assertThat(items).hasSize(1)
    val delegate = items[0].value as RenderUnit.DelegateBinder<*, *, *>
    assertThat(delegate.binder).isSameAs(fake)
    assertThat(delegate.model).isEqualTo(Unit)
  }

  @Test
  fun chainedBindersOfAllTypes_preserveOrder() {
    val style =
        Style.onBind(Unit) { onUnbind {} }
            .onBindView(Unit) { onUnbind {} }
            .onBindHostView(Unit) { onUnbind {} }

    val items = styleItemsOf(style)
    assertThat(items).hasSize(3)
    assertThat(items[0].field.toString()).isEqualTo("MOUNT_BINDER")
    assertThat(items[1].field.toString()).isEqualTo("VIEW_MOUNT_BINDER")
    assertThat(items[2].field.toString()).isEqualTo("HOST_VIEW_MOUNT_BINDER")
  }

  private fun styleItemsOf(style: Style): List<StyleItem<*>> {
    val items = mutableListOf<StyleItem<*>>()
    style.forEach { items.add(it) }
    return items
  }

  private class FakeViewBinder<ModelT> : RenderUnit.Binder<ModelT, View, Any> {
    override fun shouldUpdate(
        currentModel: ModelT,
        newModel: ModelT,
        currentLayoutData: Any?,
        nextLayoutData: Any?,
    ): Boolean = false
  }
}
