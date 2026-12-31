package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.unipack.runner.AudioEngineOwnership
import com.kimjisub.launchpad.unipack.runner.AudioStreamThread
import com.kimjisub.launchpad.unipack.runner.PackPreviewTest
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A play screen left before its sounds began to load lets go of what the main screen's preview kept for
 * its own pack only. Closing late, after another pack was chosen and played, it used to release the
 * sounds kept for that pack, which then decoded them all again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayActivityViewModelPreviewHandoverTest {

	private val main = FakeMainDispatcher()

	private val ownership = AudioEngineOwnership()

	@Before
	fun setUp() {
		Dispatchers.setMain(main)
	}

	@After
	fun tearDown() {
		Dispatchers.resetMain()
	}

	private fun awaitStreamThread() {
		val done = CountDownLatch(1)
		AudioStreamThread.execute { done.countDown() }
		assertTrue(done.await(5, TimeUnit.SECONDS))
	}

	private fun clear(vm: PlayActivityViewModel) {
		PlayActivityViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
	}

	@Test
	fun aScreenClosedLateKeepsWhatThePreviewHandedToTheNextPack() {
		val engine = PackPreviewTest.PreviewEngine()
		val a = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> }, engine, audioOwnership = ownership)
		a.loadUnipackOnce("/missing/a")
		// Back on the main screen, B is chosen and Play pressed before A's screen is cleared.
		ownership.handOver("/missing/b", mapOf("/missing/b/sounds/0.wav" to 7))
		clear(a)
		awaitStreamThread()
		assertTrue(engine.unloaded.toString(), engine.unloaded.isEmpty())
		assertEquals("/missing/b", ownership.takeHandover()?.packPath)
	}

	@Test
	fun aScreenClosedLateReleasesWhatThePreviewHandedToItsOwnPackWithItsOwnEngine() {
		val engine = PackPreviewTest.PreviewEngine()
		val a = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> }, engine, audioOwnership = ownership)
		a.loadUnipackOnce("/missing/a")
		ownership.handOver("/missing/a", mapOf("/missing/a/sounds/0.wav" to 7))
		clear(a)
		awaitStreamThread()
		assertEquals(listOf(7), engine.unloaded.toList())
		assertEquals(null, ownership.takeHandover())
	}
}
