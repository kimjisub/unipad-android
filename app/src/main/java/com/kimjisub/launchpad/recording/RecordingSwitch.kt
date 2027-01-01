package com.kimjisub.launchpad.recording

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext

/**
 * Turns usage, performance and crash records on or off for this install. People under 13, where the
 * law obliges the app to ask, get none; for everyone else records go out as they always did.
 *
 * Records start switched off in the manifest and [start] turns them on, before anything is recorded.
 * It asks [AgeRangeSource] once per process without holding up the app. Only an install's first
 * launch keeps records waiting for that, for at most [FIRST_WAIT_MS] to learn whether the person has
 * to be asked at all; if so, until the range or an error arrives.
 *
 * All decisions run on [scope]'s single thread; [io] does the saving and deleting.
 */
class RecordingSwitch(
	private val store: Store,
	private val services: RecordingServices,
	private val ages: AgeRangeSource,
	private val gate: RecordingGate,
	private val scope: CoroutineScope,
	private val io: CoroutineContext = Dispatchers.IO,
) {
	/** All that is kept on the device: neither an age, nor whether the person had to be asked. Writes are on disk on return. */
	interface Store {
		/** Null while unknown. */
		var sends: Boolean?
		var firstWaitDone: Boolean
	}

	private var deletion: Job? = null
	private var unsentDeleted = false

	fun start() {
		when (store.sends) {
			true -> turnOn()
			false -> {
				turnOff()
				// Finishes what an earlier launch could not delete, such as without a network.
				deletion = scope.launch { deleteRecords() }
			}
			// Saved before the wait: if the app crashes during it, the next launch records from the start.
			null -> if (store.firstWaitDone) turnOn() else store.firstWaitDone = true
		}
		// Undispatched, so a source that answers at once decides before this returns.
		scope.launch(start = CoroutineStart.UNDISPATCHED) { ask() }
	}

	private suspend fun ask() {
		val deadline = if (gate.state == RecordingGate.State.WAITING) scope.launch {
			delay(FIRST_WAIT_MS)
			turnOn()
		} else null
		val required = answerOrNull { ages.isRequired() }
		deadline?.cancel()
		if (required == false) {
			if (store.sends != false) keepOn()
			return
		}
		when (if (required == true) answerOrNull { ages.request() }?.isUnder13 else null) {
			true -> if (store.sends != false) {
				turnOff()
				// Saved before deleting: a deletion cut short must not leave records on at the next launch.
				withContext(io) { store.sends = false }
				// On its own, so that a deletion waiting for the network does not let the queue go out.
				scope.launch { repeatLate { finished { services.deleteQueuedRecords() } } }
				deleteRecords()
				repeatLate { deleteIds() }
			}
			false -> {
				if (store.sends == false) {
					deletion?.join()
					// What was recorded while off must never go out, so stay off until it is gone.
					if (!unsentDeleted) return
				}
				keepOn()
			}
			null -> if (store.sends != false) turnOn()
		}
	}

	private suspend fun <T : Any> answerOrNull(question: suspend () -> T?): T? = try {
		question()
	} catch (e: CancellationException) {
		// The source's own timeout is no answer; the end of this scope is not.
		currentCoroutineContext().ensureActive()
		null
	} catch (_: Exception) {
		null
	}

	private suspend fun keepOn() {
		turnOn()
		if (store.sends != true) withContext(io) { store.sends = true }
	}

	private fun turnOn() {
		if (gate.isOn) return
		services.turnOn()
		gate.open()
	}

	private fun turnOff() {
		gate.close()
		services.turnOff()
	}

	private suspend fun deleteRecords() {
		// First, because what is queued goes out by itself.
		val queueDeleted = finished { services.deleteQueuedRecords() }
		unsentDeleted = finished { services.deleteCrashReports() } && queueDeleted
		finished { services.deleteUsageId() }
		deleteIds()
	}

	/** Deleting a push token needs the install ID and would create one, so the ID goes last and only after it. */
	private suspend fun deleteIds() {
		if (finished { services.deletePushToken() }) finished { services.deleteInstallId() }
	}

	/**
	 * What began before recording was turned off can arrive after it was deleted: a session first asks the
	 * server for its settings and a token before it is queued, and a push token requested at the start comes
	 * about two seconds later, along with the install ID it needs. Nothing turns recording on again in this process.
	 */
	private suspend fun repeatLate(deletion: suspend () -> Unit) = repeat(LATE_DELETIONS) {
		delay(LATE_DELETION_INTERVAL_MS)
		deletion()
	}

	private suspend fun finished(step: suspend () -> Unit): Boolean = answerOrNull {
		withContext(io) { withTimeout(DELETE_TIMEOUT_MS) { step() } }
		true
	} ?: false

	companion object {
		const val FIRST_WAIT_MS = 5_000L
		const val DELETE_TIMEOUT_MS = 30_000L
		const val LATE_DELETIONS = 6
		const val LATE_DELETION_INTERVAL_MS = 5_000L
	}
}

/** Left out of backups and device transfers with every other preference (`data_extraction_rules`, `backup_rules`). */
class PreferenceRecordingStore(context: Context) : RecordingSwitch.Store {
	private val pref = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

	override var sends: Boolean?
		get() = if (pref.contains(KEY_SENDS)) pref.getBoolean(KEY_SENDS, false) else null
		set(value) = pref.edit(commit = true) { if (value == null) remove(KEY_SENDS) else putBoolean(KEY_SENDS, value) }

	override var firstWaitDone: Boolean
		get() = pref.getBoolean(KEY_FIRST_WAIT_DONE, false)
		set(value) = pref.edit(commit = true) { putBoolean(KEY_FIRST_WAIT_DONE, value) }

	private companion object {
		const val PREF_NAME = "recording"
		const val KEY_SENDS = "sends"
		const val KEY_FIRST_WAIT_DONE = "first_wait_done"
	}
}
