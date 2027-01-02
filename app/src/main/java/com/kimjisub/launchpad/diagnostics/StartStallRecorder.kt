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
 * app got meanwhile, and how late this recorder's own thread woke up. When that thread stood still too, the
 * stall is recorded as one of the whole app.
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
		/** Queues a question behind the work already waiting for the main thread. */
		fun ask(): Answer
		fun sleep(ms: Long)
	}

	fun interface Answer {
		/** Whether the main thread came to the question within [ms] from now. */
		fun await(ms: Long): Boolean
	}

	@Volatile private var stage = ""
	@Volatile private var hidden = false
	private var started = 0
	private var watching = false

	override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
		stage = "${activity.screenName()} created"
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

	override fun onActivityStarted(activity: Activity) {
		started++
		hidden = false
	}

	override fun onActivityResumed(activity: Activity) {
		stage = "${activity.screenName()} resumed"
	}

	override fun onActivityStopped(activity: Activity) {
		started--
		if (started == 0 && !activity.isChangingConfigurations) hidden = true
	}

	/** Blocks its thread for [WATCH_MS]. */
	internal fun watch() {
		val end = main.now() + WATCH_MS
		var stalls = 0
		while (main.now() < end && stalls < MAX_STALLS) {
			if (stalledWhileAsking()) stalls++
			if (stalledWhilePausing()) stalls++
		}
	}

	private fun stalledWhileAsking(): Boolean {
		val from = Mark()
		val answer = main.ask()
		val answered = answer.await(STALL_MS)
		if (from.elapsed() < STALL_MS || from.outOfSight()) return false
		// This thread stood still as well, and the main thread came to the question before it could look.
		if (answered) return recordWholeApp(from)

		crashContext.log("Start stall at ${from.stage}, woke ${from.elapsed() - STALL_MS} ms late, cpu ${from.cpu()} ms")
		main.stack().take(STACK_LINES).forEach { crashContext.log("  at $it") }
		// Kept at once, in case the app is closed before the main thread comes back.
		crashContext.setKey(KEY, "${from.stage}, over $STALL_MS ms")
		if (answer.await(GIVE_UP_MS)) recordEnd("${from.stage}, ${from.elapsed()} ms, cpu ${from.cpu()} ms")
		return true
	}

	private fun stalledWhilePausing(): Boolean {
		val from = Mark()
		main.sleep(ASK_EVERY_MS)
		return from.elapsed() >= ASK_EVERY_MS + STALL_MS && !from.outOfSight() && recordWholeApp(from)
	}

	/** Nothing of the app ran, so no stack can name a cause: it is outside the app's own work. */
	private fun recordWholeApp(from: Mark): Boolean {
		recordEnd("${from.stage}, whole app, ${from.elapsed()} ms, cpu ${from.cpu()} ms")
		return true
	}

	private fun recordEnd(summary: String) {
		crashContext.log("Start stall ended: $summary")
		crashContext.setKey(KEY, summary)
	}

	private inner class Mark {
		val stage = this@StartStallRecorder.stage
		private val wasHidden = hidden
		private val at = main.now()
		private val cpuAt = main.cpuTime()
		fun elapsed() = main.now() - at
		fun cpu() = main.cpuTime() - cpuAt
		/** Out of sight the system may hold the whole app back, which nobody sees as a frozen screen. */
		fun outOfSight() = wasHidden || hidden
	}

	override fun onActivityPaused(activity: Activity) {}
	override fun onActivityDestroyed(activity: Activity) {}
	override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

	companion object {
		const val KEY = "start_stall"

		/** Well under the 5 s after which the system offers to close the app. */
		const val STALL_MS = 2_000L
		const val ASK_EVERY_MS = 1_000L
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
	override fun sleep(ms: Long) = Thread.sleep(ms)

	override fun ask(): StartStallRecorder.Answer {
		val answered = CountDownLatch(1)
		handler.post(answered::countDown)
		return StartStallRecorder.Answer { answered.await(it, TimeUnit.MILLISECONDS) }
	}
}
