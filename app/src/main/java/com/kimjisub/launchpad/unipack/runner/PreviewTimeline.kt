package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound

/**
 * The opening of a pack's auto play as sound presses and releases, timed from its first press that
 * has a sound. Song time follows [AutoPlayRunner]: an event comes at the sum of the waits above it,
 * but never before the event above it. Lights and chain lines play no part in what is heard.
 */
class PreviewTimeline private constructor(val events: List<Event>) {

	/** [pad] identifies chain, x and y together; [sound] is null for a press that plays nothing. */
	class Event(val atMs: Long, val press: Boolean, val pad: Int, val sound: Sound?)

	/** Whether anything would be heard: auto play presses at least one pad that has a sound. */
	val audible: Boolean get() = events.any { it.press && it.sound != null }

	/** Each file with the song time of its first and last press, in the order of first use. */
	val files: List<FileUse> by lazy {
		val uses = LinkedHashMap<String, FileUse>()
		for (e in events) {
			val sound = e.sound ?: continue
			val path = sound.file.absolutePath
			val use = uses[path]
			uses[path] = if (use == null) FileUse(path, sound.file, e.atMs, e.atMs) else use.copy(lastMs = e.atMs)
		}
		uses.values.toList()
	}

	data class FileUse(val path: String, val file: java.io.File, val firstMs: Long, val lastMs: Long)

	companion object {
		/**
		 * Reads [pack]'s sound table and auto play, which must be loaded, up to [limitMs] of song time
		 * after the first press with a sound.
		 */
		fun of(pack: UniPack, limitMs: Long): PreviewTimeline {
			val autoPlay = pack.autoPlayTable ?: return PreviewTimeline(emptyList())
			val events = ArrayList<Event>()
			var waits = 0L
			var songTime = 0L
			var first = -1L
			for (e in autoPlay.elements) {
				when (e) {
					is AutoPlay.Element.Delay -> {
						waits += e.delay
						songTime = maxOf(songTime, waits)
					}
					is AutoPlay.Element.On -> {
						val sound = pack.soundGet(e.currChain, e.x, e.y, e.num)
						if (sound != null && first < 0) first = songTime
						if (first >= 0) events.add(Event(songTime - first, true, padKey(e.currChain, e.x, e.y), sound))
					}
					is AutoPlay.Element.Off ->
						if (first >= 0) events.add(Event(songTime - first, false, padKey(e.currChain, e.x, e.y), null))
					is AutoPlay.Element.Chain -> {}
				}
				if (first >= 0 && songTime - first > limitMs) break
			}
			return PreviewTimeline(events.filter { it.atMs <= limitMs })
		}

		private fun padKey(chain: Int, x: Int, y: Int) = (chain shl 16) or (x shl 8) or y
	}
}
