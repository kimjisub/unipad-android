package com.kimjisub.launchpad.diagnostics

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@SuppressLint("NewApi")
class TransferProgressRecorderTest {
	private val saved = mutableMapOf<String, Any>()
	private val preferences = mockk<SharedPreferences>()
	private val editor = mockk<SharedPreferences.Editor>()
	private val context = mockk<Context>()
	private val recorder = TransferProgressRecorder(context, pid = 7) { 250L }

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

	@Test fun nothingIsRecordedBeforeATransferIsLeft() {
		assertNull(TransferProgressRecorder.read(preferences))
	}

	@Test fun leavingRecordsTheProgressAndFinishingClearsIt() {
		recorder.left(done = 3, total = 10)
		assertEquals(TransferProgress(3, 10, 250, 7), TransferProgressRecorder.read(preferences))

		recorder.finished()
		assertNull(TransferProgressRecorder.read(preferences))
		assertEquals(emptyMap<String, Any>(), saved)
	}
}
