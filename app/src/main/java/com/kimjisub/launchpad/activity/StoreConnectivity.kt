package com.kimjisub.launchpad.activity

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Network
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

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

/** Re-read on network changes as well as on the first composition of the empty library. */
@Composable
internal fun rememberInternetAvailable(): Boolean {
	val context = LocalContext.current
	val connectivity = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
	val available = remember(connectivity) { mutableStateOf(hasInternet(connectivity)) }
	DisposableEffect(connectivity) {
		val callback = internetAvailabilityCallback(connectivity) { available.value = it }
		val registered = try {
			connectivity?.registerDefaultNetworkCallback(callback)
			connectivity != null
		} catch (_: SecurityException) {
			false
		}
		onDispose { if (registered) connectivity?.unregisterNetworkCallback(callback) }
	}
	return available.value
}

internal fun internetAvailabilityCallback(
    connectivity: ConnectivityManager?,
    onChange: (Boolean) -> Unit,
): ConnectivityManager.NetworkCallback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) { onChange(hasInternet(connectivity)) }
    override fun onLost(network: Network) { onChange(hasInternet(connectivity)) }
    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { onChange(hasInternet(connectivity)) }
}
