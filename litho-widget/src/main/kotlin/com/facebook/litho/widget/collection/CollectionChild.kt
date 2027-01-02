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

import com.facebook.kotlin.compilerplugins.dataclassgenerate.annotation.DataClassGenerate
import com.facebook.kotlin.compilerplugins.dataclassgenerate.annotation.Mode
import com.facebook.litho.Component
import com.facebook.litho.TreePropContainer

@DataClassGenerate(equalsHashCode = Mode.KEEP)
data class CollectionChild(
    val id: Any,
    val component: Component? = null,
    val componentFunction: (() -> Component?)? = null,
    val isSticky: Boolean = false,
    val isFullSpan: Boolean = false,
    val spanSize: Int? = null,
    val parentWidthPercent: Float = -1f,
    val parentHeightPercent: Float = -1f,
    val deps: Array<Any?>? = null,
    val customAttributes: Map<String, Any?>? = null,
    val onNearViewport: OnNearCallback? = null,
) {
  internal var hasExplicitId: Boolean = true

  internal var treePropContainer: TreePropContainer? = null
    private set

  internal constructor(
      id: Any,
      component: Component? = null,
      componentFunction: (() -> Component?)? = null,
      isSticky: Boolean = false,
      isFullSpan: Boolean = false,
      spanSize: Int? = null,
      parentWidthPercent: Float = -1f,
      parentHeightPercent: Float = -1f,
      deps: Array<Any?>? = null,
      customAttributes: Map<String, Any?>? = null,
      onNearViewport: OnNearCallback? = null,
      treePropContainer: TreePropContainer?,
  ) : this(
      id,
      component,
      componentFunction,
      isSticky,
      isFullSpan,
      spanSize,
      parentWidthPercent,
      parentHeightPercent,
      deps,
      customAttributes,
      onNearViewport,
  ) {
    this.treePropContainer = treePropContainer
  }

  // Keep the generated public copy method independent of the internal row metadata.
  internal fun copy(id: Any, treePropContainer: TreePropContainer?): CollectionChild =
      copy(id = id).also { child ->
        child.treePropContainer = treePropContainer
        child.hasExplicitId = hasExplicitId
      }

  // Sections also compares the data list before dispatching the row-level comparator.
  // Preserve the generated equality's callback-object comparison, not lambda equivalence.
  @android.annotation.SuppressLint("LambdaEquality")
  override fun equals(other: Any?): Boolean =
      this === other ||
          (other is CollectionChild &&
              id == other.id &&
              component == other.component &&
              componentFunction == other.componentFunction &&
              isSticky == other.isSticky &&
              isFullSpan == other.isFullSpan &&
              spanSize == other.spanSize &&
              parentWidthPercent.compareTo(other.parentWidthPercent) == 0 &&
              parentHeightPercent.compareTo(other.parentHeightPercent) == 0 &&
              deps === other.deps &&
              customAttributes == other.customAttributes &&
              onNearViewport == other.onNearViewport &&
              treePropContainer == other.treePropContainer)

  override fun hashCode(): Int {
    var result = id.hashCode()
    result = 31 * result + component.hashCode()
    result = 31 * result + componentFunction.hashCode()
    result = 31 * result + isSticky.hashCode()
    result = 31 * result + isFullSpan.hashCode()
    result = 31 * result + spanSize.hashCode()
    result = 31 * result + parentWidthPercent.hashCode()
    result = 31 * result + parentHeightPercent.hashCode()
    result = 31 * result + deps.contentHashCode()
    result = 31 * result + customAttributes.hashCode()
    result = 31 * result + onNearViewport.hashCode()
    return treePropContainer?.let { 31 * result + it.hashCode() } ?: result
  }
}
