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

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.view.onClick
import com.facebook.litho.widget.LithoRecyclerView
import com.facebook.litho.widget.collection.CollectionInfraOverride
import com.facebook.litho.widget.collection.LazyList
import com.facebook.rendercore.AccessibilityActionForwardingCollection
import com.facebook.rendercore.AccessibilityActionProvider
import com.facebook.rendercore.InheritedAccessibilityActionOwner
import com.facebook.rendercore.px
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A Litho list mounts [LithoRecyclerView], not `RCRecyclerView`. Before it carried the forwarding
 * marker, an ancestor provider's action was copied onto every row while the list node itself got
 * none - the repetition the nearest-provider routing exists to avoid.
 */
@RunWith(LithoTestRunner::class)
class LithoRecyclerViewInheritedActionsTest {

  @get:Rule val lithoTestRule = LithoTestRule(attachToRealWindow = true)

  private lateinit var outer: RefreshBoundary
  private lateinit var inner: RefreshBoundary

  @Test
  fun `a LazyList carries the inherited action on the list node and no row repeats it`() {
    val rendered = renderList()
    try {
      val list = recyclerOf(rendered)

      assertThat(list).isInstanceOf(AccessibilityActionForwardingCollection::class.java)
      assertThat(offersRefresh(list)).describedAs("list node").isTrue()
      assertThat(descendantsOfferingRefresh(list)).describedAs("row nodes").isEmpty()
    } finally {
      rendered.release()
    }
  }

  @Test
  fun `the legacy collection infra mounts the same list and behaves the same`() {
    val rendered = renderList(infraOverride = CollectionInfraOverride.FORCE_LEGACY)
    try {
      val list = recyclerOf(rendered)

      assertThat(list).isInstanceOf(LithoRecyclerView::class.java)
      assertThat(offersRefresh(list)).describedAs("list node").isTrue()
      assertThat(descendantsOfferingRefresh(list)).describedAs("row nodes").isEmpty()
    } finally {
      rendered.release()
    }
  }

  /**
   * The marker alone does not make a view important for accessibility, and the collection skip only
   * applies under an ancestor the framework reports as important. This asserts the value the list
   * already computes; nothing here sets it.
   */
  @Test
  fun `the mounted list is already important for accessibility`() {
    val rendered = renderList()
    try {
      val list = recyclerOf(rendered)

      assertThat(list.isImportantForAccessibility).isTrue()
      assertThat(list.importantForAccessibility)
          .isNotEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO)
          .isNotEqualTo(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
    } finally {
      rendered.release()
    }
  }

  /** The list sits inside the pull-to-refresh container, so the row walk passes through it. */
  @Test
  fun `the list is mounted below the SectionsRecyclerView container`() {
    val rendered = renderList()
    try {
      val list = recyclerOf(rendered)

      assertThat(list.parent).isInstanceOf(ViewGroup::class.java)
      assertThat((list.parent as View).javaClass.simpleName).isEqualTo("SectionsRecyclerView")
      assertThat(ancestorsOf(list).filterIsInstance<AccessibilityActionForwardingCollection>())
          .describedAs("no other forwarding collection between the rows and this list")
          .isEmpty()
    } finally {
      rendered.release()
    }
  }

  @Test
  fun `a row keeps its own actions while not repeating the inherited one`() {
    val rendered = renderList(clickableRows = true)
    try {
      val list = recyclerOf(rendered)
      val rows = descendantViews(list).filter { node(it)?.isClickable == true }

      assertThat(rows).describedAs("clickable rows").isNotEmpty()
      rows.forEach { row ->
        val info = checkNotNull(node(row))
        assertThat(info.actionList.map { action -> action.id })
            .contains(AccessibilityNodeInfo.ACTION_CLICK)
            .doesNotContain(REFRESH)
      }
    } finally {
      rendered.release()
    }
  }

  @Test
  fun `a declining nearest provider is offered once and the outer one never`() {
    val rendered = renderList()
    try {
      val list = recyclerOf(rendered)
      inner.bound = false

      assertThat(list.performAccessibilityAction(REFRESH, null)).isFalse()

      assertThat(inner.attempts).isEqualTo(1)
      assertThat(outer.attempts).isZero()
    } finally {
      rendered.release()
    }
  }

  @Test
  fun `an available nearest provider refreshes once`() {
    val rendered = renderList()
    try {
      val list = recyclerOf(rendered)

      assertThat(list.performAccessibilityAction(REFRESH, null)).isTrue()

      assertThat(inner.attempts).isEqualTo(1)
      assertThat(inner.refreshes).isEqualTo(1)
      assertThat(outer.attempts).isZero()
    } finally {
      rendered.release()
    }
  }

  @Test
  fun `a supported Compat owner on the list is offered once and its decline is terminal`() {
    val rendered = renderList()
    try {
      val list = recyclerOf(rendered)
      val owner = DecliningMarkedOwner()
      ViewCompat.setAccessibilityDelegate(list, owner)
      inner.bound = false

      assertThat(list.performAccessibilityAction(REFRESH, null)).isFalse()

      assertThat(owner.calls).isEqualTo(1)
      assertThat(inner.attempts).isZero()
      assertThat(outer.attempts).isZero()
    } finally {
      rendered.release()
    }
  }

  @Test
  fun `an unmarked owner on the list still falls back to the provider once`() {
    val rendered = renderList()
    try {
      val list = recyclerOf(rendered)
      val owner = CountingOwner()
      ViewCompat.setAccessibilityDelegate(list, owner)
      inner.bound = false

      assertThat(list.performAccessibilityAction(REFRESH, null)).isFalse()

      assertThat(owner.calls).isEqualTo(1)
      assertThat(inner.attempts).isEqualTo(1)
      assertThat(outer.attempts).isZero()
    } finally {
      rendered.release()
    }
  }

  private fun renderList(
      rows: Int = 5,
      clickableRows: Boolean = false,
      infraOverride: CollectionInfraOverride = CollectionInfraOverride.DEFAULT,
  ): TestLithoView {
    val rendered =
        lithoTestRule.render(widthPx = WIDTH, heightPx = LIST_HEIGHT) {
          LazyList(
              infraOverride = infraOverride,
              style = Style.width(WIDTH.px).height(LIST_HEIGHT.px),
          ) {
            children(items = (0 until rows).toList(), id = { index -> index }) { index ->
              Text(
                  text = "row $index",
                  style =
                      Style.width(WIDTH.px).height(ROW_HEIGHT.px).let { style ->
                        if (clickableRows) style.onClick {} else style
                      },
              )
            }
          }
        }
    lithoTestRule.idle()
    attachUnderProviders(rendered)
    lithoTestRule.idle()
    return rendered
  }

  private fun attachUnderProviders(rendered: TestLithoView) {
    val view = rendered.lithoView
    val parent = view.parent as ViewGroup
    outer = RefreshBoundary(view.context)
    inner = RefreshBoundary(view.context)
    parent.removeView(view)
    inner.addView(view, FrameLayout.LayoutParams(WIDTH, LIST_HEIGHT))
    outer.addView(inner, FrameLayout.LayoutParams(WIDTH, LIST_HEIGHT))
    parent.addView(outer)
    outer.measure(
        View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(LIST_HEIGHT, View.MeasureSpec.EXACTLY),
    )
    outer.layout(0, 0, WIDTH, LIST_HEIGHT)
  }

  private fun recyclerOf(rendered: TestLithoView): RecyclerView =
      checkNotNull(findRecycler(outer)) { "the list mounted no RecyclerView" }

  private fun findRecycler(view: View): RecyclerView? {
    if (view is RecyclerView) return view
    if (view !is ViewGroup) return null
    return (0 until view.childCount).firstNotNullOfOrNull { findRecycler(view.getChildAt(it)) }
  }

  private fun node(view: View): AccessibilityNodeInfo? = view.createAccessibilityNodeInfo()

  private fun offersRefresh(view: View): Boolean =
      node(view)?.actionList?.any { it.id == REFRESH } == true

  private fun descendantViews(root: View): List<View> {
    val found = mutableListOf<View>()
    fun walk(view: View) {
      if (view !== root) found += view
      if (view is ViewGroup) (0 until view.childCount).forEach { walk(view.getChildAt(it)) }
    }
    walk(root)
    return found
  }

  private fun descendantsOfferingRefresh(root: View): List<String> =
      descendantViews(root).filter { offersRefresh(it) }.map { it.javaClass.simpleName }

  private fun ancestorsOf(view: View): List<View> {
    val found = mutableListOf<View>()
    var parent = view.parent
    while (parent is View && parent !== outer) {
      found += parent
      parent = parent.parent
    }
    return found
  }

  private class RefreshBoundary(context: Context) :
      FrameLayout(context), AccessibilityActionProvider {
    var bound = true
    var attempts = 0
    var refreshes = 0

    override fun supportsAccessibilityActionForDescendants(action: Int): Boolean = action == REFRESH

    override fun addAccessibilityActionsForDescendants(info: AccessibilityNodeInfo) {
      if (available()) {
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(REFRESH, "Refresh"))
      }
    }

    override fun performAccessibilityActionForDescendants(
        action: Int,
        arguments: Bundle?,
    ): Boolean {
      attempts++
      if (action != REFRESH || !available()) return false
      refreshes++
      return true
    }

    private fun available(): Boolean = bound && isEnabled && isShown
  }

  private class DecliningMarkedOwner :
      AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
    var calls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      if (action == REFRESH) {
        calls++
        return false
      }
      return super.performAccessibilityAction(host, action, args)
    }
  }

  /**
   * An ordinary delegate: it does not claim ownership and does not route to the provider itself, so
   * the list's own fallback is what offers the action, exactly once.
   */
  private class CountingOwner : AccessibilityDelegateCompat() {
    var calls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      if (action == REFRESH) {
        calls++
        return false
      }
      return super.performAccessibilityAction(host, action, args)
    }
  }

  companion object {
    private const val REFRESH = 0x7f0f0101
    private const val WIDTH = 400
    private const val ROW_HEIGHT = 100
    private const val LIST_HEIGHT = 500
  }
}
