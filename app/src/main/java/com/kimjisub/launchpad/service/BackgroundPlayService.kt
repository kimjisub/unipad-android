package com.kimjisub.launchpad.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.NotificationManager
import com.kimjisub.launchpad.tool.Log

/**
 * Keeps UniPad in the foreground, with one notification, while the hidden play screen goes on
 * playing what a virtual MIDI app on this phone sends: from Android 17 only an app in the foreground
 * may play sound out of sight. The notification names the pack, opens the play screen, and has one
 * action, Stop.
 *
 * The play screen asks for it with [start] while still visible and lets it go with [stop]. Every
 * start shows the notification first, as Android requires of each start of a foreground service,
 * and the service then stops at once if nothing asks for it any more, so a start that arrives after
 * the screen already let go leaves nothing behind. Being one Android service it never runs twice.
 * Each instance ends only the session it showed, so an earlier instance being destroyed late never
 * ends a session asked for after it.
 *
 * Main thread only.
 */
class BackgroundPlayService : Service() {
	/** What the service shows, and whom it tells when it stops by itself. */
	class Request(val session: Long, val title: String, val onStopped: (session: Long) -> Unit)

	private var lastStartId = 0
	// The session this instance's notification shows.
	private var shownSession: Long? = null

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
		lastStartId = startId
		if (intent?.action == ACTION_STOP) {
			finish()
			requests.end(intent.getLongExtra(EXTRA_SESSION, NO_SESSION))
			return START_NOT_STICKY
		}
		val shown = requests.current
		try {
			val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
			ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(shown), type)
		} catch (e: RuntimeException) {
			// Android 12+ refuse a foreground service in some states, and a user can forbid it.
			Log.err("Background play could not show its notification", e)
			stopSelf(startId)
			shown?.let { requests.end(it.session) }
			return START_NOT_STICKY
		}
		shownSession = shown?.session
		running = this
		if (shown == null) finish()
		return START_NOT_STICKY
	}

	override fun onDestroy() {
		super.onDestroy()
		if (running === this) running = null
		// Stopped from outside (the system's task manager): the screen must stop playing too.
		shownSession?.let { requests.end(it) }
	}

	/** Leaves the foreground and stops, unless a later start is still on its way. */
	private fun finish() {
		ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
		stopSelf(lastStartId)
	}

	private fun notification(shown: Request?): Notification {
		val open = Intent(this, PlayActivity::class.java)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
		val stop = Intent(this, BackgroundPlayService::class.java)
			.setAction(ACTION_STOP)
			.putExtra(EXTRA_SESSION, shown?.session ?: NO_SESSION)
		val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
		return NotificationCompat.Builder(this, NotificationManager.Channel.Play.name)
			.setSmallIcon(R.drawable.ic_launcher_foreground)
			.setContentTitle(shown?.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name))
			.setContentIntent(PendingIntent.getActivity(this, 0, open, flags))
			.addAction(0, getString(R.string.background_play_stop), PendingIntent.getService(this, 0, stop, flags))
			.setOngoing(true)
			.setSilent(true)
			.setShowWhen(false)
			.setCategory(NotificationCompat.CATEGORY_SERVICE)
			.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
			.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
			.build()
	}

	companion object {
		private const val ACTION_STOP = "com.kimjisub.launchpad.action.STOP_BACKGROUND_PLAY"
		private const val EXTRA_SESSION = "session"
		private const val NO_SESSION = -1L
		internal const val NOTIFICATION_ID = 0x504c4159

		private val requests = PlayRequests()
		private var running: BackgroundPlayService? = null

		/** Whether the service is running; for tests. */
		internal val isRunning: Boolean get() = running != null

		/** Starts or updates the service for [request]; false when Android refused the start. */
		fun start(context: Context, request: Request): Boolean {
			requests.ask(request)
			return try {
				ContextCompat.startForegroundService(context, Intent(context, BackgroundPlayService::class.java))
				true
			} catch (e: RuntimeException) {
				// Android 12+ refuse a start from the background; the screen then stops as before.
				Log.err("Background play could not start", e)
				requests.letGo(request.session)
				false
			}
		}

		/** Lets go of [session]: the service stops unless a later session asked for it since. */
		fun stop(session: Long) {
			if (requests.letGo(session)) running?.finish()
		}
	}
}

/** The one session the play screen asks the service to keep, and the ends of each session. */
internal class PlayRequests {
	var current: BackgroundPlayService.Request? = null
		private set

	fun ask(request: BackgroundPlayService.Request) {
		current = request
	}

	/** The screen lets go of [session]; true when it was still the one asked for. */
	fun letGo(session: Long): Boolean {
		if (current?.session != session) return false
		current = null
		return true
	}

	/** [session] stopped by itself; tells its screen once, and only while it is still asked for. */
	fun end(session: Long) {
		val ended = current?.takeIf { it.session == session } ?: return
		current = null
		ended.onStopped(session)
	}
}
