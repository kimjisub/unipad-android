package com.kimjisub.launchpad.tool

import android.app.Notification
import kotlinx.coroutines.flow.StateFlow

/**
 * The system's permission for one download to go on using the network after the app has left the screen.
 * It carries nothing itself: a download without it, or whose permission is taken away, goes on while a
 * screen of the app shows.
 */
interface BackgroundTransfer {
	/** Whether the permission holds now. The system gives it some time after [begin], and may take it away and give it back. */
	val running: StateFlow<Boolean>

	/**
	 * Asks for the permission; only while a screen of the app shows. Asked again after it was taken away, it
	 * comes back sooner than the system would give it back by itself. While it holds, the system shows
	 * [notification] under [notificationId], which the download goes on updating under the same id.
	 */
	fun begin(notificationId: Int, notification: () -> Notification)

	/** The download is over, however it ended: gives the permission back and removes its notification. */
	fun end()
}
