package com.kimjisub.launchpad.tool

import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
	addOnCompleteListener { task ->
		val error = task.exception
		when {
			error != null -> continuation.resumeWithException(error)
			task.isCanceled -> continuation.resumeWithException(IllegalStateException("Play task canceled"))
			else -> continuation.resume(task.result)
		}
	}
}
