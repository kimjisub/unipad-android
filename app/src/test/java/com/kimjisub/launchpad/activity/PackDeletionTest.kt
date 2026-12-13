package com.kimjisub.launchpad.activity

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The main screen's pack deletion: what the failure dialog offers again, and what its retry deletes. */
@OptIn(ExperimentalCoroutinesApi::class)
class PackDeletionTest {
	private val dispatcher = StandardTestDispatcher()
	private val deleted = mutableListOf<String>()
	private val busy = mutableListOf<Boolean>()

	private fun TestScope.deletion(results: List<Boolean>): PackDeletion<String> {
		val answers = results.iterator()
		return PackDeletion(
			scope = this,
			io = dispatcher,
			delete = { pack -> deleted += pack; answers.next() },
			onBusyChange = { busy += it },
		)
	}

	@Test
	fun aDeletedPackLeavesNothingToRetry() = runTest(dispatcher) {
		val deletion = deletion(listOf(true))
		deletion.start("A")
		advanceUntilIdle()

		assertNull(deletion.failed)
		assertEquals(listOf("A"), deleted)
		assertEquals(listOf(true, false), busy)
	}

	@Test
	fun retryDeletesTheSamePackOnceMore() = runTest(dispatcher) {
		val deletion = deletion(listOf(false, true))
		deletion.start("A")
		advanceUntilIdle()
		assertEquals("A", deletion.failed)

		deletion.retry()
		assertNull("the failure dialog closes while the retry runs", deletion.failed)
		advanceUntilIdle()

		assertEquals(listOf("A", "A"), deleted)
		assertNull(deletion.failed)
		assertEquals(listOf(true, false, true, false), busy)
	}

	@Test
	fun aRetryThatFailsAgainOffersTheSamePackAgain() = runTest(dispatcher) {
		val deletion = deletion(listOf(false, false))
		deletion.start("A")
		advanceUntilIdle()
		deletion.retry()
		advanceUntilIdle()

		assertEquals(listOf("A", "A"), deleted)
		assertEquals("A", deletion.failed)
	}

	@Test
	fun closingTheFailureDeletesNothingMore() = runTest(dispatcher) {
		val deletion = deletion(listOf(false))
		deletion.start("A")
		advanceUntilIdle()

		deletion.dismiss()
		deletion.retry()
		advanceUntilIdle()

		assertNull(deletion.failed)
		assertEquals(listOf("A"), deleted)
	}
}
