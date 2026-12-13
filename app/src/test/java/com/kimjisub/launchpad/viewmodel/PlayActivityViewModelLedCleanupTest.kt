package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import com.kimjisub.launchpad.unipack.runner.LedRunner
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import io.mockk.MockKException
import io.mockk.every
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Exercises the real LED fixture's cleanup, including failures its assertions used to miss. */
class PlayActivityViewModelLedCleanupTest {
	private fun fixture(): PlayActivityViewModelLedTest {
		val fixture = PlayActivityViewModelLedTest()
		try {
			fixture.setUp()
			PlayActivityViewModelLedTest::class.java.getDeclaredMethod("setUpRunner", LedAnimation::class.java)
				.apply { isAccessible = true }
				.invoke(fixture, LedAnimation(arrayListOf(), 1, 0))
		} catch (failure: Throwable) {
			try {
				fixture.tearDown()
			} catch (cleanupFailure: Throwable) {
				failure.addSuppressed(cleanupFailure)
			}
			throw failure
		}
		return fixture
	}

	private fun runner(fixture: PlayActivityViewModelLedTest): LedRunner =
		PlayActivityViewModelLedTest::class.java.getDeclaredField("runner")
			.apply { isAccessible = true }.get(fixture) as LedRunner

	private fun scope(runner: LedRunner): CoroutineScope = LedRunner::class.java.getDeclaredField("scope")
		.apply { isAccessible = true }.get(runner) as CoroutineScope

	private fun stopLoop(fixture: PlayActivityViewModelLedTest): CoroutineScope {
		val runner = runner(fixture)
		val job = LedRunner::class.java.getDeclaredField("job").apply { isAccessible = true }.get(runner) as Job
		runner.stop()
		runBlocking { job.join() }
		return scope(runner)
	}

	@Test
	fun exceptionOnAnExplicitTick_failsCleanupWithTheOriginalCause() {
		val fixture = fixture()
		val testThread = Thread.currentThread()
		val failure = IllegalStateException("clock failed on the LED worker")
		try {
			stopLoop(fixture)
			every { SystemClock.elapsedRealtime() } answers {
				if (Thread.currentThread() !== testThread) throw failure
				1000L
			}
			PlayActivityViewModelLedTest::class.java.getDeclaredMethod("tickOnRunnerThread", Long::class.javaPrimitiveType)
				.apply { isAccessible = true }.invoke(fixture, 1004L)
		} finally {
			val caught = runCatching { fixture.tearDown() }.exceptionOrNull()
			assertTrue("A worker failure must fail the owning test", caught is AssertionError)
			assertTrue(generateSequence(caught) { it.cause }.any { it === failure })
		}
	}

	@Test
	fun unansweredClockOnACoroutine_failsCleanupWithTheOriginalCause() {
		val fixture = fixture()
		try {
			val scope = stopLoop(fixture)
			// Hold the exact restubbing window seen by a concurrent tick: MockK has published a new
			// answer opportunity, but the test thread has not supplied its answer yet.
			val pendingAnswer = every { SystemClock.elapsedRealtime() }
			try {
				runBlocking { scope.launch { SystemClock.elapsedRealtime() }.join() }
			} finally {
				pendingAnswer answers { 1000L }
			}
		} finally {
			val caught = runCatching { fixture.tearDown() }.exceptionOrNull()
			assertTrue("A coroutine failure must fail the owning test", caught is AssertionError)
			assertTrue(generateSequence(caught) { it.cause }.any {
				it is MockKException && it.message.orEmpty().contains("no answer provided")
			})
		}
	}

	@Test
	fun cleanup_waitsForCancelledWorkBeforeRestoringTheClock() = assertCleanupWaits(relaunch = false)

	@Test
	fun cleanup_alsoWaitsForWorkCancelledBeforeARelaunch() = assertCleanupWaits(relaunch = true)

	private fun assertCleanupWaits(relaunch: Boolean) {
		val fixture = fixture()
		val runner = runner(fixture)
		val root = scope(runner).coroutineContext[Job]!!
		val job = LedRunner::class.java.getDeclaredField("job").apply { isAccessible = true }.get(runner) as Job
		val cancelling = CountDownLatch(1)
		val release = CountDownLatch(1)
		var finalClock: Long? = null
		val child = CoroutineScope(job).launch(start = CoroutineStart.UNDISPATCHED) {
			try {
				awaitCancellation()
			} finally {
				withContext(NonCancellable) {
					cancelling.countDown()
					check(release.await(5, TimeUnit.SECONDS))
					finalClock = SystemClock.elapsedRealtime()
				}
			}
		}
		if (relaunch) {
			runner.stop()
			runner.launch()
		}
		val cleanup = FutureTask { fixture.tearDown() }
		val cleanupThread = Thread(cleanup, "led-fixture-cleanup").apply { start() }
		try {
			assertTrue("Cancellation did not reach the child", cancelling.await(5, TimeUnit.SECONDS))
			// A barrier, rather than a sleep, keeps cancelled work inside its clock call's lifetime.
			assertFalse("Cleanup returned while its worker still used the clock", cleanup.isDone)
		} finally {
			release.countDown()
			cleanup.get(5, TimeUnit.SECONDS)
			cleanupThread.join()
			runBlocking { child.join() }
		}
		assertTrue("The fixture must finish all of its own jobs", root.isCompleted)
		assertTrue(child.isCompleted)
		assertEquals(1000L, finalClock)
	}
}
