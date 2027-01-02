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

import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.config.ComponentsConfiguration.LogicViolationPolicy

/**
 * Runs [block] with [ComponentsConfiguration.measureInResolvePolicy] set to
 * [LogicViolationPolicy.LOG]. Only for tests whose subject is measuring a component during resolve.
 */
@Suppress("DATA_CLASS_INVISIBLE_COPY_USAGE_WARNING")
fun allowingMeasureInResolve(block: () -> Unit) {
  val previous = ComponentsConfiguration.defaultInstance
  ComponentsConfiguration.defaultInstance =
      previous.copy(measureInResolvePolicy = LogicViolationPolicy.LOG)
  try {
    block()
  } finally {
    ComponentsConfiguration.defaultInstance = previous
  }
}
