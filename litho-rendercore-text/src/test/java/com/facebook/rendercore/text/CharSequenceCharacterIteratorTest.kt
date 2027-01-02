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

import java.text.CharacterIterator
import java.text.StringCharacterIterator
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Drives [CharSequenceCharacterIterator] through the [CharacterIterator] protocol the way
 * [java.text.BreakIterator.setText] consumes it: forward and backward walks, index jumps, and
 * cloning, over full strings, subranges, and empty ranges.
 */
@RunWith(RobolectricTestRunner::class)
class CharSequenceCharacterIteratorTest {

  @Test
  fun `first returns first char and resets index after traversal`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)
    iterator.next()
    iterator.next()

    assertThat(iterator.first()).isEqualTo('h')
    assertThat(iterator.index).isEqualTo(0)
  }

  @Test
  fun `first on empty range returns DONE`() {
    val iterator = CharSequenceCharacterIterator("hello", 2, 2)

    assertThat(iterator.first()).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.index).isEqualTo(2)
  }

  @Test
  fun `last returns last char of range`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)

    assertThat(iterator.last()).isEqualTo('o')
    assertThat(iterator.index).isEqualTo(4)
  }

  @Test
  fun `last on empty range returns DONE at end`() {
    val iterator = CharSequenceCharacterIterator("hello", 3, 3)

    assertThat(iterator.last()).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.index).isEqualTo(3)
  }

  @Test
  fun `next walks each char then returns DONE and clamps at end`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)
    val walked = buildString {
      var c = iterator.first()
      while (c != CharacterIterator.DONE) {
        append(c)
        c = iterator.next()
      }
    }

    assertThat(walked).isEqualTo("hello")
    assertThat(iterator.next()).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.index).isEqualTo(iterator.endIndex)
  }

  @Test
  fun `next and previous honor subrange bounds`() {
    val iterator = CharSequenceCharacterIterator("hello", 1, 4)

    assertThat(iterator.first()).isEqualTo('e')
    assertThat(iterator.beginIndex).isEqualTo(1)
    assertThat(iterator.endIndex).isEqualTo(4)
    assertThat(iterator.next()).isEqualTo('l')
    assertThat(iterator.next()).isEqualTo('l')
    assertThat(iterator.next()).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.previous()).isEqualTo('l')
    assertThat(iterator.first()).isEqualTo('e')
    assertThat(iterator.previous()).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.index).isEqualTo(1)
  }

  @Test
  fun `previous from end walks backwards through range`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)
    iterator.setIndex(5)
    val walked = buildString {
      var c = iterator.previous()
      while (c != CharacterIterator.DONE) {
        append(c)
        c = iterator.previous()
      }
    }

    assertThat(walked).isEqualTo("olleh")
  }

  @Test
  fun `previous at start returns DONE without moving`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)

    assertThat(iterator.previous()).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.index).isEqualTo(0)
    assertThat(iterator.previous()).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.index).isEqualTo(0)
  }

  @Test
  fun `previous in middle steps back one char`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)
    iterator.next()
    iterator.next()

    assertThat(iterator.previous()).isEqualTo('e')
    assertThat(iterator.index).isEqualTo(1)
  }

  @Test
  fun `setIndex jumps and returns char at position`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)

    assertThat(iterator.setIndex(2)).isEqualTo('l')
    assertThat(iterator.index).isEqualTo(2)
    assertThat(iterator.current()).isEqualTo('l')
  }

  @Test
  fun `setIndex to end returns DONE`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)

    assertThat(iterator.setIndex(5)).isEqualTo(CharacterIterator.DONE)
    assertThat(iterator.current()).isEqualTo(CharacterIterator.DONE)
  }

  @Test
  fun `setIndex outside range throws`() {
    val iterator = CharSequenceCharacterIterator("hello", 1, 4)

    assertThatThrownBy { iterator.setIndex(0) }.isInstanceOf(IllegalArgumentException::class.java)
    assertThatThrownBy { iterator.setIndex(5) }.isInstanceOf(IllegalArgumentException::class.java)
  }

  @Test
  fun `clone preserves range and current position`() {
    val iterator = CharSequenceCharacterIterator("hello", 1, 4)
    iterator.next()

    val copy = iterator.clone() as CharacterIterator

    assertThat(copy.beginIndex).isEqualTo(1)
    assertThat(copy.endIndex).isEqualTo(4)
    assertThat(copy.index).isEqualTo(iterator.index)
    assertThat(copy.current()).isEqualTo(iterator.current())
  }

  @Test
  fun `clone moves independently of original`() {
    val iterator = CharSequenceCharacterIterator("hello", 0, 5)
    iterator.next()
    val copy = iterator.clone() as CharacterIterator

    iterator.next()
    iterator.next()

    assertThat(copy.index).isEqualTo(1)
    assertThat(copy.current()).isEqualTo('e')
    assertThat(iterator.current()).isEqualTo('l')
  }

  @Test
  fun `full traversal matches StringCharacterIterator`() {
    val text = "hello"
    val subject = CharSequenceCharacterIterator(text, 0, text.length)
    val oracle = StringCharacterIterator(text)

    assertThat(subject.first()).isEqualTo(oracle.first())
    var expected = oracle.next()
    while (expected != CharacterIterator.DONE) {
      assertThat(subject.next()).isEqualTo(expected)
      expected = oracle.next()
    }
    assertThat(subject.next()).isEqualTo(CharacterIterator.DONE)
    assertThat(subject.last()).isEqualTo(oracle.last())
    assertThat(subject.previous()).isEqualTo(oracle.previous())
    assertThat(subject.setIndex(2)).isEqualTo(oracle.setIndex(2))
  }

  @Test
  fun `reads from CharSequence without copying`() {
    val backing = StringBuilder("hello")
    val iterator = CharSequenceCharacterIterator(backing, 0, backing.length)

    backing[0] = 'j'

    assertThat(iterator.first()).isEqualTo('j')
  }
}
