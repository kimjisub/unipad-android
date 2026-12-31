package com.kimjisub.launchpad.tool

import android.net.ConnectivityManager
import android.net.Network
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wait before a broken download is tried again, which a returning network ends early. */
@OptIn(ExperimentalCoroutinesApi::class)
class NetworkReturnTest {
	private val connectivity = mockk<ConnectivityManager>(relaxed = true)
	private val callback = slot<ConnectivityManager.NetworkCallback>()
	private val wifi = mockk<Network>()
	private val mobile = mockk<Network>()

	private fun activeNetwork(network: Network?) {
		every { connectivity.activeNetwork } returns network
		// Android reports the network that is already there right after registering.
		every { connectivity.registerDefaultNetworkCallback(capture(callback)) } answers {
			network?.let { callback.captured.onAvailable(it) }
		}
	}

	private fun verifyStoppedListening(times: Int) =
		verify(exactly = times) { connectivity.unregisterNetworkCallback(any<ConnectivityManager.NetworkCallback>()) }

	@Test
	fun theNetworkThatWasThereAllAlongDoesNotShortenTheWait() = runTest {
		activeNetwork(wifi)

		waitOrNetworkReturn(connectivity, 5_000)

		assertEquals(5_000, currentTime)
		verifyStoppedListening(1)
	}

	@Test
	fun aNetworkThatComesBackEndsTheWaitAtOnce() = runTest {
		for (before in listOf(null, wifi)) {
			activeNetwork(before)
			val wait = launch { waitOrNetworkReturn(connectivity, 5_000) }
			runCurrent()
			assertFalse(wait.isCompleted)

			callback.captured.onAvailable(mobile)
			runCurrent()

			assertTrue("before: $before", wait.isCompleted)
			assertEquals(0, currentTime)
		}
		verifyStoppedListening(2)
	}

	@Test
	fun cancellingEndsTheWaitAndStopsListening() = runTest {
		activeNetwork(null)
		val wait = launch { waitOrNetworkReturn(connectivity, 5_000) }
		runCurrent()

		wait.cancel()
		runCurrent()

		assertTrue(wait.isCompleted)
		assertEquals(0, currentTime)
		verifyStoppedListening(1)
	}

	@Test
	fun withoutNetworkReportsTheWholeWaitPasses() = runTest {
		waitOrNetworkReturn(null, 1_000)
		assertEquals(1_000, currentTime)

		every { connectivity.registerDefaultNetworkCallback(any()) } throws SecurityException("device denied network state")
		waitOrNetworkReturn(connectivity, 2_000)
		assertEquals(3_000, currentTime)

		every { connectivity.activeNetwork } throws SecurityException("device denied network state")
		waitOrNetworkReturn(connectivity, 4_000)
		assertEquals(7_000, currentTime)
		verifyStoppedListening(0)
	}
}
