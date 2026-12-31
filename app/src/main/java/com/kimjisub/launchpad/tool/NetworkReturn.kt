package com.kimjisub.launchpad.tool

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Waits [millis], or only until the phone gets a network it did not have when the wait began. A phone
 * that does not report its networks waits the whole time.
 */
internal suspend fun waitOrNetworkReturn(connectivity: ConnectivityManager?, millis: Long) {
	val returned = CompletableDeferred<Unit>()
	val callback = try {
		connectivity?.let {
			val before = it.activeNetwork
			// Registering reports the network that is already there, which is no reason to try again.
			object : ConnectivityManager.NetworkCallback() {
				override fun onAvailable(network: Network) {
					if (network != before) returned.complete(Unit)
				}
			}.also(it::registerDefaultNetworkCallback)
		}
	} catch (e: RuntimeException) {
		// Some devices deny network state despite the permission, and an app may hold only so many callbacks.
		Log.err("Network state unavailable, waiting the whole time", e)
		null
	}
	if (callback == null) return delay(millis)
	try {
		withTimeoutOrNull(millis) { returned.await() }
	} finally {
		connectivity?.unregisterNetworkCallback(callback)
	}
}
