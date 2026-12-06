package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.unipack.challenge.FoundSection
import com.kimjisub.launchpad.unipack.challenge.ListedSection
import com.kimjisub.launchpad.unipack.challenge.Section
import com.kimjisub.launchpad.unipack.challenge.SectionFingerprint
import com.kimjisub.launchpad.unipack.challenge.SectionTarget
import com.kimjisub.launchpad.viewmodel.SectionChallenge.Phase
import com.kimjisub.launchpad.viewmodel.SectionChallenge.Preparation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SectionChallengeTest {
	private val a = SectionTarget(0, 0, 0)
	private val b = SectionTarget(1, 1, 0)
	private val found = FoundSection(
		ListedSection(1, 0, 0, 2, 3, SectionFingerprint("l", "s")),
		Section(0, 0, 2, listOf(a, a.copy(num = 1), b)),
	)
	private val scope = TestScope(UnconfinedTestDispatcher())

	private inner class FakeHost : SectionChallenge.Host {
		var section: FoundSection? = found
		var preparation = CompletableDeferred(Preparation.READY)
		var prepared = 0
		var token: Int? = 7
		var accepts = true
		var focus = true
		var packThere = true
		var silences = 0
		var drops = 0
		var closed = 0
		var left = 0
		val played = mutableListOf<SectionTarget>()
		val released = mutableListOf<Pair<Int, Int>>()
		override suspend fun findSection() = section
		override suspend fun prepare(found: FoundSection): Preparation { prepared++; return preparation.await() }
		override fun outputToken() = token
		override fun silence() { silences++ }
		override fun enter(found: FoundSection) = Unit
		override suspend fun leave() = packThere
		override fun left() { left++ }
		override fun dropTouches() { drops++ }
		override fun play(target: SectionTarget): Boolean { if (accepts) played += target; return accepts }
		override fun release(x: Int, y: Int) { released += x to y }
		override fun requestOutput() = focus
		override fun closeScreen() { closed++ }
	}

	private val host = FakeHost()
	private val game = SectionChallenge(scope, host)

	private fun started() {
		game.packOpened(); game.open(); game.prepare(); game.start()
		assertEquals(Phase.RUNNING, game.phase)
		game.targetShown(0)
	}

	private fun tap(target: SectionTarget, id: Long = 1) {
		game.press(target.x, target.y, id)
		game.release(id)
		game.targetShown(game.completed)
	}

	private fun end() = scope.testScheduler.run { game.leave(); advanceTimeBy(1) }

	@Test fun packWithoutASectionOffersNothing() {
		host.section = null
		game.packOpened(); game.open()
		assertNull(game.offered)
		assertEquals(Phase.OFF, game.phase)
	}

	@Test fun startWaitsForPreparationAndAnOwnPress() {
		host.preparation = CompletableDeferred()
		game.packOpened(); game.open(); game.prepare()
		assertEquals(Phase.PREPARING, game.phase)
		game.start()
		game.press(0, 0, 1)
		assertEquals(Phase.PREPARING, game.phase)
		host.preparation.complete(Preparation.READY)
		assertEquals(Phase.READY, game.phase)
		assertTrue(host.played.isEmpty())
		game.start()
		assertEquals(Phase.RUNNING, game.phase)
		// The finger held since before the start, whose press was not taken, plays nothing when it lifts.
		game.release(1)
		assertEquals(0, game.completed)
		end()
	}

	@Test fun preparationResults() {
		for ((result, phase) in mapOf(Preparation.FAILED to Phase.FAILED, Preparation.DAMAGED to Phase.DAMAGED, Preparation.NO_SECTION to Phase.NO_SECTION)) {
			host.preparation = CompletableDeferred(result)
			game.packOpened(); game.open(); game.prepare()
			assertEquals(phase, game.phase)
			game.leave()
		}
		host.preparation = CompletableDeferred(Preparation.FAILED)
		game.open(); game.prepare()
		host.preparation = CompletableDeferred(Preparation.READY)
		game.prepare()
		assertEquals(Phase.READY, game.phase)
	}

	@Test fun preparationFinishedAfterLeavingChangesNothing() {
		host.preparation = CompletableDeferred()
		game.packOpened(); game.open(); game.prepare(); game.leave()
		host.preparation.complete(Preparation.READY)
		assertEquals(Phase.OFF, game.phase)
	}

	@Test fun onlyTheTargetPlaysAndAdvances() {
		started()
		tap(b)
		assertTrue(host.played.isEmpty())
		assertEquals(0, game.completed)
		assertTrue(host.released.isEmpty())
		tap(a)
		assertEquals(listOf(a), host.played)
		assertEquals(1, game.completed)
		end()
	}

	@Test fun nothingCountsBeforeTheTargetIsDrawn() {
		game.packOpened(); game.open(); game.prepare(); game.start()
		game.press(0, 0, 1)
		assertEquals(0, game.completed)
		game.targetShown(0)
		// The same held finger is not a new press.
		game.press(0, 0, 1)
		assertEquals(0, game.completed)
		game.release(1)
		game.press(0, 0, 1)
		assertEquals(1, game.completed)
		// Already pressed again before the next target was drawn: dropped, not kept for later.
		game.release(1)
		game.press(0, 0, 2)
		game.targetShown(1)
		assertEquals(1, game.completed)
		end()
	}

	@Test fun samePadTwiceNeedsARelease() {
		started()
		game.press(0, 0, 1)
		game.targetShown(1)
		assertNull("the next target is the same pad as the one after: no preview", SectionTarget(0, 0, 1).takeIf { game.current != it })
		// Another finger on the pad the first still holds.
		game.press(0, 0, 2)
		assertEquals(1, game.completed)
		game.release(2)
		game.release(1)
		game.press(0, 0, 3)
		assertEquals(2, game.completed)
		end()
	}

	@Test fun previewShowsOnlyAnotherPad() {
		started()
		assertEquals(a, game.current)
		assertNull(game.next)
		tap(a)
		assertEquals(b, game.next)
		tap(a)
		assertEquals(b, game.current)
		assertNull(game.next)
		end()
	}

	@Test fun lastReleaseCompletes() {
		started()
		tap(a); tap(a)
		game.press(1, 1, 1)
		assertEquals(3, game.completed)
		assertEquals(Phase.RUNNING, game.phase)
		val silences = host.silences
		game.release(1)
		assertEquals(Phase.COMPLETED, game.phase)
		assertEquals("the last sound rings on", silences, host.silences)
		game.tryAgain()
		assertEquals(Phase.RETRY, game.phase)
		game.prepare()
		assertEquals(Phase.READY, game.phase)
		assertEquals(0, game.completed)
		assertEquals(2, host.prepared)
	}

	@Test fun interruptedLastReleaseIsStillComplete() {
		started()
		tap(a); tap(a)
		game.press(1, 1, 1)
		game.pause()
		assertEquals(Phase.COMPLETED, game.phase)
	}

	@Test fun pauseKeepsThePlaceAndResumeWaitsForANewPress() {
		started()
		tap(a)
		game.press(1, 1, 9)
		game.pause()
		assertEquals(Phase.PAUSED, game.phase)
		game.press(0, 0, 1)
		game.release(1)
		assertEquals(1, game.completed)
		game.resume()
		assertEquals(Phase.RUNNING, game.phase)
		game.press(0, 0, 1)
		assertEquals("not drawn yet", 1, game.completed)
		game.release(1)
		game.targetShown(1)
		tap(a)
		assertEquals(2, game.completed)
		end()
	}

	@Test fun startOverPreparesAgainFromTheBeginning() {
		started()
		tap(a)
		game.pause(); game.startOver()
		assertEquals(Phase.READY, game.phase)
		assertEquals(0, game.completed)
		assertEquals(false, game.again)
	}

	@Test fun lostOutputStopsTheAttemptAndNeverContinuesIt() {
		started()
		tap(a)
		host.token = 8
		scope.testScheduler.advanceTimeBy(SectionChallenge.OUTPUT_CHECK_MS + 1)
		assertEquals(Phase.LOST, game.phase)
		game.resume()
		assertEquals(Phase.LOST, game.phase)
		game.prepare()
		assertTrue(game.again)
		assertEquals(Phase.READY, game.phase)
		game.start()
		assertEquals(0, game.completed)
		end()
	}

	@Test fun outputLostAtThePressPlaysNothing() {
		started()
		host.token = null
		game.press(0, 0, 1)
		assertEquals(Phase.LOST, game.phase)
		assertTrue(host.played.isEmpty())
	}

	@Test fun outputLostWhilePausedIsNotContinued() {
		started()
		tap(a)
		game.pause()
		host.token = 9
		game.resume()
		assertEquals(Phase.LOST, game.phase)
	}

	@Test fun refusedSoundDoesNotFinishTheTarget() {
		started()
		host.accepts = false
		game.press(0, 0, 1)
		assertEquals(Phase.SOUND_UNCONFIRMED, game.phase)
		assertEquals(0, game.completed)
		game.release(1)
		assertEquals(Phase.SOUND_UNCONFIRMED, game.phase)
		host.accepts = true
		game.prepare()
		assertTrue(game.again)
	}

	@Test fun refusedOutputDoesNotStart() {
		game.packOpened(); game.open(); game.prepare()
		host.focus = false
		game.start()
		assertEquals(Phase.READY, game.phase)
	}

	@Test fun backPausesThenLeaves() {
		started()
		game.back()
		assertEquals(Phase.PAUSED, game.phase)
		game.back()
		assertEquals(Phase.OFF, game.phase)
		assertEquals(1, host.left)
	}

	@Test fun chainRequestAsksFirst() {
		started()
		game.chainRequested()
		assertEquals(Phase.LEAVE_FOR_CHAIN, game.phase)
		game.keepPlaying()
		assertEquals(Phase.PAUSED, game.phase)
	}

	@Test fun packGoneLeadsToTheList() {
		started()
		host.packThere = false
		game.leave()
		assertEquals(Phase.PACK_GONE, game.phase)
		game.goToPackList()
		assertEquals(1, host.closed)
	}

	private fun pass(ms: Long) = scope.testScheduler.advanceTimeBy(ms)

	// Back on the screen, the output reopens on another thread: an early start waits for it.
	@Test fun startRightAfterReturningWaitsForTheOutput() {
		game.packOpened(); game.open(); game.prepare()
		host.token = null
		game.start()
		assertEquals(Phase.READY, game.phase)
		game.start()
		pass(300)
		assertEquals(Phase.READY, game.phase)
		host.token = 7
		pass(SectionChallenge.OUTPUT_WAIT_MS + 1)
		assertEquals(Phase.RUNNING, game.phase)
		assertEquals(0, game.completed)
		end()
	}

	@Test fun resumeRightAfterReturningKeepsThePlace() {
		started()
		tap(a)
		game.pause()
		host.token = null
		game.resume()
		pass(300)
		assertEquals(Phase.PAUSED, game.phase)
		host.token = 7
		pass(SectionChallenge.OUTPUT_WAIT_MS + 1)
		assertEquals(Phase.RUNNING, game.phase)
		assertEquals(1, game.completed)
		game.targetShown(1)
		tap(a)
		assertEquals(2, game.completed)
		end()
	}

	@Test fun outputThatNeverOpensEndsTheWait() {
		game.packOpened(); game.open(); game.prepare()
		host.token = null
		game.start()
		pass(SectionChallenge.OUTPUT_WAIT_MS * SectionChallenge.OUTPUT_WAIT_TRIES + 1)
		assertEquals(Phase.FAILED, game.phase)

		host.token = 7
		game.prepare(); game.start()
		game.targetShown(0)
		tap(a)
		game.pause()
		host.token = null
		game.resume()
		pass(SectionChallenge.OUTPUT_WAIT_MS * SectionChallenge.OUTPUT_WAIT_TRIES + 1)
		assertEquals(Phase.LOST, game.phase)
	}

	@Test fun anotherOutputAfterTheWaitIsNotContinued() {
		started()
		tap(a)
		game.pause()
		host.token = null
		game.resume()
		host.token = 9
		pass(SectionChallenge.OUTPUT_WAIT_MS + 1)
		assertEquals(Phase.LOST, game.phase)
	}

	@Test fun hidingTheScreenDropsAWaitingResume() {
		started()
		tap(a)
		game.pause()
		host.token = null
		game.resume()
		game.pause()
		host.token = 7
		pass(SectionChallenge.OUTPUT_WAIT_MS * 2)
		assertEquals(Phase.PAUSED, game.phase)
		game.resume()
		assertEquals(Phase.RUNNING, game.phase)
		end()
	}

	@Test fun leavingDropsAWaitingStart() {
		game.packOpened(); game.open(); game.prepare()
		host.token = null
		game.start()
		end()
		game.open(); game.prepare()
		host.token = 7
		pass(SectionChallenge.OUTPUT_WAIT_MS * 2)
		assertEquals(Phase.READY, game.phase)
	}
}
