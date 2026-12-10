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

package com.facebook.rendercore.simplelist

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.facebook.rendercore.AccessibilityActionProvider
import com.facebook.rendercore.AncestorAccessibilityActions
import com.facebook.rendercore.InheritedAccessibilityActionOwner
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27, 33, 37])
class RCRecyclerViewInheritedAccessibilityActionsTest {

  private lateinit var outer: RefreshBoundary
  private lateinit var inner: RefreshBoundary
  private lateinit var collection: RCRecyclerView

  @Before
  fun setup() {
    val context: Context = RuntimeEnvironment.getApplication()
    outer = RefreshBoundary(context)
    inner = RefreshBoundary(context)
    collection = RCRecyclerView(context)
    outer.addView(inner)
    inner.addView(collection)
  }

  @Test
  fun defaultDelegate_decliningProvider_isOfferedOnce() {
    inner.available = false

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun defaultDelegate_availableProvider_refreshesOnce() {
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isTrue()

    assertThat(inner.attempts).isEqualTo(1)
    assertThat(inner.refreshes).isEqualTo(1)
  }

  @Test
  fun unmarkedDecliningDelegate_fallsBackToProviderOnce() {
    val owner = CountingOwner()
    ViewCompat.setAccessibilityDelegate(collection, owner)
    inner.available = false

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(owner.calls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun markedDelegate_decliningProvider_isOfferedOnceWithoutOuterFallback() {
    val owner = RoutingOwner()
    ViewCompat.setAccessibilityDelegate(collection, owner)
    inner.available = false

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(owner.calls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun markedDelegate_availableProvider_refreshesOnce() {
    ViewCompat.setAccessibilityDelegate(collection, RoutingOwner())

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isTrue()

    assertThat(inner.attempts).isEqualTo(1)
    assertThat(inner.refreshes).isEqualTo(1)
  }

  @Test
  fun delegateThatHandlesTheAction_keepsItFromTheProvider() {
    val owner = CountingOwner(handles = true)
    ViewCompat.setAccessibilityDelegate(collection, owner)

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isTrue()

    assertThat(owner.calls).isEqualTo(1)
    assertThat(inner.attempts).isZero()
  }

  @Test
  fun replacingTheDelegate_changesWhoOffersTheActionWithoutDoubleOffers() {
    val marked = RoutingOwner()
    val unmarked = CountingOwner()
    inner.available = false

    ViewCompat.setAccessibilityDelegate(collection, marked)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(1)

    ViewCompat.setAccessibilityDelegate(collection, unmarked)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(2)

    ViewCompat.setAccessibilityDelegate(collection, marked)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(3)
    assertThat(marked.calls).isEqualTo(2)
    assertThat(unmarked.calls).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun delegateReplacedDuringPerform_isJudgedByTheDelegateInstalledWhenTheActionArrived() {
    val replacement = CountingOwner()
    val owner = RoutingOwner(onPerform = { ViewCompat.setAccessibilityDelegate(it, replacement) })
    ViewCompat.setAccessibilityDelegate(collection, owner)
    inner.available = false

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(replacement)
    assertThat(owner.calls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
  }

  @Test
  fun scrollDisablingDelegate_offersOnce_andRestoredMarkedDelegate_offersOnce() {
    val marked = RoutingOwner()
    ViewCompat.setAccessibilityDelegate(collection, marked)
    inner.available = false

    collection.setIsScrollEnabled(false)
    // The stand-in now carries the marker, because the delegate it stands in for does. The owner
    // keeps being offered the action through the disabled window rather than being bypassed by it.
    assertThat(ViewCompat.getAccessibilityDelegate(collection))
        .isNotSameAs(marked)
        .isInstanceOf(InheritedAccessibilityActionOwner::class.java)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(marked.calls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)

    collection.setIsScrollEnabled(true)
    assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(marked)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(marked.calls).isEqualTo(2)
    assertThat(inner.attempts).isEqualTo(2)
    assertThat(outer.attempts).isZero()
  }

  /** An unmarked original is unchanged: the stand-in stays unmarked and the fallback still runs. */
  @Test
  fun scrollDisablingDelegate_unmarkedOriginal_stillFallsBackToProviderOnce() {
    val unmarked = CountingOwner()
    ViewCompat.setAccessibilityDelegate(collection, unmarked)
    inner.available = false

    collection.setIsScrollEnabled(false)
    assertThat(ViewCompat.getAccessibilityDelegate(collection))
        .isNotInstanceOf(InheritedAccessibilityActionOwner::class.java)

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(unmarked.calls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  /**
   * Scope: the disabled window suppresses the scroll actions on the NODE, and never offers a
   * suppressed scroll action to the saved original. It does NOT gate scroll dispatch - the stock
   * path still runs, exactly as before this change. See
   * `scrollDisabled_withRealLayoutManager_scrollDispatchIsUnchanged` for the dispatch side, which
   * this test deliberately does not assert.
   */
  @Test
  fun scrollDisabled_suppressesScrollAdvertisement_andNeverOffersThemToTheOriginal() {
    val scroller = ScrollHandlingMarkedOwner()
    ViewCompat.setAccessibilityDelegate(collection, scroller)

    collection.setIsScrollEnabled(false)

    val info = checkNotNull(collection.createAccessibilityNodeInfo())
    assertThat(info.isScrollable).isFalse()
    assertThat(info.actionList.map { it.id })
        .doesNotContain(SCROLL_FORWARD)
        .doesNotContain(SCROLL_BACKWARD)

    collection.performAccessibilityAction(SCROLL_FORWARD, null)
    collection.performAccessibilityAction(SCROLL_BACKWARD, null)
    assertThat(scroller.scrollCalls).describedAs("original never offered a suppressed id").isZero()
  }

  /**
   * With a real LayoutManager, so the stock delegate actually reaches it rather than
   * short-circuiting on a bare RecyclerView. A suppressed scroll action must keep exactly the
   * published dispatch: one stock pass to the LayoutManager, and the saved original never asked.
   */
  @Test
  fun scrollDisabled_withRealLayoutManager_scrollDispatchIsUnchanged() {
    val manager = layOutWithRealLayoutManager()
    val owner = HandlingUnmarkedOwner(SCROLL_FORWARD)
    ViewCompat.setAccessibilityDelegate(collection, owner)

    collection.setIsScrollEnabled(false)
    manager.actionCalls = 0
    collection.performAccessibilityAction(SCROLL_FORWARD, null)

    assertThat(owner.calls).describedAs("saved original offered a suppressed id").isZero()
    assertThat(manager.actionCalls).describedAs("stock LayoutManager passes").isEqualTo(1)
  }

  /**
   * DIAGNOSTIC WITNESS for the duplicate-dispatch question raised in independent review.
   *
   * In the common default case no app delegate is installed, so the delegate saved at the disabled
   * edge IS the stock `RecyclerViewAccessibilityDelegate`. This pins that the window dispatches it
   * exactly once: were the saved original offered and `super` then also run, that same stock
   * delegate would run twice and both passes would reach the same LayoutManager.
   */
  @Test
  fun scrollDisabled_withRealLayoutManager_defaultOriginal_nonScrollActionDispatchesOnce() {
    val manager = layOutWithRealLayoutManager()

    collection.setIsScrollEnabled(false)
    manager.actionCalls = 0
    collection.performAccessibilityAction(CUSTOM_ACTION, null)

    assertThat(manager.actionCalls)
        .describedAs("stock LayoutManager passes for one non-scroll dispatch")
        .isEqualTo(1)
  }

  /** Baseline for the above: the same dispatch with scrolling ENABLED, i.e. the published path. */
  @Test
  fun scrollEnabled_withRealLayoutManager_nonScrollActionDispatchesOnce() {
    val manager = layOutWithRealLayoutManager()

    manager.actionCalls = 0
    collection.performAccessibilityAction(CUSTOM_ACTION, null)

    assertThat(manager.actionCalls)
        .describedAs("stock LayoutManager passes for one non-scroll dispatch")
        .isEqualTo(1)
  }

  /**
   * A supported marked owner dispatches exactly as it would with the window closed. Calibrated
   * against its own window-closed count rather than a fixed number, because what an owner's super
   * reaches is the owner's business - a bare `AccessibilityDelegateCompat` never reaches a
   * LayoutManager at all. The claim is that opening the window changes nothing.
   */
  @Test
  fun scrollDisabled_withRealLayoutManager_markedOriginal_dispatchesAsWhenWindowClosed() {
    val manager = layOutWithRealLayoutManager()
    ViewCompat.setAccessibilityDelegate(collection, SuperForwardingMarkedOwner())

    manager.actionCalls = 0
    collection.performAccessibilityAction(CUSTOM_ACTION, null)
    val windowClosedCalls = manager.actionCalls

    collection.setIsScrollEnabled(false)
    manager.actionCalls = 0
    collection.performAccessibilityAction(CUSTOM_ACTION, null)

    assertThat(manager.actionCalls)
        .describedAs("disabled window must not change the owner's dispatch count")
        .isEqualTo(windowClosedCalls)
  }

  @Test
  fun scrollDisablingDelegate_availableProvider_refreshesOnce() {
    collection.setIsScrollEnabled(false)

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isTrue()

    assertThat(inner.attempts).isEqualTo(1)
    assertThat(inner.refreshes).isEqualTo(1)
  }

  /** A supported owner keeps its marker across an AndroidX action edit that re-installs it. */
  @Test
  fun markedDelegate_afterAndroidXRewrap_decliningProvider_isOfferedOnce() {
    val owner = RoutingOwner()
    ViewCompat.setAccessibilityDelegate(collection, owner)
    rewrapThroughAndroidX()
    inner.available = false

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(owner.calls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun markedDelegate_afterAndroidXRewrap_availableProvider_refreshesOnce() {
    ViewCompat.setAccessibilityDelegate(collection, RoutingOwner())
    rewrapThroughAndroidX()

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isTrue()

    assertThat(inner.attempts).isEqualTo(1)
    assertThat(inner.refreshes).isEqualTo(1)
  }

  @Test
  fun compatReplacements_eachOfferADecliningProviderOnce() {
    val marked = RoutingOwner()
    inner.available = false

    ViewCompat.setAccessibilityDelegate(collection, marked)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(1)

    ViewCompat.setAccessibilityDelegate(collection, CountingOwner())
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(2)

    rewrapThroughAndroidX()
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(3)

    ViewCompat.setAccessibilityDelegate(collection, marked)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(4)

    ViewCompat.setAccessibilityDelegate(collection, null)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(5)
    assertThat(marked.calls).isEqualTo(2)
    assertThat(outer.attempts).isZero()
  }

  @Test
  fun unmarkedDelegate_scrollDisableAndRestore_fallsBackOnceEachTime() {
    val unmarked = CountingOwner()
    ViewCompat.setAccessibilityDelegate(collection, unmarked)
    inner.available = false

    collection.setIsScrollEnabled(false)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(inner.attempts).isEqualTo(1)

    collection.setIsScrollEnabled(true)
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    // Two dispatches, two owner calls. This was 1 while the disabled window skipped the saved
    // original entirely; the owner is now consulted in both, which is the behaviour
    // `scrollDisabled_unmarkedOriginalThatHandles_isAskedAndKeepsItFromTheProvider` pins. The
    // provider count is unchanged, which is why a declining owner could not reveal the bypass.
    assertThat(unmarked.calls).isEqualTo(2)
    assertThat(inner.attempts).isEqualTo(2)
    assertThat(outer.attempts).isZero()
  }

  /**
   * Pins the narrowed scope: a marker on a raw `View.AccessibilityDelegate` is not recognised, so
   * the owner is treated as an ordinary delegate -- still offered the action, but its decline is
   * NOT terminal and the provider is then offered the action once. This records the documented
   * unsupported behaviour; it is not an endorsement of a duplicated offer.
   */
  @Test
  fun rawMarkedDelegate_isNotRecognised_soItsDeclineIsNotTerminal() {
    val owner = RawMarkedDecliningOwner()
    collection.setAccessibilityDelegate(owner)
    inner.available = false

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(ViewCompat.getAccessibilityDelegate(collection))
        .isNotInstanceOf(InheritedAccessibilityActionOwner::class.java)
    assertThat(owner.calls).isEqualTo(1)
    assertThat(inner.attempts).isEqualTo(1)
    assertThat(outer.attempts).isZero()
  }

  /** The marker makes no difference at all when the owner is installed raw. */
  @Test
  fun rawMarkedDelegate_behavesExactlyLikeAnUnmarkedRawDelegate() {
    val unmarked = RawUnmarkedDecliningOwner()
    collection.setAccessibilityDelegate(unmarked)
    inner.available = false
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    val unmarkedAttempts = inner.attempts

    setup()
    val marked = RawMarkedDecliningOwner()
    collection.setAccessibilityDelegate(marked)
    inner.available = false
    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()

    assertThat(marked.calls).isEqualTo(unmarked.calls)
    assertThat(inner.attempts).isEqualTo(unmarkedAttempts)
  }

  /** The AndroidX action edit that re-installs the view's delegate through its own wrapper. */
  private fun rewrapThroughAndroidX() {
    ViewCompat.replaceAccessibilityAction(
        collection,
        AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_FORWARD,
        "Next",
        null,
    )
  }

  /**
   * FAIL-FIRST witness for the scroll-disabled hole.
   *
   * While scrolling is disabled the view's delegate is the scroll-disabling wrapper, which is not
   * an [InheritedAccessibilityActionOwner] and never consults the saved original. A marked owner is
   * therefore bypassed entirely for the duration of the window: it is not offered the action, and
   * its decline cannot stop the provider. Expected on the published source: this fails because the
   * refresh runs anyway.
   */
  @Test
  fun scrollDisabled_markedOriginal_keepsItsAuthority() {
    val marked = DecliningMarkedOwner()
    ViewCompat.setAccessibilityDelegate(collection, marked)

    collection.setIsScrollEnabled(false)

    assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
    assertThat(marked.calls).isEqualTo(1)
    assertThat(inner.attempts).isZero()
    assertThat(inner.refreshes).isZero()
  }

  // ---------------------------------------------------------------------------------------------
  // FAILING-FIRST witnesses: an UNMARKED Compat owner that HANDLES the action is bypassed for the
  // duration of the disabled window. The existing unmarked tests use a declining owner, whose
  // offer count is the same whether it is consulted or skipped, so they mask this. Pending,
  // test-only, against frozen production source: no prod edit accompanies these.
  // ---------------------------------------------------------------------------------------------

  /**
   * The owner would absorb the Refresh, so the provider should never be asked and should never
   * refresh. Expected to FAIL on the frozen source at `handler.calls`: the owner is never asked,
   * the fallback runs, and the provider performs a refresh the owner would have taken.
   */
  @Test
  fun scrollDisabled_unmarkedOriginalThatHandles_isAskedAndKeepsItFromTheProvider() {
    val handler = HandlingUnmarkedOwner()
    ViewCompat.setAccessibilityDelegate(collection, handler)

    collection.setIsScrollEnabled(false)
    val handled = collection.performAccessibilityAction(REFRESH, null)

    assertThat(handler.calls).isEqualTo(1)
    assertThat(inner.attempts).isZero()
    assertThat(inner.refreshes).isZero()
    assertThat(handled).isTrue()
  }

  /**
   * The same bypass without involving a provider at all: no boundary supports this action, so the
   * only thing that could handle it is the owner. Expected to FAIL on the frozen source.
   */
  @Test
  fun scrollDisabled_unmarkedOriginalThatHandlesACustomAction_isStillAsked() {
    val handler = HandlingUnmarkedOwner(CUSTOM_ACTION)
    ViewCompat.setAccessibilityDelegate(collection, handler)

    collection.setIsScrollEnabled(false)
    val handled = collection.performAccessibilityAction(CUSTOM_ACTION, null)

    assertThat(handler.calls).isEqualTo(1)
    assertThat(handled).isTrue()
    assertThat(inner.attempts).isZero()
  }

  /**
   * The stock delegate only reaches the LayoutManager once the list has actually laid out:
   * `RecyclerViewAccessibilityDelegate` short-circuits while `hasPendingAdapterUpdates()` is true,
   * which it is on a bare RecyclerView that has never laid out.
   */
  private fun layOutWithRealLayoutManager(): CountingLayoutManager {
    val manager = CountingLayoutManager(collection.context)
    collection.layoutManager = manager
    collection.adapter = EmptyAdapter()
    collection.measure(
        View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY),
    )
    collection.layout(0, 0, SIZE, SIZE)
    return manager
  }

  private class EmptyAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        object : RecyclerView.ViewHolder(View(parent.context)) {}

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit

    override fun getItemCount(): Int = 0
  }

  /** A supported owner that defers to its own super, i.e. the behaviour it would have unwrapped. */
  private class SuperForwardingMarkedOwner :
      AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean =
        super.performAccessibilityAction(host, action, args)
  }

  /** A real LayoutManager, so the stock delegate reaches one instead of short-circuiting. */
  private class CountingLayoutManager(context: Context) : LinearLayoutManager(context) {
    var actionCalls = 0

    override fun performAccessibilityAction(
        recycler: RecyclerView.Recycler,
        state: RecyclerView.State,
        action: Int,
        args: Bundle?,
    ): Boolean {
      actionCalls++
      return false
    }
  }

  /** An ordinary Compat owner that takes the action rather than declining it. */
  private class HandlingUnmarkedOwner(private val handledAction: Int = REFRESH) :
      AccessibilityDelegateCompat() {
    var calls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      if (action == handledAction) {
        calls++
        return true
      }
      return super.performAccessibilityAction(host, action, args)
    }
  }

  /** A supported Compat owner that declines the action outright and never offers it onward. */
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

  private class RefreshBoundary(context: Context) :
      FrameLayout(context), AccessibilityActionProvider {
    var available = true
    var attempts = 0
    var refreshes = 0

    override fun supportsAccessibilityActionForDescendants(action: Int): Boolean = action == REFRESH

    override fun addAccessibilityActionsForDescendants(info: AccessibilityNodeInfo) {
      if (available) {
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(REFRESH, "Refresh"))
      }
    }

    override fun performAccessibilityActionForDescendants(
        action: Int,
        arguments: Bundle?,
    ): Boolean {
      attempts++
      if (action != REFRESH || !available) {
        return false
      }
      refreshes++
      return true
    }
  }

  private class CountingOwner(private val handles: Boolean = false) :
      AccessibilityDelegateCompat() {
    var calls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      if (action == REFRESH) {
        calls++
        if (handles) {
          return true
        }
      }
      return super.performAccessibilityAction(host, action, args)
    }
  }

  private class RoutingOwner(private val onPerform: (View) -> Unit = {}) :
      AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
    var calls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      calls++
      onPerform(host)
      return super.performAccessibilityAction(host, action, args) ||
          AncestorAccessibilityActions.performAction(host, action, args)
    }
  }

  /** Installed raw, so the marker is unreadable by any node owner: unsupported by contract. */
  private class RawMarkedDecliningOwner :
      View.AccessibilityDelegate(), InheritedAccessibilityActionOwner {
    var calls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      if (action == REFRESH) {
        calls++
        return false
      }
      return super.performAccessibilityAction(host, action, args)
    }
  }

  private class RawUnmarkedDecliningOwner : View.AccessibilityDelegate() {
    var calls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      if (action == REFRESH) {
        calls++
        return false
      }
      return super.performAccessibilityAction(host, action, args)
    }
  }

  /** A marked owner that would happily scroll, to prove the disabled window still blocks it. */
  private class ScrollHandlingMarkedOwner :
      AccessibilityDelegateCompat(), InheritedAccessibilityActionOwner {
    var scrollCalls = 0

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
      if (action == SCROLL_FORWARD || action == SCROLL_BACKWARD) {
        scrollCalls++
        return true
      }
      return super.performAccessibilityAction(host, action, args)
    }
  }

  @Test
  fun recycledItemRoot_withStaleMarkedWrapper_fallsBackToAncestor() {
    verifyRecycledItemOwnerRouting(replacementMarked = false)
  }

  @Test
  fun recycledItemRoot_withStaleUnmarkedWrapper_honoursCurrentMarkedDecline() {
    verifyRecycledItemOwnerRouting(replacementMarked = true)
  }

  private fun verifyRecycledItemOwnerRouting(replacementMarked: Boolean) {
    val context = collection.context
    val manager = checkNotNull(
        context.getSystemService(android.view.accessibility.AccessibilityManager::class.java),
    )
    val accessibility = org.robolectric.Shadows.shadowOf(manager)
    val wasEnabled = manager.isEnabled
    val parentList = RecyclerView(context)
    val marked = DecliningMarkedOwner()
    val unmarked = CountingOwner()
    val initial: AccessibilityDelegateCompat = if (replacementMarked) unmarked else marked
    val replacement: AccessibilityDelegateCompat = if (replacementMarked) marked else unmarked
    val expectedAttempts = if (replacementMarked) 0 else 1
    val replacementCalls = { if (replacementMarked) marked.calls else unmarked.calls }
    val initialCalls = { if (replacementMarked) unmarked.calls else marked.calls }
    var itemCount = 1
    lateinit var holder: RecyclerView.ViewHolder
    var recycled = 0
    val adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun getItemCount(): Int = itemCount

          override fun onCreateViewHolder(
              parent: ViewGroup,
              viewType: Int,
          ): RecyclerView.ViewHolder {
            collection.layoutParams = RecyclerView.LayoutParams(SIZE, SIZE)
            val item = object : RecyclerView.ViewHolder(collection) {}.also { holder = it }
            collection.baseAccessibilityDelegate = initial
            collection.setIsScrollEnabled(false)
            return item
          }

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit

          override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            recycled++
          }
        }
    fun layoutParent() {
      val exact = View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY)
      parentList.measure(exact, exact)
      parentList.layout(0, 0, SIZE, SIZE)
    }

    inner.removeView(collection)
    inner.addView(parentList)
    parentList.layoutManager = LinearLayoutManager(context).apply { isItemPrefetchEnabled = false }
    parentList.itemAnimator = null
    parentList.setItemViewCacheSize(0)
    parentList.adapter = adapter

    try {
      accessibility.setEnabled(true)
      layoutParent()
      val firstHolder = holder
      val itemDelegate = checkNotNull(parentList.compatAccessibilityDelegate).itemDelegate
      assertThat(parentList.getChildAt(0)).isSameAs(collection)
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(itemDelegate)

      collection.baseAccessibilityDelegate = replacement
      assertThat(
          ViewCompat.getAccessibilityDelegate(collection) is InheritedAccessibilityActionOwner,
      )
          .isEqualTo(replacementMarked)
      assertThat(collection.performAccessibilityAction(REFRESH, null)).isEqualTo(!replacementMarked)
      assertThat(replacementCalls()).isEqualTo(1)
      assertThat(inner.attempts).isEqualTo(expectedAttempts)

      itemCount = 0
      adapter.notifyItemRemoved(0)
      layoutParent()
      assertThat(recycled).isEqualTo(1)
      assertThat(collection.parent).isNull()
      val restored = ViewCompat.getAccessibilityDelegate(collection)
      assertThat(restored).isNotNull()
      assertThat(restored is InheritedAccessibilityActionOwner).isEqualTo(!replacementMarked)

      accessibility.setEnabled(false)
      itemCount = 1
      adapter.notifyItemInserted(0)
      layoutParent()
      assertThat(parentList.getChildAt(0)).isSameAs(collection)
      assertThat(parentList.getChildViewHolder(collection)).isSameAs(firstHolder)
      accessibility.setEnabled(true)

      val installed = ViewCompat.getAccessibilityDelegate(collection)
      assertThat(installed).isSameAs(restored)
      assertThat(collection.performAccessibilityAction(REFRESH, null)).isEqualTo(!replacementMarked)
      assertThat(replacementCalls()).isEqualTo(2)
      assertThat(initialCalls()).isZero()
      assertThat(inner.attempts).isEqualTo(2 * expectedAttempts)
      assertThat(outer.attempts).isZero()

      collection.baseAccessibilityDelegate = restored
      assertThat(collection.baseAccessibilityDelegate).isSameAs(replacement)
      collection.setIsScrollEnabled(true)
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(replacement)
    } finally {
      accessibility.setEnabled(wasEnabled)
    }
  }

  @Test
  fun stockOuterPoolRebind_afterEnableAndSecondDisable_preservesOrdinaryAccessibility() {
    assertConfiguredDelegateAfterPoolRebind(replaceAfterEnable = false)
  }

  @Test
  fun stockOuterPoolRebind_doesNotReviveAReplacedConfiguredDelegate() {
    assertConfiguredDelegateAfterPoolRebind(replaceAfterEnable = true)
  }

  @Test
  fun stockOuterPoolRebind_doesNotReviveConfiguredDelegateAfterForeignItemDelegateReplacement() {
    assertConfiguredDelegateAfterPoolRebind(replaceAfterEnable = true, foreignReplacement = true)
  }

  @Test
  fun stockOuterPoolRebind_recycleBeforeEnablePreservesConfiguredDelegateRecovery() {
    assertConfiguredDelegateAfterPoolRebind(replaceAfterEnable = false, recycleBeforeEnable = true)
  }

  private fun assertConfiguredDelegateAfterPoolRebind(
      replaceAfterEnable: Boolean,
      foreignReplacement: Boolean = false,
      recycleBeforeEnable: Boolean = false,
  ) {
    val context = collection.context
    val accessibilityManager = checkNotNull(
        context.getSystemService(android.view.accessibility.AccessibilityManager::class.java),
    )
    val accessibility = org.robolectric.Shadows.shadowOf(accessibilityManager)
    val wasEnabled = accessibilityManager.isEnabled
    val innerLayoutManager = layOutWithRealLayoutManager()
    var ordinaryCalls = 0
    val ordinaryAction =
        AccessibilityNodeInfoCompat.AccessibilityActionCompat(CUSTOM_ACTION, "Ordinary action")
    val owner =
        object : androidx.recyclerview.widget.RecyclerViewAccessibilityDelegate(collection) {
          override fun onInitializeAccessibilityNodeInfo(
              host: View,
              info: AccessibilityNodeInfoCompat,
          ) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.addAction(ordinaryAction)
          }

          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            if (action == ordinaryAction.id) {
              ordinaryCalls++
              return true
            }
            return super.performAccessibilityAction(host, action, args)
          }
        }
    collection.setAccessibilityDelegateCompat(owner)
    fun ordinaryAccessibility(): Map<String, Any> {
      val node = checkNotNull(collection.createAccessibilityNodeInfo())
      val ownerCallsBefore = ordinaryCalls
      val handled = collection.performAccessibilityAction(ordinaryAction.id, null)
      innerLayoutManager.actionCalls = 0
      collection.performAccessibilityAction(ordinaryAction.id + 1, null)
      return mapOf(
          "inner collection info" to (node.collectionInfo != null),
          "owner action advertised" to node.actionList.any { it.id == ordinaryAction.id },
          "owner action handled" to handled,
          "owner action calls" to (ordinaryCalls - ownerCallsBefore),
          "stock layout manager calls" to innerLayoutManager.actionCalls,
      )
    }

    val parentList = RecyclerView(context)
    inner.removeView(collection)
    inner.addView(parentList)
    parentList.layoutManager = LinearLayoutManager(context).apply { isItemPrefetchEnabled = false }
    parentList.itemAnimator = null
    parentList.setItemViewCacheSize(0)
    val stockItemDelegate = checkNotNull(parentList.compatAccessibilityDelegate).itemDelegate
    var itemCount = 1
    var bindCount = 0
    var recycledCount = 0
    val adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun getItemCount(): Int = itemCount

          override fun onCreateViewHolder(
              parent: ViewGroup,
              viewType: Int,
          ): RecyclerView.ViewHolder {
            collection.layoutParams = RecyclerView.LayoutParams(SIZE, SIZE)
            return object : RecyclerView.ViewHolder(collection) {}
          }

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (++bindCount == 2) {
              collection.setIsScrollEnabled(false)
            }
          }

          override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
            recycledCount++
          }
        }
    parentList.adapter = adapter
    fun layoutParent() {
      val exact = View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY)
      parentList.measure(exact, exact)
      parentList.layout(0, 0, SIZE, SIZE)
    }

    try {
      accessibility.setEnabled(true)
      val baseline = ordinaryAccessibility()
      assertThat(baseline)
          .containsExactlyInAnyOrderEntriesOf(
              mapOf(
                  "inner collection info" to true,
                  "owner action advertised" to true,
                  "owner action handled" to true,
                  "owner action calls" to 1,
                  "stock layout manager calls" to 1,
              ),
          )
      collection.setIsScrollEnabled(false)
      val firstWrapper = checkNotNull(ViewCompat.getAccessibilityDelegate(collection))
      assertThat(firstWrapper).isNotSameAs(owner)
      assertThat(ordinaryAccessibility()).isEqualTo(baseline)

      layoutParent()
      val firstHolder = parentList.getChildViewHolder(collection)
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(stockItemDelegate)
      if (!recycleBeforeEnable) {
        collection.setIsScrollEnabled(true)
        assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(owner)
        assertThat(ordinaryAccessibility()).isEqualTo(baseline)
      }
      if (replaceAfterEnable) {
        val replacement =
            if (foreignReplacement)
                checkNotNull(RecyclerView(context).compatAccessibilityDelegate).itemDelegate
            else AccessibilityDelegateCompat()
        assertThat(replacement).isNotSameAs(stockItemDelegate)
        ViewCompat.setAccessibilityDelegate(collection, replacement)
        assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(replacement)
        assertThat(collection.compatAccessibilityDelegate).isSameAs(owner)
      }

      itemCount = 0
      adapter.notifyItemRemoved(0)
      layoutParent()
      assertThat(recycledCount).isEqualTo(1)
      assertThat(collection.parent).isNull()
      assertThat(parentList.recycledViewPool.getRecycledViewCount(0)).isEqualTo(1)
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(firstWrapper)
      if (recycleBeforeEnable) {
        collection.setIsScrollEnabled(true)
        assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(owner)
        // Replay the wrapper observed in the stock pool to exercise recovery after detached enable.
        ViewCompat.setAccessibilityDelegate(collection, firstWrapper)
      }

      itemCount = 1
      adapter.notifyItemInserted(0)
      layoutParent()
      assertThat(bindCount).isEqualTo(2)
      assertThat(parentList.getChildViewHolder(collection)).isSameAs(firstHolder)
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(stockItemDelegate)
      assertThat(parentList.hasPendingAdapterUpdates()).isFalse()
      assertThat(collection.hasPendingAdapterUpdates()).isFalse()
      assertThat(checkNotNull(collection.createAccessibilityNodeInfo()).collectionItemInfo)
          .describedAs("outer stock item metadata")
          .isNotNull()
      if (replaceAfterEnable) {
        val before = ordinaryCalls
        val info = checkNotNull(collection.createAccessibilityNodeInfo())
        assertThat(info.actionList.map { it.id }).doesNotContain(ordinaryAction.id)
        assertThat(collection.performAccessibilityAction(ordinaryAction.id, null)).isFalse()
        assertThat(ordinaryCalls).isEqualTo(before)
      } else {
        assertThat(ordinaryAccessibility())
            .describedAs("inner ordinary accessibility after stock recycling and a second disable")
            .isEqualTo(baseline)
      }
    } finally {
      accessibility.setEnabled(wasEnabled)
    }
  }

  @Test
  fun sameHolderRebindWhileDisabled_suppressesScrollWithoutRecursing() {
    withSameHolderReboundWhileDisabled { parentCalls ->
      val defaultInfo = AccessibilityNodeInfoCompat.obtain()
      AccessibilityDelegateCompat().onInitializeAccessibilityNodeInfo(collection, defaultInfo)
      val info = checkNotNull(collection.createAccessibilityNodeInfo())
      assertThat(info.actionList.map { it.id }).doesNotContain(SCROLL_FORWARD)
      assertThat(info.isScrollable).isFalse()
      assertThat(info.className).isEqualTo(defaultInfo.className)
      assertThat(info.contentDescription).isEqualTo(defaultInfo.contentDescription)
      assertThat(info.collectionItemInfo).isNotNull()
      assertThat(parentCalls.nodePopulations).isEqualTo(1)
    }
  }

  @Test
  fun sameHolderRebindWhileDisabled_offersRefreshToTheNearestProviderOnce() {
    withSameHolderReboundWhileDisabled { parentCalls ->
      inner.available = false
      assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
      assertThat(parentCalls.actionFallbacks).isEqualTo(1)
      assertThat(inner.attempts).isEqualTo(1)
      assertThat(outer.attempts).isZero()
    }
  }

  @Test
  fun sameHolderRebindWhileDisabled_executesTheRegisteredCompatActionOnce() {
    withSameHolderReboundWhileDisabled { parentCalls ->
      var customCalls = 0
      val action =
          ViewCompat.addAccessibilityAction(collection, "Ordinary item action") { _, _ ->
            customCalls++
            true
          }
      val info = checkNotNull(collection.createAccessibilityNodeInfo())
      assertThat(info.actionList.map { it.id }).contains(action)
      assertThat(collection.performAccessibilityAction(action, null)).isTrue()
      assertThat(customCalls).isEqualTo(1)
      assertThat(parentCalls.actionFallbacks).isZero()
      assertThat(inner.attempts).isZero()
    }
  }

  @Test
  fun sameHolderRebindWhileDisabled_doesNotReenterTheParentItemDelegateOnEnable() {
    withSameHolderReboundWhileDisabled {
      collection.setIsScrollEnabled(true)
      val info = checkNotNull(collection.createAccessibilityNodeInfo())
      assertThat(info.actionList.map { it.id }).contains(SCROLL_FORWARD)
      assertThat(collection.performAccessibilityAction(REFRESH, null)).isTrue()
      assertThat(inner.attempts).isEqualTo(1)
      assertThat(outer.attempts).isZero()
    }
  }

  @Test
  fun sameHolderRebindWhileDisabled_replacingWrapperDoesNotReenterTheSavedWrapper() {
    withSameHolderReboundWhileDisabled { parentCalls ->
      val itemDelegate = checkNotNull(ViewCompat.getAccessibilityDelegate(collection))
      collection.baseAccessibilityDelegate = itemDelegate
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isNotSameAs(itemDelegate)

      val info = checkNotNull(collection.createAccessibilityNodeInfo())
      assertThat(info.collectionItemInfo).isNotNull()
      assertThat(info.actionList.map { it.id }).doesNotContain(SCROLL_FORWARD)
      assertThat(parentCalls.nodePopulations).isEqualTo(1)
      inner.available = false
      assertThat(collection.performAccessibilityAction(REFRESH, null)).isFalse()
      assertThat(parentCalls.actionFallbacks).isEqualTo(1)
      assertThat(inner.attempts).isEqualTo(1)
      assertThat(outer.attempts).isZero()

      var customCalls = 0
      val action =
          ViewCompat.addAccessibilityAction(collection, "Ordinary item action") { _, _ ->
            customCalls++
            true
          }
      assertThat(checkNotNull(collection.createAccessibilityNodeInfo()).actionList.map { it.id })
          .contains(action)
      assertThat(collection.performAccessibilityAction(action, null)).isTrue()
      assertThat(customCalls).isEqualTo(1)
      assertThat(parentCalls.actionFallbacks).isEqualTo(1)
    }
  }

  @Test
  fun scrollDisabled_nestedDifferentActionStillReachesTheOwner() {
    var nestedCalls = 0
    var nestedHandled = false
    val owner =
        object : AccessibilityDelegateCompat() {
          override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean =
              when (action) {
                CUSTOM_ACTION -> {
                  nestedHandled = host.performAccessibilityAction(REFRESH, null)
                  true
                }
                REFRESH -> {
                  nestedCalls++
                  true
                }
                else -> super.performAccessibilityAction(host, action, args)
              }
        }
    collection.baseAccessibilityDelegate = owner
    collection.setIsScrollEnabled(false)

    assertThat(collection.performAccessibilityAction(CUSTOM_ACTION, null)).isTrue()
    assertThat(nestedHandled).isTrue()
    assertThat(nestedCalls).isEqualTo(1)
    assertThat(inner.attempts).isZero()
  }

  private class ParentItemAccessibilityCalls {
    var nodePopulations = 0
    var actionFallbacks = 0
  }

  private fun withSameHolderReboundWhileDisabled(
      checkReboundItem: (ParentItemAccessibilityCalls) -> Unit,
  ) {
    val parentCalls = ParentItemAccessibilityCalls()
    val context = collection.context
    val manager = checkNotNull(
        context.getSystemService(android.view.accessibility.AccessibilityManager::class.java),
    )
    val accessibility = org.robolectric.Shadows.shadowOf(manager)
    val wasEnabled = manager.isEnabled
    inner.removeView(collection)
    val parentList = RecyclerView(context)
    inner.addView(parentList)
    parentList.layoutManager =
        object : LinearLayoutManager(context) {
              override fun onInitializeAccessibilityNodeInfoForItem(
                  recycler: RecyclerView.Recycler,
                  state: RecyclerView.State,
                  host: View,
                  info: AccessibilityNodeInfoCompat,
              ) {
                parentCalls.nodePopulations++
                super.onInitializeAccessibilityNodeInfoForItem(recycler, state, host, info)
                info.addAction(
                    AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_FORWARD,
                )
              }

              override fun performAccessibilityActionForItem(
                  recycler: RecyclerView.Recycler,
                  state: RecyclerView.State,
                  view: View,
                  action: Int,
                  args: Bundle?,
              ): Boolean {
                parentCalls.actionFallbacks++
                return super.performAccessibilityActionForItem(recycler, state, view, action, args)
              }
            }
            .apply { isItemPrefetchEnabled = false }
    parentList.itemAnimator = null
    var binds = 0
    val adapter =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
          override fun getItemCount(): Int = 1

          override fun onCreateViewHolder(
              parent: ViewGroup,
              viewType: Int,
          ): RecyclerView.ViewHolder {
            collection.layoutParams = RecyclerView.LayoutParams(SIZE, SIZE)
            return object : RecyclerView.ViewHolder(collection) {}
          }

          override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            binds++
          }
        }
    parentList.adapter = adapter
    fun layoutParent() {
      val exact = View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY)
      parentList.measure(exact, exact)
      parentList.layout(0, 0, SIZE, SIZE)
    }

    try {
      accessibility.setEnabled(true)
      layoutParent()
      val holder = parentList.getChildViewHolder(collection)
      val itemDelegate = checkNotNull(parentList.compatAccessibilityDelegate).itemDelegate
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(itemDelegate)

      collection.setIsScrollEnabled(false)
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isNotSameAs(itemDelegate)
      adapter.notifyItemChanged(0)
      layoutParent()
      assertThat(binds).isEqualTo(2)
      assertThat(parentList.getChildViewHolder(collection)).isSameAs(holder)
      assertThat(ViewCompat.getAccessibilityDelegate(collection)).isSameAs(itemDelegate)
      assertThat(parentList.hasPendingAdapterUpdates()).isFalse()

      parentCalls.nodePopulations = 0
      parentCalls.actionFallbacks = 0
      checkReboundItem(parentCalls)
    } finally {
      accessibility.setEnabled(wasEnabled)
    }
  }

  private companion object {
    const val SIZE = 200
    const val REFRESH = 0x7f0f0101
    /** A custom action no boundary in this test supports, so only an owner could handle it. */
    const val CUSTOM_ACTION = 0x7f0f0202
    const val SCROLL_FORWARD = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
    const val SCROLL_BACKWARD = AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
  }
}
