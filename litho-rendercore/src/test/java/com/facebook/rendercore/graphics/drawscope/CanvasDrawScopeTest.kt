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

package com.facebook.rendercore.graphics.drawscope

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.set
import com.facebook.rendercore.ResourceCache
import com.facebook.rendercore.ResourceResolver
import com.facebook.rendercore.graphics.Color as DrawColor
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32])
class CanvasDrawScopeTest {

  @Test
  fun `cropped bitmap pixels match Canvas when scaled to a nonintegral size`() {
    val bitmap = createBitmap(width = 11, height = 5)
    for (y in 0 until bitmap.height) {
      for (x in 0 until bitmap.width) {
        bitmap[x, y] = Color.rgb(x * 20, y * 50, (x + y) * 15)
      }
    }
    // Crop 7 of 11 columns into 13 destination pixels, leaving a border untouched.
    val source = Rect(3, 1, 10, 4)
    val destination = RectF(2f, 1f, 15f, 10f)
    val color = DrawColor.fromInt(0x80000000.toInt())
    val colorFilter = LightingColorFilter(0x00FFFF00, 0)
    val expected = createBitmap(width = 17, height = 12)
    Canvas(expected)
        .drawBitmap(
            bitmap,
            source,
            destination,
            Paint().apply {
              this.color = color.toArgb()
              this.colorFilter = colorFilter
              isFilterBitmap = true
            },
        )
    val actual = createBitmap(width = 17, height = 12)

    createDrawScope(Canvas(actual))
        .drawBitmap(
            bitmap = bitmap,
            source = source,
            destination = destination,
            filter = true,
            color = color,
            colorFilter = colorFilter,
        )

    assertThat(pixels(actual)).containsExactly(*pixels(expected))
  }

  @Test
  fun `filtering changes scaled checkerboard pixels and can be disabled on the next draw`() {
    val bitmap = checkerboard()
    val source = Rect(0, 0, 2, 2)
    val destination = RectF(0f, 0f, 9f, 7f)
    val actual = createBitmap(width = 9, height = 7)
    val drawScope = createDrawScope(Canvas(actual))

    drawScope.drawBitmap(bitmap, source, destination, filter = true)
    val filteredPixels = pixels(actual)
    actual.eraseColor(Color.TRANSPARENT)
    drawScope.drawBitmap(bitmap, source, destination, filter = false)

    assertThat(pixels(actual)).isNotEqualTo(filteredPixels)
    val unfiltered = createBitmap(width = 9, height = 7)
    Canvas(unfiltered)
        .drawBitmap(bitmap, source, destination, Paint().apply { isFilterBitmap = false })
    assertThat(pixels(actual)).containsExactly(*pixels(unfiltered))
  }

  @Test
  fun `a region draw leaves later bitmap shader shapes unchanged`() {
    val shader =
        BitmapShader(checkerboard(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
          setLocalMatrix(Matrix().apply { setScale(4.5f, 3.5f) })
        }
    val expected = createBitmap(width = 9, height = 7)
    createDrawScope(Canvas(expected))
        .drawRect(left = 0f, top = 0f, right = 9f, bottom = 7f, color = BLACK, shader = shader)
    val actual = createBitmap(width = 9, height = 7)
    val drawScope = createDrawScope(Canvas(actual))

    for (filter in listOf(true, false)) {
      drawScope.drawBitmap(checkerboard(), Rect(0, 0, 2, 2), RectF(0f, 0f, 9f, 7f), filter = filter)
      actual.eraseColor(Color.TRANSPARENT)
      drawScope.drawRect(
          left = 0f,
          top = 0f,
          right = 9f,
          bottom = 7f,
          color = BLACK,
          shader = shader,
      )

      assertThat(pixels(actual)).containsExactly(*pixels(expected))
    }
  }

  @Test
  @Config(sdk = [26, 32])
  fun `position bitmap draw keeps platform filtering after region draws`() {
    val bitmap = checkerboard()
    val expected = createBitmap(width = 9, height = 7)
    val expectedCanvas = Canvas(expected)
    expectedCanvas.scale(4.5f, 3.5f)
    expectedCanvas.drawBitmap(bitmap, 0f, 0f, Paint())
    val actual = createBitmap(width = 9, height = 7)
    val canvas = Canvas(actual)
    val drawScope = createDrawScope(canvas)

    canvas.scale(4.5f, 3.5f)
    for (filter in listOf(true, false)) {
      drawScope.drawBitmap(bitmap, Rect(0, 0, 2, 2), RectF(0f, 0f, 9f, 7f), filter = filter)
      actual.eraseColor(Color.TRANSPARENT)
      drawScope.drawBitmap(bitmap = bitmap, left = 0f, top = 0f)

      assertThat(pixels(actual)).containsExactly(*pixels(expected))
    }
  }

  private val BLACK = DrawColor.fromInt(Color.BLACK)

  private fun createDrawScope(canvas: Canvas): DrawScope {
    val context = RuntimeEnvironment.getApplication()
    val resourceResolver =
        ResourceResolver(context, ResourceCache.getLatest(context.resources.configuration))
    return CanvasDrawScope(DrawContext(resourceResolver), canvas)
  }

  private fun checkerboard(): Bitmap =
      createBitmap(width = 2, height = 2).apply {
        this[0, 0] = Color.BLACK
        this[1, 0] = Color.WHITE
        this[0, 1] = Color.WHITE
        this[1, 1] = Color.BLACK
      }

  private fun createBitmap(width: Int, height: Int): Bitmap =
      Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        density = Bitmap.DENSITY_NONE
      }

  private fun pixels(bitmap: Bitmap): IntArray =
      IntArray(bitmap.width * bitmap.height).also {
        bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
      }
}
