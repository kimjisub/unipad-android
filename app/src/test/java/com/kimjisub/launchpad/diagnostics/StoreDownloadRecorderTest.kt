package com.kimjisub.launchpad.diagnostics

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class StoreDownloadRecorderTest {
	private val saved = mutableMapOf<String, Any>()
	private val preferences = mockk<SharedPreferences>()
	private val editor = mockk<SharedPreferences.Editor>()
	private val context = mockk<Context>()
	private var time = 250L
	private val recorder = StoreDownloadRecorder(context, pid = 7) { time }

	private val record get() = StoreDownloadRecorder.read(preferences)

	@Before fun setUp() {
		every { context.getSharedPreferences(SystemExitReporter.PREFS, Context.MODE_PRIVATE) } returns preferences
		every { preferences.edit() } returns editor
		every { editor.putInt(any(), any()) } answers { saved[firstArg()] = secondArg<Int>(); editor }
		every { editor.putLong(any(), any()) } answers { saved[firstArg()] = secondArg<Long>(); editor }
		every { editor.remove(any()) } answers { saved.remove(firstArg()); editor }
		every { editor.apply() } returns Unit
		every { preferences.contains(any()) } answers { firstArg<String>() in saved }
		every { preferences.getInt(any(), any()) } answers { saved[firstArg()] as Int? ?: secondArg() }
		every { preferences.getLong(any(), any()) } answers { saved[firstArg()] as Long? ?: secondArg() }
	}

	@Test fun leavingWithoutADownloadRecordsNothing() {
		recorder.left()
		recorder.started()
		recorder.ended()
		recorder.left()
		assertNull(record)
	}

	@Test fun oneOfSeveralEndingWhileAwayKeepsTheRecord() {
		repeat(3) { recorder.started() }
		assertNull("the app has not left the screen", record)
		recorder.left()
		assertEquals(StoreDownloads(3, 250, 7), record)

		time = 900
		recorder.ended()
		assertEquals("still since the app left", StoreDownloads(2, 250, 7), record)
	}

	@Test fun theLastOneEndingWhileAwayClearsTheRecord() {
		repeat(2) { recorder.started() }
		recorder.left()
		repeat(2) { recorder.ended() }
		assertNull(record)
		assertEquals(emptyMap<String, Any>(), saved)
	}

	@Test fun endingAfterTheAppCameBackClearsTheRecordToo() {
		recorder.started()
		recorder.left()
		recorder.started()
		recorder.ended()
		recorder.ended()
		assertNull(record)
	}

	/** A pack downloaded before this launch reported the last exit must not erase what that exit was during. */
	@Test fun aDownloadThatNeverLeftTheScreenKeepsAnEarlierProcessRecord() {
		StoreDownloadRecorder(context, pid = 6) { 100 }.run {
			started()
			left()
		}
		recorder.started()
		recorder.ended()
		assertEquals(StoreDownloads(1, 100, 6), record)
	}
}
