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

package com.facebook.samples.litho

import android.os.Bundle
import com.facebook.litho.ComponentContext
import com.facebook.litho.surface.getLithoView
import com.facebook.litho.surface.lithoViewModel
import com.facebook.litho.surface.setLithoContent
import com.facebook.samples.litho.Demos.SingleDemo
import java.lang.RuntimeException

open class ComponentDemoActivity : NavigatableDemoActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val model = dataModel
    if (model !is SingleDemo || (model.componentCreator == null && model.component == null)) {
      throw RuntimeException("Invalid model: $model")
    }

    val content = { model.componentCreator?.create(ComponentContext(this)) ?: model.component!! }
    val config = model.componentsConfiguration
    if (config == null) {
      setLithoContent(content)
      setContentView(getLithoView())
    } else {
      val surface = lithoViewModel(CONFIGURED_SURFACE_KEY, componentsConfiguration = config).value
      surface.setLithoContent(content)
      setContentView(surface.getLithoView())
    }
  }
}

private const val CONFIGURED_SURFACE_KEY = "configured_demo"
