package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.unipack.runner.PackPreviewController.State
import com.kimjisub.launchpad.unipack.runner.PackPreviewTest.Companion.on
import com.kimjisub.launchpad.unipack.runner.PackPreviewTest.Companion.pack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the main screen's preview starts, what ends it, and what the chosen row shows meanwhile. */
class PackPreviewControllerTest {

	private class FakePlatform : PackPreviewController.Platform {
		var allowed = true
		var focusGranted = true
		var focusLoss: (() -> Unit)? = null
		var unplug: (() -> Unit)? = null
		var focusHeld = false
		/** How often the focus was given back, which lets another app's music go on. */
		var givenBack = 0
		/** How often it was given back with that music left paused. */
		var givenBackForGood = 0
		override fun autoStartAllowed() = allowed
		override fun requestFocus(onLoss: () -> Unit): Boolean {
			focusLoss = onLoss
			if (focusGranted) focusHeld = true
			return focusGranted
		}
		override fun abandonFocus() {
			if (focusHeld) givenBack++
			focusHeld = false
		}
		override fun abandonFocusForGood() {
			if (focusHeld) givenBackForGood++
			focusHeld = false
		}
		override fun watchUnplug(onUnplug: () -> Unit) { unplug = onUnplug }
		override fun unwatchUnplug() { unplug = null }
	}

	/** Runs posted work only when asked, like a main thread between frames. */
	private class FakeMain : PackPreviewController.Main {
		val posted = ArrayList<Runnable>()
		val delayed = LinkedHashMap<Runnable, Long>()
		override fun post(task: Runnable) { posted += task }
		override fun postDelayed(task: Runnable, delayMs: Long) { delayed[task] = delayMs }
		override fun cancel(task: Runnable) { delayed.remove(task) }
		fun runPosted() { while (posted.isNotEmpty()) posted.removeAt(0).run() }
		fun runDelayed() { delayed.keys.toList().also { delayed.clear() }.forEach { it.run() } }
	}

	private class FakePlayer(val path: String) : PackPreviewController.Player {
		var started = false
		var stoppedWith: String? = "not stopped"
		override fun start() { started = true }
		override fun stop(handOverTo: String?) { stoppedWith = handOverTo }
	}

	private val platform = FakePlatform()
	private val main = FakeMain()
	private val reads = ArrayList<Runnable>()
	private val players = ArrayList<FakePlayer>()
	private val listeners = ArrayList<PackPreview.Listener>()
	private val silentPacks = HashSet<String>()
	private val failingReads = HashSet<String>()
	private val readPaths = java.util.IdentityHashMap<PreviewTimeline, String>()

	private val controller = PackPreviewController(
		platform = platform,
		read = { path ->
			if (failingReads.remove(path)) throw java.io.IOException("storage busy")
			PreviewTimeline.of(pack(if (path in silentPacks) listOf(on(7)) else listOf(on(0)), pads = 3), 1_000).also { readPaths[it] = path }
		},
		background = { reads += it },
		main = main,
		newPlayer = { timeline, listener -> FakePlayer(readPaths.getValue(timeline)).also { players += it; listeners += listener } },
		onChange = {},
	)

	private fun finishReads() {
		reads.toList().also { reads.clear() }.forEach { it.run() }
		main.runPosted()
	}

	@Test
	fun touchingARowStartsAtOnce() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		assertEquals(State.PLAYING, controller.display.state)
		finishReads()
		assertTrue(players.single().started)
		assertTrue(platform.focusHeld)
	}

	@Test
	fun aLaunchpadChoiceStartsOnlyOnceItRests() {
		controller.select("/a", hasAutoPlay = true, byTouch = false)
		controller.select("/b", hasAutoPlay = true, byTouch = false)
		assertEquals(State.STOPPED, controller.display.state)
		assertEquals(listOf(PackPreviewController.DWELL_MS), main.delayed.values.toList())
		main.runDelayed()
		finishReads()
		assertEquals(listOf("/b"), players.map { it.path })
	}

	@Test
	fun itDoesNotStartByItselfWhenTheDeviceSaysNoButTheControlStartsIt() {
		platform.allowed = false
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		assertEquals(State.STOPPED, controller.display.state)
		assertTrue(reads.isEmpty())
		controller.toggle()
		finishReads()
		assertTrue(players.single().started)
	}

	@Test
	fun aPackTheAppChoseIsSilentUntilItsControlIsPressed() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		controller.select("/b", hasAutoPlay = true, byTouch = true, byApp = true)
		assertNull("the one playing before ends", players.single().stoppedWith)
		assertEquals(State.STOPPED, controller.display.state)
		main.runDelayed()
		assertTrue(reads.isEmpty())
		controller.toggle()
		finishReads()
		assertEquals("/b", players.last().path)
	}

	@Test
	fun withoutFocusNothingPlays() {
		platform.focusGranted = false
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		assertEquals(State.STOPPED, controller.display.state)
		assertTrue(reads.isEmpty())
	}

	@Test
	fun aPackWithoutAutoPlayShowsNoControl() {
		controller.select("/a", hasAutoPlay = false, byTouch = true)
		assertEquals(State.HIDDEN, controller.display.state)
		assertTrue(reads.isEmpty())
	}

	@Test
	fun anAutoPlayWithNothingToHearHidesTheControlOnceRead() {
		silentPacks += "/a"
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		assertEquals(State.HIDDEN, controller.display.state)
		assertTrue(players.isEmpty())
		assertTrue(!platform.focusHeld)
		// Known from then on, without reading it again.
		controller.select(null, hasAutoPlay = false, byTouch = true)
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		assertEquals(State.HIDDEN, controller.display.state)
		assertTrue(reads.isEmpty())
	}

	@Test
	fun everyWayOfEndingStopsThePlayerAndGivesBackFocus() {
		val endings = listOf<Pair<String, () -> Unit>>(
			"another pack that stays silent" to { controller.select("/b", hasAutoPlay = true, byTouch = true, byApp = true) },
			"choice cleared" to { controller.select(null, hasAutoPlay = false, byTouch = true) },
			"control pressed" to { controller.toggle() },
			"list dragged / screen hidden / pack deleted" to { controller.stop() },
			"focus lost" to { platform.focusLoss!!() },
			"headphones unplugged" to { platform.unplug!!() },
		)
		for ((name, end) in endings) {
			controller.select(null, hasAutoPlay = false, byTouch = true)
			controller.select("/a", hasAutoPlay = true, byTouch = true)
			finishReads()
			val player = players.last()
			end()
			assertNull(name, player.stoppedWith)
			assertTrue(name, !platform.focusHeld)
			assertNull(name, platform.unplug)
		}
	}

	@Test
	fun playHandsTheSoundsOverToThePlayScreenOfThatPack() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		controller.handOver("/a")
		assertEquals("/a", players.single().stoppedWith)
		assertEquals(State.STOPPED, controller.display.state)
	}

	@Test
	fun playKeepsTheFocusUntilThePlayScreenTakesIt() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		controller.handOver("/a")
		assertEquals("the preview is silent at once", "/a", players.single().stoppedWith)
		// The main screen pauses before the play screen asks.
		controller.stop()
		assertTrue(platform.focusHeld)
		// The play screen asks, which takes the focus from the preview.
		platform.focusLoss!!()
		assertTrue(!platform.focusHeld)
		assertNull(platform.unplug)
	}

	@Test
	fun playKeepsTheFocusForAnotherPackAndWhileThePreviewIsStillReading() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		controller.handOver("/imported")
		controller.stop()
		finishReads()
		assertTrue(players.isEmpty())
		assertTrue(platform.focusHeld)
		controller.endHandOver()
		assertTrue(!platform.focusHeld)
	}

	@Test
	fun aPlayScreenThatNeverTookTheFocusDoesNotLeaveItHeld() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		controller.handOver("/a")
		controller.stop()
		controller.endHandOver()
		assertTrue(!platform.focusHeld)
		assertNull(platform.unplug)
		assertEquals(1, platform.givenBack)
		// The next preview is an ordinary one again.
		controller.toggle()
		finishReads()
		assertTrue(platform.focusHeld)
		controller.stop()
		assertTrue(!platform.focusHeld)
	}

	@Test
	fun playWithoutAPreviewHoldsNothing() {
		platform.allowed = false
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		controller.handOver("/a")
		assertTrue(!platform.focusHeld)
	}

	@Test
	fun noPreviewStartsWhileThePlayScreenOpens() {
		val presses = listOf<Pair<String, () -> Unit>>(
			"the control" to { controller.toggle() },
			"another row" to { controller.select("/b", hasAutoPlay = true, byTouch = true) },
		)
		for ((name, press) in presses) {
			controller.select("/a", hasAutoPlay = true, byTouch = true)
			controller.handOver("/a")
			press()
			assertEquals(name, State.STOPPED, controller.display.state)
			controller.stop()
			assertTrue(name, platform.focusHeld)
			controller.endHandOver()
			assertTrue(name, !platform.focusHeld)
			// Back on the main screen it starts again.
			controller.toggle()
			assertEquals(name, State.PLAYING, controller.display.state)
			controller.select(null, hasAutoPlay = false, byTouch = true)
		}
	}

	/** Headphones pulled out: other music must not go on through the speaker, whatever the focus was for. */
	@Test
	fun pulledOutHeadphonesEndThePreviewAndLeaveOtherMusicPaused() {
		val moments = listOf<Pair<String, () -> Unit>>(
			"while the pack is read" to {},
			"while it plays" to { finishReads() },
			"while the next choice rests" to { controller.select("/b", hasAutoPlay = true, byTouch = false) },
			"while the play screen opens" to { controller.handOver("/a") },
		)
		for ((name, moment) in moments) {
			controller.select("/a", hasAutoPlay = true, byTouch = true)
			moment()
			val paused = platform.givenBackForGood
			platform.unplug!!()
			assertEquals(name, State.STOPPED, controller.display.state)
			assertTrue(name, main.delayed.isEmpty())
			assertTrue(name, !platform.focusHeld)
			assertNull(name, platform.unplug)
			assertEquals(name, paused + 1, platform.givenBackForGood)
			controller.stop()
			controller.endHandOver()
			assertEquals(name, 0, platform.givenBack)
			controller.select(null, hasAutoPlay = false, byTouch = true)
		}
		finishReads()
		assertEquals("only the one that was playing", 1, players.size)
	}

	@Test
	fun endingTheHandOverLeavesARunningPreviewAlone() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		controller.endHandOver()
		assertEquals(State.PLAYING, controller.display.state)
		assertTrue(platform.focusHeld)
	}

	@Test
	fun theFocusIsKeptBetweenTwoPreviews() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		controller.select("/b", hasAutoPlay = true, byTouch = true)
		assertEquals(State.PLAYING, controller.display.state)
		controller.select("/c", hasAutoPlay = true, byTouch = false)
		assertEquals(State.STOPPED, controller.display.state)
		assertNull("the one before is silent", players.single().stoppedWith)
		assertTrue("resting on the next row", platform.focusHeld)
		main.runDelayed()
		assertEquals(State.PLAYING, controller.display.state)
		assertEquals(0, platform.givenBack)
	}

	@Test
	fun theFocusKeptForTheNextPreviewIsGivenBackWhenItDoesNotStart() {
		val reasons = listOf<Pair<String, () -> Unit>>(
			"stopped while the choice rests" to { controller.stop() },
			"focus lost while the choice rests" to { platform.focusLoss!!() },
			"nothing chosen" to { controller.select(null, hasAutoPlay = false, byTouch = true) },
			"a pack without auto play" to { controller.select("/c", hasAutoPlay = false, byTouch = false) },
			"focus refused" to {
				platform.focusGranted = false
				main.runDelayed()
				platform.focusGranted = true
			},
		)
		for ((name, happens) in reasons) {
			controller.select("/a", hasAutoPlay = true, byTouch = true)
			controller.select("/b", hasAutoPlay = true, byTouch = false)
			assertTrue(name, platform.focusHeld)
			happens()
			assertTrue(name, !platform.focusHeld)
			assertNull(name, platform.unplug)
			assertTrue(name, main.delayed.isEmpty())
		}
	}

	@Test
	fun aReadThatEndsAfterTheChoiceMovedOnIsIgnored() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		controller.select("/b", hasAutoPlay = true, byTouch = true)
		// Both reads finish now, the one for /a last.
		val pending = reads.toList().reversed()
		reads.clear()
		pending.forEach { it.run() }
		main.runPosted()
		assertEquals(1, players.size)
		assertEquals("/b", players.single().path)
	}

	@Test
	fun aPreviewThatEndsByItselfReturnsToStoppedButALateEndOfAnOldOneDoesNot() {
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		val old = listeners.single()
		controller.select("/b", hasAutoPlay = true, byTouch = true)
		finishReads()
		old.onFinished()
		main.runPosted()
		assertEquals(State.PLAYING, controller.display.state)
		listeners.last().onFinished()
		main.runPosted()
		assertEquals(State.STOPPED, controller.display.state)
	}

	@Test
	fun aReadThatFailsReturnsTheControlToStoppedSoItCanBePressedAgain() {
		failingReads += "/a"
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		// Not taken for a pack with nothing to hear: the control stays, and focus is given back.
		assertEquals(State.STOPPED, controller.display.state)
		assertTrue(players.isEmpty())
		assertTrue(!platform.focusHeld)
		controller.toggle()
		finishReads()
		assertEquals(State.PLAYING, controller.display.state)
		assertTrue(players.single().started)
		// Choosing the pack again reads it again rather than remembering the failure.
		controller.select(null, hasAutoPlay = false, byTouch = true)
		failingReads += "/a"
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		finishReads()
		controller.select(null, hasAutoPlay = false, byTouch = true)
		controller.select("/a", hasAutoPlay = true, byTouch = true)
		assertEquals(State.PLAYING, controller.display.state)
		finishReads()
		assertEquals(2, players.size)
	}
}
