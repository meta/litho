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

package com.facebook.litho.editor.flipper

import android.graphics.Rect
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.facebook.flipper.plugins.inspector.Touch
import com.facebook.litho.EmptyComponent
import com.facebook.litho.sections.Children
import com.facebook.litho.sections.Section
import com.facebook.litho.sections.SectionContext
import com.facebook.litho.sections.common.SingleComponentSection
import com.facebook.litho.sections.debug.DebugSection
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.sections.TestSectionCreator
import com.facebook.litho.widget.RenderInfoDebugInfoRegistry
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DebugSectionDescriptorTest {

  @Rule @JvmField val lithoViewRule = LithoTestRule()

  private lateinit var descriptor: DebugSectionDescriptor

  @Before
  fun setUp() {
    descriptor = DebugSectionDescriptor()
  }

  @Test
  fun getChildCount_diffNode_countsOnlyViewsMappedToItsSection() {
    val section = newDiffSection("diff")
    val ownView = mappedView(section, Rect(10, 20, 110, 120))
    val foreignView = mappedView(newDiffSection("foreign"), Rect(0, 0, 10, 10))
    val node = rootNode(ownView, foreignView)

    assertThat(descriptor.getChildCount(node)).isEqualTo(1)
  }

  @Test
  fun getChildCount_groupNode_countsOnlyNonEmptyChildSections() {
    val populated = newDiffSection("populated")
    val group = newGroupSection("group", populated, newDiffSection("empty"))
    val rootView = mappedView(group, Rect(0, 0, 100, 200))
    val childView = mappedView(populated, Rect(5, 6, 55, 66))
    val node = rootNode(rootView, childView)

    assertThat(descriptor.getChildCount(node)).isEqualTo(1)
  }

  @Test
  fun getChildAt_diffNode_returnsMappedView() {
    val section = newDiffSection("diff")
    val view = mappedView(section, Rect(10, 20, 110, 120))
    val node = rootNode(view)

    assertThat(descriptor.getChildAt(node, 0)).isSameAs(view)
  }

  @Test
  fun getChildAt_groupNode_returnsDebugSectionWrappingChild() {
    val child = newDiffSection("child")
    val group = newGroupSection("group", child)
    val rootView = mappedView(group, Rect(0, 0, 100, 200))
    val childView = mappedView(child, Rect(5, 6, 55, 66))
    val node = rootNode(rootView, childView)

    val wrappedChild = descriptor.getChildAt(node, 0)

    assertThat(wrappedChild).isInstanceOf(DebugSection::class.java)
    assertThat(descriptor.getId(wrappedChild as DebugSection)).isEqualTo("child")
  }

  @Test
  fun getChildAt_nullNode_throws() {
    assertThatThrownBy { descriptor.getChildAt(null, 0) }
        .isInstanceOf(IllegalStateException::class.java)
  }

  @Test
  fun getName_diffNode_returnsSectionSimpleName() {
    val node = rootNode(mappedView(newDiffSection("diff"), Rect(10, 20, 110, 120)))

    assertThat(descriptor.getName(node)).isEqualTo("SingleComponentSection")
  }

  @Test
  fun getData_nullNode_returnsEmpty() {
    assertThat(descriptor.getData(null)).isEmpty()
  }

  @Test
  fun getData_diffNode_exposesRealSectionProps() {
    val node = rootNode(mappedView(newDiffSection("diff"), Rect(10, 20, 110, 120)))

    val data = descriptor.getData(node)
    val props = data.find { it.name == "Props" }

    assertThat(props).isNotNull
    assertThat(props?.value?.getObject("component")).isNotNull
    assertThat(data.none { it.name == "State" }).isTrue()
  }

  @Test
  fun getExtraInfo_diffNode_reportsSectionClassNameAndLithoFramework() {
    val node = rootNode(mappedView(newDiffSection("diff"), Rect(10, 20, 110, 120)))

    val metaData = descriptor.getExtraInfo(node).getObject("metaData")

    assertThat(metaData.getString("framework")).isEqualTo("LITHO")
    val className = metaData.getString("className")
    assertThat(className).isEqualTo(SingleComponentSection::class.java.name)
  }

  @Test
  fun hitTest_nullNode_finishesTouch() {
    val touch = RecordingTouch(contained = true)

    descriptor.hitTest(null, touch)

    assertThat(touch.finished).isTrue()
    assertThat(touch.continued).isEmpty()
  }

  @Test
  fun hitTest_groupSectionHit_continuesInChildWithZeroOffset() {
    val node = groupNode(childBounds = Rect(5, 6, 55, 66))
    val touch = RecordingTouch(contained = true)

    descriptor.hitTest(node, touch)

    assertThat(touch.finished).isFalse()
    assertThat(touch.continued).containsExactly(Triple(0, 0, 0))
  }

  @Test
  fun hitTest_groupSectionMiss_finishesTouch() {
    val node = groupNode(childBounds = Rect(5, 6, 55, 66))
    val touch = RecordingTouch(contained = false)

    descriptor.hitTest(node, touch)

    assertThat(touch.finished).isTrue()
    assertThat(touch.continued).isEmpty()
  }

  @Test
  fun hitTest_diffSectionHit_continuesWithViewOffset() {
    val node = diffNode(viewBounds = Rect(10, 20, 110, 120))
    val touch = RecordingTouch(contained = true)

    descriptor.hitTest(node, touch)

    assertThat(touch.finished).isFalse()
    assertThat(touch.continued).containsExactly(Triple(0, 10, 20))
  }

  @Test
  fun hitTest_diffSectionMiss_finishesTouch() {
    val node = diffNode(viewBounds = Rect(10, 20, 110, 120))
    val touch = RecordingTouch(contained = false)

    descriptor.hitTest(node, touch)

    assertThat(touch.finished).isTrue()
    assertThat(touch.continued).isEmpty()
  }

  private fun diffNode(viewBounds: Rect): DebugSection {
    return rootNode(mappedView(newDiffSection("diff"), viewBounds))
  }

  private fun groupNode(childBounds: Rect): DebugSection {
    val child = newDiffSection("child")
    val group = newGroupSection("group", child)
    val rootView = mappedView(group, Rect(0, 0, 100, 200))
    return rootNode(rootView, mappedView(child, childBounds))
  }

  private fun newDiffSection(key: String): Section =
      SingleComponentSection.create(SectionContext(lithoViewRule.context.androidContext))
          .component(EmptyComponent())
          .build()
          .also { it.globalKey = key }

  private fun newGroupSection(key: String, vararg children: Section): Section =
      TestSectionCreator.createSectionComponent(key, *children).also { section ->
        val builder = Children.create()
        children.forEach { child -> builder.child(child) }
        section.setChildren(builder.build())
      }

  private fun mappedView(section: Section, bounds: Rect): View =
      View(lithoViewRule.context.androidContext).also { view ->
        view.layout(bounds.left, bounds.top, bounds.right, bounds.bottom)
        RenderInfoDebugInfoRegistry.setRenderInfoToViewMapping(view, section)
      }

  private fun rootNode(vararg views: View): DebugSection =
      checkNotNull(DebugSection.getRootInstance(views.toList()))

  private class RecordingTouch(private val contained: Boolean) : Touch {
    var finished = false
    val continued = mutableListOf<Triple<Int, Int, Int>>()

    override fun finish() {
      finished = true
    }

    override fun continueWithOffset(childIndex: Int, offsetX: Int, offsetY: Int) {
      continued.add(Triple(childIndex, offsetX, offsetY))
    }

    override fun containedIn(l: Int, t: Int, r: Int, b: Int): Boolean = contained
  }
}
