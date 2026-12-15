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

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView.ScaleType
import com.facebook.litho.animation.AnimatedProperties
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.kotlin.widget.Image
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.wrapInView
import com.facebook.rendercore.px
import com.facebook.rendercore.transitions.TransitionUtils
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(LithoTestRunner::class)
class MatrixDrawableTest {

  @get:Rule val lithoTestRule = LithoTestRule()

  @Test
  fun getVisualBounds_centerInside_returnsPaintedDrawableBounds() {
    val drawable = GradientDrawable().apply { setSize(20, 10) }
    val subject = createMatrixDrawable(drawable, ScaleType.CENTER_INSIDE)

    assertThat(subject.getVisualBounds()).isEqualTo(Rect(50, 65, 70, 75))
  }

  @Test
  fun getVisualBounds_fitCenter_returnsScaledDrawableBounds() {
    val drawable = GradientDrawable().apply { setSize(20, 10) }
    val subject = createMatrixDrawable(drawable, ScaleType.FIT_CENTER)

    assertThat(subject.getVisualBounds()).isEqualTo(Rect(10, 45, 110, 95))
  }

  @Test
  fun getVisualBounds_centerCrop_clipsToContainerBounds() {
    val drawable = GradientDrawable().apply { setSize(20, 10) }
    val subject = createMatrixDrawable(drawable, ScaleType.CENTER_CROP)

    assertThat(subject.getVisualBounds()).isEqualTo(Rect(10, 20, 110, 120))
  }

  @Test
  fun getVisualBounds_oversizedCenter_clipsToContainerBounds() {
    val drawable = GradientDrawable().apply { setSize(200, 200) }
    val subject = createMatrixDrawable(drawable, ScaleType.CENTER)

    assertThat(subject.getVisualBounds()).isEqualTo(Rect(10, 20, 110, 120))
  }

  @Test
  fun sizeTransition_withMatrix_keepsDrawableAtItsOwnSize() {
    val drawable = GradientDrawable().apply { setSize(20, 10) }
    val subject = createMatrixDrawable(drawable, ScaleType.CENTER)

    TransitionUtils.applySizeToDrawableForAnimation(subject, 100, 100)

    assertThat(drawable.bounds).isEqualTo(Rect(0, 0, 20, 10))
    assertThat(subject.getVisualBounds()).isEqualTo(Rect(50, 65, 70, 75))
  }

  @Test
  fun hostSizeTransition_onCenteredImageWithItsOwnHost_keepsImageAtItsOwnSize() {
    val drawable = GradientDrawable().apply { setSize(20, 10) }
    val testLithoView =
        lithoTestRule.render(widthPx = 200, heightPx = 200) {
          Row {
            child(
                Image(
                    drawable = drawable,
                    scaleType = ScaleType.CENTER,
                    style = Style.width(100.px).height(100.px).wrapInView(),
                ),
            )
          }
        }
    val host = testLithoView.lithoView.getChildAt(0) as ComponentHost
    val image = host.drawables.single() as MatrixDrawable<*>
    assertThat(image.mountedDrawable).isSameAs(drawable)

    AnimatedProperties.HEIGHT.set(host, 50f)
    assertThat(drawable.bounds).isEqualTo(Rect(0, 0, 20, 10))

    AnimatedProperties.HEIGHT.set(host, 100f)
    assertThat(drawable.bounds).isEqualTo(Rect(0, 0, 20, 10))
    assertThat(image.getVisualBounds()).isEqualTo(Rect(40, 45, 60, 55))
  }

  @Test
  fun hostSizeTransition_onScaledImagesWithTheirOwnHost_keepsLaidOutGeometry() {
    for (scaleType in
        listOf(ScaleType.CENTER_CROP, ScaleType.FIT_CENTER, ScaleType.CENTER_INSIDE)) {
      val drawable = GradientDrawable().apply { setSize(200, 100) }
      val testLithoView =
          lithoTestRule.render(widthPx = 200, heightPx = 200) {
            Row {
              child(
                  Image(
                      drawable = drawable,
                      scaleType = scaleType,
                      style = Style.width(100.px).height(100.px).wrapInView(),
                  ),
              )
            }
          }
      val host = testLithoView.lithoView.getChildAt(0) as ComponentHost
      val image = host.drawables.single() as MatrixDrawable<*>
      val laidOutBounds = Rect(drawable.bounds)
      val laidOutVisualBounds = image.getVisualBounds()

      AnimatedProperties.HEIGHT.set(host, 50f)
      AnimatedProperties.WIDTH.set(host, 150f)
      assertThat(drawable.bounds).describedAs("$scaleType mid-transition").isEqualTo(laidOutBounds)

      AnimatedProperties.HEIGHT.set(host, 100f)
      AnimatedProperties.WIDTH.set(host, 100f)
      assertThat(drawable.bounds).describedAs("$scaleType after").isEqualTo(laidOutBounds)
      assertThat(image.getVisualBounds())
          .describedAs("$scaleType after")
          .isEqualTo(laidOutVisualBounds)
      testLithoView.release()
    }
  }

  @Test
  fun sizeTransition_withoutMatrix_followsHostSize() {
    val drawable = GradientDrawable()
    val subject =
        MatrixDrawable<Drawable>().apply {
          setBounds(10, 20, 110, 120)
          mount(drawable)
          bind(100, 100)
        }

    TransitionUtils.applySizeToDrawableForAnimation(subject, 60, 40)

    assertThat(drawable.bounds).isEqualTo(Rect(0, 0, 60, 40))
  }

  private fun createMatrixDrawable(
      drawable: Drawable,
      scaleType: ScaleType,
  ): MatrixDrawable<Drawable> =
      MatrixDrawable<Drawable>().apply {
        setBounds(10, 20, 110, 120)
        mount(drawable, DrawableMatrix.create(drawable, scaleType, 100, 100))
        bind(drawable.intrinsicWidth, drawable.intrinsicHeight)
      }
}
