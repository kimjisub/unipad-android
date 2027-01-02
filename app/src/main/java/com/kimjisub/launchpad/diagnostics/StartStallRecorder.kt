package com.kimjisub.launchpad.diagnostics

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.kimjisub.launchpad.tool.CrashContext
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.screenName
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Adds to crash reports what the main thread was doing when it stood still in the first minute after
 * the app's first screen opened. The system's own ANR report is taken later, when the thread may be idle
 * again, and then names neither the work nor the screen.
 *
 * Each stall logs the screen and the top of the main thread's stack (method names only, as R8 left them).
 * Two values tell slow app work from a device that had no time for the app: the processor time the whole
 * app got meanwhile, and how long this recorder's own thread stood still. Only when that alone lasted as
 * long as a stall is "whole app" recorded; without it and without a stack the cause is recorded as unknown.
 *
 * It waits on a thread of its own: a busy main thread or a full coroutine pool must not hold it up.
 */
internal class StartStallRecorder(
	private val crashContext: CrashContext,
	private val main: MainThread = LooperMainThread(),
) : Application.ActivityLifecycleCallbacks {

	/** The main thread as seen from another one. Times are in milliseconds. */
	interface MainThread {
		fun now(): Long
		/** Processor time of all the app's threads. */
		fun cpuTime(): Long
		fun stack(): List<StackTraceElement>
		/** Queues a question that is due in [inMs], behind the work waiting for the main thread by then. */
		fun ask(inMs: Long): Answer
	}

	interface Answer {
		/** When the main thread came to the question, or null while it has not. */
		val at: Long?
		/** Waits for the answer, for [ms] at most. */
		fun await(ms: Long)
	}

	@Volatile private var stage = ""
	@Volatile private var hidden = false
	private var started = 0
	private var watching = false

	override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
		stage = "${activity.screenName()} created"
		// Already here, as creating the first screen can be what takes long.
		if (activity.hasWindowToShow()) startWatching()
	}

	override fun onActivityStarted(activity: Activity) {
		started++
		hidden = false
		startWatching()
	}

	override fun onActivityResumed(activity: Activity) {
		stage = "${activity.screenName()} resumed"
	}

	override fun onActivityStopped(activity: Activity) {
		started--
		if (started == 0 && !activity.isChangingConfigurations) hidden = true
	}

	/**
	 * False for an activity that only passes something on and never shows, such as the one a plugged-in
	 * Launchpad opens. It can start the app long before anybody sees a screen.
	 */
	private fun Activity.hasWindowToShow(): Boolean {
		window ?: return false
		val style = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowNoDisplay))
		return try {
			!style.getBoolean(0, false)
		} finally {
			style.recycle()
		}
	}

	private fun startWatching() {
		if (watching) return
		watching = true
		thread(name = "UniPadStartStall", isDaemon = true) {
			try {
				watch()
			} catch (e: Exception) {
				// Diagnostics must not stop the app.
				Log.err("Start stall recorder stopped", e)
			}
		}
	}

	/** Blocks its thread for [WATCH_MS]. */
	internal fun watch() {
		val end = main.now() + WATCH_MS
		var stalls = 0
		while (main.now() < end && stalls < MAX_STALLS) {
			if (Question().recordStall()) stalls++
		}
	}

	private inner class Question {
		private val due = main.now() + ASK_EVERY_MS
		private val answer = main.ask(ASK_EVERY_MS)
		private var cpuAt = main.cpuTime()
		private var screen = stage
		/** The longest this thread stood still itself: how far it overslept one short step. */
		private var stoodStill = 0L
		/** Out of sight the system may hold the whole app back, which nobody sees as a frozen screen. */
		private var outOfSight = hidden

		fun recordStall(): Boolean {
			awaitUntil(due + STALL_MS) {
				screen = stage
				if (main.now() <= due) cpuAt = main.cpuTime()
			}
			// Before anything that can wait: the main thread may go on at any moment.
			val stack = if (answer.at == null) main.stack() else emptyList()
			val screenOfStack = stage
			val answeredAt = answer.at
			if ((answeredAt ?: main.now()) - due < STALL_MS || outOfSight || hidden) return false

			if (answeredAt == null) {
				screen = screenOfStack
				crashContext.log("Start stall at $screen, recorder stood still $stoodStill ms, cpu ${cpu()} ms")
				stack.take(STACK_LINES).forEach { crashContext.log("  at $it") }
				// Kept at once, in case the app is closed before the main thread comes back.
				crashContext.setKey(KEY, "$screen, over $STALL_MS ms")
				awaitUntil(main.now() + GIVE_UP_MS)
			}
			answer.at?.let { recordEnd(it, hasStack = answeredAt == null) }
			return true
		}

		private inline fun awaitUntil(end: Long, beforeStep: () -> Unit = {}) {
			while (answer.at == null && main.now() < end) {
				beforeStep()
				val from = main.now()
				answer.await(STEP_MS)
				stoodStill = maxOf(stoodStill, main.now() - from - STEP_MS)
				outOfSight = outOfSight || hidden
			}
		}

		private fun recordEnd(answeredAt: Long, hasStack: Boolean) {
			val cause = when {
				// Nothing of the app ran for that long: it is outside the app's own work.
				stoodStill >= STALL_MS -> ", whole app $stoodStill ms"
				hasStack -> ""
				// The main thread went on before its stack could be read.
				else -> ", cause unknown"
			}
			val summary = "$screen, ${answeredAt - due} ms$cause, cpu ${cpu()} ms"
			crashContext.log("Start stall ended: $summary")
			crashContext.setKey(KEY, summary)
		}

		private fun cpu() = main.cpuTime() - cpuAt
	}

	override fun onActivityPaused(activity: Activity) {}
	override fun onActivityDestroyed(activity: Activity) {}
	override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

	companion object {
		const val KEY = "start_stall"

		/** Well under the 5 s after which the system offers to close the app. */
		const val STALL_MS = 2_000L
		const val ASK_EVERY_MS = 1_000L
		const val STEP_MS = 250L
		const val WATCH_MS = 60_000L
		const val GIVE_UP_MS = 60_000L
		const val MAX_STALLS = 3
		const val STACK_LINES = 30
	}
}

private class LooperMainThread : StartStallRecorder.MainThread {
	private val looper = Looper.getMainLooper()
	private val handler = Handler(looper)

	override fun now() = SystemClock.uptimeMillis()
	override fun cpuTime() = Process.getElapsedCpuTime()
	override fun stack() = looper.thread.stackTrace.asList()

	override fun ask(inMs: Long): StartStallRecorder.Answer = object : StartStallRecorder.Answer {
		private val answered = CountDownLatch(1)
		@Volatile override var at: Long? = null
			private set

		init {
			handler.postDelayed({
				at = now()
				answered.countDown()
			}, inMs)
		}

		override fun await(ms: Long) {
			answered.await(ms, TimeUnit.MILLISECONDS)
		}
	}
}
