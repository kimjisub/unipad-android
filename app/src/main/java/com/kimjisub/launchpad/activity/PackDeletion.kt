package com.kimjisub.launchpad.activity

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Deletes packs for the main screen. A pack that could not be fully deleted is kept in [failed], so
 * the failure dialog's retry deletes that same pack again.
 *
 * [delete] runs on [io] and returns whether the pack is gone; [onBusyChange] is told when a deletion
 * starts and when it has ended, on [scope]'s thread.
 */
internal class PackDeletion<T : Any>(
	private val scope: CoroutineScope,
	private val io: CoroutineDispatcher,
	private val delete: (T) -> Boolean,
	private val onBusyChange: (busy: Boolean) -> Unit,
) {
	var failed: T? by mutableStateOf(null)
		private set

	fun start(item: T) {
		failed = null
		onBusyChange(true)
		scope.launch {
			val deleted = withContext(io) { delete(item) }
			if (!deleted) failed = item
			onBusyChange(false)
		}
	}

	fun retry() {
		failed?.let(::start)
	}

	fun dismiss() {
		failed = null
	}
}
