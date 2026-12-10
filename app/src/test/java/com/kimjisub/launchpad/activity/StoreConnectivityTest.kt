package com.kimjisub.launchpad.activity

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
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
}
