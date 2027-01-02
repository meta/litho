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

package com.facebook.rendercore.simplelist;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.FocusFinder;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.NestedScrollingParent3;
import androidx.core.view.NestedScrollingParentHelper;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.RecyclerViewAccessibilityDelegate;
import androidx.recyclerview.widget.SnapHelper;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;
import com.facebook.infer.annotation.Nullsafe;
import com.facebook.rendercore.AccessibilityActionForwardingCollection;
import com.facebook.rendercore.AccessibilityDelegateHost;
import com.facebook.rendercore.AncestorAccessibilityActions;
import com.facebook.rendercore.InheritedAccessibilityActionOwner;
import java.util.ArrayList;

/** RenderCore RecyclerView. Adds customisations, like being able to disable scrolling. */
@Nullsafe(Nullsafe.Mode.LOCAL)
public class RCRecyclerView extends RecyclerView
    implements NestedScrollingParent3,
        AccessibilityActionForwardingCollection,
        AccessibilityDelegateHost {

  // Parents supporting nested scrolling can set this tag to inform children about the direction of
  // the nested scroll
  public static class NestedScrollingOrientationHint {
    private final int orientation;

    public NestedScrollingOrientationHint(int orientation) {
      this.orientation = orientation;
    }
  }

  public interface PullToRefreshParent {
    boolean isPullToRefreshEnabled();
  }

  /**
   * Called after a pointer went down on this list and a view handled it, or the list intercepted it
   * and cancelled the child that held an earlier pointer.
   */
  public interface TouchTargetObserver {
    void onBecameTouchTarget(RCRecyclerView view, MotionEvent event, TouchTargetSource source);
  }

  /**
   * Asked before the list intercepts a touch event from a child. An owner that knows something the
   * list does not, such as a participant inside the list that still wants the touch, answers no.
   */
  public interface InterceptTouchEventCheck {
    boolean canInterceptTouchEvent(RCRecyclerView list, MotionEvent event);
  }

  /** What became the touch target of a pointer that went down on the list. */
  public enum TouchTargetSource {
    /** A child of the list, for example the content of an item. */
    CHILD,
    /** The list itself, because no child handled the pointer-down. */
    SELF,
    /**
     * The list itself, which intercepted the pointer-down from a child, as it does for a pointer
     * that lands on a list that is still moving.
     */
    SELF_BY_INTERCEPT,
  }

  @Nullable private TouchTargetObserver mTouchTargetObserver;
  @Nullable private InterceptTouchEventCheck mInterceptTouchEventCheck;
  private TouchTargetSource mDownTouchTargetSource = TouchTargetSource.CHILD;

  @Nullable private NestedScrollingOrientationHint mNestedScrollingDirectionHint = null;
  private boolean mIsScrollable = true;

  private boolean mIsPullToRefreshEnabled = false;

  // Tracks the last DPAD key code so requestChildFocus can be direction-aware.
  private int mLastDpadKeyCode = 0;

  public interface RCRecyclerViewNestedScrollingChild {}

  private static final int[] ZERO_OFFSET = new int[] {0, 0};

  /** Whether to allow scrolling. By default, it is allowed. */
  private boolean mIsScrollEnabled = true;

  private final NestedScrollingParentHelper mParentHelper = new NestedScrollingParentHelper(this);

  /** The delegate to restore when scrolling is re-enabled. */
  private @Nullable AccessibilityDelegateCompat mBaseAccessibilityDelegate;

  private @Nullable AccessibilityDelegateCompat mRecoverableConfiguredDelegate;
  private @Nullable AccessibilityDelegateCompat mPendingRecoveryItemDelegate;

  private @Nullable AccessibilityDelegateCompat mPopulatingThrough;
  private @Nullable AccessibilityDelegateCompat mDispatchingThrough;
  private @Nullable AccessibilityNodeInfo mForwardedNode;
  private int mAccessibilityDispatchDepth;
  private int mForwardingActionDepth = -1;
  private int mForwardedAction;
  private boolean mMarkedOwnerInvoked;
  private boolean mInheritedActionDeferred;

  private static final AccessibilityDelegateCompat DEFAULT_ACCESSIBILITY_DELEGATE =
      new AccessibilityDelegateCompat();

  // The state that the list reports while something other than its own touch handling scrolls it,
  // or -1 when none does. For example, a nested list that scrolls this list makes it report
  // DRAGGING, and the rich touch arena that scrolls it makes it report DRAGGING or SETTLING.
  // The nested-scroll callbacks write it only when this list is the parent of a nested-scrolling
  // child, such as a zoomable container. The arena writes it only to a list that is idle or that it
  // has already overridden, and a list that the arena scrolls does not take part in a nested scroll
  // of its own in that touch, so the two writers do not meet.
  private int mScrollStateOverride = -1;
  private @Nullable ArrayList<OnScrollListener> mScrollListeners;

  // Set from the list's mount binder; false everywhere else until other mounts pass it too.
  private boolean mReportMovedScrollDistance;

  /** Sets whether this list reports the distance it moved in nested scrolls. */
  public void setReportMovedScrollDistance(final boolean enabled) {
    mReportMovedScrollDistance = enabled;
  }

  public RCRecyclerView(final Context context) {
    super(context);
  }

  public RCRecyclerView(final Context context, final @Nullable AttributeSet attrs) {
    super(context, attrs);
  }

  public RCRecyclerView(
      final Context context, final @Nullable AttributeSet attrs, final @AttrRes int defStyleAttr) {
    super(context, attrs, defStyleAttr);
  }

  @Override
  public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
    super.onInitializeAccessibilityNodeInfo(info);
    AncestorAccessibilityActions.onInitializeAccessibilityNodeInfo(this, info, true);
  }

  @Override
  public boolean performAccessibilityAction(int action, @Nullable Bundle arguments) {
    // Only a delegate AndroidX reports as the view's AccessibilityDelegateCompat can be
    // recognised; a raw View.AccessibilityDelegate is hidden inside a fresh unmarked wrapper, so
    // its marker is unreadable here and ownership is not claimed. See
    // InheritedAccessibilityActionOwner.
    final boolean delegateOffersInheritedActions =
        getBaseAccessibilityDelegate() instanceof InheritedAccessibilityActionOwner;
    final boolean previousMarkedOwnerInvoked = mMarkedOwnerInvoked;
    final boolean previousInheritedActionDeferred = mInheritedActionDeferred;
    mMarkedOwnerInvoked = false;
    mInheritedActionDeferred = false;
    mAccessibilityDispatchDepth++;
    try {
      final boolean handled = super.performAccessibilityAction(action, arguments);
      return AncestorAccessibilityActions.performActionAfterOwner(
          this,
          action,
          arguments,
          handled,
          mInheritedActionDeferred || (!delegateOffersInheritedActions && !mMarkedOwnerInvoked));
    } finally {
      mAccessibilityDispatchDepth--;
      mMarkedOwnerInvoked = previousMarkedOwnerInvoked;
      mInheritedActionDeferred = previousInheritedActionDeferred;
    }
  }

  @Override
  public boolean isPopulatingAccessibilityNodeThrough(
      @NonNull AccessibilityDelegateCompat delegate, @NonNull AccessibilityNodeInfoCompat node) {
    return mPopulatingThrough == delegate && mForwardedNode == node.unwrap();
  }

  @Override
  public boolean isDispatchingAccessibilityActionThrough(
      @NonNull AccessibilityDelegateCompat delegate, int action) {
    return mDispatchingThrough == delegate && isForwardingAction(action);
  }

  @Override
  public boolean deferInheritedAccessibilityAction(int action) {
    if (mAccessibilityDispatchDepth == 0
        || mDispatchingThrough == null
        || !isForwardingAction(action)) {
      return false;
    }
    mInheritedActionDeferred = true;
    return true;
  }

  private boolean isForwardingAction(int action) {
    return mForwardingActionDepth == mAccessibilityDispatchDepth && mForwardedAction == action;
  }

  private static @Nullable AccessibilityDelegateCompat installedStockItemDelegate(View host) {
    final AccessibilityDelegateCompat installed = ViewCompat.getAccessibilityDelegate(host);
    return installed != null
            && installed.getClass() == RecyclerViewAccessibilityDelegate.ItemDelegate.class
        ? installed
        : null;
  }

  public void setTouchTargetObserver(final @Nullable TouchTargetObserver observer) {
    mTouchTargetObserver = observer;
  }

  /** Lets [check] veto an interception by this list, or removes it with null. */
  public void setInterceptTouchEventCheck(final @Nullable InterceptTouchEventCheck check) {
    mInterceptTouchEventCheck = check;
  }

  /**
   * Whether the list scrolls for touch: it does not while it is turned off, or while another view
   * runs a nested scroll.
   */
  public boolean isScrollEnabled() {
    return mIsScrollEnabled;
  }

  @Override
  public boolean dispatchTouchEvent(final MotionEvent event) {
    if (isPointerDown(event)) {
      mDownTouchTargetSource = TouchTargetSource.CHILD;
    }
    final boolean handled = super.dispatchTouchEvent(event);
    final TouchTargetObserver observer = mTouchTargetObserver;
    // A second pointer-down that the list intercepts is reported whatever `handled` says: the child
    // that holds the first pointer is cancelled instead of getting this event, and what it answers
    // to the cancel says nothing about the pointer. A first pointer-down that the list intercepts
    // is not kept by the list when its own touch handling answers false.
    final boolean interceptedSecondPointer =
        mDownTouchTargetSource == TouchTargetSource.SELF_BY_INTERCEPT
            && event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN;
    if ((handled || interceptedSecondPointer) && observer != null && isPointerDownOnList(event)) {
      observer.onBecameTouchTarget(this, event, mDownTouchTargetSource);
    }
    return handled;
  }

  private static boolean isPointerDown(final MotionEvent event) {
    final int action = event.getActionMasked();
    return action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN;
  }

  /**
   * True for ACTION_DOWN, and for ACTION_POINTER_DOWN only when the new pointer is inside this
   * list. A pointer-down can be routed to the list because an earlier pointer went down on it,
   * while the new pointer landed elsewhere.
   */
  private boolean isPointerDownOnList(final MotionEvent event) {
    final int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      return true;
    }
    if (action != MotionEvent.ACTION_POINTER_DOWN) {
      return false;
    }
    final int index = event.getActionIndex();
    final float x = event.getX(index);
    final float y = event.getY(index);
    return x >= 0 && x < getWidth() && y >= 0 && y < getHeight();
  }

  public void setIsScrollEnabled(final boolean isScrollEnabled) {
    if (mIsScrollEnabled == isScrollEnabled) {
      return;
    }

    mIsScrollEnabled = isScrollEnabled;
    if (mIsScrollEnabled) {
      if (mPendingRecoveryItemDelegate != null) {
        if (mPendingRecoveryItemDelegate != currentParentItemDelegate()) {
          mRecoverableConfiguredDelegate = null;
        }
        mPendingRecoveryItemDelegate = null;
      }
      ViewCompat.setAccessibilityDelegate(this, mBaseAccessibilityDelegate);
      mBaseAccessibilityDelegate = null;
    } else {
      setBaseAccessibilityDelegate(ViewCompat.getAccessibilityDelegate(this));
    }
  }

  private boolean isOwnScrollDisablingDelegate(@Nullable AccessibilityDelegateCompat delegate) {
    return delegate instanceof ScrollDisablingDelegate
        && ((ScrollDisablingDelegate) delegate).isOwnedBy(this);
  }

  @Override
  public @Nullable AccessibilityDelegateCompat getBaseAccessibilityDelegate() {
    final AccessibilityDelegateCompat installed = ViewCompat.getAccessibilityDelegate(this);
    return isOwnScrollDisablingDelegate(installed) ? mBaseAccessibilityDelegate : installed;
  }

  private @Nullable AccessibilityDelegateCompat currentParentItemDelegate() {
    final ViewParent parent = getParent();
    if (!(parent instanceof RecyclerView)) {
      return null;
    }
    final RecyclerViewAccessibilityDelegate delegate =
        ((RecyclerView) parent).getCompatAccessibilityDelegate();
    return delegate == null ? null : delegate.getItemDelegate();
  }

  @Override
  public void setAccessibilityDelegate(@Nullable View.AccessibilityDelegate delegate) {
    final AccessibilityDelegateCompat previous =
        mRecoverableConfiguredDelegate == null ? null : ViewCompat.getAccessibilityDelegate(this);
    super.setAccessibilityDelegate(delegate);
    if (mRecoverableConfiguredDelegate == null) {
      return;
    }
    final AccessibilityDelegateCompat installed = ViewCompat.getAccessibilityDelegate(this);
    if (isOwnScrollDisablingDelegate(installed)) {
      mPendingRecoveryItemDelegate = null;
      return;
    }
    if (installed == mRecoverableConfiguredDelegate) {
      return;
    }
    if (installed != null
        && installed.getClass() == RecyclerViewAccessibilityDelegate.ItemDelegate.class) {
      if (installed == currentParentItemDelegate()) {
        mPendingRecoveryItemDelegate = null;
        return;
      }
      // AndroidX may install its item delegate before adding the child to the RecyclerView.
      if (!mIsScrollEnabled
          && getParent() == null
          && (isOwnScrollDisablingDelegate(previous)
              || installed == mPendingRecoveryItemDelegate)) {
        mPendingRecoveryItemDelegate = installed;
        return;
      }
    }
    mRecoverableConfiguredDelegate = null;
    mPendingRecoveryItemDelegate = null;
  }

  @Override
  public void setBaseAccessibilityDelegate(@Nullable AccessibilityDelegateCompat delegate) {
    if (isOwnScrollDisablingDelegate(delegate)) {
      delegate = mBaseAccessibilityDelegate;
      if (delegate == null
          && !mIsScrollEnabled
          && mRecoverableConfiguredDelegate == getCompatAccessibilityDelegate()) {
        delegate = mRecoverableConfiguredDelegate;
      }
    } else {
      mPendingRecoveryItemDelegate = null;
      mRecoverableConfiguredDelegate =
          !mIsScrollEnabled && delegate == getCompatAccessibilityDelegate() ? delegate : null;
    }
    if (mIsScrollEnabled) {
      ViewCompat.setAccessibilityDelegate(this, delegate);
    } else {
      mBaseAccessibilityDelegate = delegate;
      ViewCompat.setAccessibilityDelegate(this, createScrollDisablingAccessibilityDelegate());
    }
  }

  @Override
  public boolean onInterceptTouchEvent(final MotionEvent e) {
    final boolean intercepted = canInterceptTouchEvent(e) && super.onInterceptTouchEvent(e);
    // A pointer-down that the list intercepts has the list as its touch target, also when the
    // list's
    // own onTouchEvent is not called for it: a child that holds an earlier pointer is cancelled
    // instead.
    if (intercepted && isPointerDown(e)) {
      mDownTouchTargetSource = TouchTargetSource.SELF_BY_INTERCEPT;
    }
    return intercepted;
  }

  private boolean canInterceptTouchEvent(final MotionEvent e) {
    final InterceptTouchEventCheck check = mInterceptTouchEventCheck;
    if (check != null && !check.canInterceptTouchEvent(this, e)) {
      return false;
    }
    if (mIsScrollable) {
      // We are scrollable. We can intercept if scrolling is enabled.
      return mIsScrollEnabled;
    }

    // We are not scrollable.  We can only intercept non-scroll (i.e. non-MOVE) events, unless we
    // are inside a parent that handles pull-to-refresh (e.g. Android's SwipeRefreshLayout). The
    // parent may rely on us intercepting the MOVE event in order to correctly execute the nested
    // scrolling contract so it can detect and perform a refresh action.
    return e.getAction() != MotionEvent.ACTION_MOVE || mIsPullToRefreshEnabled;
  }

  @SuppressLint("ClickableViewAccessibility")
  @Override
  public boolean onTouchEvent(final MotionEvent e) {
    // If scrolling is disabled, do not consume touch.
    final boolean handled = mIsScrollEnabled && super.onTouchEvent(e);
    if (handled && isPointerDown(e) && mDownTouchTargetSource == TouchTargetSource.CHILD) {
      mDownTouchTargetSource = TouchTargetSource.SELF;
    }
    return handled;
  }

  /**
   * If scrolling is disabled, do not scroll to reveal a child rectangle (e.g. when a screen reader
   * moves accessibility focus onto a descendant). Ancestors still get the request.
   */
  @Override
  public boolean requestChildRectangleOnScreen(
      final View child, final Rect rect, final boolean immediate) {
    return mIsScrollEnabled && super.requestChildRectangleOnScreen(child, rect, immediate);
  }

  /**
   * Creates an accessibility delegate that disallows scrolling actions. This is set on the view
   * when scrolling is being disabled.
   *
   * @return RecyclerViewAccessibilityDelegate instance
   */
  private RecyclerViewAccessibilityDelegate createScrollDisablingAccessibilityDelegate() {
    // Keep the marker for code that inspects the installed wrapper. Our own dispatch uses the
    // current base: RecyclerView can restore a wrapper built for an older base from its item map.
    return mBaseAccessibilityDelegate instanceof InheritedAccessibilityActionOwner
        ? new MarkedScrollDisablingDelegate()
        : new ScrollDisablingDelegate();
  }

  /**
   * The scrolling actions a disabled window suppresses. One list, used both to strip them from the
   * node and to decide what is never dispatched onward, so the two cannot drift apart.
   */
  private static final AccessibilityNodeInfoCompat.AccessibilityActionCompat[]
      SUPPRESSED_SCROLL_ACTIONS =
          new AccessibilityNodeInfoCompat.AccessibilityActionCompat[] {
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_UP,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_DOWN,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_LEFT,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_RIGHT,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_FORWARD,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_BACKWARD,
          };

  private static boolean isSuppressedScrollAction(int action) {
    for (AccessibilityNodeInfoCompat.AccessibilityActionCompat suppressed :
        SUPPRESSED_SCROLL_ACTIONS) {
      if (suppressed.getId() == action) {
        return true;
      }
    }
    return false;
  }

  /**
   * Suppresses the scrolling actions while scrolling is disabled, and keeps the saved original
   * reachable for everything else. The window replaces the view's delegate, so without this the
   * original is not consulted at all for its duration: an owner that would have handled an action
   * is skipped and the action falls through to the ancestor provider instead.
   *
   * <p>A suppressed scrolling action keeps the old path and is never offered to the original.
   */
  private class ScrollDisablingDelegate extends RecyclerViewAccessibilityDelegate {
    ScrollDisablingDelegate() {
      super(RCRecyclerView.this);
    }

    boolean isOwnedBy(RCRecyclerView view) {
      return RCRecyclerView.this == view;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfoCompat info) {
      final AccessibilityNodeInfo platformNode = info.unwrap();
      if (mForwardedNode == platformNode) {
        DEFAULT_ACCESSIBILITY_DELEGATE.onInitializeAccessibilityNodeInfo(host, info);
        return;
      }
      final AccessibilityDelegateCompat base = mBaseAccessibilityDelegate;
      if (base != null) {
        final AccessibilityDelegateCompat previous = mPopulatingThrough;
        final AccessibilityNodeInfo previousNode = mForwardedNode;
        mPopulatingThrough = installedStockItemDelegate(host);
        mForwardedNode = platformNode;
        try {
          // A stock item delegate can re-install itself above this wrapper on a rebind.
          if (base == mPopulatingThrough) {
            DEFAULT_ACCESSIBILITY_DELEGATE.onInitializeAccessibilityNodeInfo(host, info);
          } else {
            base.onInitializeAccessibilityNodeInfo(host, info);
          }
        } finally {
          mForwardedNode = previousNode;
          mPopulatingThrough = previous;
        }
      }
      if (!mIsScrollEnabled) {
        for (AccessibilityNodeInfoCompat.AccessibilityActionCompat suppressed :
            SUPPRESSED_SCROLL_ACTIONS) {
          info.removeAction(suppressed);
        }
        info.setScrollable(false);
      }
    }

    @Override
    public boolean performAccessibilityAction(View host, int action, @Nullable Bundle args) {
      if (mForwardingActionDepth == mAccessibilityDispatchDepth && mForwardedAction == action) {
        return DEFAULT_ACCESSIBILITY_DELEGATE.performAccessibilityAction(host, action, args);
      }
      final AccessibilityDelegateCompat original = mBaseAccessibilityDelegate;
      if (original == null || (!mIsScrollEnabled && isSuppressedScrollAction(action))) {
        return super.performAccessibilityAction(host, action, args);
      }
      final AccessibilityDelegateCompat previous = mDispatchingThrough;
      final int previousDepth = mForwardingActionDepth;
      final int previousAction = mForwardedAction;
      mDispatchingThrough = installedStockItemDelegate(host);
      mForwardingActionDepth = mAccessibilityDispatchDepth;
      mForwardedAction = action;
      try {
        if (original == mDispatchingThrough) {
          return DEFAULT_ACCESSIBILITY_DELEGATE.performAccessibilityAction(host, action, args);
        }
        if (original instanceof InheritedAccessibilityActionOwner) {
          mMarkedOwnerInvoked = true;
        }
        return original.performAccessibilityAction(host, action, args);
      } finally {
        mForwardingActionDepth = previousDepth;
        mForwardedAction = previousAction;
        mDispatchingThrough = previous;
      }
    }
  }

  /**
   * Stands in for a saved original that owns inherited actions. It adds the marker and nothing
   * else: the dispatch protocol above is shared, and this type exists so the view reads ownership
   * from the delegate actually installed during the window.
   */
  private class MarkedScrollDisablingDelegate extends ScrollDisablingDelegate
      implements InheritedAccessibilityActionOwner {}

  @Override
  public boolean onStartNestedScroll(
      @NonNull View child, @NonNull View target, int axes, int type) {
    if (target instanceof RCRecyclerViewNestedScrollingChild) {
      setIsScrollEnabled(false);
      return true;
    }
    return false;
  }

  @Override
  public void onNestedScrollAccepted(
      @NonNull View child, @NonNull View target, int axes, int type) {
    mParentHelper.onNestedScrollAccepted(child, target, axes, type);
  }

  @Override
  public void onStopNestedScroll(@NonNull View target, int type) {
    setIsScrollEnabled(true);
    mParentHelper.onStopNestedScroll(target, type);
    if (getScrollState() == SCROLL_STATE_DRAGGING) {
      mScrollStateOverride = -1;

      dispatchScrollStateChanged(SCROLL_STATE_IDLE);
    }
  }

  @Override
  public void onNestedScroll(
      @NonNull View target,
      int dxConsumed,
      int dyConsumed,
      int dxUnconsumed,
      int dyUnconsumed,
      int type) {
    onNestedScrollInternal(dxUnconsumed, dyUnconsumed, type, null);
  }

  @Override
  public void onNestedPreScroll(
      @NonNull View target, int dx, int dy, @NonNull int[] consumed, int type) {
    dispatchNestedPreScroll(dx, dy, consumed, ZERO_OFFSET, type);
  }

  @Override
  public int getNestedScrollAxes() {
    return mParentHelper.getNestedScrollAxes();
  }

  @Override
  public boolean onNestedFling(View target, float velocityX, float velocityY, boolean consumed) {
    dispatchNestedFling(velocityX, velocityY, consumed);
    if (fling((int) -velocityX, (int) -velocityY)) {
      mScrollStateOverride = -1;
      return true;
    }
    return false;
  }

  @Override
  public boolean onNestedPreFling(@NonNull View target, float velocityX, float velocityY) {
    return dispatchNestedPreFling(velocityX, velocityY);
  }

  @Override
  public void onNestedScroll(
      @NonNull View target,
      int dxConsumed,
      int dyConsumed,
      int dxUnconsumed,
      int dyUnconsumed,
      int type,
      @NonNull int[] consumed) {
    onNestedScrollInternal(dxUnconsumed, dyUnconsumed, type, consumed);
  }

  /**
   * Sends a scroll state change to every listener, first registered first, as this class always
   * has. It walks a copy of the listener list and skips a listener that was removed during the
   * walk, so a listener may add or remove listeners from inside its callback (as the collection's
   * snap cleanup does on dragging) without breaking the walk. A listener added during the walk
   * hears the next change, not this one. A listener registered twice that removes itself is still
   * called for its second registration, because only one registration is removed.
   */
  private void dispatchScrollStateChanged(int newState) {
    final ArrayList<OnScrollListener> listeners = mScrollListeners;
    if (listeners == null) {
      return;
    }
    final ArrayList<OnScrollListener> copy = new ArrayList<>(listeners);
    for (OnScrollListener listener : copy) {
      if (listeners.contains(listener)) {
        listener.onScrollStateChanged(this, newState);
      }
    }
  }

  private void onNestedScrollInternal(
      int dxUnconsumed, int dyUnconsumed, int type, @Nullable int[] consumed) {
    final int oldScrollX = getScrollX();
    final int oldScrollY = getScrollY();
    nestedScrollBy(dxUnconsumed, dyUnconsumed);
    mScrollStateOverride = SCROLL_STATE_DRAGGING;
    dispatchScrollStateChanged(SCROLL_STATE_DRAGGING);
    final int yConsumed = getScrollY() - oldScrollY;
    final int xConsumed = getScrollX() - oldScrollX;
    if (consumed != null) {
      consumed[0] += xConsumed;
      consumed[1] += yConsumed;
    }
    dispatchNestedScroll(0, xConsumed, 0, yConsumed, ZERO_OFFSET, type, consumed);
  }

  @Override
  public int getScrollState() {
    if (mScrollStateOverride != -1) {
      return mScrollStateOverride;
    }
    return super.getScrollState();
  }

  /**
   * Makes the list report {@code state}, SCROLL_STATE_DRAGGING or SCROLL_STATE_SETTLING, and tells
   * its scroll listeners, until {@link #clearScrollStateOverride}. For a caller that scrolls the
   * list with {@link #scrollBy} instead of the list's own drag or fling, so that listeners see what
   * they see when the list scrolls itself. For example, the rich touch arena scrolls a list by the
   * movement that a list inside it leaves over: DRAGGING while the finger moves, SETTLING while
   * momentum moves it.
   */
  public void setScrollStateOverride(final int state) {
    final int stateBefore = getScrollState();
    mScrollStateOverride = state;
    dispatchScrollStateChangeSince(stateBefore);
  }

  /**
   * Ends {@link #setScrollStateOverride}: the list reports its own state again, and listeners hear
   * it.
   */
  public void clearScrollStateOverride() {
    final int stateBefore = getScrollState();
    mScrollStateOverride = -1;
    dispatchScrollStateChangeSince(stateBefore);
  }

  // Tells the listeners the state that the list reports now, when it is not stateBefore, so the
  // listeners never hear a state that getScrollState does not return, or the same state twice.
  private void dispatchScrollStateChangeSince(final int stateBefore) {
    final int stateNow = getScrollState();
    if (stateNow != stateBefore) {
      dispatchScrollStateChanged(stateNow);
    }
  }

  /** we need to keep track of scroll listeners so we can manually invoke the dragging state */
  @Override
  public void addOnScrollListener(@NonNull OnScrollListener listener) {
    if (mScrollListeners == null) {
      mScrollListeners = new ArrayList<>();
    }
    mScrollListeners.add(listener);
    super.addOnScrollListener(listener);
  }

  @Override
  public void removeOnScrollListener(@NonNull OnScrollListener listener) {
    if (mScrollListeners != null) {
      mScrollListeners.remove(listener);
    }
    super.removeOnScrollListener(listener);
  }

  @Override
  protected void onLayout(boolean changed, int l, int t, int r, int b) {
    super.onLayout(changed, l, t, r, b);
    mNestedScrollingDirectionHint = findNestedScrollingHint(getParent());
    mIsPullToRefreshEnabled = isPullToRefreshEnabled(getParent());
    mIsScrollable =
        canScrollVertically(1)
            || canScrollVertically(-1)
            || canScrollHorizontally(1)
            || canScrollHorizontally(-1);
  }

  @Nullable
  private static NestedScrollingOrientationHint findNestedScrollingHint(
      @Nullable ViewParent parent) {
    if (parent instanceof View) {
      Object scrollingDirectionHint = ((View) parent).getTag();
      if (scrollingDirectionHint instanceof NestedScrollingOrientationHint) {
        return (NestedScrollingOrientationHint) scrollingDirectionHint;
      }
    }

    if (parent != null) {
      return findNestedScrollingHint(parent.getParent());
    }

    return null;
  }

  private static boolean isPullToRefreshEnabled(@Nullable ViewParent parent) {
    if (parent instanceof PullToRefreshParent) {
      return ((PullToRefreshParent) parent).isPullToRefreshEnabled();
    }

    if (parent != null) {
      return isPullToRefreshEnabled(parent.getParent());
    }

    return false;
  }

  @SuppressLint("WrongConstant")
  @Override
  public boolean isNestedScrollingEnabled() {
    if (mNestedScrollingDirectionHint != null
        && getLayoutManager() instanceof LinearLayoutManager) {
      final LinearLayoutManager linearLayoutManager = (LinearLayoutManager) getLayoutManager();
      if (mNestedScrollingDirectionHint.orientation != linearLayoutManager.getOrientation()
          || !mIsScrollEnabled
          || !mIsScrollable) {
        return false;
      }
    }

    if (mNestedScrollingDirectionHint != null
        && getLayoutManager() instanceof StaggeredGridLayoutManager) {
      final StaggeredGridLayoutManager linearLayoutManager =
          (StaggeredGridLayoutManager) getLayoutManager();
      if (mNestedScrollingDirectionHint.orientation != linearLayoutManager.getOrientation()) {
        return false;
      }
    }

    return super.isNestedScrollingEnabled();
  }

  @Override
  public void requestChildFocus(View child, @Nullable View focused) {
    super.requestChildFocus(child, focused);
    final int dpadDirection = mLastDpadKeyCode;
    mLastDpadKeyCode = 0;
    // Only adjust for DPAD navigation on collections WITHOUT snap.
    // Snap-enabled collections handle fading edge positioning using left-offset-on-snap option.
    boolean hasSnap = getOnFlingListener() instanceof SnapHelper;
    if (child != null && dpadDirection != 0 && !hasSnap) {
      final int verticalFading = getVerticalFadingEdgeLength();
      final int horizontalFading = getHorizontalFadingEdgeLength();
      post(
          () -> {
            switch (dpadDirection) {
              case KeyEvent.KEYCODE_DPAD_UP:
                if (verticalFading > 0) {
                  int top = child.getTop();
                  if (top < verticalFading) {
                    smoothScrollBy(0, top - verticalFading);
                  }
                }
                break;
              case KeyEvent.KEYCODE_DPAD_DOWN:
                if (verticalFading > 0) {
                  int bottom = child.getBottom();
                  int height = getHeight();
                  if (bottom > height - verticalFading) {
                    smoothScrollBy(0, bottom - (height - verticalFading));
                  }
                }
                break;
              case KeyEvent.KEYCODE_DPAD_LEFT:
                if (horizontalFading > 0) {
                  int left = child.getLeft();
                  if (left < horizontalFading) {
                    smoothScrollBy(left - horizontalFading, 0);
                  }
                }
                break;
              case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (horizontalFading > 0) {
                  int right = child.getRight();
                  int width = getWidth();
                  if (right > width - horizontalFading) {
                    smoothScrollBy(right - (width - horizontalFading), 0);
                  }
                }
                break;
            }
          });
    }
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent event) {
    // Track DPAD direction before super so requestChildFocus can use it.
    // Value is consumed and reset in requestChildFocus after use.
    if (event.getAction() == KeyEvent.ACTION_DOWN) {
      int kc = event.getKeyCode();
      if (kc == KeyEvent.KEYCODE_DPAD_UP
          || kc == KeyEvent.KEYCODE_DPAD_DOWN
          || kc == KeyEvent.KEYCODE_DPAD_LEFT
          || kc == KeyEvent.KEYCODE_DPAD_RIGHT) {
        mLastDpadKeyCode = kc;
      } else {
        mLastDpadKeyCode = 0;
      }
    }
    // Let child to dispatch first, then handle ours if child didn't do it.
    if (super.dispatchKeyEvent(event)) {
      return true;
    }

    LayoutManager layoutManager = getLayoutManager();
    // If there is no layout manager, then there is nothing to handle key events for.
    if (layoutManager == null) {
      return false;
    }

    if (event.getAction() != KeyEvent.ACTION_DOWN) {
      return false;
    }
    final int keyCode = event.getKeyCode();

    if (layoutManager.canScrollVertically()) {
      switch (keyCode) {
        case KeyEvent.KEYCODE_PAGE_DOWN:
        case KeyEvent.KEYCODE_PAGE_UP:
          int height = getMeasuredHeight();
          if (keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
            smoothScrollBy(0, height, null, UNDEFINED_DURATION);
          } else {
            smoothScrollBy(0, -height, null, UNDEFINED_DURATION);
          }
          return true;
      }
    } else if (layoutManager.canScrollHorizontally()) {
      switch (keyCode) {
        case KeyEvent.KEYCODE_PAGE_DOWN:
        case KeyEvent.KEYCODE_PAGE_UP:
          int width = getMeasuredWidth();
          if (keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
            smoothScrollBy(width, 0, null, UNDEFINED_DURATION);
          } else {
            smoothScrollBy(-width, 0, null, UNDEFINED_DURATION);
          }
          return true;
      }
    }

    final RecyclerView.Adapter adapter = getAdapter();
    if (adapter != null
        && (layoutManager.canScrollVertically() || layoutManager.canScrollHorizontally())) {
      final boolean isReversed = isLayoutReversed();
      final int itemCount = adapter.getItemCount();
      switch (keyCode) {
        case KeyEvent.KEYCODE_MOVE_HOME:
        case KeyEvent.KEYCODE_MOVE_END:
          final int targetOffset;
          if (keyCode == KeyEvent.KEYCODE_MOVE_HOME) {
            targetOffset = isReversed ? itemCount : 0;
          } else {
            targetOffset = isReversed ? 0 : itemCount;
          }
          smoothScrollToPosition(targetOffset);
          return true;
      }
    }

    if (!hasNextFocusForKey(keyCode)
        && adapter != null
        && layoutManager instanceof LinearLayoutManager) {
      final LinearLayoutManager linearLayoutManager = (LinearLayoutManager) layoutManager;
      final boolean isReversed = isLayoutReversed();
      final boolean shouldScrollVertically =
          linearLayoutManager.canScrollVertically()
              && (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_UP);
      final boolean shouldScrollHorizontally =
          linearLayoutManager.canScrollHorizontally()
              && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT);
      if (shouldScrollVertically || shouldScrollHorizontally) {
        final boolean scrollDownOrRight =
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;

        final int currentVisiblePosition;
        if (scrollDownOrRight) {
          currentVisiblePosition = linearLayoutManager.findLastVisibleItemPosition();
        } else {
          currentVisiblePosition = linearLayoutManager.findFirstVisibleItemPosition();
        }

        // Check if the current item is larger than the view
        if (currentVisiblePosition != RecyclerView.NO_POSITION) {
          final View currentView = linearLayoutManager.findViewByPosition(currentVisiblePosition);
          if (currentView != null) {
            final int viewSize = shouldScrollVertically ? getMeasuredHeight() : getMeasuredWidth();
            final int itemSize =
                shouldScrollVertically ? currentView.getHeight() : currentView.getWidth();

            if (itemSize > viewSize) {
              boolean reachedEndOfView = false;
              switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_DOWN:
                  reachedEndOfView = currentView.getBottom() <= viewSize - getPaddingBottom();
                  break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                  reachedEndOfView = currentView.getRight() <= viewSize - getPaddingRight();
                  break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                  reachedEndOfView = currentView.getLeft() >= getPaddingLeft();
                  break;
                case KeyEvent.KEYCODE_DPAD_UP:
                  reachedEndOfView = currentView.getTop() >= getPaddingTop();
                  break;
              }
              // If the item content is larger than its view and hasn't yet scrolled all the way
              // through, scroll the item by the view height instead of jumping to the next item
              if (!reachedEndOfView) {
                final int fadingEdgeLength =
                    shouldScrollVertically
                        ? getVerticalFadingEdgeLength()
                        : getHorizontalFadingEdgeLength();

                final int scrollDistance =
                    scrollDownOrRight
                        ? viewSize - fadingEdgeLength
                        : -(viewSize - fadingEdgeLength);
                if (shouldScrollVertically) {
                  smoothScrollBy(0, scrollDistance, null, UNDEFINED_DURATION);
                } else {
                  smoothScrollBy(scrollDistance, 0, null, UNDEFINED_DURATION);
                }
                return true;
              }
            }
          }
        }

        // Default behavior: move to next/previous item
        final int targetPosition;
        final int direction;
        if (scrollDownOrRight) {
          direction = isReversed ? -1 : 1;
        } else {
          direction = isReversed ? 1 : -1;
        }
        targetPosition = currentVisiblePosition + direction;
        if (targetPosition >= 0 && targetPosition < adapter.getItemCount()) {
          smoothScrollToPosition(targetPosition);
          // Request focus on the target item after scrolling completes
          addOnScrollListener(
              new OnScrollListener() {
                @Override
                public void onScrollStateChanged(RecyclerView recyclerView, int newState) {
                  if (newState == SCROLL_STATE_IDLE) {
                    View targetView = linearLayoutManager.findViewByPosition(targetPosition);
                    if (targetView != null) {
                      targetView.requestFocus();
                    }
                    removeOnScrollListener(this);
                  }
                }
              });
          return true;
        } else {
          return false;
        }
      }
    }

    return false;
  }

  private boolean hasNextFocusForKey(int keyCode) {
    final int focusDirection;
    switch (keyCode) {
      case KeyEvent.KEYCODE_DPAD_UP:
        focusDirection = View.FOCUS_UP;
        break;
      case KeyEvent.KEYCODE_DPAD_DOWN:
        focusDirection = View.FOCUS_DOWN;
        break;
      case KeyEvent.KEYCODE_DPAD_LEFT:
        focusDirection = View.FOCUS_LEFT;
        break;
      case KeyEvent.KEYCODE_DPAD_RIGHT:
        focusDirection = View.FOCUS_RIGHT;
        break;
      default:
        return false;
    }

    View currentFocused = findFocus();
    if (currentFocused == this) {
      currentFocused = null;
    }
    View nextFocused =
        FocusFinder.getInstance().findNextFocus(this, currentFocused, focusDirection);
    return (nextFocused != null && nextFocused != this);
  }

  private boolean isLayoutReversed() {
    LayoutManager layoutManager = getLayoutManager();
    // If there is no layout manager, then there is nothing to handle key events for.
    if (layoutManager == null) {
      return false;
    }

    if (layoutManager instanceof LinearLayoutManager) {
      // covers both LinearLayoutManager and GridLayoutManager
      return ((LinearLayoutManager) layoutManager).getReverseLayout();
    } else if (layoutManager instanceof StaggeredGridLayoutManager) {
      return ((StaggeredGridLayoutManager) layoutManager).getReverseLayout();
    }

    return false;
  }
}
