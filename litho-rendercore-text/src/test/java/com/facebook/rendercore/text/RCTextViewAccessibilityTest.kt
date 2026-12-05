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

import android.text.Spannable
import android.text.Spanned
import android.text.style.ClickableSpan
import android.text.style.TtsSpan
import android.text.style.URLSpan
import android.view.View
import android.view.accessibility.AccessibilityEvent
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.accessibility.AccessibilityNodeProviderCompat
import com.facebook.rendercore.HostView
import com.facebook.rendercore.RenderCoreConfig
import com.facebook.rendercore.testing.RenderCoreTestRule
import com.facebook.rendercore.text.accessibility.RCAccessibleClickableSpan
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RCTextViewAccessibilityTest {

  @Rule @JvmField val renderCoreTestRule = RenderCoreTestRule()

  private val clickedLinks = ArrayList<String>()

  @Before
  fun enableGate() {
    RenderCoreConfig.keepInlineLinksOutOfHostAccessibilityText = true
  }

  @After
  fun resetGate() {
    RenderCoreConfig.keepInlineLinksOutOfHostAccessibilityText = false
  }

  private fun link(label: String): ClickableSpan =
      object : RCAccessibleClickableSpan(null) {
        override fun onClick(widget: View) {
          clickedLinks.add(label)
        }
      }

  /** "Read our Privacy Policy and Terms." with two links and a TtsSpan over the whole text. */
  private fun render(
      exposeClickableSpans: Boolean = true,
      accessibilityLabel: String? = null,
  ): RCTextView {
    val text = Spannable.Factory.getInstance().newSpannable(TEXT)
    text.setSpan(TtsSpan.TextBuilder(TEXT).build(), 0, TEXT.length, 0)
    text.setSpan(link("privacy"), PRIVACY_START, PRIVACY_END, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    text.setSpan(link("terms"), TERMS_START, TERMS_END, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    val style = TextStyle()
    style.textSize = 20
    style.exposeClickableSpansToAccessibility = exposeClickableSpans
    style.accessibilityLabel = accessibilityLabel
    renderCoreTestRule
        .useRootNode(RichTextPrimitive(id = 1, text = text, style = style))
        .setSizePx(1000, 200)
        .render()
    return (renderCoreTestRule.rootHost as HostView).getChildAt(0) as RCTextView
  }

  private fun provider(view: RCTextView): AccessibilityNodeProviderCompat = checkNotNull(
      checkNotNull(ViewCompat.getAccessibilityDelegate(view)).getAccessibilityNodeProvider(view),
  )

  // ExploreByTouchHelper.HOST_ID is View.NO_ID.
  private fun hostNode(view: RCTextView): AccessibilityNodeInfoCompat =
      checkNotNull(provider(view).createAccessibilityNodeInfo(View.NO_ID))

  private fun <T> spansIn(text: CharSequence?, type: Class<T>): Array<T> {
    assertThat(text).isInstanceOf(Spanned::class.java)
    val spanned = text as Spanned
    return spanned.getSpans(0, spanned.length, type)
  }

  @Test
  fun `host text leaves out links that have their own node`() {
    val host = hostNode(render())

    assertThat(host.text.toString()).isEqualTo(TEXT)
    assertThat(spansIn(host.text, ClickableSpan::class.java)).isEmpty()
  }

  @Test
  fun `host text keeps other spans`() {
    val host = hostNode(render())

    assertThat(spansIn(host.text, TtsSpan::class.java)).hasSize(1)
  }

  @Test
  fun `accessibility event text leaves out links that have their own node`() {
    val view = render()
    // The non-deprecated constructor needs API 30, and these tests also run on SDK 27.
    @Suppress("DEPRECATION") val event = AccessibilityEvent.obtain()

    ViewCompat.getAccessibilityDelegate(view)!!.onPopulateAccessibilityEvent(view, event)

    assertThat(event.text).hasSize(1)
    assertThat(spansIn(event.text[0], ClickableSpan::class.java)).isEmpty()
    assertThat(spansIn(event.text[0], TtsSpan::class.java)).hasSize(1)
  }

  @Test
  fun `each link keeps its own node with the link role and still activates`() {
    val view = render()
    val provider = provider(view)

    val privacy = checkNotNull(provider.createAccessibilityNodeInfo(0))
    val terms = checkNotNull(provider.createAccessibilityNodeInfo(1))

    assertThat(privacy.text.toString()).isEqualTo("Privacy Policy")
    assertThat(terms.text.toString()).isEqualTo("Terms")
    assertThat(privacy.isClickable).isTrue()
    assertThat(privacy.isFocusable).isTrue()
    assertThat(privacy.className).isEqualTo("android.widget.Button")
    // Only the Link role sets a role description; a span with no role defaults to Link.
    assertThat(privacy.roleDescription).isNotEmpty()
    assertThat(privacy.actionList).contains(AccessibilityActionCompat.ACTION_CLICK)

    assertThat(terms.isClickable).isTrue()
    assertThat(terms.isFocusable).isTrue()
    assertThat(terms.roleDescription).isNotEmpty()
    assertThat(terms.actionList).contains(AccessibilityActionCompat.ACTION_CLICK)

    assertThat(provider.performAction(0, AccessibilityNodeInfoCompat.ACTION_CLICK, null)).isTrue()
    assertThat(provider.performAction(1, AccessibilityNodeInfoCompat.ACTION_CLICK, null)).isTrue()
    assertThat(clickedLinks).containsExactly("privacy", "terms")
  }

  /** Records each click and handles only [handled], like an app's listener. */
  private class RecordingListener(private val handled: ClickableSpan?) : ClickableSpanListener {
    val clicks = ArrayList<ClickableSpan>()

    override fun onClick(span: ClickableSpan, view: View): Boolean {
      clicks.add(span)
      return span === handled
    }
  }

  private fun renderWithListener(
      privacy: ClickableSpan,
      terms: ClickableSpan,
      listener: ClickableSpanListener,
  ): AccessibilityNodeProviderCompat {
    val text = Spannable.Factory.getInstance().newSpannable(TEXT)
    text.setSpan(privacy, PRIVACY_START, PRIVACY_END, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    text.setSpan(terms, TERMS_START, TERMS_END, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    renderCoreTestRule
        .useRootNode(
            RichTextPrimitive(id = 1, text = text, style = TextStyle().apply { textSize = 20 }),
        )
        .setSizePx(1000, 200)
        .render()
    val view = (renderCoreTestRule.rootHost as HostView).getChildAt(0) as RCTextView
    view.setClickableSpanListener(listener)
    return provider(view)
  }

  @Test
  fun `a link click goes through the clickable span listener first`() {
    val privacy = link("privacy")
    val terms = link("terms")
    val listener = RecordingListener(handled = privacy)
    val provider = renderWithListener(privacy, terms, listener)

    assertThat(provider.performAction(0, AccessibilityNodeInfoCompat.ACTION_CLICK, null)).isTrue()
    assertThat(provider.performAction(1, AccessibilityNodeInfoCompat.ACTION_CLICK, null)).isTrue()

    assertThat(listener.clicks).containsExactly(privacy, terms)
    // The listener handled the privacy link, so only the terms link falls back to its onClick.
    assertThat(clickedLinks).containsExactly("terms")
  }

  @Test
  fun `a link click skips the clickable span listener when the gate is off`() {
    RenderCoreConfig.keepInlineLinksOutOfHostAccessibilityText = false
    val privacy = link("privacy")
    val listener = RecordingListener(handled = privacy)
    val provider = renderWithListener(privacy, link("terms"), listener)

    assertThat(provider.performAction(0, AccessibilityNodeInfoCompat.ACTION_CLICK, null)).isTrue()

    assertThat(listener.clicks).isEmpty()
    assertThat(clickedLinks).containsExactly("privacy")
  }

  @Test
  fun `a long clickable link activates its long click`() {
    val text = Spannable.Factory.getInstance().newSpannable(TEXT)
    text.setSpan(
        object : LongClickableSpan() {
          override fun onClick(widget: View) {
            clickedLinks.add("click")
          }

          override fun onLongClick(view: View): Boolean {
            clickedLinks.add("long click")
            return true
          }
        },
        PRIVACY_START,
        PRIVACY_END,
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
    )
    renderCoreTestRule
        .useRootNode(
            RichTextPrimitive(id = 1, text = text, style = TextStyle().apply { textSize = 20 }),
        )
        .setSizePx(1000, 200)
        .render()
    val provider = provider((renderCoreTestRule.rootHost as HostView).getChildAt(0) as RCTextView)

    val node = checkNotNull(provider.createAccessibilityNodeInfo(0))
    assertThat(node.isLongClickable).isTrue()
    assertThat(node.actionList).contains(AccessibilityActionCompat.ACTION_LONG_CLICK)
    assertThat(provider.performAction(0, AccessibilityNodeInfoCompat.ACTION_LONG_CLICK, null))
        .isTrue()
    assertThat(clickedLinks).containsExactly("long click")
  }

  @Test
  fun `host text leaves out a URLSpan that has its own node`() {
    val text = Spannable.Factory.getInstance().newSpannable(TEXT)
    text.setSpan(
        URLSpan("https://www.facebook.com/privacy"),
        PRIVACY_START,
        PRIVACY_END,
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
    )
    renderCoreTestRule
        .useRootNode(
            RichTextPrimitive(id = 1, text = text, style = TextStyle().apply { textSize = 20 }),
        )
        .setSizePx(1000, 200)
        .render()
    val view = (renderCoreTestRule.rootHost as HostView).getChildAt(0) as RCTextView

    assertThat(spansIn(hostNode(view).text, ClickableSpan::class.java)).isEmpty()
    assertThat(provider(view).createAccessibilityNodeInfo(0)!!.text.toString())
        .isEqualTo("Privacy Policy")
  }

  @Test
  fun `accessibility label stays the content description`() {
    val view = render(accessibilityLabel = LABEL)
    val host = hostNode(view)

    // Robolectric leaves contentDescription off this host node with or without this change, so the
    // view's own value is what is checked here.
    assertThat(view.contentDescription.toString()).isEqualTo(LABEL)
    assertThat(spansIn(host.text, ClickableSpan::class.java)).isEmpty()
    assertThat(provider(view).createAccessibilityNodeInfo(0)!!.text.toString())
        .isEqualTo("Privacy Policy")
  }

  @Test
  fun `host text keeps links when they are not exposed as nodes`() {
    val host = hostNode(render(exposeClickableSpans = false))

    // The host is then the only way to reach the links.
    assertThat(spansIn(host.text, ClickableSpan::class.java)).hasSize(2)
  }

  @Test
  fun `host text keeps a link cut off by maxLines`() {
    val text = Spannable.Factory.getInstance().newSpannable(TWO_LINE_TEXT)
    val privacy = link("privacy")
    val terms = link("terms")
    text.setSpan(privacy, PRIVACY_START, PRIVACY_END, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    val termsStart = TWO_LINE_TEXT.indexOf("Terms")
    text.setSpan(terms, termsStart, termsStart + 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    renderCoreTestRule
        .useRootNode(
            RichTextPrimitive(
                id = 1,
                text = text,
                style =
                    TextStyle().apply {
                      textSize = 20
                      maxLines = 1
                    },
            ),
        )
        .setSizePx(1000, 200)
        .render()
    val view = (renderCoreTestRule.rootHost as HostView).getChildAt(0) as RCTextView
    @Suppress("DEPRECATION") val event = AccessibilityEvent.obtain()

    ViewCompat.getAccessibilityDelegate(view)!!.onPopulateAccessibilityEvent(view, event)
    val host = hostNode(view)

    // The cut-off link has no node, so the host text is the only way to reach it.
    assertThat(spansIn(host.text, ClickableSpan::class.java)).containsExactly(terms)
    assertThat(spansIn(event.text[0], ClickableSpan::class.java)).containsExactly(terms)
    assertThat(host.childCount).isEqualTo(1)
    val privacyNode = checkNotNull(provider(view).createAccessibilityNodeInfo(0))
    assertThat(privacyNode.text.toString()).isEqualTo("Privacy Policy")
    assertThat(privacyNode.isFocusable).isTrue()
    assertThat(privacyNode.actionList).contains(AccessibilityActionCompat.ACTION_CLICK)
  }

  @Test
  fun `host text keeps links when the gate is off`() {
    RenderCoreConfig.keepInlineLinksOutOfHostAccessibilityText = false
    val view = render()
    @Suppress("DEPRECATION") val event = AccessibilityEvent.obtain()

    ViewCompat.getAccessibilityDelegate(view)!!.onPopulateAccessibilityEvent(view, event)

    assertThat(spansIn(hostNode(view).text, ClickableSpan::class.java)).hasSize(2)
    assertThat(spansIn(event.text[0], ClickableSpan::class.java)).hasSize(2)
  }

  companion object {
    private const val TEXT = "Read our Privacy Policy and Terms."
    private const val TWO_LINE_TEXT = "Read our Privacy Policy.\nSee our Terms."
    private const val PRIVACY_START = 9
    private const val PRIVACY_END = 23
    private const val TERMS_START = 28
    private const val TERMS_END = 33
    private const val LABEL = "Read our privacy policy and terms"
  }
}
