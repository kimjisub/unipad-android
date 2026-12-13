package com.kimjisub.launchpad.viewmodel

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.job

/** Lets sounds load, which they do only while the screen shows; test steps run before it opens. */
fun PlayActivityViewModel.showScreenForLoading() {
	soundRunner?.resumeStream()
}

/** Clears [vm] as its screen would; see [stopPlayViewModels]. */
fun clearPlayViewModel(vm: PlayActivityViewModel?, drain: () -> Unit, restore: () -> Unit) =
	stopPlayViewModels(listOfNotNull(vm), drain, restore) { ViewModelStore().apply { put("play", it); clear() } }

/**
 * Runs [stop] on each of [vms], waits until every autoplay run they started has ended on its own thread
 * and every coroutine of a view model scope that [stop] cancelled has finished, then runs [restore].
 * Those runs still post their last callbacks to Dispatchers.Main, and a cancelled coroutine waiting in
 * withContext(Dispatchers.IO) (the section lookup [PlayActivityViewModel.initState] starts) returns to
 * Main once its block ends. Resetting Main before they end fails as a concurrent change, or raises the
 * missing Main in a later test as UncaughtExceptionsBeforeTest. [drain] runs the queued main work.
 * [restore] runs even when stopping fails, so Main and mocks never leak into later test classes.
 */
fun stopPlayViewModels(
	vms: List<PlayActivityViewModel>,
	drain: () -> Unit,
	restore: () -> Unit,
	stop: (PlayActivityViewModel) -> Unit,
) {
	val failure = runCatching {
		// Read before [stop] clears or cancels the view models.
		val scopes = vms.map { it.viewModelScope.coroutineContext.job }
		vms.forEach(stop)
		val deadline = System.nanoTime() + 5_000_000_000L
		// A scope [stop] left active is not waited for: its coroutines may never end.
		while (vms.any { it.autoPlayRunning } || scopes.any { !it.isActive && !it.isCompleted }) {
			check(System.nanoTime() < deadline) {
				"A stopped autoplay run or cancelled view model coroutine did not end within 5 seconds"
			}
			drain()
			Thread.sleep(1)
		}
	}.exceptionOrNull()
	runCatching(restore).exceptionOrNull()?.let { failure?.addSuppressed(it) ?: throw it }
	failure?.let { throw it }
}
