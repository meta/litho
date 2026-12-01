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

@file:Suppress("DEPRECATION")

package com.facebook.litho.specmodels.generator

import com.facebook.litho.Column as ColumnBuilder
import com.facebook.litho.Component
import com.facebook.litho.ComponentContext
import com.facebook.litho.annotations.ExcuseMySpec
import com.facebook.litho.annotations.LayoutSpec
import com.facebook.litho.annotations.OnCreateLayout
import com.facebook.litho.annotations.Prop
import com.facebook.litho.annotations.Reason
import com.facebook.litho.sections.Children
import com.facebook.litho.sections.SectionContext
import com.facebook.litho.sections.annotations.GroupSectionSpec
import com.facebook.litho.sections.annotations.OnCreateChildren
import com.facebook.litho.sections.specmodels.processor.GroupSectionSpecModelFactory
import com.facebook.litho.specmodels.internal.RunMode
import com.facebook.litho.specmodels.processor.LayoutSpecModelFactory
import com.google.testing.compile.CompilationRule
import org.assertj.core.api.Assertions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import org.mockito.kotlin.mock

@RunWith(JUnit4::class)
class ComponentBodyGeneratorTest {

  @Rule @JvmField val compilationRule = CompilationRule()

  private val groupSectionSpecModelFactory = GroupSectionSpecModelFactory()
  private val layoutSpecModelFactory = LayoutSpecModelFactory()
  private val elements
    get() = compilationRule.elements

  private val types
    get() = compilationRule.types

  @Test
  fun `component model generates one-argument equivalence with unconditional component recursion`() {
    val typeElement = elements.getTypeElement(EquivalenceTestLayoutSpec::class.java.canonicalName)
    val specModel =
        layoutSpecModelFactory.create(elements, types, typeElement, mock(), RunMode.normal(), null)

    val method = ComponentBodyGenerator.generateIsEquivalentPropsMethod(specModel, RunMode.normal())

    Assertions.assertThat(method.parameters).hasSize(1)
    Assertions.assertThat(method.toString())
        .contains(
            "com.facebook.litho.ComponentUtils.isEquivalent(child, equivalenceTestLayoutRef.child)",
        )
        .doesNotContain("shouldCompareCommonProps")
  }

  @Test
  fun `section model generates one-argument equivalence with unconditional component recursion`() {
    val typeElement =
        elements.getTypeElement(EquivalenceTestGroupSectionSpec::class.java.canonicalName)
    val specModel =
        groupSectionSpecModelFactory.create(
            elements,
            types,
            typeElement,
            mock(),
            RunMode.normal(),
            null,
        )

    val method = ComponentBodyGenerator.generateIsEquivalentPropsMethod(specModel, RunMode.normal())

    Assertions.assertThat(method.parameters).hasSize(1)
    Assertions.assertThat(method.toString())
        .contains(
            "com.facebook.litho.ComponentUtils.isEquivalent(child, equivalenceTestGroupSectionRef.child)",
        )
        .doesNotContain("shouldCompareCommonProps")
  }
}

@ExcuseMySpec(reason = Reason.LEGACY)
@LayoutSpec
private object EquivalenceTestLayoutSpec {
  @OnCreateLayout
  fun onCreateLayout(c: ComponentContext, @Prop child: Component): Component {
    return ColumnBuilder.create(c).child(child).build()
  }
}

@Suppress("DeprecatedSectionSpecApiInKotlin")
@GroupSectionSpec
private object EquivalenceTestGroupSectionSpec {
  @OnCreateChildren
  fun onCreateChildren(c: SectionContext, @Prop child: Component): Children {
    return Children.create().build()
  }
}
