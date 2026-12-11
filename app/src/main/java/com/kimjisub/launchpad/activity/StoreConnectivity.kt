package com.kimjisub.launchpad.activity

import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Whether the active network reaches the internet; when it cannot be read, true, so the list timeout decides. */
internal fun hasInternet(connectivity: ConnectivityManager?): Boolean = try {
	if (connectivity == null) true else {
		val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
		capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
	}
} catch (_: SecurityException) {
	// Some devices deny network-state reads despite ACCESS_NETWORK_STATE.
	true
}
