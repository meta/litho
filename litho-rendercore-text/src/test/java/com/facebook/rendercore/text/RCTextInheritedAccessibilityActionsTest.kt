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

package com.facebook.rendercore.text

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.text.Selection
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.FrameLayout
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.facebook.rendercore.AccessibilityActionProvider
import com.facebook.rendercore.AncestorAccessibilityActions
import com.facebook.rendercore.InheritedAccessibilityActionOwner
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityManager
import org.robolectric.shadows.ShadowClipboardManager

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [RCTextInheritedAccessibilityActionsTest.RecordingClipboardManager::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RCTextInheritedAccessibilityActionsTest {

  private lateinit var activityController: ActivityController<Activity>
  private lateinit var shadowManager: ShadowAccessibilityManager
  private lateinit var outer: RefreshBoundary
  private lateinit var inner: RefreshBoundary
  private lateinit var textView: RCTextView
  private var clicks = 0

  @Before
  fun setUp() {
    activityController = Robolectric.buildActivity(Activity::class.java).setup()
    val activity = activityController.get()
    shadowManager =
        Shadows.shadowOf(
            activity.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager,
        )
    shadowManager.setEnabled(true)
    shadowManager.setTouchExplorationEnabled(true)
    outer = RefreshBoundary(activity)
    inner = RefreshBoundary(activity)
    textView = RCTextView(activity)
    inner.addView(textView, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    outer.addView(inner, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    activity.setContentView(outer)
  }

  @After
  fun tearDown() {
    shadowManager.setTouchExplorationEnabled(false)
    shadowManager.setEnabled(false)
    activityController.pause().stop().destroy()
  }

  @Test
  fun `wrapped host owner keeps its same-ID action and handles it before the parent`() {
    mount(linkText())
    var ownerCalls = 0
    val owner =
        object : AccessibilityDelegateCompat() {
          override fun onInitializeAccessibilityNodeInfo(
              host: View,
              info: AccessibilityNodeInfoCompat,
          ) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.contentDescription = "Owner description"
            info.isHeading = true
            info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(REFRESH, "Save"))
          }

          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            if (action == REFRESH) {
              ownerCalls++
              return true
            }
            return super.performAccessibilityAction(host, action, args)
          }
        }
    ViewCompat.setAccessibilityDelegate(textView, owner)
    val installed = ViewCompat.getAccessibilityDelegate(textView)
    val installedProvider = provider()
    val info = textView.createAccessibilityNodeInfo()

    assertThat(installed).isNotSameAs(owner)
    assertThat(info.actionList.filter { it.id == REFRESH }.map { it.label.toString() })
        .containsExactly("Save")
    assertThat(info.contentDescription.toString()).isEqualTo("Owner description")
    assertThat(AccessibilityNodeInfoCompat.wrap(info).isHeading).isTrue()
    assertThat(textView.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
    assertThat(ViewCompat.getAccessibilityDelegate(textView)).isSameAs(installed)
    assertThat(provider()).isSameAs(installedProvider)
  }

  @Test
  fun `declining wrapped owner forwards Refresh once without replacing its delegate`() {
    mount(linkText())
    var ownerCalls = 0
    ViewCompat.setAccessibilityDelegate(
        textView,
        object : AccessibilityDelegateCompat() {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            if (action == REFRESH) ownerCalls++
            return false
          }
        },
    )
    val installed = ViewCompat.getAccessibilityDelegate(textView)
    val focusable = textView.isFocusable
    val importance = textView.importantForAccessibility

    assertThat(textView.createAccessibilityNodeInfo().actionList.map { it.id }).contains(REFRESH)
    assertThat(textView.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(inner.refreshes).isEqualTo(1)
    assertThat(outer.refreshes).isZero()
    assertThat(ViewCompat.getAccessibilityDelegate(textView)).isSameAs(installed)
    assertThat(textView.isFocusable).isEqualTo(focusable)
    assertThat(textView.importantForAccessibility).isEqualTo(importance)
  }

  @Test
  fun `declining provider is offered Refresh once behind a declining wrapped owner`() {
    mount(linkText())
    ViewCompat.setAccessibilityDelegate(textView, AccessibilityDelegateCompat())
    inner.bound = false

    assertThat(textView.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun `declining provider is offered Refresh once through a wrapped inherited-action owner`() {
    mount(linkText())
    var ownerCalls = 0
    ViewCompat.setAccessibilityDelegate(
        textView,
        object : AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            ownerCalls++
            return super.performAccessibilityAction(host, action, args) ||
                AncestorAccessibilityActions.performAction(host, action, args)
          }
        },
    )
    inner.bound = false

    assertThat(textView.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()

    inner.bound = true
    assertThat(textView.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(inner.attempts).isEqualTo(2)
    assertThat(inner.refreshes).isEqualTo(1)
  }

  @Test
  fun `marked owner replacing itself with an unmarked delegate retains its decline`() {
    mount(linkText())
    var ownerCalls = 0
    var replacementCalls = 0
    val replacement =
        object : AccessibilityDelegateCompat() {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            replacementCalls++
            return false
          }
        }
    ViewCompat.setAccessibilityDelegate(
        textView,
        inheritedActionOwner {
          ownerCalls++
          ViewCompat.setAccessibilityDelegate(textView, replacement)
        },
    )
    inner.bound = false

    assertThat(textView.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(replacementCalls).isZero()
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()

    inner.bound = true
    assertThat(textView.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(replacementCalls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(2)
    assertThat(inner.refreshes).isEqualTo(1)
  }

  @Test
  fun `marked owner replacing itself with null retains its decline`() {
    mount(linkText())
    var ownerCalls = 0
    ViewCompat.setAccessibilityDelegate(
        textView,
        inheritedActionOwner {
          ownerCalls++
          textView.setAccessibilityDelegate(null)
        },
    )
    inner.bound = false

    assertThat(textView.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()

    inner.bound = true
    assertThat(textView.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(2)
    assertThat(inner.refreshes).isEqualTo(1)
  }

  @Test
  fun `unmarked owner replacing itself with a marked delegate retains fallback permission`() {
    mount(linkText())
    var ownerCalls = 0
    var replacementCalls = 0
    val replacement = inheritedActionOwner { replacementCalls++ }
    ViewCompat.setAccessibilityDelegate(
        textView,
        object : AccessibilityDelegateCompat() {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            ownerCalls++
            ViewCompat.setAccessibilityDelegate(host, replacement)
            return false
          }
        },
    )

    assertThat(textView.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(replacementCalls).isZero()
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(inner.refreshes).isEqualTo(1)
    assertThat(outer.attempts).isZero()

    inner.bound = false
    assertThat(textView.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(replacementCalls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(2)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun `selection and copy stay RCText-owned with an action-consuming wrapped delegate`() {
    mount("selectable text", selectable = true)
    val clipboard =
        activityController.get().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("test", "unchanged"))
    val delegatedActions = mutableListOf<Int>()
    ViewCompat.setAccessibilityDelegate(
        textView,
        object : AccessibilityDelegateCompat() {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            delegatedActions.add(action)
            return true
          }
        },
    )
    val installed = ViewCompat.getAccessibilityDelegate(textView)
    assertThat(textView.requestFocus()).isTrue()
    val selectedEnd = "selectable".length
    val arguments =
        Bundle().apply {
          putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
          putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, selectedEnd)
        }

    assertThat(
        textView.performAccessibilityAction(
            AccessibilityNodeInfo.ACTION_SET_SELECTION,
            arguments,
        ),
    )
        .isTrue()
    val text = textView.text as Spannable
    assertThat(Selection.getSelectionStart(text)).isZero()
    assertThat(Selection.getSelectionEnd(text)).isEqualTo(selectedEnd)
    assertThat(textView.performAccessibilityAction(AccessibilityNodeInfo.ACTION_COPY, null))
        .isTrue()
    val recordedClipboard = Shadow.extract<RecordingClipboardManager>(clipboard)
    assertThat(recordedClipboard.writtenClips.last().getItemAt(0).text.toString())
        .isEqualTo("selectable")
    assertThat(delegatedActions).isEmpty()
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
    assertThat(ViewCompat.getAccessibilityDelegate(textView)).isSameAs(installed)
  }

  @Test
  fun `selection stays RCText-owned when a declining provider also supports it`() {
    val boundary = nestUnderBoundary(AccessibilityNodeInfo.ACTION_SET_SELECTION)
    boundary.bound = false
    mount("selectable text", selectable = true)
    var ownerCalls = 0
    ViewCompat.setAccessibilityDelegate(textView, inheritedActionOwner { ownerCalls++ })
    val selectedEnd = "selectable".length

    assertThat(
        textView.performAccessibilityAction(
            AccessibilityNodeInfo.ACTION_SET_SELECTION,
            selectionArguments(0, selectedEnd),
        ),
    )
        .isTrue()

    val text = textView.text as Spannable
    assertThat(Selection.getSelectionStart(text)).isZero()
    assertThat(Selection.getSelectionEnd(text)).isEqualTo(selectedEnd)
    assertThat(ownerCalls).isZero()
    assertThat(boundary.attempts).isZero()
  }

  @Test
  fun `copy stays RCText-owned when a declining provider also supports it`() {
    val boundary = nestUnderBoundary(AccessibilityNodeInfo.ACTION_COPY)
    boundary.bound = false
    mount("selectable text", selectable = true)
    val clipboard =
        activityController.get().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("test", "unchanged"))
    var ownerCalls = 0
    ViewCompat.setAccessibilityDelegate(textView, inheritedActionOwner { ownerCalls++ })
    assertThat(textView.requestFocus()).isTrue()
    assertThat(
        textView.performAccessibilityAction(
            AccessibilityNodeInfo.ACTION_SET_SELECTION,
            selectionArguments(0, "selectable".length),
        ),
    )
        .isTrue()

    assertThat(textView.performAccessibilityAction(AccessibilityNodeInfo.ACTION_COPY, null))
        .isTrue()

    val recordedClipboard = Shadow.extract<RecordingClipboardManager>(clipboard)
    assertThat(recordedClipboard.writtenClips.last().getItemAt(0).text.toString())
        .isEqualTo("selectable")
    assertThat(ownerCalls).isZero()
    assertThat(boundary.attempts).isZero()
  }

  @Test
  fun `span click stays span-owned when a provider also supports it`() {
    val boundary = nestUnderBoundary(AccessibilityNodeInfo.ACTION_CLICK)
    mount(linkText())

    assertThat(provider().performAction(0, AccessibilityNodeInfo.ACTION_CLICK, null)).isTrue()

    assertThat(clicks).isEqualTo(1)
    assertThat(boundary.attempts).isZero()
    assertThat(boundary.refreshes).isZero()
  }

  @Test
  fun `valid span Refresh works with accessibility-only focus and keeps text and click`() {
    mount(linkText())
    val provider = provider()
    val before = checkNotNull(provider.createAccessibilityNodeInfo(0))

    assertThat(before.text.toString()).isEqualTo("tap")
    assertThat(before.className.toString()).isEqualTo("android.widget.Button")
    assertThat(before.isClickable).isTrue()
    assertThat(before.actionList.map { it.id }).contains(REFRESH)
    assertThat(provider.performAction(0, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
        .isTrue()
    assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)).isNotNull()
    assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)).isNull()

    assertThat(provider.performAction(0, REFRESH, null)).isTrue()
    assertThat(inner.refreshes).isEqualTo(1)
    assertThat(outer.refreshes).isZero()
    assertThat(clicks).isZero()
    assertThat(provider.performAction(0, AccessibilityNodeInfo.ACTION_CLICK, null)).isTrue()
    assertThat(clicks).isEqualTo(1)
    val after = checkNotNull(provider.createAccessibilityNodeInfo(0))
    assertThat(after.text.toString()).isEqualTo(before.text.toString())
    assertThat(after.className.toString()).isEqualTo(before.className.toString())
    assertThat(after.isClickable).isEqualTo(before.isClickable)
    val beforeBounds = Rect()
    val afterBounds = Rect()
    before.getBoundsInScreen(beforeBounds)
    after.getBoundsInScreen(afterBounds)
    assertThat(afterBounds).isEqualTo(beforeBounds)
    assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)).isNull()
  }

  @Test
  fun `custom span population retains its metadata and still receives Refresh`() {
    mount(linkText())
    var populations = 0
    textView.setClickableSpanAccessibilityProvider { _, info ->
      populations++
      info.contentDescription = "Open item"
      info.className = "android.widget.CheckBox"
      info.isCheckable = true
      info.isSelected = true
      info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(SAVE, "Save"))
      true
    }
    val info = checkNotNull(provider().createAccessibilityNodeInfo(0))

    assertThat(populations).isPositive()
    assertThat(info.contentDescription.toString()).isEqualTo("Open item")
    assertThat(info.className.toString()).isEqualTo("android.widget.CheckBox")
    assertThat(info.isCheckable).isTrue()
    assertThat(info.isSelected).isTrue()
    assertThat(info.actionList.map { it.id }).contains(SAVE, REFRESH)
    assertThat(provider().performAction(0, REFRESH, null)).isTrue()
    assertThat(inner.refreshes).isEqualTo(1)
    assertThat(provider().performAction(0, AccessibilityNodeInfo.ACTION_CLICK, null)).isTrue()
    assertThat(clicks).isEqualTo(1)
  }

  @Test
  fun `span node is still created under a provider whose action ID would set a focus bit`() {
    nestUnderBoundary(FOCUS_BIT_ACTION)
    mount(linkText())

    val info = checkNotNull(provider().createAccessibilityNodeInfo(0))

    assertThat(info.text.toString()).isEqualTo("tap")
    assertThat(info.actionList.map { it.id }).doesNotContain(FOCUS_BIT_ACTION)
  }

  @Test
  fun `negative and out-of-range span IDs never inherit or perform Refresh`() {
    mount(linkText())
    val provider = provider()
    for (id in listOf(-2, 1, Int.MAX_VALUE)) {
      val info = checkNotNull(provider.createAccessibilityNodeInfo(id))
      assertThat(info.actionList.map { it.id }).doesNotContain(REFRESH)
      assertThat(provider.performAction(id, REFRESH, null)).isFalse()
    }
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  @Test
  fun `zero-length span has no inherited action and cannot refresh`() {
    mount(linkText(start = 3, end = 3))
    val provider = provider()
    val info = checkNotNull(provider.createAccessibilityNodeInfo(0))

    assertThat(info.text.isNullOrEmpty()).isTrue()
    assertThat(info.actionList.map { it.id }).doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
    assertThat(inner.refreshes).isZero()
  }

  @Test
  fun `span clipped by maxLines cannot inherit or perform Refresh`() {
    val text = "word ".repeat(60) + "tap"
    mount(linkText(text = text, start = text.length - 3, end = text.length), maxLines = 1)
    val provider = provider()
    val info = checkNotNull(provider.createAccessibilityNodeInfo(0))

    assertThat(info.text.isNullOrEmpty()).isTrue()
    assertThat(info.actionList.map { it.id }).doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  @Test
  fun `unexposed and unmounted spans cannot refresh through a retained provider`() {
    val text = linkText()
    mount(text)
    val provider = provider()
    assertThat(provider.createAccessibilityNodeInfo(0)?.actionList?.map { it.id }).contains(REFRESH)

    mount(text, exposeSpans = false)
    assertThat(provider.createAccessibilityNodeInfo(0)?.actionList?.map { it.id })
        .doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()

    mount(text)
    textView.unmount()
    assertThat(provider.createAccessibilityNodeInfo(0)?.actionList?.map { it.id })
        .doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  @Test
  fun `unavailable inner boundaries never forward a span action to the outer parent`() {
    mount(linkText())
    val provider = provider()
    inner.bound = false
    assertUnavailable(provider)
    inner.bound = true
    inner.isEnabled = false
    assertUnavailable(provider)
    inner.isEnabled = true
    inner.visibility = View.INVISIBLE
    assertUnavailable(provider)
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  private fun assertUnavailable(provider: AccessibilityNodeProvider) {
    val info = checkNotNull(provider.createAccessibilityNodeInfo(0))
    assertThat(info.actionList.map { it.id }).doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
  }

  private fun provider(): AccessibilityNodeProvider =
      checkNotNull(textView.accessibilityNodeProvider)

  private fun linkText(
      text: String = "tap here",
      start: Int = 0,
      end: Int = 3,
  ): SpannableString =
      SpannableString(text).apply {
        setSpan(
            object : ClickableSpan() {
              override fun onClick(widget: View) {
                clicks++
              }
            },
            start,
            end,
            Spanned.SPAN_INCLUSIVE_INCLUSIVE,
        )
      }

  private fun mount(
      text: CharSequence,
      exposeSpans: Boolean = true,
      maxLines: Int = Int.MAX_VALUE,
      selectable: Boolean = false,
  ) {
    val widthSpec = View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY)
    val heightSpec = View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY)
    val style =
        TextStyle().apply {
          textSize = 20
          exposeClickableSpansToAccessibility = exposeSpans
          isTextSelectable = selectable
          this.maxLines = maxLines
          ellipsize = if (maxLines == 1) android.text.TextUtils.TruncateAt.END else null
        }
    textView.mount(
        TextMeasurementUtils.layout(textView.context, widthSpec, heightSpec, text, style).second,
    )
    outer.measure(widthSpec, heightSpec)
    outer.layout(0, 0, WIDTH, HEIGHT)
    assertThat(textView.isAttachedToWindow).isTrue()
  }

  private fun nestUnderBoundary(actionId: Int): RefreshBoundary {
    val boundary = RefreshBoundary(textView.context, actionId)
    inner.removeView(textView)
    boundary.addView(textView, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    inner.addView(boundary, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    return boundary
  }

  private fun inheritedActionOwner(onPerform: () -> Unit): AccessibilityDelegateCompat =
      object : AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
          onPerform()
          return super.performAccessibilityAction(host, action, args) ||
              AncestorAccessibilityActions.performAction(host, action, args)
        }
      }

  private fun selectionArguments(start: Int, end: Int): Bundle =
      Bundle().apply {
        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
      }

  private class RefreshBoundary(context: Context, private val actionId: Int = REFRESH) :
      FrameLayout(context), AccessibilityActionProvider {
    var bound = true
    var attempts = 0
    var refreshes = 0

    override fun supportsAccessibilityActionForDescendants(action: Int): Boolean =
        action == actionId

    override fun addAccessibilityActionsForDescendants(info: AccessibilityNodeInfo) {
      if (available()) {
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(actionId, "Refresh"))
      }
    }

    override fun performAccessibilityActionForDescendants(
        action: Int,
        arguments: Bundle?,
    ): Boolean {
      attempts++
      if (action != actionId || !available()) return false
      refreshes++
      return true
    }

    private fun available(): Boolean = bound && isEnabled && isShown
  }

  @Implements(ClipboardManager::class)
  class RecordingClipboardManager : ShadowClipboardManager() {
    val writtenClips = mutableListOf<ClipData>()

    @Implementation
    protected override fun setPrimaryClip(clip: ClipData?) {
      if (clip != null) {
        writtenClips.add(clip)
      }
      super.setPrimaryClip(clip)
    }
  }

  companion object {
    private const val REFRESH = 0x7f0f0101
    private const val SAVE = 0x7f0f0102
    private const val FOCUS_BIT_ACTION = 0x800200C0.toInt()
    private const val WIDTH = 400
    private const val HEIGHT = 100
  }
}
