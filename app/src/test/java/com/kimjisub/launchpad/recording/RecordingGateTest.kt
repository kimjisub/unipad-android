package com.kimjisub.launchpad.recording

import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.kimjisub.launchpad.tool.FirebaseCrashContext
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingGateTest {
	private val gate = RecordingGate()
	private val written = mutableListOf<Int>()

	@After
	fun tearDown() = unmockkAll()

	private fun record(vararg numbers: Int) = numbers.forEach { gate.record { written += it } }

	@Test
	fun recordsMadeWhileWaitingComeFirstAndInOrder() {
		record(1, 2)
		gate.open()
		record(3)
		assertEquals(listOf(1, 2, 3), written)
	}

	@Test
	fun recordsMadeWhileWaitingAreForgottenWhenItCloses() {
		record(1)
		gate.close()
		record(2)
		gate.open()
		record(3)
		assertEquals(listOf(3), written)
	}

	@Test
	fun aLongWaitKeepsTheNewestRecords() {
		record(*IntArray(RecordingGate.MAX_HELD + 1) { it })
		gate.open()
		assertEquals((1..RecordingGate.MAX_HELD).toList(), written)
	}

	@Test
	fun aKeyWithoutRoomLeftKeepsItsLastValueAheadOfTheRest() {
		gate.record("screen") { written += -2 }
		gate.record("screen") { written += -1 }
		record(*IntArray(RecordingGate.MAX_HELD) { it })
		gate.open()
		assertEquals(listOf(-1) + List(RecordingGate.MAX_HELD) { it }, written)
	}

	/** Opening runs on the main thread, outside whatever protects the caller that made the record. */
	@Test
	fun aHeldRecordThatFailsStopsNeitherTheAppNorTheOthers() {
		record(1)
		gate.record { throw IllegalStateException("Default FirebaseApp is not initialized") }
		record(2)
		gate.open()
		assertEquals(listOf(1, 2), written)
	}

	/** The install keys are set once, as the first records of a process. */
	@Test
	fun crashKeysOutliveALongWait() {
		val keys = mutableMapOf<String, String>()
		val crashlytics = mockk<FirebaseCrashlytics>(relaxed = true)
		every { crashlytics.setCustomKey(any(), any<String>()) } answers { keys[firstArg()] = secondArg() }
		mockkStatic(FirebaseApp::class, FirebaseCrashlytics::class)
		every { FirebaseApp.getInstance() } returns mockk()
		every { FirebaseCrashlytics.getInstance() } returns crashlytics
		mockkObject(RecordingGate.Companion)
		every { RecordingGate.process } returns gate

		FirebaseCrashContext.setKey("install_splits", "none")
		FirebaseCrashContext.setKey("install_source", "play_store")
		repeat(RecordingGate.MAX_HELD) {
			FirebaseCrashContext.setKey("screen", "$it")
			FirebaseCrashContext.log("$it resumed")
		}
		gate.open()

		val lastScreen = "${RecordingGate.MAX_HELD - 1}"
		assertEquals(mapOf("install_splits" to "none", "install_source" to "play_store", "screen" to lastScreen), keys)
	}
}
