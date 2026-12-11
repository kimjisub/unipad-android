package com.kimjisub.launchpad.activity

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreConnectivityTest {
    private val connectivity = mockk<ConnectivityManager>(relaxed = true)

    @Test fun permissionFailureReadingActiveNetworkLeavesTheStoreUsable() {
        every { connectivity.activeNetwork } throws SecurityException("device denied network state")
        assertTrue(hasInternet(connectivity))
    }

    @Test fun permissionFailureReadingCapabilitiesLeavesTheStoreUsable() {
        every { connectivity.getNetworkCapabilities(any()) } throws SecurityException("device denied capabilities")
        assertTrue(hasInternet(connectivity))
    }

    @Test fun noActiveConnectionIsOffline() {
        every { connectivity.getNetworkCapabilities(any()) } returns null
        assertFalse(hasInternet(connectivity))
    }

    @Test fun aNetworkWithInternetCapabilityIsOnline() {
        val capabilities = mockk<NetworkCapabilities>()
        every { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
        every { connectivity.getNetworkCapabilities(any()) } returns capabilities
        assertTrue(hasInternet(connectivity))
    }

    @Test fun noConnectivityServiceLeavesTheStoreUsable() {
        assertTrue(hasInternet(null))
    }

    @Test fun lostCallbackIsOfflineEvenWhenTheSynchronousSnapshotIsStillOnline() {
        val stale = mockk<NetworkCapabilities>()
        every { stale.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
        every { connectivity.getNetworkCapabilities(any()) } returns stale
        var online = true
        internetAvailabilityCallback(connectivity) { online = it }.onLost(mockk())
        assertFalse(online)
        verify(exactly = 0) { connectivity.activeNetwork; connectivity.getNetworkCapabilities(any()) }
    }

    @Test fun capabilitiesCallbackUsesTheDeliveredCapabilitiesRatherThanAStaleSnapshot() {
        every { connectivity.getNetworkCapabilities(any()) } returns null
        val delivered = mockk<NetworkCapabilities>()
        every { delivered.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
        var online = false
        val callback = internetAvailabilityCallback(connectivity) { online = it }
        callback.onCapabilitiesChanged(mockk(), delivered)
        assertTrue(online)
        every { delivered.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns false
        callback.onCapabilitiesChanged(mockk(), delivered)
        assertFalse(online)
        verify(exactly = 0) { connectivity.activeNetwork; connectivity.getNetworkCapabilities(any()) }
    }

    @Test fun availableCallbackWaitsForTheDeliveredCapabilities() {
        every { connectivity.activeNetwork } throws AssertionError("No synchronous reads in a callback")
        internetAvailabilityCallback(connectivity) { throw AssertionError("Capabilities not delivered yet") }.onAvailable(mockk<Network>())
        verify(exactly = 0) { connectivity.activeNetwork; connectivity.getNetworkCapabilities(any()) }
    }
}
