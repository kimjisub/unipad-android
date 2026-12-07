package com.kimjisub.launchpad.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs [apply] in [scope] for any number of [request] calls from other threads: at most one run is
 * waiting at a time, and runs start at least [minIntervalMs] apart. [apply] reads the latest values
 * itself, so the work [scope]'s thread receives depends on the time [request] keeps coming, not on how
 * many times it is called, and the values of the last call are always applied.
 */
internal class ThrottledUpdate(
	private val scope: CoroutineScope,
	private val minIntervalMs: Long,
	private val now: () -> Long = { System.nanoTime() / 1_000_000 },
	private val apply: () -> Unit,
) {
	private val scheduled = AtomicBoolean(false)

	// Written only in [scope]; read by the requesting threads to choose the wait.
	@Volatile
	private var lastAppliedAt: Long? = null

	fun request() {
		if (!scheduled.compareAndSet(false, true)) return
		val wait = lastAppliedAt?.let { (it + minIntervalMs - now()).coerceIn(0, minIntervalMs) } ?: 0
		// Undispatched, the wait starts on the requesting thread, and [scope]'s thread receives the run only
		// once it is due: one task for it, not one to start waiting and another to finish.
		scope.launch(start = CoroutineStart.UNDISPATCHED) {
			delay(wait.coerceAtLeast(1))
			applyNow()
		}
	}

	/** Applies the latest values at once; call it in [scope]. A run already waiting still runs. */
	fun applyNow() {
		// Cleared before reading, so a request arriving after the read schedules another run.
		scheduled.set(false)
		lastAppliedAt = now()
		apply()
	}
}
