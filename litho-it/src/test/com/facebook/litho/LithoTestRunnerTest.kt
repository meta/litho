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

import android.annotation.SuppressLint
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import com.facebook.litho.testing.testrunner.LithoTestRunner
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityManager

@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class LithoTestRunnerTest {

  @Test
  fun `beforeTest invalidates accessibility cached as enabled`() {
    assertCacheIsRefreshed(
        cachedEnabled = true,
        enabledNow = false,
        methodName = "beforeTest invalidates accessibility cached as enabled",
    )
  }

  @Test
  fun `beforeTest invalidates accessibility cached as disabled`() {
    assertCacheIsRefreshed(
        cachedEnabled = false,
        enabledNow = true,
        methodName = "beforeTest invalidates accessibility cached as disabled",
    )
  }

  /** Snapshots raw SDK flags rather than the framework's derived accessibility-enabled value. */
  @SuppressLint(
      "BadMethodUse-android.view.accessibility.AccessibilityManager.isEnabled",
      "BadMethodUse-android.view.accessibility.AccessibilityManager.isTouchExplorationEnabled",
  )
  private fun assertCacheIsRefreshed(
      cachedEnabled: Boolean,
      enabledNow: Boolean,
      methodName: String,
  ) {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    val shadow = Shadow.extract<ShadowAccessibilityManager>(manager)
    val originalEnabled = manager.isEnabled
    val originalTouchExplorationEnabled = manager.isTouchExplorationEnabled
    val originalAccessibilityOverride = System.getProperty("is_accessibility_enabled")
    try {
      System.clearProperty("is_accessibility_enabled")
      shadow.setEnabled(cachedEnabled)
      shadow.setTouchExplorationEnabled(cachedEnabled)
      AccessibilityUtils.invalidateCachedIsAccessibilityEnabled()
      assertThat(AccessibilityUtils.isAccessibilityEnabled(manager)).isEqualTo(cachedEnabled)

      shadow.setEnabled(enabledNow)
      shadow.setTouchExplorationEnabled(enabledNow)
      assertThat(AccessibilityUtils.isAccessibilityEnabled(manager)).isEqualTo(cachedEnabled)

      LithoTestRunner.LithoTestLifecycle().beforeTest(javaClass.getDeclaredMethod(methodName))
      assertThat(AccessibilityUtils.isAccessibilityEnabled(manager)).isEqualTo(enabledNow)
    } finally {
      shadow.setEnabled(originalEnabled)
      shadow.setTouchExplorationEnabled(originalTouchExplorationEnabled)
      if (originalAccessibilityOverride == null) {
        System.clearProperty("is_accessibility_enabled")
      } else {
        System.setProperty("is_accessibility_enabled", originalAccessibilityOverride)
      }
      AccessibilityUtils.invalidateCachedIsAccessibilityEnabled()
    }
  }
}
