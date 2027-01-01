package com.kimjisub.launchpad.recording

import com.kimjisub.launchpad.recording.RecordingGate.State
import com.kimjisub.launchpad.recording.RecordingSwitch.Companion.FIRST_WAIT_MS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** What each answer does to the records, for each value an earlier launch can have left. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordingSwitchTest {
	private class FakeStore(sends: Boolean? = null, firstWaitDone: Boolean = false) : RecordingSwitch.Store {
		val log = mutableListOf<String>()
		override var sends: Boolean? = sends
			set(value) {
				field = value
				log += "sends=$value"
			}
		override var firstWaitDone: Boolean = firstWaitDone
			set(value) {
				field = value
				log += "waited"
			}
	}

	private class FakeServices(private val log: MutableList<String>) : RecordingServices {
		val failing = mutableSetOf<String>()
		var crashDeletion: suspend () -> Unit = {}
		var pushTokenDeletion: suspend () -> Unit = {}
		var installIdDeletion: suspend () -> Unit = {}
		override fun turnOn() { log += ON }
		override fun turnOff() { log += OFF }
		override suspend fun deleteCrashReports() = step(CRASHES).also { crashDeletion() }
		override suspend fun deleteQueuedRecords() = step(QUEUE)
		override suspend fun deleteUsageId() = step(USAGE_ID)
		override suspend fun deletePushToken() = step(PUSH_TOKEN).also { pushTokenDeletion() }
		override suspend fun deleteInstallId() = step(INSTALL_ID).also { installIdDeletion() }
		private fun step(name: String) {
			log += name
			if (name in failing) throw IOException("offline")
		}
	}

	private class FakeAges(private val required: suspend () -> Boolean, private val range: suspend () -> AgeRange?) : AgeRangeSource {
		var requests = 0
		override suspend fun isRequired() = required()
		override suspend fun request(): AgeRange? {
			requests++
			return range()
		}
	}

	private class Launch(val store: FakeStore, val ages: FakeAges) {
		val services = FakeServices(store.log)
		val gate = RecordingGate()
		/** What reached the recording services, as opposed to being dropped or held. */
		val recorded = mutableListOf<String>()
		val log get() = store.log

		fun start(scope: TestScope): Launch {
			val dispatcher = StandardTestDispatcher(scope.testScheduler)
			RecordingSwitch(store, services, ages, gate, scope.backgroundScope, dispatcher).start()
			return this
		}

		fun record(name: String) = gate.record { recorded += name }
	}

	private fun notRequired() = FakeAges({ false }, { throw AssertionError("asked someone who need not be asked") })
	private fun under13() = FakeAges({ true }, { AgeRange(0, 12) })
	private fun from13() = FakeAges({ true }, { AgeRange(13, 15) })
	private fun noRange() = FakeAges({ true }, { null })
	private fun emptyRange() = FakeAges({ true }, { AgeRange(null, null) })
	private fun failingCheck() = FakeAges({ throw IOException("no Play") }, { null })
	private fun failingRange() = FakeAges({ true }, { throw IOException("no Play") })

	private fun unknown() = FakeStore()
	private fun sending() = FakeStore(sends = true, firstWaitDone = true)
	private fun silenced() = FakeStore(sends = false, firstWaitDone = true)

	private fun TestScope.finished(store: FakeStore, ages: FakeAges) = Launch(store, ages).start(this).also {
		it.record("early")
		testScheduler.advanceTimeBy(1)
		it.record("late")
	}

	// -- The table: five answers, three stored values --

	@Test
	fun notRequiredIsDecidedBeforeStartReturnsAndNobodyIsAsked() = runTest {
		for (store in listOf(unknown(), sending())) {
			val launch = Launch(store, notRequired()).start(this)
			assertEquals(State.ON, launch.gate.state)
			launch.record("install keys")
			assertEquals(listOf("install keys"), launch.recorded)
			runCurrent()
			assertEquals(true, store.sends)
			assertEquals(0, launch.ages.requests)
			assertEquals(0L, currentTime)
		}
	}

	@Test
	fun notRequiredLeavesASilencedInstallSilent() = runTest {
		val launch = finished(silenced(), notRequired())
		assertSilent(launch)
		assertEquals(0, launch.ages.requests)
	}

	@Test
	fun under13IsSilencedAndCleanedWhateverWasStored() = runTest {
		for (store in listOf(unknown(), silenced())) assertSilent(finished(store, under13()))

		val launch = finished(sending(), under13())
		assertEquals(false, launch.store.sends)
		assertEquals(State.OFF, launch.gate.state)
		// On since the start, as the last launch left it, until the answer came.
		assertEquals(listOf(ON, OFF, "sends=false", QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN, INSTALL_ID), launch.log)
		assertFalse("late" in launch.recorded)
	}

	@Test
	fun from13RecordsAndRemembersIt() = runTest {
		for (store in listOf(unknown(), sending())) {
			val launch = finished(store, from13())
			assertEquals(listOf("early", "late"), launch.recorded)
			assertEquals(true, store.sends)
			assertFalse(OFF in launch.log)
		}
	}

	@Test
	fun from13AfterSilenceDeletesWhatWasHeldBeforeTurningOn() = runTest {
		val launch = finished(silenced(), from13())
		assertEquals(listOf(OFF, QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN, INSTALL_ID, ON, "sends=true"), launch.log)
		assertEquals(listOf("late"), launch.recorded)
	}

	@Test
	fun noAnswerRecordsAsUsualAndRemembersNothing() = runTest {
		for (ages in listOf(::noRange, ::emptyRange, ::failingCheck, ::failingRange)) {
			val fresh = finished(unknown(), ages())
			assertEquals(listOf("early", "late"), fresh.recorded)
			assertNull(fresh.store.sends)

			val known = finished(sending(), ages())
			assertEquals(listOf("early", "late"), known.recorded)
			assertEquals(listOf(ON), known.log)

			assertSilent(finished(silenced(), ages()))
		}
	}

	private fun assertSilent(launch: Launch) {
		assertEquals(State.OFF, launch.gate.state)
		assertEquals(emptyList<String>(), launch.recorded)
		assertEquals(false, launch.store.sends)
		assertFalse("$ON in ${launch.log}", ON in launch.log)
		assertEquals(listOf(QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN, INSTALL_ID), launch.log.filter { it in DELETIONS })
	}

	// -- The first wait --

	@Test
	fun theFirstWaitIsSavedBeforeAnyoneIsAsked() = runTest {
		val store = unknown()
		var savedFirst = false
		Launch(store, FakeAges({ savedFirst = store.firstWaitDone; awaitCancellation() }, { null })).start(this)
		assertTrue(savedFirst)
	}

	@Test
	fun aCheckWithoutAnAnswerHoldsRecordsForFiveSecondsOnce() = runTest {
		val silent = { FakeAges({ awaitCancellation() }, { null }) }
		val store = unknown()
		val first = Launch(store, silent()).start(this)
		first.record("early")
		advanceTimeBy(FIRST_WAIT_MS)
		assertEquals(State.WAITING, first.gate.state)
		assertEquals(emptyList<String>(), first.recorded)
		runCurrent()
		first.record("late")
		assertEquals(listOf("early", "late"), first.recorded)
		assertNull(store.sends)

		// As after a crash during the wait: the next launch records from the start.
		assertEquals(State.ON, Launch(store, silent()).start(this).gate.state)
	}

	@Test
	fun someoneWhoMustBeAskedIsWaitedForPastFiveSeconds() = runTest {
		val range = CompletableDeferred<AgeRange?>()
		val launch = Launch(unknown(), FakeAges({ delay(FIRST_WAIT_MS - 1); true }, { range.await() })).start(this)
		launch.record("early")
		advanceTimeBy(FIRST_WAIT_MS * 20)
		assertEquals(State.WAITING, launch.gate.state)
		assertFalse(ON in launch.log)

		range.completeExceptionally(IOException("no Play"))
		runCurrent()
		assertEquals(listOf("early"), launch.recorded)
	}

	@Test
	fun theSourcesOwnTimeoutIsNoAnswer() = runTest {
		val launch = Launch(unknown(), FakeAges({ withTimeout(100) { awaitCancellation() } }, { null })).start(this)
		advanceTimeBy(101)
		assertEquals(State.ON, launch.gate.state)
	}

	@Test
	fun aLateUnder13AnswerStopsRecordsThatHadStarted() = runTest {
		val store = unknown()
		val launch = Launch(store, FakeAges({ delay(FIRST_WAIT_MS * 2); true }, { AgeRange(0, 12) })).start(this)
		advanceTimeBy(FIRST_WAIT_MS + 1)
		assertEquals(State.ON, launch.gate.state)
		advanceTimeBy(FIRST_WAIT_MS)
		launch.record("late")
		assertEquals(emptyList<String>(), launch.recorded)
		assertEquals(listOf("waited", ON, OFF, "sends=false", QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN, INSTALL_ID), launch.log)
	}

	// -- Deleting --

	@Test
	fun withoutANetworkTheRestIsDeletedAtTheNextLaunchAndRecordsStayOff() = runTest {
		val store = unknown()
		val offline = Launch(store, under13()).apply { services.failing += PUSH_TOKEN }.start(this)
		runCurrent()
		// The install ID stays: deleting the token later needs it, and would create another.
		assertEquals(listOf(OFF, "sends=false", QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN), offline.log.drop(1))
		assertEquals(State.OFF, offline.gate.state)

		store.log.clear()
		val online = Launch(store, FakeAges({ awaitCancellation() }, { null })).start(this)
		assertEquals(State.OFF, online.gate.state)
		runCurrent()
		assertEquals(listOf(OFF, QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN, INSTALL_ID), online.log)
	}

	@Test
	fun aCrashDuringDeletionLeavesRecordsOffAtTheNextLaunch() = runTest {
		val store = sending()
		Launch(store, under13()).apply { services.crashDeletion = { awaitCancellation() } }.start(this)
		runCurrent()
		assertFalse(USAGE_ID in store.log)
		assertEquals(false, store.sends)
	}

	@Test
	fun recordsThatReachTheQueueAfterTurningOffAreDeletedToo() = runTest {
		val launch = finished(sending(), under13())
		launch.log.clear()
		// Each of them waits 30 seconds in the queue, so none may stay there for that long.
		repeat(6) {
			advanceTimeBy(5_000)
			runCurrent()
			assertEquals(it + 1, launch.log.count(QUEUE::equals))
		}
		advanceTimeBy(600_000)
		assertEquals(6, launch.log.count(QUEUE::equals))
	}

	@Test
	fun aPushTokenThatArrivesAfterTurningOffIsDeletedWithTheInstallId() = runTest {
		// Requested before the answer, so neither is there yet when the first deletion looks.
		for (arrival in listOf(2_000L, 12_000L)) for (store in listOf(unknown(), sending())) {
			val onDevice = mutableSetOf<String>()
			val launch = Launch(store, under13())
			launch.services.pushTokenDeletion = { onDevice -= PUSH_TOKEN }
			launch.services.installIdDeletion = { onDevice -= INSTALL_ID }
			launch.start(this)
			advanceTimeBy(arrival)
			assertTrue(INSTALL_ID in launch.log)
			onDevice += listOf(PUSH_TOKEN, INSTALL_ID)
			advanceTimeBy(5_001)
			assertEquals(emptySet<String>(), onDevice)
		}
	}

	@Test
	fun theLateDeletionsKeepTheOrderAndEnd() = runTest {
		val launch = finished(sending(), under13())
		launch.log.clear()
		advanceTimeBy(600_000)
		assertEquals(List(6) { listOf(PUSH_TOKEN, INSTALL_ID) }.flatten(), launch.log.filter { it != QUEUE })

		// As in the first deletion: with the token still there, the install ID stays for it.
		val offline = Launch(sending(), under13()).apply { services.failing += PUSH_TOKEN }.start(this)
		advanceTimeBy(600_000)
		assertFalse(INSTALL_ID in offline.log)
	}

	@Test
	fun aPushTokenDeletionThatHangsDoesNotHoldUpTheQueue() = runTest {
		val launch = Launch(sending(), under13()).apply { services.pushTokenDeletion = { awaitCancellation() } }.start(this)
		advanceTimeBy(30_001)
		assertEquals(7, launch.log.count(QUEUE::equals))
	}

	@Test
	fun anInstallThatRecordsIsLeftAlone() = runTest {
		for (ages in listOf(::notRequired, ::from13, ::noRange, ::failingCheck)) for (store in listOf(unknown(), sending())) {
			val launch = finished(store, ages())
			advanceTimeBy(600_000)
			assertEquals(emptyList<String>(), launch.log.filter { it in DELETIONS })
		}
	}

	@Test
	fun aQueueThatCannotBeDeletedKeepsRecordsOffAndIsTriedAgainAtTheNextLaunch() = runTest {
		val store = silenced()
		val failed = Launch(store, from13()).apply { services.failing += QUEUE }.start(this)
		runCurrent()
		assertEquals(listOf(OFF, QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN, INSTALL_ID), failed.log)
		assertEquals(State.OFF, failed.gate.state)
		assertEquals(false, store.sends)

		assertEquals(State.ON, finished(store, from13()).gate.state)
	}

	@Test
	fun heldCrashReportsThatCannotBeDeletedKeepRecordsOff() = runTest {
		for (stuck in listOf(false, true)) {
			val launch = Launch(silenced(), from13())
			if (stuck) launch.services.crashDeletion = { awaitCancellation() } else launch.services.failing += CRASHES
			launch.start(this)
			advanceTimeBy(RecordingSwitch.DELETE_TIMEOUT_MS + 1)
			assertEquals(State.OFF, launch.gate.state)
			assertEquals(false, launch.store.sends)
			assertFalse(ON in launch.log)
			// One step that fails does not keep the others.
			assertTrue(INSTALL_ID in launch.log)
		}
	}

	private companion object {
		const val ON = "on"
		const val OFF = "off"
		const val QUEUE = "queue"
		const val CRASHES = "crash reports"
		const val USAGE_ID = "usage id"
		const val PUSH_TOKEN = "push token"
		const val INSTALL_ID = "install id"
		val DELETIONS = listOf(QUEUE, CRASHES, USAGE_ID, PUSH_TOKEN, INSTALL_ID)
	}
}
