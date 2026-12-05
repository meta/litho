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

package com.facebook.litho.animation

import android.view.View
import com.facebook.litho.Component
import com.facebook.litho.ComponentHost
import com.facebook.litho.ComponentScope
import com.facebook.litho.ComponentTree
import com.facebook.litho.KComponent
import com.facebook.litho.Layout
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.padding
import com.facebook.litho.core.width
import com.facebook.litho.flexbox.alignSelf
import com.facebook.litho.layout.ContentPosition
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.layout.flexbox.Row
import com.facebook.litho.testing.LithoAnimationTestRule
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.TestLithoView
import com.facebook.litho.testing.testrunner.LithoTestRunner
import com.facebook.litho.useState
import com.facebook.litho.view.viewTag
import com.facebook.rendercore.IntSize
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.ms
import com.facebook.rendercore.px
import com.facebook.yoga.YogaAlign
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

/**
 * Layout-affecting container sizes: [AnimatedVisibility] expand/shrink and [AnimatedContent]'s
 * [SizeTransform] animate the container's layout size, so siblings reflow every frame, while the
 * content keeps its full size.
 */
@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.PAUSED)
@RunWith(LithoTestRunner::class)
class AnimatedContainerReflowTest {

  @Rule @JvmField val lithoTestRule = LithoTestRule()

  private var layOutAfterFrame = true

  // Container frames resize the root, which the view traversal lays out and mounts.
  @Rule
  @JvmField
  val animationRule = LithoAnimationTestRule { if (layOutAfterFrame) lithoTestRule.idleAndLayout() }

  private fun <T> linear(): DurationBasedAnimationSpec<T> =
      tween(duration = 1_000.ms, easing = Easing.Linear)

  @Test
  fun expandAndShrink_reflowSiblingEveryFrame_whileContentKeepsItsFullSize_andReport() {
    val settled = mutableListOf<Boolean>()
    fun tree(visible: Boolean, contentHeight: Int = 100) =
        visibility(visible, contentHeight = contentHeight, onSettled = { settled.add(it) })
    val testView = lithoTestRule.render { tree(visible = false) }
    testView.setRoot(tree(visible = true))
    lithoTestRule.idleAndLayout()

    // The first layout holds the container at its initial size: no frame at the full size.
    assertThat(testView.view(CONTAINER).height).isEqualTo(0)
    assertThat(testView.view(SIBLING).top).isEqualTo(0)

    animationRule.advanceBy(500.ms)
    val container = testView.view(CONTAINER) as ComponentHost
    assertThat(container.height).isBetween(40, 60)
    assertThat(testView.view(SIBLING).top).isEqualTo(container.height)
    // The content is laid out at its full size, placed at the top, and cropped.
    assertThat(testView.view(CONTENT).height).isEqualTo(100)
    assertThat(testView.view(CONTENT).top).isEqualTo(0)
    assertThat(container.clipsMountedContentToBounds).isTrue()
    assertThat(settled).isEmpty()

    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(100)
    assertThat(container.clipsMountedContentToBounds).isFalse()
    assertThat(testView.view(SIBLING).top).isEqualTo(100)
    assertThat(settled).containsExactly(true)

    // While shown, a change in the content's size is followed at once.
    testView.setRoot(tree(visible = true, contentHeight = 160))
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(160)
    assertThat(testView.view(SIBLING).top).isEqualTo(160)

    testView.setRoot(tree(visible = false, contentHeight = 160))
    animationRule.advanceBy(500.ms)
    assertThat(testView.view(CONTAINER).height).isBetween(70, 90)
    assertThat(testView.view(SIBLING).top).isEqualTo(testView.view(CONTAINER).height)
    assertThat(testView.view(CONTENT).height).isEqualTo(160)
    assertThat(settled).containsExactly(true)

    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.viewOrNull(CONTENT)).isNull()
    assertThat(testView.view(SIBLING).top).isEqualTo(0)
    assertThat(settled).containsExactly(true, false)
  }

  @Test
  fun exitSizeEffectClipsUntilContentIsRemoved() {
    fun tree(visible: Boolean) = visibility(
        visible,
        enter = fadeIn(linear()),
        exit = fadeOut(linear()) + shrinkVertically(200.ms, targetHeight = { 20 }),
    )
    val testView = lithoTestRule.render { tree(visible = true) }
    val container = testView.view(CONTAINER) as ComponentHost
    assertThat(container.height).isEqualTo(100)
    assertThat(container.clipsMountedContentToBounds).isFalse()

    testView.setRoot(tree(visible = false))
    animationRule.advanceBy(500.ms)
    assertThat(container.height).isEqualTo(20)
    assertThat(container.clipsMountedContentToBounds).isTrue()
    assertThat(container.alpha).isBetween(0.1f, 0.9f)

    animationRule.advanceBy(750.ms)
    assertThat(testView.viewOrNull(CONTENT)).isNull()
    assertThat(container.clipsMountedContentToBounds).isFalse()
  }

  @Test
  fun anExitWithoutClip_fadesTheContainer_andShrinksToItsTargetKeepingThePadding() {
    val exit =
        fadeOut(linear()) + shrinkVertically(linear(), clip = false, targetHeight = { it / 4 })
    fun tree(visible: Boolean) =
        visibility(visible, exit = exit, style = Style.padding(all = 10.px))
    val testView = lithoTestRule.render { tree(visible = true) }
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(120)

    testView.setRoot(tree(visible = false))
    animationRule.advanceBy(500.ms)
    val container = testView.view(CONTAINER)
    assertThat((container as ComponentHost).clipsMountedContentToBounds).isFalse()
    assertThat(container.alpha).isGreaterThan(0f).isLessThan(1f)

    animationRule.advanceBy(499.ms)
    // A quarter of the content, plus the container's own padding.
    assertThat(testView.view(CONTAINER).height).isBetween(45, 46)
    assertThat(testView.view(CONTENT).height).isEqualTo(100)
  }

  @Test
  fun sizeTransform_reflowsSiblingBetweenContentSizes_andKeepsContentSize() {
    val settled = mutableListOf<Int>()
    val testView = lithoTestRule.render { content(target = 100, onSettled = { settled.add(it) }) }
    lithoTestRule.idleAndLayout()
    val container = testView.view(CONTAINER) as ComponentHost
    assertThat(container.height).isEqualTo(100)
    assertThat(container.clipsMountedContentToBounds).isFalse()

    testView.setRoot(content(target = 200, onSettled = { settled.add(it) }))
    animationRule.advanceBy(500.ms)
    val height = container.height
    assertThat(height).isBetween(140, 160)
    assertThat(container.clipsMountedContentToBounds).isTrue()
    assertThat(testView.view(SIBLING).top).isEqualTo(height)
    assertThat(testView.view(contentTag(200)).height).isEqualTo(200)
    assertThat(settled).isEmpty()

    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(container.height).isEqualTo(200)
    assertThat(container.clipsMountedContentToBounds).isFalse()
    assertThat(testView.view(SIBLING).top).isEqualTo(200)
    assertThat(settled).containsExactly(200)
  }

  @Test
  fun withoutSizeTransform_theContainerTakesTheTargetSizeAtOnce_andPlacesItsContent() {
    fun tree(target: Int) =
        content(target, sizeTransform = null, contentPosition = ContentPosition.TopCenter)
    val testView = lithoTestRule.render { tree(100) }
    lithoTestRule.idleAndLayout()
    // The container is 300 wide; the 100 wide content sits in its middle, not stretched.
    assertThat(testView.view(contentTag(100)).width).isEqualTo(100)
    assertThat(testView.view(contentTag(100)).left).isEqualTo(100)

    testView.setRoot(tree(200))
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(200)
    assertThat(testView.view(SIBLING).top).isEqualTo(200)
  }

  @Test
  fun sizeTransform_animatesTargetContentResizedUnderTheSameKey_andReportsIt() {
    resizeUnderOneKey(key = "same")
  }

  @Test
  fun sizeTransform_animatesTargetContentResizedUnderANullKey_andReportsIt() {
    resizeUnderOneKey(key = null)
  }

  private fun resizeUnderOneKey(key: Any?) {
    val settled = mutableListOf<Int>()
    fun tree(size: Int) =
        Column(style = Style.width(300.px)) {
          child(
              AnimatedContent(
                  targetState = size,
                  transitionSpec = { sizeTransform = SizeTransform { _, _ -> linear() } },
                  contentKey = { key },
                  style = Style.viewTag(CONTAINER),
                  onSettled = { settled.add(it) },
              ) { size ->
                Row(style = Style.width(size.px).height(size.px))
              },
          )
          child(Row(style = Style.width(300.px).height(10.px).viewTag(SIBLING)))
        }
    val testView = lithoTestRule.render { tree(100) }
    lithoTestRule.idleAndLayout()
    val container = testView.view(CONTAINER) as ComponentHost

    testView.setRoot(tree(200))
    animationRule.advanceBy(500.ms)
    assertThat(container.height).isBetween(140, 160)
    assertThat(container.clipsMountedContentToBounds).isTrue()
    assertThat(settled).isEmpty()

    // Finishing the animator must not uncover content before the final size has mounted.
    layOutAfterFrame = false
    animationRule.advanceBy(1_000.ms)
    assertThat(container.height).isLessThan(200)
    assertThat(container.clipsMountedContentToBounds).isTrue()
    layOutAfterFrame = true
    lithoTestRule.idleAndLayout()
    assertThat(container.height).isEqualTo(200)
    assertThat(container.clipsMountedContentToBounds).isFalse()
    assertThat(settled).containsExactly(200)

    // A payload refresh that moves nothing stays silent.
    testView.setRoot(tree(200))
    lithoTestRule.idleAndLayout()
    assertThat(settled).containsExactly(200)
  }

  @Test
  fun contentEnteringWithExpand_reflowsTheContentContainer_andReportsOnceItSettles() {
    val settled = mutableListOf<Int>()
    fun tree(target: Int) =
        Column(style = Style.width(300.px)) {
          child(
              AnimatedContent(
                  targetState = target,
                  transitionSpec = {
                    enter = expandVertically(linear())
                    exit = ExitTransition.None
                  },
                  style = Style.viewTag(CONTAINER),
                  onSettled = { settled.add(it) },
              ) { size ->
                Row(style = Style.width(size.px).height(size.px).viewTag(contentTag(size)))
              },
          )
          child(Row(style = Style.width(300.px).height(10.px).viewTag(SIBLING)))
        }
    val testView = lithoTestRule.render { tree(100) }
    lithoTestRule.idleAndLayout()

    testView.setRoot(tree(200))
    animationRule.advanceBy(500.ms)
    val height = testView.view(CONTAINER).height
    assertThat(height).isBetween(90, 110)
    assertThat(testView.view(SIBLING).top).isEqualTo(height)
    assertThat(testView.view(contentTag(200)).height).isEqualTo(200)
    val slot = testView.view(contentTag(200)).parent as ComponentHost
    assertThat(slot.clipsMountedContentToBounds).isTrue()
    assertThat(settled).isEmpty()

    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(200)
    assertThat(slot.clipsMountedContentToBounds).isFalse()
    assertThat(settled).containsExactly(200)
  }

  @Test
  fun nestedContainers_enterTogether_andConverge() {
    fun tree(visible: Boolean) =
        Column(style = Style.width(300.px)) {
          child(
              AnimatedVisibility(
                  visible = visible,
                  enter = expandVertically(linear()),
                  style = Style.viewTag(CONTAINER),
              ) {
                Column {
                  child(Row(style = Style.width(300.px).height(40.px)))
                  child(
                      AnimatedVisibility(
                          visible = visible,
                          enter = expandVertically(linear()),
                          style = Style.viewTag(INNER),
                      ) {
                        Row(style = Style.width(300.px).height(60.px).viewTag(CONTENT))
                      },
                  )
                }
              },
          )
          child(Row(style = Style.width(300.px).height(10.px).viewTag(SIBLING)))
        }
    val testView = lithoTestRule.render { tree(visible = false) }
    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(500.ms)
    val outer = testView.view(CONTAINER).height
    assertThat(outer).isGreaterThan(0).isLessThan(100)
    assertThat(testView.view(SIBLING).top).isEqualTo(outer)

    animationRule.advanceBy(2_000.ms)
    assertThat(testView.view(INNER).height).isEqualTo(60)
    assertThat(testView.view(CONTAINER).height).isEqualTo(100)
    assertThat(testView.view(SIBLING).top).isEqualTo(100)
  }

  @Test
  fun boundedParent_containerKeepsItsContentSize() {
    fun tree(visible: Boolean) =
        Column(style = Style.width(300.px).height(1_000.px)) {
          child(
              AnimatedVisibility(
                  visible = visible,
                  enter = expandVertically(linear()),
                  style = Style.viewTag(CONTAINER),
              ) {
                Column(style = Style.viewTag(CONTENT)) {
                  child(Row(style = Style.width(300.px).height(100.px)))
                }
              },
          )
        }
    val testView = lithoTestRule.render { tree(visible = true) }
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(100)

    testView.setRoot(tree(visible = false))
    lithoTestRule.idleAndLayout()
    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(2_000.ms)
    assertThat(testView.view(CONTAINER).height).isEqualTo(100)
    assertThat(testView.view(CONTENT).height).isEqualTo(100)
  }

  @Test
  fun definiteSizedVisibility_stretchesItsContentAcross() {
    val testView = lithoTestRule.render {
      visibility(visible = true, contentHeight = 50, style = Style.height(200.px))
    }
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(200)
    // The container is a row, which stretches its content across its height.
    assertThat(testView.view(CONTENT).height).isEqualTo(200)
  }

  @Test
  fun expandHorizontallyFromTheEnd_movesTheContentBoxAgainstTheEndEdge() {
    val enter = expandHorizontally(linear(), expandFrom = TransformOrigin.CenterEnd)
    fun tree(visible: Boolean) =
        Row(style = Style.width(500.px)) {
          child(
              AnimatedVisibility(
                  visible = visible,
                  enter = enter,
                  style = Style.width(300.px).viewTag(CONTAINER),
              ) {
                Row(style = Style.width(200.px).height(100.px).viewTag(CONTENT))
              },
          )
          child(Row(style = Style.width(10.px).height(10.px).viewTag(SIBLING)))
        }
    val testView = lithoTestRule.render { tree(visible = false) }
    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(500.ms)

    val width = testView.view(CONTAINER).width
    assertThat(width).isBetween(140, 160)
    assertThat(testView.view(SIBLING).left).isEqualTo(width)
    // The whole 300px content box moves against the end, not just the content in it.
    assertThat(testView.view(CONTENT).width).isEqualTo(200)
    assertThat(testView.view(CONTENT).left).isEqualTo(width - 300)
  }

  @Test
  fun anAnchorBetweenTheEdges_placesContentAtItsFraction() {
    val enter = expandVertically(linear(), expandFrom = TransformOrigin(0.5f, 0.25f))
    val testView = lithoTestRule.render { visibility(visible = false, enter = enter) }
    testView.setRoot(visibility(visible = true, enter = enter))
    animationRule.advanceBy(500.ms)

    val height = testView.view(CONTAINER).height
    assertThat(height).isBetween(40, 60)
    // A quarter of the 100 - height the content overflows by, above the top edge.
    val expectedTop = Math.round((height - 100) * 0.25f)
    assertThat(testView.view(CONTENT).top).isBetween(expectedTop - 1, expectedTop + 1)
  }

  @Test
  fun reversingBetweenDifferentAnchors_keepsTheContentInPlace() {
    reverseBetweenAnchors { container, after ->
      Column(style = Style.width(300.px)) {
        child(container)
        child(after)
      }
    }
  }

  @Test
  fun reversingUnderALayout_keepsTheContentInPlace() {
    reverseBetweenAnchors { container, after -> StackedLayout(listOf(container, after)) }
  }

  @Test
  fun reversingNestedUnderALayout_keepsTheContentInPlace() {
    reverseBetweenAnchors { container, after ->
      StackedLayout(listOf(Column { child(container) }, after))
    }
  }

  /**
   * Reverses a bottom-anchored shrink halfway into a top-anchored expand, then toggles it out and
   * expands it again, with the container and a sibling after it laid out in what [wrap] makes of
   * them.
   */
  private fun reverseBetweenAnchors(wrap: (container: Component, after: Component) -> Component) {
    val settled = mutableListOf<Boolean>()
    val enter = expandVertically(linear(), expandFrom = TransformOrigin.TopCenter)
    val exit = shrinkVertically(linear(), shrinkTowards = TransformOrigin.BottomCenter)
    fun tree(visible: Boolean): Component = wrap(
        AnimatedVisibility(
            visible = visible,
            enter = enter,
            exit = exit,
            style = Style.viewTag(CONTAINER),
            onSettled = { settled.add(it) },
        ) {
          Column(style = Style.viewTag(CONTENT)) {
            child(Row(style = Style.width(300.px).height(100.px)))
          }
        },
        Row(style = Style.width(300.px).height(10.px).viewTag(AFTER)),
    )
    val testView = lithoTestRule.render { tree(visible = true) }
    lithoTestRule.idleAndLayout()
    // Content shown since creation doesn't expand.
    assertThat(testView.view(AFTER).top).isEqualTo(100)

    testView.setRoot(tree(visible = false))
    animationRule.advanceBy(500.ms)
    val height = testView.view(CONTAINER).height
    assertThat(height).isBetween(40, 60)
    assertThat(testView.view(CONTENT).height).isEqualTo(100)
    assertThat(testView.view(AFTER).top).isEqualTo(height)
    val top = testView.view(CONTENT).top
    assertThat(top).isBetween(-60, -40)

    testView.setRoot(tree(visible = true))
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTENT).top).isBetween(top - 2, top + 2)

    // Moving on, the content drifts to the top as the container grows back...
    animationRule.advanceBy(250.ms)
    assertThat(testView.view(CONTENT).top).isBetween(top, 0)
    // ...is nearly there nine tenths of the way back...
    animationRule.advanceBy(650.ms)
    assertThat(testView.view(CONTAINER).height).isBetween(90, 99)
    assertThat(testView.view(CONTENT).top).isBetween(-3, 0)
    // ...and arrives where the enter's anchor puts it.
    animationRule.advanceBy(500.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(100)
    assertThat(testView.view(CONTENT).top).isEqualTo(0)
    assertThat(testView.view(AFTER).top).isEqualTo(100)
    assertThat(settled).containsExactly(true)

    // Toggled back and forth before it settles, it settles with the last visibility.
    testView.setRoot(tree(visible = false))
    animationRule.advanceBy(200.ms)
    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(100.ms)
    testView.setRoot(tree(visible = false))
    animationRule.advanceBy(2_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.viewOrNull(CONTENT)).isNull()
    assertThat(testView.view(AFTER).top).isEqualTo(0)
    assertThat(settled).containsExactly(true, false)

    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(500.ms)
    assertThat(testView.view(CONTAINER).height).isBetween(40, 60)
    assertThat(testView.view(CONTENT).height).isEqualTo(100)
  }

  @Test
  fun emptyContentAtTheRoot_stillReportsTheKeyChange() {
    val settled = mutableListOf<Int>()
    fun tree(state: Int) = AnimatedContent(
        targetState = state,
        transitionSpec = { sizeTransform = SizeTransform { _, _ -> linear() } },
        onSettled = { settled.add(it) },
    ) { _ ->
      null
    }
    val testView = lithoTestRule.render { tree(1) }
    lithoTestRule.idleAndLayout()

    testView.setRoot(tree(2))
    animationRule.advanceBy(1_500.ms)
    lithoTestRule.idleAndLayout()
    assertThat(settled).containsExactly(2)
  }

  @Test
  fun aZeroSizedRoot_growsUnderTheSameKey_andReports() {
    val settled = mutableListOf<Int>()
    fun tree(height: Int) = AnimatedContent(
        targetState = height,
        contentKey = { Unit },
        transitionSpec = { sizeTransform = SizeTransform { _, _ -> linear() } },
        style = Style.width(100.px).viewTag(CONTAINER),
        onSettled = { settled.add(it) },
    ) {
      Row(style = Style.width(100.px).height(it.px))
    }
    val testView = lithoTestRule.render { tree(0) }
    lithoTestRule.idleAndLayout()

    testView.setRoot(tree(100))
    animationRule.advanceBy(500.ms)
    assertThat(testView.view(CONTAINER).height).isBetween(40, 60)
    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(100)
    assertThat(settled).containsExactly(100)
  }

  @Test
  fun aYogaTreeMeasuredInTwoBoxes_releasesItsContentBetweenThem() {
    fun tree(visible: Boolean): Component {
      val childTree = Column {
        child(
            AnimatedVisibility(
                visible = visible,
                enter = expandVertically(linear()),
                style = Style.viewTag(CONTAINER),
            ) {
              Column(style = Style.viewTag(CONTENT)) {
                child(
                    Layout(emptyList()) { _, constraints ->
                      layout(constraints.maxWidth, if (constraints.maxWidth > 200) 20 else 80) {}
                    },
                )
              }
            },
        )
      }
      return Layout(listOf(childTree)) { children, _ ->
        children[0].measure(SizeConstraints(maxWidth = 300))
        val final = children[0].measure(SizeConstraints(maxWidth = 150))
        layout(final.width, final.height) { final.placeRelative(0, 0) }
      }
    }
    val testView = lithoTestRule.render { tree(visible = false) }
    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(500.ms)
    assertThat(testView.view(CONTENT).height).isEqualTo(80)
    assertThat(testView.view(CONTAINER).height).isBetween(30, 50)
  }

  @Test
  fun remeasuredBeforeItsFirstMount_theContainerTakesTheLatestSize() {
    val component = AnimatedContent(
        targetState = Unit,
        transitionSpec = { sizeTransform = SizeTransform { _, _ -> linear() } },
    ) {
      Layout(emptyList()) { _, constraints ->
        val width = constraints.maxWidth
        layout(width, if (width > 200) 20 else 80) {}
      }
    }
    val testView = lithoTestRule.createTestLithoView()
    testView.setRootAndSizeSpecSync(
        component,
        View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
    )
    testView.measure()
    assertThat(testView.lithoView.measuredHeight).isEqualTo(20)

    testView.setSizeSpecs(
        View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
    )
    testView.measure()
    assertThat(testView.lithoView.measuredHeight).isEqualTo(80)
  }

  @Test
  fun retargetWhilePaused_keepsTheVelocityAsWhilePlaying() {
    val playback = AnimationPlayback(autoPlay = true)
    val pausedVelocities = mutableListOf<Float>()
    val playingVelocities = mutableListOf<Float>()
    fun recordingSpec(velocities: MutableList<Float>): FiniteAnimationSpec<IntSize> =
        object : FiniteAnimationSpec<IntSize> {
          override fun createAnimator(
              initialValue: IntSize,
              targetValue: IntSize,
              typeConverter: TypeConverter<IntSize>,
              initialVelocity: AnimationVector?,
          ): Animator<IntSize> {
            velocities.add(initialVelocity?.get(1) ?: 0f)
            return linear<IntSize>()
                .createAnimator(initialValue, targetValue, typeConverter, initialVelocity)
          }
        }
    val pausedSpec = recordingSpec(pausedVelocities)
    val playingSpec = recordingSpec(playingVelocities)
    fun tree(size: Int) =
        Column(style = Style.width(300.px)) {
          for (i in 0..1) {
            child(
                AnimatedContent(
                    targetState = size,
                    playback = if (i == 0) playback else null,
                    transitionSpec = {
                      sizeTransform = SizeTransform { _, _ ->
                        if (i == 0) pausedSpec else playingSpec
                      }
                    },
                    style = Style.viewTag("velocity-$i"),
                ) {
                  Row(style = Style.width(300.px).height(it.px))
                },
            )
          }
        }
    val testView = lithoTestRule.render { tree(100) }
    lithoTestRule.idleAndLayout()
    testView.setRoot(tree(200))
    animationRule.advanceBy(500.ms)
    playback.pause()
    pausedVelocities.clear()
    playingVelocities.clear()

    testView.setRoot(tree(300))
    lithoTestRule.idleAndLayout()
    assertThat(playingVelocities).isNotEmpty().allMatch { it != 0f }
    assertThat(pausedVelocities).containsExactlyElementsOf(playingVelocities)
  }

  @Test
  fun outgoingContent_keepsItsSizeAndStaysClippedUntilRemovalMounts() {
    fun tree(size: Int) =
        Column(style = Style.width(300.px), alignItems = YogaAlign.FLEX_START) {
          child(
              AnimatedContent(
                  targetState = size,
                  transitionSpec = {
                    exit = scaleOut(tween(2_000.ms, easing = Easing.Linear), targetScale = 0.9f)
                    sizeTransform = SizeTransform { _, _ -> linear() }
                  },
                  style = Style.viewTag(CONTAINER),
              ) { target ->
                Column(style = Style.viewTag(contentTag(target))) {
                  child(
                      Layout(emptyList()) { _, constraints ->
                        layout(minOf(target, constraints.maxWidth), 100) {}
                      },
                  )
                }
              },
          )
        }
    val testView = lithoTestRule.render { tree(300) }
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(contentTag(300)).width).isEqualTo(300)

    testView.setRoot(tree(100))
    animationRule.advanceBy(500.ms)
    assertThat(testView.view(CONTAINER).width).isBetween(190, 210)
    assertThat(testView.view(contentTag(300)).width).isEqualTo(300)
    assertThat(testView.view(contentTag(100)).width).isEqualTo(100)

    // Settled before the exit ends, the container still doesn't squeeze the outgoing content.
    animationRule.advanceBy(1_000.ms)
    val container = testView.view(CONTAINER) as ComponentHost
    assertThat(container.width).isEqualTo(100)
    assertThat(testView.view(contentTag(300)).width).isEqualTo(300)

    var clippedBeforeRemovalMount: Boolean? = null
    testView.componentTree.newLayoutStateReadyListener = ComponentTree.NewLayoutStateReadyListener {
      if (testView.viewOrNull(contentTag(300)) != null) {
        clippedBeforeRemovalMount = container.clipsMountedContentToBounds
      }
    }
    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    testView.componentTree.newLayoutStateReadyListener = null

    assertThat(clippedBeforeRemovalMount).isTrue()
    assertThat(testView.viewOrNull(contentTag(300))).isNull()
    assertThat(container.clipsMountedContentToBounds).isFalse()
  }

  @Test
  fun addingOrDroppingASizeEffect_keepsTheContentState() {
    val created = AtomicInteger()
    val seen = mutableListOf<Int>()
    val sized = expandVertically(linear()) to shrinkVertically(linear())
    val faded = fadeIn(linear()) to fadeOut(linear())
    fun tree(effects: Pair<EnterTransition, ExitTransition>) =
        Column(style = Style.width(300.px)) {
          child(
              AnimatedVisibility(
                  visible = true,
                  enter = effects.first,
                  exit = effects.second,
              ) {
                Remembering(created, seen)
              },
          )
          child(
              AnimatedContent(
                  targetState = 1,
                  transitionSpec = {
                    enter = effects.first
                    exit = effects.second
                  },
              ) { _ ->
                Remembering(created, seen)
              },
          )
        }
    val testView = lithoTestRule.render { tree(faded) }
    lithoTestRule.idleAndLayout()
    val initial = seen.toSet()
    assertThat(initial).hasSize(2)

    testView.setRoot(tree(sized))
    lithoTestRule.idleAndLayout()
    testView.setRoot(tree(faded))
    lithoTestRule.idleAndLayout()
    assertThat(created.get()).isEqualTo(2)
    assertThat(seen.toSet()).isEqualTo(initial)
  }

  @Test
  fun contentThatAlignsItself_keepsItsAlignmentThroughTheMotion() {
    fun tree(visible: Boolean) =
        Column(style = Style.width(300.px)) {
          child(
              AnimatedVisibility(
                  visible = visible,
                  enter = expandVertically(linear(), expandFrom = TransformOrigin.BottomCenter),
                  style = Style.height(200.px).viewTag(CONTAINER),
              ) {
                Row(
                    style =
                        Style.width(300.px)
                            .height(100.px)
                            .alignSelf(YogaAlign.CENTER)
                            .viewTag(CONTENT),
                )
              },
          )
        }
    val testView = lithoTestRule.render { tree(visible = true) }
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTENT).top).isEqualTo(50)

    testView.setRoot(tree(visible = false))
    lithoTestRule.idleAndLayout()
    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(500.ms)
    assertThat(testView.view(CONTENT).height).isEqualTo(100)

    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(200)
    assertThat(testView.view(CONTENT).top).isEqualTo(50)
    assertThat(testView.view(CONTENT).height).isEqualTo(100)
  }

  @Test
  fun containerAsTheContentOfAnother_keepsItsOwnMotion() {
    fun tree(visible: Boolean) =
        Column(style = Style.width(300.px)) {
          child(
              AnimatedVisibility(
                  visible = visible,
                  exit = shrinkVertically(linear()),
                  style = Style.viewTag(CONTAINER),
              ) {
                AnimatedVisibility(
                    visible = visible,
                    exit = shrinkVertically(tween(2_000.ms, easing = Easing.Linear)),
                    style = Style.viewTag(INNER),
                ) {
                  Row(style = Style.width(300.px).height(100.px).viewTag(CONTENT))
                }
              },
          )
          child(Row(style = Style.width(300.px).height(10.px).viewTag(SIBLING)))
        }
    val testView = lithoTestRule.render { tree(visible = true) }
    lithoTestRule.idleAndLayout()

    testView.setRoot(tree(visible = false))
    animationRule.advanceBy(500.ms)
    // Each moves at its own pace: the inner one, the outer's destination, isn't held at its rest.
    val outer = testView.view(CONTAINER).height
    assertThat(outer).isBetween(40, 60)
    assertThat(testView.view(INNER).height).isBetween(65, 85)
    assertThat(testView.view(CONTENT).height).isEqualTo(100)
    assertThat(testView.view(SIBLING).top).isEqualTo(outer)

    animationRule.advanceBy(1_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.viewOrNull(CONTAINER)).isNull()
    assertThat(testView.view(SIBLING).top).isEqualTo(0)
  }

  @Test
  fun remountedMidMotion_finishesItsMotionBeforeReporting() {
    val settled = mutableListOf<Boolean>()
    val testView = lithoTestRule.render {
      visibility(visible = false, onSettled = { settled.add(it) })
    }
    testView.setRoot(visibility(visible = true, onSettled = { settled.add(it) }))
    animationRule.advanceBy(500.ms)
    assertThat(testView.view(CONTAINER).height).isBetween(40, 60)

    // Swapping the tree out and back lets go of its animations, as a recycled row does.
    val tree = testView.componentTree
    testView.lithoView.componentTree = null
    testView.lithoView.componentTree = tree
    lithoTestRule.idleAndLayout()
    assertThat(settled).isEmpty()

    animationRule.advanceBy(2_000.ms)
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).height).isEqualTo(100)
    assertThat(testView.view(SIBLING).top).isEqualTo(100)
    assertThat(settled).containsExactly(true)
  }

  @Test
  fun visibilityAsTheContentOfAnother_isPlacedByTheOuterAnchor() {
    val enter = expandVertically(linear(), expandFrom = TransformOrigin.BottomCenter)
    fun tree(visible: Boolean) =
        Column(style = Style.width(300.px)) {
          child(
              AnimatedVisibility(
                  visible = visible,
                  enter = enter,
                  style = Style.viewTag(CONTAINER),
              ) {
                AnimatedVisibility(
                    visible = true,
                    enter = EnterTransition.None,
                    exit = ExitTransition.None,
                ) {
                  Row(style = Style.width(300.px).height(100.px).viewTag(CONTENT))
                }
              },
          )
        }
    val testView = lithoTestRule.render { tree(visible = false) }
    testView.setRoot(tree(visible = true))
    animationRule.advanceBy(500.ms)

    val height = testView.view(CONTAINER).height
    assertThat(height).isBetween(40, 60)
    assertThat(testView.view(CONTENT).top).isEqualTo(height - 100)
  }

  @Test
  fun nestedReflowUnderALayout_keepsFullContentSize_andFinishesOnSchedule() {
    for (useVisibility in listOf(false, true)) {
      fun tree(expanded: Boolean): Component = StackedLayout(
          listOf(
              Column(
                  style =
                      Style.width(100.px)
                          .viewTag(CONTAINER)
                          .containerSize(
                              ContainerSizeSpec(
                                  transform = FixedSizeTransform(linear(), clip = false),
                                  token = expanded,
                              ),
                          ),
              ) {
                child(
                    Column {
                      child(
                          if (useVisibility) {
                            AnimatedVisibility(
                                visible = expanded,
                                enter = expandVertically(linear()),
                                exit = shrinkVertically(linear()),
                            ) {
                              Row(style = Style.width(100.px).height(50.px))
                            }
                          } else {
                            Row(
                                style =
                                    Style.width(100.px)
                                        .height(if (expanded) 50.px else 0.px)
                                        .transition { size(linear(), reflow = true) },
                            )
                          },
                      )
                      child(Row(style = Style.width(100.px).height(50.px).viewTag(CONTENT)))
                    },
                )
              },
              Row(style = Style.width(100.px).height(10.px).viewTag(AFTER)),
          ),
      )
      val testView = lithoTestRule.render(widthPx = 100) { tree(expanded = false) }
      lithoTestRule.idleAndLayout()
      assertThat(testView.view(CONTAINER).height).isEqualTo(50)

      testView.setRoot(tree(expanded = true))
      lithoTestRule.idleAndLayout()
      assertThat(testView.view(CONTAINER).height).isEqualTo(50)

      animationRule.advanceBy(500.ms)
      assertThat(testView.view(CONTAINER).height).isBetween(74, 76)
      assertThat(testView.view(CONTENT).height).isEqualTo(50)
      assertThat(testView.view(AFTER).top).isEqualTo(testView.view(CONTAINER).height)

      animationRule.advanceBy(600.ms)
      assertThat(testView.view(CONTAINER).height).isEqualTo(100)
      assertThat(testView.view(CONTENT).height).isEqualTo(50)

      if (!useVisibility) {
        testView.setRoot(tree(expanded = false))
        lithoTestRule.idleAndLayout()
        assertThat(testView.view(CONTAINER).height).isEqualTo(100)

        animationRule.advanceBy(500.ms)
        assertThat(testView.view(CONTAINER).height).isBetween(74, 76)
        assertThat(testView.view(AFTER).top).isEqualTo(testView.view(CONTAINER).height)

        animationRule.advanceBy(600.ms)
        assertThat(testView.view(CONTAINER).height).isEqualTo(50)
        assertThat(testView.view(CONTENT).height).isEqualTo(50)
      }
      testView.release()
    }
  }

  @Test
  fun containerSize_animatesTheNodesSize_whileItsContentKeepsItsOwn() {
    val spec = ContainerSizeSpec(transform = FixedSizeTransform(linear(), clip = true))
    fun tree(width: Int) = Row {
      child(
          Row(style = Style.containerSize(spec).viewTag(CONTAINER)) {
            child(Row(style = Style.width(width.px).height(100.px).viewTag(CONTENT)))
          },
      )
      child(Row(style = Style.width(10.px).height(10.px).viewTag(SIBLING)))
    }
    val testView = lithoTestRule.render { tree(width = 100) }
    lithoTestRule.idleAndLayout()
    assertThat(testView.view(CONTAINER).width).isEqualTo(100)

    testView.setRoot(tree(width = 200))
    animationRule.advanceBy(500.ms)
    val width = testView.view(CONTAINER).width
    assertThat(width).isBetween(140, 160)
    assertThat(testView.view(SIBLING).left).isEqualTo(width)
    assertThat(testView.view(CONTENT).width).isEqualTo(200)

    animationRule.advanceBy(1_000.ms)
    assertThat(testView.view(CONTAINER).width).isEqualTo(200)
    assertThat(testView.view(SIBLING).left).isEqualTo(200)
  }

  // --- Helpers ---

  /** Content that remembers a value of its own, reporting it each time it renders. */
  private class Remembering(
      private val created: AtomicInteger,
      private val seen: MutableList<Int>,
  ) : KComponent() {
    override fun ComponentScope.render(): Component {
      val id = useState { created.incrementAndGet() }.value
      seen.add(id)
      return Row(style = Style.width(300.px).height(100.px))
    }
  }

  /** A `Layout` that stacks its children top to bottom. */
  private fun StackedLayout(children: List<Component>): Component =
      Layout(children) { measurables, constraints ->
        val childConstraints = constraints.copy(minHeight = 0, maxHeight = SizeConstraints.Infinity)
        val placeables = measurables.map { child -> child.measure(childConstraints) }
        val width = placeables.maxOfOrNull { placeable -> placeable.width } ?: 0
        layout(width = width, height = placeables.sumOf { placeable -> placeable.height }) {
          var top = 0
          placeables.forEach { placeable ->
            placeable.placeRelative(start = 0, top = top)
            top += placeable.height
          }
        }
      }

  private fun visibility(
      visible: Boolean,
      enter: EnterTransition = expandVertically(linear()),
      exit: ExitTransition = shrinkVertically(linear()),
      contentHeight: Int = 100,
      style: Style = Style,
      onSettled: ((Boolean) -> Unit)? = null,
  ): Component =
      Column(style = Style.width(300.px)) {
        child(
            AnimatedVisibility(
                visible = visible,
                enter = enter,
                exit = exit,
                style = style.viewTag(CONTAINER),
                onSettled = onSettled,
            ) {
              // Stretched to the holder's height, so a holder squeezed into the container's
              // animated size would squeeze it too.
              Column(style = Style.viewTag(CONTENT)) {
                child(Row(style = Style.width(300.px).height(contentHeight.px)))
              }
            },
        )
        child(Row(style = Style.width(300.px).height(10.px).viewTag(SIBLING)))
      }

  private fun content(
      target: Int,
      sizeTransform: SizeTransform? = SizeTransform { _, _ -> linear() },
      contentPosition: ContentPosition = ContentPosition.TopStart,
      onSettled: ((Int) -> Unit)? = null,
  ): Component =
      Column(style = Style.width(300.px)) {
        child(
            AnimatedContent(
                targetState = target,
                transitionSpec = {
                  enter = EnterTransition.None
                  exit = ExitTransition.None
                  this.sizeTransform = sizeTransform
                },
                contentPosition = contentPosition,
                style = Style.width(300.px).viewTag(CONTAINER),
                onSettled = onSettled,
            ) { size ->
              Row(style = Style.width(size.px).height(size.px).viewTag(contentTag(size)))
            },
        )
        child(Row(style = Style.width(300.px).height(10.px).viewTag(SIBLING)))
      }

  private fun TestLithoView.view(tag: String): View = checkNotNull(viewOrNull(tag)) { tag }

  private fun TestLithoView.viewOrNull(tag: String): View? = findViewWithTagOrNull(tag)

  private fun contentTag(size: Int): String = "content-$size"

  companion object {
    private const val CONTAINER = "container"
    private const val CONTENT = "content"
    private const val SIBLING = "sibling"
    private const val AFTER = "after"
    private const val INNER = "inner"
  }
}
