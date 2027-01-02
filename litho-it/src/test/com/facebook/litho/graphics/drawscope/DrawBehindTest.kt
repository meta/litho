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

package com.facebook.litho.graphics.drawscope

import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.margin
import com.facebook.litho.core.width
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.testing.unspecified
import com.facebook.rendercore.IntSize
import com.facebook.rendercore.geometry.Point
import com.facebook.rendercore.graphics.drawscope.CanvasDrawScope
import com.facebook.rendercore.graphics.drawscope.DrawContext
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalLithoApi::class)
@RunWith(LithoTestRunner::class)
class DrawBehindTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  @Test
  fun `the draw scope has the component's size when its parent is drawn into a bitmap`() {
    // +-----------------------+ 200 x 200 parent, drawn into one bitmap
    // |  +------+             |
    // |  | 51x31|  child with drawBehind, 10 px from the top left
    // |  +------+             |
    // +-----------------------+
    var drawnSize: IntSize? = null
    var drawnCenter: Point? = null
    val testLithoView =
        lithoTestRule.render(widthSpec = unspecified(), heightSpec = unspecified()) {
          Column(style = Style.width(200.px).height(200.px)) {
            child(
                Column(
                    style =
                        Style.width(51.px).height(31.px).margin(all = 10.px).drawBehind {
                          drawnSize = size
                          drawnCenter = center
                        },
                ),
            )
          }
        }

    val parent = testLithoView.lithoView
    parent.draw(Canvas(createBitmap(parent.width, parent.height)))

    assertThat(drawnSize).isEqualTo(IntSize(51, 31))
    assertThat(drawnCenter).isEqualTo(Point(25.5f, 15.5f))
  }

  @Test
  fun `the canvas draw scope keeps its two-argument constructor for Java and prebuilt callers`() {
    assertThat(
        CanvasDrawScope::class.java.getConstructor(DrawContext::class.java, Canvas::class.java),
    )
        .isNotNull()
  }
}
