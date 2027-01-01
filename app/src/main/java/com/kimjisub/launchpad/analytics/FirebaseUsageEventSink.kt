package com.kimjisub.launchpad.analytics

import android.content.Context
import android.os.Bundle
import com.google.firebase.analytics.FirebaseAnalytics
import com.kimjisub.launchpad.recording.RecordingGate
import com.kimjisub.launchpad.tool.Log

/**
 * Hands events to the Firebase Analytics SDK the app already ships, when [gate] lets them through.
 * Whether the SDK collects at all is set by [com.kimjisub.launchpad.recording.RecordingSwitch], not
 * here. `logEvent` only queues the event on the SDK's own executor.
 */
class FirebaseUsageEventSink(
	private val context: Context,
	private val gate: RecordingGate = RecordingGate.process,
) : UsageEventSink {
	private val firebase by lazy { FirebaseAnalytics.getInstance(context) }

	override fun log(name: String, parameters: Map<String, String>) {
		val bundle = Bundle()
		parameters.forEach { (key, value) -> bundle.putString(key, value) }
		gate.record {
			Log.log("$LOG_PREFIX $name $parameters")
			firebase.logEvent(name, bundle)
		}
	}

	companion object {
		const val LOG_PREFIX = "usage-firebase"
	}
}
