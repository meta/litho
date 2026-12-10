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
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ClickableSpan
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeProviderCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerViewAccessibilityDelegate
import androidx.test.core.app.ApplicationProvider
import com.facebook.litho.accessibility.accessibilityRole
import com.facebook.litho.config.ComponentsConfiguration
import com.facebook.litho.core.height
import com.facebook.litho.core.width
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.rendercore.AccessibilityActionProvider
import com.facebook.rendercore.AncestorAccessibilityActions
import com.facebook.rendercore.InheritedAccessibilityActionOwner
import com.facebook.rendercore.RenderTreeNode
import com.facebook.rendercore.primitives.FixedSizeLayoutBehavior
import com.facebook.rendercore.primitives.MountBehavior
import com.facebook.rendercore.primitives.Primitive
import com.facebook.rendercore.primitives.ViewAllocator
import com.facebook.rendercore.px
import com.facebook.rendercore.simplelist.RCRecyclerView
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAccessibilityManager

@RunWith(LithoTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComponentAccessibilityInheritedActionsTest {

  @get:Rule val lithoTestRule = LithoTestRule(attachToRealWindow = true)

  private var previousUsePrimitiveText = false
  private lateinit var shadowManager: ShadowAccessibilityManager
  private lateinit var outer: RefreshBoundary
  private lateinit var inner: RefreshBoundary
  private var clicks = 0

  @Before
  fun setUp() {
    previousUsePrimitiveText = ComponentsConfiguration.usePrimitiveText
    ComponentsConfiguration.usePrimitiveText = false
    shadowManager =
        Shadows.shadowOf(
            ApplicationProvider.getApplicationContext<Context>()
                .getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager,
        )
    shadowManager.setEnabled(true)
    shadowManager.setTouchExplorationEnabled(true)
    AccessibilityUtils.invalidateCachedIsAccessibilityEnabled()
  }

  @After
  fun tearDown() {
    ComponentsConfiguration.usePrimitiveText = previousUsePrimitiveText
    shadowManager.setTouchExplorationEnabled(false)
    shadowManager.setEnabled(false)
    AccessibilityUtils.invalidateCachedIsAccessibilityEnabled()
  }

  @Test
  fun `extra node is still created under a provider whose action ID would set a focus bit`() {
    val rendered = renderSpan(innerActionId = FOCUS_BIT_ACTION)
    val provider = checkNotNull(virtualHost(rendered.lithoView).accessibilityNodeProvider)

    val info = checkNotNull(provider.createAccessibilityNodeInfo(0))

    assertThat(info.text.toString()).isEqualTo("tap")
    assertThat(info.actionList.map { it.id }).doesNotContain(FOCUS_BIT_ACTION)
  }

  @Test
  fun `valid extra-node Refresh needs only accessibility focus and targets the inner parent`() {
    val rendered = renderSpan()
    val host = virtualHost(rendered.lithoView)
    val provider = checkNotNull(host.accessibilityNodeProvider)
    val before = checkNotNull(provider.createAccessibilityNodeInfo(0))

    assertThat(ViewCompat.getAccessibilityDelegate(host))
        .isInstanceOf(ComponentAccessibilityDelegate::class.java)
    assertThat(before.text.toString()).isEqualTo("tap")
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
    assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)).isNull()
    val after = checkNotNull(provider.createAccessibilityNodeInfo(0))
    assertThat(after.text.toString()).isEqualTo(before.text.toString())
    assertThat(after.className.toString()).isEqualTo(before.className.toString())
    assertThat(after.isClickable).isEqualTo(before.isClickable)
  }

  @Test
  fun `ordinary span click keeps its existing input-focus dispatch path`() {
    val rendered = renderSpan()
    val host = virtualHost(rendered.lithoView)
    val provider = checkNotNull(host.accessibilityNodeProvider)
    host.isFocusableInTouchMode = true
    assertThat(host.requestFocus()).isTrue()
    assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)).isNotNull()
    assertThat(provider.performAction(0, AccessibilityNodeInfo.ACTION_CLEAR_FOCUS, null)).isTrue()
    assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)).isNull()

    assertThat(provider.performAction(0, AccessibilityNodeInfo.ACTION_FOCUS, null)).isTrue()
    assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)).isNotNull()
    assertThat(provider.performAction(0, AccessibilityNodeInfo.ACTION_CLICK, null)).isTrue()
    assertThat(clicks).isEqualTo(1)
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  @Test
  fun `in-range blank placeholder from a clipped span never inherits or performs Refresh`() {
    val text = "word ".repeat(60) + "tap"
    val rendered = renderSpan(text = text, start = text.length - 3, end = text.length, maxLines = 1)
    val provider = checkNotNull(virtualHost(rendered.lithoView).accessibilityNodeProvider)

    assertThat(
        provider.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID)?.childCount,
    )
        .isEqualTo(1)
    val placeholder = checkNotNull(provider.createAccessibilityNodeInfo(0))
    assertThat(placeholder.text.isNullOrEmpty()).isTrue()
    assertThat(placeholder.contentDescription.isNullOrEmpty()).isTrue()
    assertThat(placeholder.actionList.map { it.id }).doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  @Test
  fun `disabled populated extra node cannot list or invoke direct-fallback Refresh`() {
    val rendered = renderSpan()
    val host = virtualHost(rendered.lithoView) as ComponentHost
    val provider = checkNotNull(host.accessibilityNodeProvider)
    val baseline = checkNotNull(provider.createAccessibilityNodeInfo(0))
    assertThat(baseline.text.toString()).isEqualTo("tap")
    assertThat(baseline.isEnabled).isTrue()
    assertThat(baseline.isVisibleToUser).isTrue()
    assertThat(baseline.actionList.map { it.id }).contains(REFRESH)
    val item = checkNotNull(host.accessibleMountItem)
    val originalNode = item.renderTreeNode
    val originalUnit = originalNode.renderUnit as MountSpecLithoRenderUnit
    val disabledOwner = spy(originalUnit.component as SpecGeneratedComponent)
    var populations = 0
    doAnswer { invocation ->
          invocation.callRealMethod()
          invocation.getArgument<AccessibilityNodeInfoCompat>(1).isEnabled = false
          populations++
          null
        }
        .whenever(disabledOwner)
        .onPopulateExtraAccessibilityNode(anyOrNull(), any(), any(), any(), any(), anyOrNull())
    val disabledUnit =
        MountSpecLithoRenderUnit.create(
            id = originalUnit.id,
            component = disabledOwner,
            commonDynamicProps = originalUnit.commonDynamicProps,
            context = originalUnit.componentContext,
            nodeInfo = originalUnit.nodeInfo,
            flags = originalUnit.flags,
            importantForAccessibility = originalUnit.importantForAccessibility,
            updateState = originalUnit.updateState,
            contentVersion = originalUnit.contentVersion,
            debugKey = originalUnit.debugKey,
        )
    item.update(
        RenderTreeNode(
            parent = originalNode.parent,
            renderUnit = disabledUnit,
            layoutData = originalNode.layoutData,
            bounds = originalNode.bounds,
            resolvedPadding = originalNode.resolvedPadding,
            positionInParent = originalNode.positionInParent,
            poolScope = originalNode.poolScope,
            isFastPathEligible = originalNode.isFastPathEligible,
        ),
    )
    try {
      val disabled = checkNotNull(provider.createAccessibilityNodeInfo(0))
      assertThat(populations).isPositive()
      assertThat(disabled.text.toString()).isEqualTo("tap")
      assertThat(disabled.isVisibleToUser).isTrue()
      assertThat(disabled.isEnabled).isFalse()
      assertThat(disabled.actionList.map { it.id }).doesNotContain(REFRESH)
      assertThat(provider.performAction(0, REFRESH, null)).isFalse()
      assertThat(inner.refreshes).isZero()
      assertThat(outer.refreshes).isZero()
    } finally {
      item.update(originalNode)
      rendered.release()
    }
  }

  @Test
  fun `provider computes visibility after extra-node population and keeps Refresh usable`() {
    val rendered = renderSpan()
    val host = virtualHost(rendered.lithoView) as ComponentHost
    val provider = checkNotNull(host.accessibilityNodeProvider)
    val item = checkNotNull(host.accessibleMountItem)
    val originalNode = item.renderTreeNode
    val originalUnit = originalNode.renderUnit as MountSpecLithoRenderUnit
    val owner = spy(originalUnit.component as SpecGeneratedComponent)
    val visibilityAtPopulation = mutableListOf<Boolean>()
    var enabled = true
    doAnswer { invocation ->
          val node = invocation.getArgument<AccessibilityNodeInfoCompat>(1)
          val originalVisibility = node.isVisibleToUser
          visibilityAtPopulation.add(originalVisibility)
          invocation.callRealMethod()
          node.isVisibleToUser = originalVisibility
          node.isEnabled = enabled
          null
        }
        .whenever(owner)
        .onPopulateExtraAccessibilityNode(anyOrNull(), any(), any(), any(), any(), anyOrNull())
    val unit =
        MountSpecLithoRenderUnit.create(
            id = originalUnit.id,
            component = owner,
            commonDynamicProps = originalUnit.commonDynamicProps,
            context = originalUnit.componentContext,
            nodeInfo = originalUnit.nodeInfo,
            flags = originalUnit.flags,
            importantForAccessibility = originalUnit.importantForAccessibility,
            updateState = originalUnit.updateState,
            contentVersion = originalUnit.contentVersion,
            debugKey = originalUnit.debugKey,
        )
    item.update(
        RenderTreeNode(
            parent = originalNode.parent,
            renderUnit = unit,
            layoutData = originalNode.layoutData,
            bounds = originalNode.bounds,
            resolvedPadding = originalNode.resolvedPadding,
            positionInParent = originalNode.positionInParent,
            poolScope = originalNode.poolScope,
            isFastPathEligible = originalNode.isFastPathEligible,
        ),
    )
    try {
      val visible = checkNotNull(provider.createAccessibilityNodeInfo(0))
      assertThat(visibilityAtPopulation).containsOnly(false)
      assertThat(visible.text.toString()).isEqualTo("tap")
      assertThat(visible.isEnabled).isTrue()
      assertThat(visible.isVisibleToUser).isTrue()
      assertThat(visible.actionList.map { it.id }).contains(REFRESH)
      assertThat(provider.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)).isNull()
      assertThat(provider.performAction(0, REFRESH, null)).isTrue()
      assertThat(inner.refreshes).isEqualTo(1)
      assertThat(outer.refreshes).isZero()

      inner.bound = false
      val unavailable = checkNotNull(provider.createAccessibilityNodeInfo(0))
      assertThat(unavailable.isVisibleToUser).isTrue()
      assertThat(unavailable.actionList.map { it.id }).doesNotContain(REFRESH)
      assertThat(provider.performAction(0, REFRESH, null)).isFalse()

      inner.bound = true
      enabled = false
      val disabled = checkNotNull(provider.createAccessibilityNodeInfo(0))
      assertThat(disabled.text.toString()).isEqualTo("tap")
      assertThat(disabled.isVisibleToUser).isTrue()
      assertThat(disabled.isEnabled).isFalse()
      assertThat(disabled.actionList.map { it.id }).doesNotContain(REFRESH)
      assertThat(provider.performAction(0, REFRESH, null)).isFalse()
      assertThat(visibilityAtPopulation).containsOnly(false)
      assertThat(inner.refreshes).isEqualTo(1)
      assertThat(outer.refreshes).isZero()
    } finally {
      item.update(originalNode)
      rendered.release()
    }
  }

  @Test
  fun `zero-length extra node never inherits or performs Refresh`() {
    val rendered = renderSpan(start = 3, end = 3)
    val provider = checkNotNull(virtualHost(rendered.lithoView).accessibilityNodeProvider)
    val placeholder = checkNotNull(provider.createAccessibilityNodeInfo(0))

    assertThat(placeholder.text.isNullOrEmpty()).isTrue()
    assertThat(placeholder.contentDescription.isNullOrEmpty()).isTrue()
    assertThat(placeholder.actionList.map { it.id }).doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
    assertThat(inner.refreshes).isZero()
  }

  @Test
  fun `negative and out-of-range extra-node IDs cannot Refresh`() {
    val rendered = renderSpan()
    val provider = checkNotNull(virtualHost(rendered.lithoView).accessibilityNodeProvider)
    for (id in listOf(-2, 1, Int.MAX_VALUE)) {
      val info = checkNotNull(provider.createAccessibilityNodeInfo(id))
      assertThat(info.actionList.map { it.id }).doesNotContain(REFRESH)
      assertThat(provider.performAction(id, REFRESH, null)).isFalse()
    }
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  @Test
  fun `retained extra-node provider cannot Refresh after spans stop being exposed`() {
    val spanned = linkText()
    val rendered = renderSpan(spanned = spanned)
    val provider = checkNotNull(virtualHost(rendered.lithoView).accessibilityNodeProvider)
    assertThat(provider.createAccessibilityNodeInfo(0)?.actionList?.map { it.id }).contains(REFRESH)

    rendered.setRoot(textComponent(spanned, exposeSpans = false))
    lithoTestRule.idle()

    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
  }

  @Test
  fun `disabled hidden and unbound inner boundaries cannot fall through to the outer parent`() {
    val rendered = renderSpan()
    val provider = checkNotNull(virtualHost(rendered.lithoView).accessibilityNodeProvider)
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

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun `wrapped host owner retains same-ID action metadata and dispatch precedence`() {
    val rendered = renderSpan()
    val host = View(lithoTestRule.context.androidContext)
    inner.addView(host, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    var ownerCalls = 0
    val ownerProvider =
        object : AccessibilityNodeProviderCompat() {
          override fun createAccessibilityNodeInfo(
              virtualViewId: Int,
          ): AccessibilityNodeInfoCompat? {
            if (virtualViewId != AccessibilityNodeProvider.HOST_VIEW_ID) return null
            val node =
                AccessibilityNodeInfoCompat.wrap(
                    checkNotNull(View(host.context).createAccessibilityNodeInfo()),
                )
            node.setSource(host)
            checkNotNull(ViewCompat.getAccessibilityDelegate(host))
                .onInitializeAccessibilityNodeInfo(host, node)
            return node
          }
        }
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

          override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProviderCompat =
              ownerProvider
        }
    val delegate = ComponentAccessibilityDelegate(
        view = host,
        originalFocus = host.focusable,
        originalImportantForAccessibility = host.importantForAccessibility,
        wrappedDelegate = owner,
    )
    ViewCompat.setAccessibilityDelegate(host, delegate)
    val importance = host.importantForAccessibility
    val focusable = host.focusable
    val info = AccessibilityNodeInfoCompat.wrap(checkNotNull(host.createAccessibilityNodeInfo()))

    assertThat(info.actionList.filter { it.id == REFRESH }.map { it.label.toString() })
        .containsExactly("Save")
    assertThat(info.contentDescription.toString()).isEqualTo("Owner description")
    assertThat(info.isHeading).isTrue()
    assertThat(host.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.refreshes).isZero()
    assertThat(outer.refreshes).isZero()
    assertThat(delegate.getAccessibilityNodeProvider(host)).isSameAs(ownerProvider)
    assertThat(ViewCompat.getAccessibilityDelegate(host)).isSameAs(delegate)
    assertThat(host.focusable).isEqualTo(focusable)
    assertThat(host.importantForAccessibility).isEqualTo(importance)
    rendered.release()
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun `declining provider is offered Refresh once through a wrapped inherited-action owner`() {
    val rendered = renderSpan()
    val host = View(lithoTestRule.context.androidContext)
    inner.addView(host, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    var ownerCalls = 0
    val owner =
        object : AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            ownerCalls++
            return super.performAccessibilityAction(host, action, args) ||
                AncestorAccessibilityActions.performAction(host, action, args)
          }
        }
    ViewCompat.setAccessibilityDelegate(host, hostDelegate(host, owner))
    inner.bound = false

    assertThat(host.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()

    ViewCompat.setAccessibilityDelegate(host, hostDelegate(host, AccessibilityDelegateCompat()))
    assertThat(host.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(2)
    assertThat(outer.attempts).isZero()
    rendered.release()
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun `re-entrant action does not make the host re-offer a request its wrapped owner declined`() {
    val rendered = renderSpan()
    val host = View(lithoTestRule.context.androidContext)
    inner.addView(host, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    var ownerCalls = 0
    val owner =
        object : AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            ownerCalls++
            return false
          }
        }
    val delegate = hostDelegate(host, owner)
    var reentered = false
    delegate.setNodeInfo(
        NodeInfo().apply {
          performAccessibilityActionHandler =
              eventHandlerWithReturn<PerformAccessibilityActionEvent, Boolean> { event ->
                if (reentered) {
                  false
                } else {
                  reentered = true
                  val handledByOwner =
                      event.superDelegate.performAccessibilityAction(
                          event.host,
                          event.action,
                          event.args,
                      )
                  // Re-enters this same delegate before the outer call reads its own state.
                  event.host.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
                  handledByOwner
                }
              }
        },
    )
    ViewCompat.setAccessibilityDelegate(host, delegate)

    assertThat(host.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(reentered).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.attempts).isZero()
    assertThat(inner.refreshes).isZero()
    assertThat(outer.attempts).isZero()
    rendered.release()
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun `handler deferring to super follows the wrapped owner instead of running its own fallback`() {
    val rendered = renderSpan()
    val host = View(lithoTestRule.context.androidContext)
    inner.addView(host, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    var ownerResult = true
    var ownerCalls = 0
    val inheritedOwner =
        object : AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            ownerCalls++
            return ownerResult
          }
        }
    val plainOwner =
        object : AccessibilityDelegateCompat() {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            ownerCalls++
            return false
          }
        }
    val deferToSuper =
        NodeInfo().apply {
          performAccessibilityActionHandler =
              eventHandlerWithReturn<PerformAccessibilityActionEvent, Boolean> { event ->
                event.superDelegate.performAccessibilityAction(event.host, event.action, event.args)
              }
        }

    ViewCompat.setAccessibilityDelegate(
        host,
        hostDelegate(host, inheritedOwner).apply { setNodeInfo(deferToSuper) },
    )
    assertThat(host.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(1)
    assertThat(inner.attempts).isZero()
    assertThat(inner.refreshes).isZero()

    ownerResult = false
    assertThat(host.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(ownerCalls).isEqualTo(2)
    assertThat(inner.attempts).isZero()

    ViewCompat.setAccessibilityDelegate(
        host,
        hostDelegate(host, plainOwner).apply { setNodeInfo(deferToSuper) },
    )
    assertThat(host.performAccessibilityAction(REFRESH, null)).isTrue()
    assertThat(ownerCalls).isEqualTo(3)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(inner.refreshes).isEqualTo(1)
    assertThat(outer.attempts).isZero()
    rendered.release()
  }

  /**
   * This fixture enables primitive Text and installs a Litho delegate through its accessibility
   * role, exercising `RCTextAccessibilityDelegate -> ComponentAccessibilityDelegate -> provider`.
   * `setUp` disables primitive Text for the other tests in this class.
   */
  @Test
  fun `primitive Text inside Litho offers a declining provider Refresh once`() {
    ComponentsConfiguration.usePrimitiveText = true
    // a role makes Litho install its delegate on the Text
    val rendered = renderSpan(textStyle = Style.accessibilityRole(AccessibilityRole.BUTTON))
    try {
      val textView = checkNotNull(findVirtualHost(rendered.lithoView))
      inner.bound = false

      assertThat(textView.performAccessibilityAction(REFRESH, null)).isFalse()
      assertThat(inner.attempts).isEqualTo(1)
      assertThat(outer.attempts).isZero()
    } finally {
      rendered.release()
    }
  }

  @Test
  fun `scroll-disabled list repopulates its node after Litho refreshes delegates`() {
    withScrollDisabledAndReregisteredList { list ->
      val info = checkNotNull(list.createAccessibilityNodeInfo())

      assertThat(info.className).isEqualTo(AccessibilityRole.LIST)
      assertThat(info.contentDescription).isEqualTo("Original list description")
      assertThat(info.isScrollable).isFalse()
      assertThat(info.actionList.map { it.id })
          .doesNotContain(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
      assertThat(info.actionList.filter { it.id == REFRESH }.map { it.label.toString() })
          .containsExactly("Original list action")

      list.setIsScrollEnabled(true)
      val restored = checkNotNull(list.createAccessibilityNodeInfo())
      assertThat(restored.isScrollable).isTrue()
      assertThat(restored.actionList.map { it.id })
          .contains(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }
  }

  @Test
  fun `scroll-disabled list dispatches a non-scroll action once after Litho refreshes delegates`() {
    withScrollDisabledAndReregisteredList { list ->
      assertThat(list.performAccessibilityAction(REFRESH, null)).isTrue()
      assertThat(list.actionCalls).isEqualTo(1)

      list.setIsScrollEnabled(true)
      assertThat(list.performAccessibilityAction(REFRESH, null)).isTrue()
      assertThat(list.actionCalls).isEqualTo(2)
    }
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun lithoOwnedItem_declinesRefreshOnceAfterSameHolderRebindWhileDisabled() {
    assertLithoOwnedItemDeclinesRefreshAfterRebind(restoreScrolling = false)
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun lithoOwnedItem_declinesRefreshOnceAfterRestoringScroll() {
    assertLithoOwnedItemDeclinesRefreshAfterRebind(restoreScrolling = true)
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun lithoOwnedItem_populatesNodeOnceAfterSameHolderRebindWhileDisabled() {
    assertLithoOwnedItemDeclinesRefreshAfterRebind(restoreScrolling = false, inspectNode = true)
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun lithoOwnedItem_parentActionTakesPriorityOverRefreshProvider() {
    assertLithoOwnedItemDeclinesRefreshAfterRebind(restoreScrolling = false, parentHandles = true)
  }

  @RequiresApi(Build.VERSION_CODES.O)
  @Test
  fun lithoOwnedItem_nestedActionAfterReenableStillReachesParent() {
    assertLithoOwnedItemDeclinesRefreshAfterRebind(
        restoreScrolling = false,
        dispatchAfterEnable = true,
    )
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun assertLithoOwnedItemDeclinesRefreshAfterRebind(
      restoreScrolling: Boolean,
      inspectNode: Boolean = false,
      parentHandles: Boolean = false,
      dispatchAfterEnable: Boolean = false,
  ) {
    val context = lithoTestRule.context.androidContext
    val boundary = RefreshBoundary(context).apply { bound = false }
    val parentList = RecyclerView(context)
    boundary.addView(parentList)
    val item = RCRecyclerView(context)
    val holder = object : RecyclerView.ViewHolder(item) {}
    val delegatesAtBind = mutableListOf<AccessibilityDelegateCompat?>()
    val adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun getItemCount(): Int = 1

          override fun onCreateViewHolder(
              parent: ViewGroup,
              viewType: Int,
          ): RecyclerView.ViewHolder {
            item.layoutParams = RecyclerView.LayoutParams(WIDTH, HEIGHT)
            return holder
          }

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            delegatesAtBind.add(ViewCompat.getAccessibilityDelegate(holder.itemView))
          }
        }
    var itemLayoutManagerCalls = 0
    var nestedParentCalls = 0
    val nestedAction = AccessibilityNodeInfo.ACTION_CLICK
    var exerciseAfterRebind = false
    var nestedHandled = false
    var itemNodePopulations = 0
    parentList.layoutManager =
        object : LinearLayoutManager(context) {
              override fun onInitializeAccessibilityNodeInfoForItem(
                  recycler: RecyclerView.Recycler,
                  state: RecyclerView.State,
                  host: View,
                  info: AccessibilityNodeInfoCompat,
              ) {
                if (host === item) itemNodePopulations++
                super.onInitializeAccessibilityNodeInfoForItem(recycler, state, host, info)
              }

              override fun performAccessibilityActionForItem(
                  recycler: RecyclerView.Recycler,
                  state: RecyclerView.State,
                  view: View,
                  action: Int,
                  args: Bundle?,
              ): Boolean {
                if (view === item && action == nestedAction) {
                  nestedParentCalls++
                  return true
                }
                if (view === item && action == REFRESH) {
                  itemLayoutManagerCalls++
                  return exerciseAfterRebind && parentHandles
                }
                return false
              }
            }
            .apply { isItemPrefetchEnabled = false }
    parentList.itemAnimator = null
    parentList.adapter = adapter

    fun layoutParent() {
      parentList.measure(
          View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY),
      )
      parentList.layout(0, 0, WIDTH, HEIGHT)
      assertThat(parentList.hasPendingAdapterUpdates()).isFalse()
      assertThat(parentList.getChildAt(0)).isSameAs(item)
      assertThat(parentList.getChildViewHolder(item)).isSameAs(holder)
    }

    layoutParent()
    val stock = checkNotNull(parentList.compatAccessibilityDelegate).itemDelegate
    assertThat(stock)
        .isExactlyInstanceOf(RecyclerViewAccessibilityDelegate.ItemDelegate::class.java)
    assertThat(ViewCompat.getAccessibilityDelegate(item)).isSameAs(stock)

    var lithoCalls = 0
    val litho = hostDelegate(item, stock)
    litho.setNodeInfo(
        NodeInfo().apply {
          performAccessibilityActionHandler =
              eventHandlerWithReturn<PerformAccessibilityActionEvent, Boolean> { event ->
                if (event.action == REFRESH) {
                  lithoCalls++
                  if (exerciseAfterRebind && dispatchAfterEnable) {
                    item.setIsScrollEnabled(true)
                    nestedHandled = item.performAccessibilityAction(nestedAction, null)
                  }
                }
                event.superDelegate.performAccessibilityAction(event.host, event.action, event.args)
              }
        },
    )
    item.baseAccessibilityDelegate = litho

    fun assertDeclinesOnce(phase: String) {
      lithoCalls = 0
      itemLayoutManagerCalls = 0
      boundary.attempts = 0
      val handled =
          try {
            item.performAccessibilityAction(REFRESH, null)
          } catch (error: StackOverflowError) {
            throw AssertionError(
                "$phase recursed: Litho=$lithoCalls, parent LayoutManager=$itemLayoutManagerCalls, " +
                    "ancestor provider=${boundary.attempts}",
                error,
            )
          }
      assertThat(handled).describedAs(phase).isFalse()
      assertThat(lithoCalls).describedAs("$phase: marked Litho owner").isEqualTo(1)
      assertThat(itemLayoutManagerCalls)
          .describedAs("$phase: parent item LayoutManager")
          .isEqualTo(1)
      assertThat(boundary.attempts).describedAs("$phase: declining provider").isEqualTo(1)
    }

    assertThat(AncestorAccessibilityActions.supportsAction(item, REFRESH)).isTrue()
    assertDeclinesOnce("scroll enabled before rebind")
    item.setIsScrollEnabled(false)
    val wrapper = ViewCompat.getAccessibilityDelegate(item)
    assertThat(wrapper)
        .isNotSameAs(litho)
        .isInstanceOf(InheritedAccessibilityActionOwner::class.java)
    assertThat(item.baseAccessibilityDelegate).isSameAs(litho)
    assertDeclinesOnce("scroll disabled before rebind")

    adapter.notifyItemChanged(0)
    layoutParent()
    assertThat(delegatesAtBind).hasSize(2)
    assertThat(delegatesAtBind[1]).isSameAs(wrapper)
    assertThat(ViewCompat.getAccessibilityDelegate(item)).isSameAs(stock)

    if (inspectNode) {
      itemNodePopulations = 0
      val info = checkNotNull(item.createAccessibilityNodeInfo())
      assertThat(itemNodePopulations).isEqualTo(1)
      assertThat(info.collectionItemInfo).isNotNull()
      assertThat(info.isScrollable).isFalse()
      return
    }
    exerciseAfterRebind = true
    if (parentHandles) {
      boundary.bound = true
      itemLayoutManagerCalls = 0
      boundary.attempts = 0
      assertThat(item.performAccessibilityAction(REFRESH, null)).isTrue()
      assertThat(itemLayoutManagerCalls).isEqualTo(1)
      assertThat(boundary.attempts).isZero()
      return
    }
    if (restoreScrolling) item.setIsScrollEnabled(true)
    assertDeclinesOnce(
        if (restoreScrolling) "scroll restored after rebind" else "rebound while disabled",
    )
    if (dispatchAfterEnable) {
      assertThat(nestedParentCalls).isEqualTo(1)
      assertThat(nestedHandled).isTrue()
    }
  }

  @Test
  fun `unmount restores the original list delegate while scrolling is still disabled`() {
    val rendered = lithoTestRule.render(widthPx = WIDTH, heightPx = HEIGHT) { ListPrimitive() }
    val list = rendered.lithoView.getChildAt(0) as AccessibleList
    list.actionResult = false
    val parent = rendered.lithoView.parent as ViewGroup
    val boundary = RefreshBoundary(list.context)
    try {
      list.setIsScrollEnabled(false)
      assertThat(ViewCompat.getAccessibilityDelegate(list))
          .isInstanceOf(InheritedAccessibilityActionOwner::class.java)

      rendered.lithoView.unmountAllItems()
      // Retain the unmounted list in a plain container so ancestor fallback can still be observed.
      parent.addView(boundary)
      boundary.addView(list)

      assertThat(list.performAccessibilityAction(REFRESH, null)).isTrue()
      assertThat(list.actionCalls).isEqualTo(1)
      assertThat(boundary.refreshes).isEqualTo(1)
      assertThat(ViewCompat.getAccessibilityDelegate(list))
          .isNotInstanceOf(InheritedAccessibilityActionOwner::class.java)
      val disabledInfo = checkNotNull(list.createAccessibilityNodeInfo())
      assertThat(disabledInfo.isScrollable).isFalse()
      assertThat(disabledInfo.actionList.map { it.id })
          .doesNotContain(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)

      list.setIsScrollEnabled(true)
      assertThat(ViewCompat.getAccessibilityDelegate(list)).isSameAs(list.originalDelegate)
      val restoredInfo = checkNotNull(list.createAccessibilityNodeInfo())
      assertThat(restoredInfo.isScrollable).isTrue()
      assertThat(restoredInfo.actionList.map { it.id })
          .contains(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    } finally {
      list.setIsScrollEnabled(true)
      boundary.removeView(list)
      parent.removeView(boundary)
      rendered.release()
    }
  }

  private fun withScrollDisabledAndReregisteredList(assertBehaviour: (AccessibleList) -> Unit) {
    val rendered = lithoTestRule.render(widthPx = WIDTH, heightPx = HEIGHT) { ListPrimitive() }
    val list = rendered.lithoView.getChildAt(0) as AccessibleList
    try {
      assertThat(ViewCompat.getAccessibilityDelegate(list))
          .isInstanceOf(ComponentAccessibilityDelegate::class.java)
      list.setIsScrollEnabled(false)
      rendered.lithoView.rerenderForAccessibility(false)
      rendered.lithoView.rerenderForAccessibility(true)
      assertBehaviour(list)
    } finally {
      list.setIsScrollEnabled(true)
      rendered.release()
    }
  }

  private class ListPrimitive : PrimitiveComponent() {
    override fun PrimitiveComponentScope.render(): LithoPrimitive = LithoPrimitive(
        Primitive(
            FixedSizeLayoutBehavior(WIDTH, HEIGHT),
            MountBehavior(ViewAllocator(poolSize = 0) { context -> AccessibleList(context) }) {},
        ),
        Style.accessibilityRole(AccessibilityRole.LIST),
    )
  }

  private class AccessibleList(context: Context) : RCRecyclerView(context) {
    var actionResult = true

    var actionCalls = 0
      private set

    val originalDelegate: AccessibilityDelegateCompat =
        object : AccessibilityDelegateCompat() {
          override fun onInitializeAccessibilityNodeInfo(
              host: View,
              info: AccessibilityNodeInfoCompat,
          ) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.contentDescription = "Original list description"
            info.isScrollable = true
            info.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD)
            info.addAction(
                AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    REFRESH,
                    "Original list action",
                ),
            )
          }

          override fun performAccessibilityAction(
              host: View,
              action: Int,
              args: Bundle?,
          ): Boolean {
            if (action != REFRESH) return super.performAccessibilityAction(host, action, args)
            actionCalls++
            return actionResult
          }
        }

    init {
      ViewCompat.setAccessibilityDelegate(this, originalDelegate)
    }
  }

  @RequiresApi(Build.VERSION_CODES.O)
  private fun hostDelegate(
      host: View,
      wrappedDelegate: AccessibilityDelegateCompat,
  ): ComponentAccessibilityDelegate = ComponentAccessibilityDelegate(
      view = host,
      originalFocus = host.focusable,
      originalImportantForAccessibility = host.importantForAccessibility,
      wrappedDelegate = wrappedDelegate,
  )

  private fun assertUnavailable(provider: AccessibilityNodeProvider) {
    val info = checkNotNull(provider.createAccessibilityNodeInfo(0))
    assertThat(info.actionList.map { it.id }).doesNotContain(REFRESH)
    assertThat(provider.performAction(0, REFRESH, null)).isFalse()
  }

  private fun renderSpan(
      text: String = "tap here",
      start: Int = 0,
      end: Int = 3,
      maxLines: Int = Int.MAX_VALUE,
      spanned: Spanned = linkText(text, start, end),
      innerActionId: Int = REFRESH,
      textStyle: Style = Style,
  ): TestLithoView {
    val rendered =
        lithoTestRule.render(widthPx = WIDTH, heightPx = HEIGHT) {
          textComponent(spanned, maxLines = maxLines, textStyle = textStyle)
        }
    val view = rendered.lithoView
    val parent = view.parent as ViewGroup
    outer = RefreshBoundary(view.context)
    inner = RefreshBoundary(view.context, innerActionId)
    parent.removeView(view)
    inner.addView(view, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    outer.addView(inner, FrameLayout.LayoutParams(WIDTH, HEIGHT))
    parent.addView(outer)
    outer.measure(
        View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY),
    )
    outer.layout(0, 0, WIDTH, HEIGHT)
    assertThat(view.isAttachedToWindow).isTrue()
    return rendered
  }

  private fun linkText(text: String = "tap here", start: Int = 0, end: Int = 3): Spanned =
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

  private fun textComponent(
      spanned: Spanned,
      exposeSpans: Boolean = true,
      maxLines: Int = Int.MAX_VALUE,
      textStyle: Style = Style,
  ): Component =
      object : KComponent() {
        override fun ComponentScope.render(): Component = Row {
          child(
              Text(
                  text = spanned,
                  accessibleClickableSpans = exposeSpans,
                  maxLines = maxLines,
                  ellipsize = if (maxLines == 1) TextUtils.TruncateAt.END else null,
                  style = textStyle.width(WIDTH.px).height(HEIGHT.px),
              ),
          )
        }
      }

  private fun virtualHost(view: View): View =
      checkNotNull(findVirtualHost(view)) { "No virtual-node owner was mounted" }

  private fun findVirtualHost(view: View): View? {
    if (view.accessibilityNodeProvider != null) return view
    if (view !is ViewGroup) return null
    return (0 until view.childCount).firstNotNullOfOrNull { findVirtualHost(view.getChildAt(it)) }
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

  companion object {
    private const val REFRESH = 0x7f0f0101
    private const val FOCUS_BIT_ACTION = 0x800200C0.toInt()
    private const val WIDTH = 400
    private const val HEIGHT = 100
  }
}
