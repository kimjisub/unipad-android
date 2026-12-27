package com.kimjisub.launchpad.activity

/**
 * One stretch of the hidden play screen going on playing what a virtual MIDI app sends, for as long
 * as the playback service runs. It ends by itself after [IDLE_LIMIT_MS] without controller input,
 * or when the service reports it stopped (its notification's Stop, or it could not show itself);
 * [onEnded] then lets the screen close what it kept open. The screen ends it in every other case
 * with [end]. A stop the service reports for an earlier stretch is ignored.
 *
 * Main thread, except [input], which the controller's thread calls.
 */
internal class BackgroundPlay(
	private val clock: () -> Long,
	private val schedule: (Runnable, Long) -> Unit,
	private val cancel: (Runnable) -> Unit,
	private val service: Service,
	private val onEnded: () -> Unit,
) {
	interface Service {
		/**
		 * Starts the service for [session]; false when Android refused. The service reports a stop
		 * of its own through [BackgroundPlay.stopped].
		 */
		fun start(session: Long): Boolean

		/** Stops the service if it still runs for [session]. */
		fun stop(session: Long)
	}

	var active = false
		private set
	private var session = 0L

	@Volatile
	private var lastInputAt = 0L

	private val idleCheck = object : Runnable {
		override fun run() {
			if (!active) return
			val idle = clock() - lastInputAt
			if (idle >= IDLE_LIMIT_MS) onEnded() else schedule(this, IDLE_LIMIT_MS - idle)
		}
	}

	fun begin(): Boolean {
		if (active) return true
		val next = ++lastSession
		if (!service.start(next)) return false
		session = next
		active = true
		lastInputAt = clock()
		schedule(idleCheck, IDLE_LIMIT_MS)
		return true
	}

	/** Any controller input; it keeps the stretch going. */
	fun input() {
		lastInputAt = clock()
	}

	fun end() {
		if (!active) return
		active = false
		cancel(idleCheck)
		service.stop(session)
	}

	/** The service stopped for [session] by itself; ends this stretch if it is the one. */
	fun stopped(session: Long) {
		if (active && session == this.session) onEnded()
	}

	companion object {
		const val IDLE_LIMIT_MS = 10 * 60 * 1000L

		// Process-wide, so a stop from an earlier screen's stretch never matches a later one.
		private var lastSession = 0L
	}
}
