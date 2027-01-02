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

import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.annotations.Hook
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.layout.RenderWithConstraints
import com.facebook.litho.layout.flexbox.Column
import com.facebook.litho.testing.LithoTestRule
import com.facebook.litho.testing.exactly
import com.facebook.litho.testing.testrunner.LithoTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.assertj.core.api.Assertions.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.LooperMode

@OptIn(ExperimentalLithoApi::class)
@LooperMode(LooperMode.Mode.LEGACY)
@RunWith(LithoTestRunner::class)
class UseRenderCachedValueTest {

  @Rule @JvmField val rule = LithoTestRule()

  @Test
  fun `each render updates the value the previous render left`() {
    class Owner(private val label: String) : KComponent() {
      override fun ComponentScope.render(): Component {
        val history = useRenderCachedValue(emptyList<String>()) { it + label }
        return Text(history.joinToString(","))
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner("a") }
    rule.idle()
    rule.act(view) { view.setRoot(Owner("b")) }
    rule.idle()
    rule.act(view) { view.setRoot(Owner("c")) }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("a,b,c")).isNotNull()
  }

  @Test
  fun `an unchanged value is kept across renders`() {
    class Owner(private val label: String) : KComponent() {
      override fun ComponentScope.render(): Component {
        val first = useRenderCachedValue<String?>(null) { it ?: label }
        return Text("$label:$first")
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner("a") }
    rule.idle()
    rule.act(view) { view.setRoot(Owner("b")) }
    rule.idle()
    rule.act(view) { view.setRoot(Owner("c")) }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("c:a")).isNotNull()
  }

  @Test
  fun `a rejected resolve does not publish its value`() {
    val parked = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val failure = AtomicReference<Throwable>()
    class Owner(private val label: String, private val park: Boolean, private val keep: Boolean) :
        KComponent() {
      override fun ComponentScope.render(): Component {
        val value =
            useRenderCachedValue("initial") { previous ->
              if (park) {
                parked.countDown()
                check(resume.await(30, TimeUnit.SECONDS))
              }
              if (keep) previous else label
            }
        return Text("$label:$value")
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 1000) { Owner("base", false, false) }
    rule.idle()
    val tree = view.componentTree
    val discarded = Thread {
      try {
        tree.setRootSync(Owner("discarded", true, false))
      } catch (error: Throwable) {
        failure.set(error)
      }
    }
    discarded.start()
    try {
      assertThat(parked.await(30, TimeUnit.SECONDS)).isTrue()
      rule.act(view) { view.setRoot(Owner("new", false, false)) }
      rule.idle()
      assertThat(view.findViewWithTextOrNull("new:new")).isNotNull()
    } finally {
      resume.countDown()
      discarded.join(30000)
    }
    assertThat(discarded.isAlive).isFalse()
    assertThat(failure.get()).isNull()

    rule.act(view) { view.setRoot(Owner("kept", false, true)) }
    rule.idle()

    assertThat(view.findViewWithTextOrNull("kept:new")).isNotNull()
  }

  private class Gate {
    val parked = CountDownLatch(1)
    val resume = CountDownLatch(1)
  }

  private class SeedOwner(
      private val initial: String?,
      private val seen: AtomicReference<String?>,
      private val gate: Gate? = null,
      private val suffix: String? = null,
  ) : KComponent() {
    override fun ComponentScope.render(): Component {
      val value =
          useRenderCachedValue(initial) { previous ->
            seen.set(previous)
            if (gate != null) {
              gate.parked.countDown()
              check(gate.resume.await(30, TimeUnit.SECONDS))
            }
            if (suffix == null) previous else "$previous:$suffix"
          }
      return Text("shown=$value")
    }
  }

  private fun overlapOnColdHook(sameSeed: Boolean, append: Boolean, firstNull: Boolean) {
    val gate = Gate()
    val oldSeen = AtomicReference<String?>("not executed")
    val newSeen = AtomicReference<String?>("not executed")
    val failed = AtomicReference<Throwable>()
    val oldSeed = if (firstNull) null else "old"
    val newSeed = if (sameSeed) oldSeed else "fresh"
    val suffix = if (append) "winner" else null
    val tree = ComponentTree.create(rule.context).build()
    val stale = Thread {
      try {
        tree.setRootAndSizeSpecSync(SeedOwner(oldSeed, oldSeen, gate), exactly(500), exactly(500))
      } catch (error: Throwable) {
        failed.set(error)
      }
    }
    try {
      stale.start()
      try {
        assertThat(gate.parked.await(30, TimeUnit.SECONDS)).isTrue()
        assertThat(oldSeen.get()).describedAs("loser entered its updater").isEqualTo(oldSeed)
        tree.setRootAndSizeSpecSync(
            SeedOwner(newSeed, newSeen, suffix = suffix),
            exactly(500),
            exactly(500),
        )
      } finally {
        gate.resume.countDown()
        stale.join(30000)
      }
      assertThat(stale.isAlive).isFalse()
      assertThat(failed.get()).isNull()
      val followup = AtomicReference<String?>("not executed")
      tree.setRootAndSizeSpecSync(SeedOwner("ignored", followup), exactly(500), exactly(500))
      val expectedKept = if (append) "$newSeed:$suffix" else newSeed
      assertThat(listOf(newSeen.get(), followup.get()))
          .describedAs("winner's seed and next resolve's committed cache")
          .containsExactly(newSeed, expectedKept)
    } finally {
      tree.release()
    }
  }

  @Test fun sameSeedsColdOverlapControl() = overlapOnColdHook(true, true, false)

  @Test fun differentNonNullSeedsColdOverlap() = overlapOnColdHook(false, true, false)

  @Test
  fun differentSeedsColdOverlapWhenUpdaterKeepsInitial() = overlapOnColdHook(false, false, false)

  @Test fun nullLoserSeedDoesNotOverrideWinnerInput() = overlapOnColdHook(false, false, true)

  @Test
  fun snapshotSeedIgnoresNewInitialAfterFirstSuccessfulRender() {
    val firstSeen = AtomicReference<String?>("not executed")
    val newSeen = AtomicReference<String?>("not executed")
    val view =
        rule.render(widthPx = 500, heightPx = 500) { SeedOwner("first", firstSeen, suffix = "1") }
    rule.idle()
    assertThat(firstSeen.get()).isEqualTo("first")
    rule.act(view) { view.setRoot(SeedOwner("new", newSeen)) }
    rule.idle()
    assertThat(newSeen.get()).isEqualTo("first:1")
    assertThat(view.findViewWithTextOrNull("shown=first:1")).isNotNull()
  }

  private class TrailOwner(
      private val label: String,
      private val value: AtomicReference<String?>,
      private val throws: Boolean = false,
  ) : KComponent() {
    override fun ComponentScope.render(): Component {
      val history = useRenderCachedValue("start") { "$it:$label" }
      value.set(history)
      if (throws) error("expected review failure")
      return Text(history)
    }
  }

  private class AppendOwner(
      private val label: String,
      private val seen: AtomicReference<String?>,
      private val gate: Gate? = null,
  ) : KComponent() {
    override fun ComponentScope.render(): Component {
      val value =
          useRenderCachedValue("start") { previous ->
            seen.set(previous)
            if (gate != null) {
              gate.parked.countDown()
              check(gate.resume.await(30, TimeUnit.SECONDS))
            }
            "$previous,$label"
          }
      return Text(value)
    }
  }

  @Test
  fun overlappingCommitsKeepOnlyTheLaterCalculationsValue() {
    val tree = ComponentTree.create(rule.context).build()
    val failed = AtomicReference<Throwable>()
    fun commitOnThread(label: String, gate: Gate) = Thread {
      try {
        tree.setRootAndSizeSpecSync(
            AppendOwner(label, AtomicReference(), gate),
            exactly(500),
            exactly(500),
        )
      } catch (error: Throwable) {
        failed.set(error)
      }
    }
    try {
      tree.setRootAndSizeSpecSync(
          AppendOwner("base", AtomicReference()),
          exactly(500),
          exactly(500),
      )
      val first = Gate()
      val second = Gate()
      val b = commitOnThread("b", first).apply { start() }
      assertThat(first.parked.await(30, TimeUnit.SECONDS)).isTrue()
      val c = commitOnThread("c", second).apply { start() }
      assertThat(second.parked.await(30, TimeUnit.SECONDS)).isTrue()
      first.resume.countDown()
      b.join(30000)
      second.resume.countDown()
      c.join(30000)
      assertThat(failed.get()).isNull()
      val next = AtomicReference<String?>()
      tree.setRootAndSizeSpecSync(AppendOwner("d", next), exactly(500), exactly(500))

      assertThat(next.get()).isEqualTo("start,base,c")
    } finally {
      tree.release()
    }
  }

  @Test
  fun aThrowingUpdaterUnderABoundaryKeepsTheHistory() {
    val value = AtomicReference<String?>()
    class Thrower(private val label: String, private val throws: Boolean) : KComponent() {
      override fun ComponentScope.render(): Component {
        val history =
            useRenderCachedValue("start") { previous ->
              if (throws) error("expected updater failure")
              "$previous:$label"
            }
        value.set(history)
        return Text(history)
      }
    }
    class Boundary(private val label: String, private val throws: Boolean = false) : KComponent() {
      override fun ComponentScope.render(): Component {
        useErrorBoundary { _: Exception -> }
        return Column {
          child(Text("survivor-$label"))
          child(Thrower(label, throws))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 500) { Boundary("a") }
    rule.idle()
    rule.act(view) { view.setRoot(Boundary("b")) }
    rule.idle()
    rule.act(view) { view.setRoot(Boundary("failed", throws = true)) }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("survivor-failed")).isNotNull()
    rule.act(view) { view.setRoot(Boundary("c")) }
    rule.idle()

    assertThat(value.get()).isEqualTo("start:a:b:c")
  }

  @Test
  fun handledChildFailureCanAdvanceCalculationHistory() {
    val errors = AtomicInteger()
    val value = AtomicReference<String?>()
    class Boundary(private val label: String, private val throws: Boolean = false) : KComponent() {
      override fun ComponentScope.render(): Component {
        useErrorBoundary { _: Exception -> errors.incrementAndGet() }
        return Column {
          child(Text("survivor-$label"))
          child(TrailOwner(label, value, throws))
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 500) { Boundary("before") }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("start:before")).isNotNull()
    rule.act(view) { view.setRoot(Boundary("failed", throws = true)) }
    rule.idle()
    assertThat(value.get()).isEqualTo("start:before:failed")
    assertThat(errors.get()).isEqualTo(1)
    assertThat(view.findViewWithTextOrNull("survivor-failed")).isNotNull()
    assertThat(view.findViewWithTextOrNull("start:before:failed")).isNull()
    rule.act(view) { view.setRoot(Boundary("recover")) }
    rule.idle()
    assertThat(view.findViewWithTextOrNull("start:before:failed:recover")).isNotNull()
  }

  @Test
  fun uncachedMeasurementSharesSameKeyWithNextAppliedRender() {
    val value = AtomicReference<String?>()
    class Container(private val measuring: Boolean) : KComponent() {
      override fun ComponentScope.render(): Component = RenderWithConstraints {
        if (measuring) {
          TrailOwner("measure", value).measure(context, exactly(500), exactly(500), Size(), false)
          Text("measure-only")
        } else {
          TrailOwner("actual", value)
        }
      }
    }
    val view = rule.render(widthPx = 500, heightPx = 500) { Container(true) }
    rule.idle()
    assertThat(value.get()).isEqualTo("start:measure")
    assertThat(view.findViewWithTextOrNull("measure-only")).isNotNull()
    rule.act(view) { view.setRoot(Container(false)) }
    rule.idle()
    assertThat(value.get()).startsWith("start:measure").endsWith(":actual")
  }
}

/**
 * Test access to the per-calculation cache slot that skipped child groups keep their outputs in.
 */
@Hook
private fun <T> ComponentScope.useRenderCachedValue(initialValue: T, update: (T) -> T): T =
    updateRenderCacheSlot(requireCurrentHookKey(), initialValue, update)
