package com.kimjisub.launchpad.viewmodel

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentLinkedQueue

/** Owns only this LED fixture's work, including jobs a runner has already cancelled or replaced. */
internal class LedTestWorkers {
	private val failures = ConcurrentLinkedQueue<Throwable>()
	private val job = SupervisorJob()
	val scope = CoroutineScope(job + Dispatchers.Default + CoroutineExceptionHandler { _, failure ->
		failures.add(failure)
	})
	private val threads = mutableListOf<Thread>()

	fun startThread(name: String = "led-test-tick", block: () -> Unit): Thread = Thread({
		try {
			block()
		} catch (failure: Throwable) {
			failures.add(if (failure is InvocationTargetException) failure.targetException else failure)
		}
	}, name).also {
		threads += it
		it.start()
	}

	fun finish(drainCancelledMainTasks: () -> Unit = {}) {
		threads.forEach { it.join() }
		job.cancel()
		try {
			drainCancelledMainTasks()
		} catch (failure: Throwable) {
			failures.add(failure)
		}
		runBlocking { job.join() }
		val first = failures.poll() ?: return
		throw AssertionError("LED test worker failed", first).apply {
			while (true) addSuppressed(failures.poll() ?: break)
		}
	}
}
