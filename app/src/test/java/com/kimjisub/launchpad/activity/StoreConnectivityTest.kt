package com.kimjisub.launchpad.activity

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StoreConnectivityTest {
    private lateinit var activity: FBStoreActivity
    private val connectivity = mockk<ConnectivityManager>(relaxed = true)

    @Before fun setUp() {
        activity = FBStoreActivity()
        mockkObject(activity)
        every { activity.getSystemService(ConnectivityManager::class.java) } returns connectivity
    }

    @After fun tearDown() { unmockkObject(activity) }

    @Test fun permissionFailureReadingActiveNetworkLeavesTheStoreUsable() {
        every { connectivity.activeNetwork } throws SecurityException("device denied network state")
        assertTrue(isOnline())
    }

    @Test fun permissionFailureReadingCapabilitiesLeavesTheStoreUsable() {
        every { connectivity.getNetworkCapabilities(any()) } throws SecurityException("device denied capabilities")
        assertTrue(isOnline())
    }

    @Test fun noActiveConnectionIsOffline() {
        every { connectivity.getNetworkCapabilities(any()) } returns null
        assertFalse(isOnline())
    }

    @Test fun aNetworkWithInternetCapabilityIsOnline() {
        val capabilities = mockk<NetworkCapabilities>()
        every { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
        every { connectivity.getNetworkCapabilities(any()) } returns capabilities
        assertTrue(isOnline())
    }

    private fun isOnline() = FBStoreActivity::class.java.getDeclaredMethod("isOnline")
        .apply { isAccessible = true }.invoke(activity) as Boolean
}
