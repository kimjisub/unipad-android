package com.kimjisub.launchpad.tool

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Holds file work at its next safe point while the screen that runs it is hidden. Android kills a
 * hidden app that keeps a CPU busy ("excessive cpu") or that is in back-to-back system calls when it
 * tries to freeze it, so the work waits for the screen to return instead and then continues.
 */
class ScreenHold {
	private val lock = ReentrantLock()
	private val released = lock.newCondition()
	private var held = false

	fun hold() = lock.withLock { held = true }

	fun release() = lock.withLock {
		held = false
		released.signalAll()
	}

	/** Blocks the calling worker thread while the hold is on. */
	fun awaitRelease() = lock.withLock {
		while (held) released.await()
	}
}
