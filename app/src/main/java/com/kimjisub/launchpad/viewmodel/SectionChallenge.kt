package com.kimjisub.launchpad.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.unipack.challenge.FoundSection
import com.kimjisub.launchpad.unipack.challenge.SectionTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Section challenge": one listed section of the open pack, played pad by pad at the person's own
 * speed. Only a new press on the current target, whose sound the audio output accepted, finishes a
 * target; every other press does nothing at all. Nothing is stored: the attempt lives in memory and
 * ends with the screen. Main thread only.
 */
class SectionChallenge(private val scope: CoroutineScope, private val host: Host) {

	/** What the challenge asks of the play screen. */
	interface Host {
		/** The listed section of the open pack, or null when the pack has none or it was changed. */
		suspend fun findSection(): FoundSection?

		/** Waits for the pack's sounds to finish loading, then says whether the section's can be played. */
		suspend fun prepare(found: FoundSection): Preparation

		/** Identifies the audio output while it is open; another value or null means it was lost. */
		fun outputToken(): Int?

		/** Stops every sound, light, hold and automatic play of the screen. */
		fun silence()

		/** Takes the screen over from free play: the section's chain is shown. */
		fun enter(found: FoundSection)

		/** Gives the screen back to free play as it was, with automatic play stopped. False when the pack is gone. */
		suspend fun leave(): Boolean

		/** Free play is on the screen again. */
		fun left()

		/** Fingers already down press nothing until they lift. */
		fun dropTouches()

		/** Plays [target]'s own sound and lights; true when the output accepted the sound. */
		fun play(target: SectionTarget): Boolean

		/** The press that played (x, y) let go. */
		fun release(x: Int, y: Int)

		/** Asks for the audio output before a start or a resume; false when the system refused it. */
		fun requestOutput(): Boolean

		fun closeScreen()
	}

	enum class Preparation { READY, NO_SECTION, DAMAGED, FAILED }

	enum class Phase {
		/** Free play; nothing of the challenge is on the screen. */
		OFF,
		SELECT,
		PREPARING,
		READY,
		RUNNING,
		PAUSED,

		/** Asked to change chains, which only free play does. */
		LEAVE_FOR_CHAIN,

		/** The output or the section was lost after the start. */
		LOST,

		/** The output did not accept a target's sound. */
		SOUND_UNCONFIRMED,
		FAILED,
		DAMAGED,
		NO_SECTION,
		COMPLETED,
		RETRY,

		/** The pack to return to is no longer on the device. */
		PACK_GONE,
	}

	private enum class Press { TARGET, IGNORED }

	var phase by mutableStateOf(Phase.OFF)
		private set

	/** Whether the pack has a section to offer; decided once the pack is open. */
	var offered by mutableStateOf<FoundSection?>(null)
		private set
	var completed by mutableIntStateOf(0)
		private set

	/** Preparing again after an attempt was lost: the next start is from the beginning. */
	var again by mutableStateOf(false)
		private set

	val active: Boolean get() = phase != Phase.OFF
	val total: Int get() = offered?.section?.targets?.size ?: 0

	/** The pad to press now, and the one after it when it is another pad. */
	val current: SectionTarget? get() = targets.getOrNull(completed)
	val next: SectionTarget? get() = targets.getOrNull(completed + 1)?.takeIf { it.x != current?.x || it.y != current?.y }
	val showsTargets: Boolean get() = (phase == Phase.RUNNING || phase == Phase.PAUSED) && completed < targets.size

	private val targets: List<SectionTarget> get() = offered?.section?.targets.orEmpty()
	private var token: Int? = null
	private var shown = -1
	private var work: Job? = null
	private var watch: Job? = null
	// A start or a resume waiting for the output to open.
	private var waiting: Job? = null
	private var leaving = false
	// What each input now down did when it went down, by input.
	private val presses = HashMap<Long, Pair<Press, SectionTarget?>>()

	/** The pack is open: looks for its listed section. */
	fun packOpened() {
		scope.launch { offered = host.findSection() }
	}

	fun open() {
		val found = offered ?: return
		if (active) return
		phase = Phase.SELECT
		host.enter(found)
	}

	fun prepare() {
		when (phase) {
			Phase.SELECT, Phase.RETRY -> again = false
			Phase.LOST, Phase.SOUND_UNCONFIRMED -> again = true
			Phase.FAILED, Phase.DAMAGED, Phase.PAUSED -> Unit
			else -> return
		}
		startPreparing()
	}

	/** "Start over" of a paused attempt: back to preparing, waiting for a new start. */
	fun startOver() {
		if (phase != Phase.PAUSED) return
		again = false
		startPreparing()
	}

	private fun startPreparing() {
		stopPlaying()
		completed = 0
		phase = Phase.PREPARING
		work?.cancel()
		work = scope.launch {
			val found = offered
			val result = if (found == null) Preparation.NO_SECTION else host.prepare(found)
			if (phase != Phase.PREPARING) return@launch
			phase = when (result) {
				Preparation.READY -> Phase.READY
				Preparation.NO_SECTION -> Phase.NO_SECTION
				Preparation.DAMAGED -> Phase.DAMAGED
				Preparation.FAILED -> Phase.FAILED
			}
		}
	}

	/** The person's own start. Fingers already down must lift and press again. */
	fun start() {
		if (phase != Phase.READY || waiting?.isActive == true || !host.requestOutput()) return
		waiting = scope.launch {
			val opened = awaitOutput()
			if (phase != Phase.READY) return@launch
			token = opened
			if (opened == null) {
				phase = Phase.FAILED
				return@launch
			}
			completed = 0
			run()
		}
	}

	/** Continues a paused attempt at its next target, if the output is still the one it started on. */
	fun resume() {
		if (phase != Phase.PAUSED || waiting?.isActive == true || !host.requestOutput()) return
		waiting = scope.launch {
			awaitOutput()
			if (phase != Phase.PAUSED) return@launch
			if (outputKept()) run()
		}
	}

	/**
	 * The output, once it is open. Coming back to the screen reopens it on another thread, so a start
	 * or a resume pressed right away waits for it rather than taking it for lost.
	 */
	private suspend fun awaitOutput(): Int? {
		repeat(OUTPUT_WAIT_TRIES) {
			host.outputToken()?.let { return it }
			delay(OUTPUT_WAIT_MS)
		}
		return host.outputToken()
	}

	private fun run() {
		host.dropTouches()
		presses.clear()
		shown = -1
		phase = Phase.RUNNING
		watch?.cancel()
		watch = scope.launch {
			while (true) {
				delay(OUTPUT_CHECK_MS)
				if (phase != Phase.RUNNING || !outputKept()) return@launch
			}
		}
	}

	private fun outputKept(): Boolean {
		if (host.outputToken() == token) return true
		interruptTo(Phase.LOST)
		return false
	}

	/** The screen has drawn the target after [completed] finished ones; only then may it be pressed. */
	fun targetShown(completed: Int) {
		if (phase == Phase.RUNNING && completed == this.completed) shown = completed
	}

	/**
	 * A person's input [id] went down on (x, y): a finger, or a key or a switch on the current target.
	 * Inputs are kept apart, so one that is already down can never finish a second target.
	 */
	fun press(x: Int, y: Int, id: Long) {
		if (phase != Phase.RUNNING || id in presses) return
		val target = current
		val accepts = target != null && target.x == x && target.y == y && shown == completed &&
			presses.values.none { (what, pad) -> what == Press.TARGET && pad?.x == x && pad.y == y }
		if (!accepts) {
			presses[id] = Press.IGNORED to null
			return
		}
		if (!outputKept()) return
		presses[id] = Press.TARGET to target
		if (!host.play(target)) {
			interruptTo(Phase.SOUND_UNCONFIRMED)
			return
		}
		completed++
	}

	fun release(id: Long) {
		val (what, target) = presses.remove(id) ?: return
		if (what == Press.TARGET && target != null) host.release(target.x, target.y)
		// The last target's own release belongs to the section, so the end waits for it.
		if (phase == Phase.RUNNING && completed == total && presses.values.none { it.first == Press.TARGET }) {
			watch?.cancel()
			presses.clear()
			phase = Phase.COMPLETED
		}
	}

	/** The pause button, the back button, or something that covers or takes the screen. */
	fun pause() {
		// A start or a resume still waiting for the output is dropped; the person presses it again.
		waiting?.cancel()
		if (phase == Phase.RUNNING) interruptTo(Phase.PAUSED)
	}

	/** Something other than the screen was used: a controller pad or button. */
	fun otherInput() = pause()

	fun chainRequested() {
		if (phase != Phase.RUNNING && phase != Phase.PAUSED) return
		interruptTo(Phase.LEAVE_FOR_CHAIN)
	}

	fun keepPlaying() {
		if (phase == Phase.LEAVE_FOR_CHAIN) phase = Phase.PAUSED
	}

	fun tryAgain() {
		if (phase == Phase.COMPLETED) {
			stopPlaying()
			phase = Phase.RETRY
		}
	}

	fun back() {
		when (phase) {
			Phase.OFF -> Unit
			Phase.RUNNING -> pause()
			Phase.PACK_GONE -> host.closeScreen()
			else -> leave()
		}
	}

	/** Back to free play, as it was. */
	fun leave() {
		if (!active || leaving) return
		leaving = true
		work?.cancel()
		phase = Phase.SELECT
		stopPlaying()
		completed = 0
		again = false
		work = scope.launch {
			try {
				if (host.leave()) {
					phase = Phase.OFF
					host.left()
				} else {
					phase = Phase.PACK_GONE
				}
			} finally {
				leaving = false
			}
		}
	}

	fun goToPackList() {
		if (phase == Phase.PACK_GONE) host.closeScreen()
	}

	/** Ends every hold and sound of the attempt; the last target's release does not turn it into a finish. */
	private fun interruptTo(phase: Phase) {
		// All targets are done and only the release was owed: the section is finished, whatever came up.
		val finished = completed == total && total > 0 && this.phase == Phase.RUNNING && phase != Phase.SOUND_UNCONFIRMED
		this.phase = if (finished) Phase.COMPLETED else phase
		stopPlaying()
	}

	private fun stopPlaying() {
		waiting?.cancel()
		watch?.cancel()
		presses.clear()
		shown = -1
		host.dropTouches()
		host.silence()
	}

	companion object {
		const val OUTPUT_CHECK_MS = 500L
		const val OUTPUT_WAIT_MS = 100L
		const val OUTPUT_WAIT_TRIES = 50

		/** Input ids of a key and of a switch or screen reader on the current target; finger ids are never negative. */
		const val KEY_INPUT = -1L
		const val SWITCH_INPUT = -2L
	}
}
