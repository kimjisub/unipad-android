package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import kotlin.math.roundToInt

/**
 * Rewrites a pack's autoPlay so each wait matches the length of the sound pressed before it.
 *
 * [run] belongs to its caller's scope: cancelling it (the play screen is left) stops it before the
 * file is written, and the file is only ever swapped whole (see [AutoPlayFileReplacer]).
 */
class UniPackAutoMapper(
	private val unipack: UniPackFolder,
	private val openDurationReader: () -> SoundDurationReader = ::AudioTrackDurationReader,
	private val replacer: AutoPlayFileReplacer = AutoPlayFileReplacer(),
) {
	interface Listener {
		fun onGetWorkSize(size: Int)
		fun onProgress(progress: Int)
	}

	/** Calls [listener] in the caller's context; throws when the pack cannot be read or written. */
	suspend fun run(
		listener: Listener,
		awaitScreenVisible: suspend () -> Unit = {},
		validate: () -> Unit = {},
	) {
		val autoPlayFile = unipack.autoPlayFile ?: throw FileNotFoundException("autoPlay")
		val autoPlay = unipack.autoPlayTable ?: throw IllegalStateException("autoPlay is not loaded")
		val result = fit(autoPlay.elements, { unipack.soundGet(it.currChain, it.x, it.y, it.num) }, openDurationReader, listener, awaitScreenVisible)

		val content = render(result)
		// withContext checks for cancellation before writing; the replacement itself is not interrupted.
		withContext(Dispatchers.IO) { replacer.replace(autoPlayFile, content, validate) }
	}

	companion object {
		private const val FIRST_DELAY_MS = 1000
		private const val AUTOMAPPING_DELAY_OFFSET_MS = 0

		/**
		 * The presses and chain changes of [autoPlay] with each wait fitted to the sound pressed before it,
		 * as [soundOf] gives it. Writes nothing.
		 */
		internal suspend fun fit(
			autoPlay: List<AutoPlay.Element>,
			soundOf: (AutoPlay.Element.On) -> Sound?,
			openDurationReader: () -> SoundDurationReader,
			listener: Listener,
			awaitScreenVisible: suspend () -> Unit,
		): List<AutoPlay.Element> {
			val elements = mergeDelays(autoPlay)
			listener.onGetWorkSize(elements.size)

			val result = ArrayList<AutoPlay.Element>()
			openDurationReader().use { reader ->
				// Each media read takes tens of milliseconds and packs press the same sound many times,
				// so a file is read once; an unreadable file is not retried either.
				val durations = HashMap<File, Int?>()
				suspend fun durationOf(file: File): Int? {
					if (file in durations) return durations[file]
					// Repeated media calls prevent Android from freezing a cached process.
					// Finish the current read, then wait for the caller before starting another.
					awaitScreenVisible()
					return withContext(Dispatchers.IO) {
						reader.durationMs(file)?.takeIf { value -> value.isFinite() && value >= 0 }?.roundToInt()
					}.also { durations[file] = it }
				}

				// null: the sound's length is unknown, so the pack's own wait is kept.
				var nextDuration: Int? = FIRST_DELAY_MS
				var waitReplaced = false
				// A wormhole moves the chain 100 ms of song time after its press, also when the written
				// file is read again. Waits before a pending move keep their length, so every press stays
				// on the side of the move it was parsed on; the wait after the move is shortened by them.
				var pendingMoves = 0
				var keptSincePress = 0
				for ((i, e) in elements.withIndex()) {
					when (e) {
						is AutoPlay.Element.On -> {
							val sound = soundOf(e)
							nextDuration = sound?.file?.let { durationOf(it) }
							waitReplaced = false
							keptSincePress = 0
							if (sound != null && sound.wormhole != Sound.NO_WORMHOLE) pendingMoves++
							result.add(e)
						}
						is AutoPlay.Element.Chain -> {
							pendingMoves = if (e.scheduled) maxOf(0, pendingMoves - 1) else 0
							result.add(e)
						}
						is AutoPlay.Element.Delay -> {
							// Chain changes split the original waits, but the interval between two
							// presses must receive the previous sound's length only once. Unknown
							// lengths keep every original wait on its own side of each chain change.
							val duration = nextDuration
							if (duration == null || pendingMoves > 0) {
								result.add(e)
								keptSincePress += e.delay
							} else if (!waitReplaced) {
								val replaced = duration + AUTOMAPPING_DELAY_OFFSET_MS - keptSincePress
								if (replaced > 0 || keptSincePress == 0) result.add(AutoPlay.Element.Delay(maxOf(0, replaced)))
								waitReplaced = true
							}
						}
						is AutoPlay.Element.Off -> {}
					}
					listener.onProgress(i)
				}
			}
			return result
		}

		/** Joins waits without moving an intervening chain change ahead of its wait. */
		internal fun mergeDelays(elements: List<AutoPlay.Element>): List<AutoPlay.Element> {
			val merged = ArrayList<AutoPlay.Element>()
			var pendingDelay: Int? = 0
			var hasPress = false
			val lastPress = elements.indexOfLast { it is AutoPlay.Element.On }
			fun flushDelay() {
				pendingDelay?.let { merged.add(AutoPlay.Element.Delay(it)) }
				pendingDelay = null
			}
			for ((index, e) in elements.withIndex()) {
				when (e) {
					is AutoPlay.Element.On -> {
						flushDelay()
						hasPress = true
						merged.add(e)
					}
					is AutoPlay.Element.Chain -> {
						// Leading chain selection stays before the first one-second wait. After a
						// press, a chain following a wait must move at that wait's replacement time.
						// A wait after the final press is still discarded.
						if (hasPress && index < lastPress) flushDelay()
						merged.add(e)
					}
					is AutoPlay.Element.Delay -> pendingDelay = (pendingDelay ?: 0) + e.delay
					is AutoPlay.Element.Off -> {}
				}
			}
			return merged
		}

		internal fun render(elements: List<AutoPlay.Element>): String = buildString {
			for (e in elements) {
				when (e) {
					is AutoPlay.Element.On -> append("t ").append(e.x + 1).append(' ').append(e.y + 1).append('\n')
					// Reading `t` again schedules the sound's wormhole; only the file's own chain lines are written.
					is AutoPlay.Element.Chain -> if (!e.scheduled) append("c ").append(e.c + 1).append('\n')
					is AutoPlay.Element.Delay -> append("d ").append(e.delay).append('\n')
					is AutoPlay.Element.Off -> {}
				}
			}
		}
	}
}
