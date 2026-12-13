package com.kimjisub.launchpad.unipack.challenge

import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import com.kimjisub.launchpad.unipack.struct.Sound

/** One pad to press: the [num]th sound and light of pad ([x], [y]). */
data class SectionTarget(val x: Int, val y: Int, val num: Int)

/**
 * A stretch of a pack's auto play that can be played one pad at a time on one [chain].
 * [start] and [end] are the positions of its first and last press among the auto play's elements.
 */
data class Section(val chain: Int, val start: Int, val end: Int, val targets: List<SectionTarget>)

/**
 * Decides whether a stretch of auto play can be played in order, one pad at a time. Nothing is
 * shortened to make it fit: one press that needs two pads, a held loop or a chain change refuses
 * the whole stretch.
 */
object SectionInspector {
	enum class Refusal {
		/** The positions are not two presses of this pack's auto play, in order. */
		OUT_OF_RANGE,

		/** The auto play changes chain inside the stretch. */
		CHAIN_CHANGE,

		/** Two presses come closer together than [GROUP_MS], which the app shows as one chord. */
		CHORD,

		/** A wait below zero, which moves later presses over each other. */
		NEGATIVE_WAIT,

		/** A press plays nothing, so nothing could confirm it. */
		NO_SOUND,

		/** A press's sound repeats, which needs the pad held or goes on after the stretch. */
		REPEATING_SOUND,

		/** A press's sound moves to another chain. */
		SOUND_CHAIN_MOVE,

		/** A press's lights repeat until the pad is released. */
		HELD_LIGHT,

		/** A press's lights move to another chain. */
		LIGHT_CHAIN_MOVE,

		/** A repeating sound pressed earlier is still held when the stretch starts. */
		EARLIER_LOOP,
	}

	sealed interface Result {
		data class Accepted(val section: Section) : Result
		data class Refused(val reason: Refusal, val at: Int) : Result
	}

	/** Presses closer together than this are one chord, as step practice groups them. */
	const val GROUP_MS = 50L

	fun inspect(pack: UniPack, start: Int, end: Int): Result {
		val elements = pack.autoPlayTable?.elements ?: return Result.Refused(Refusal.OUT_OF_RANGE, start)
		val first = elements.getOrNull(start) as? AutoPlay.Element.On
		if (first == null || end < start || elements.getOrNull(end) !is AutoPlay.Element.On)
			return Result.Refused(Refusal.OUT_OF_RANGE, start)
		earlierLoop(pack, elements, start)?.let { return Result.Refused(Refusal.EARLIER_LOOP, it) }
		val targets = mutableListOf<SectionTarget>()
		var wait = GROUP_MS
		for (index in start..end) {
			when (val element = elements[index]) {
				is AutoPlay.Element.On -> {
					if (element.currChain != first.currChain) return Result.Refused(Refusal.CHAIN_CHANGE, index)
					if (wait < GROUP_MS) return Result.Refused(Refusal.CHORD, index)
					refusePress(pack, element)?.let { return Result.Refused(it, index) }
					targets += SectionTarget(element.x, element.y, element.num)
					wait = 0
				}
				is AutoPlay.Element.Off -> Unit
				is AutoPlay.Element.Chain -> return Result.Refused(Refusal.CHAIN_CHANGE, index)
				is AutoPlay.Element.Delay -> {
					if (element.delay < 0) return Result.Refused(Refusal.NEGATIVE_WAIT, index)
					wait += element.delay
				}
			}
		}
		return Result.Accepted(Section(first.currChain, start, end, targets))
	}

	private fun refusePress(pack: UniPack, press: AutoPlay.Element.On): Refusal? {
		val sound = pack.soundGet(press.currChain, press.x, press.y, press.num) ?: return Refusal.NO_SOUND
		if (sound.wormhole != Sound.NO_WORMHOLE) return Refusal.SOUND_CHAIN_MOVE
		if (sound.loop != 0L) return Refusal.REPEATING_SOUND
		val light = pack.lightOf(press.currChain, press.x, press.y, press.num) ?: return null
		if (light.loop == 0) return Refusal.HELD_LIGHT
		if (light.ledEvents.any { it is LedAnimation.LedEvent.Chain }) return Refusal.LIGHT_CHAIN_MOVE
		return null
	}

	/** The last press before [start] whose repeating sound no release ends. */
	private fun earlierLoop(pack: UniPack, elements: List<AutoPlay.Element>, start: Int): Int? {
		val looping = mutableMapOf<Pair<Int, Int>, Int>()
		for (index in 0 until start) {
			when (val element = elements[index]) {
				is AutoPlay.Element.On -> {
					val sound = pack.soundGet(element.currChain, element.x, element.y, element.num)
					if (sound != null && sound.loop != 0L) looping[element.x to element.y] = index
					else looping.remove(element.x to element.y)
				}
				// Only an endless loop stops when its pad is released; a counted one plays on.
				is AutoPlay.Element.Off -> looping[element.x to element.y]?.let { pressed ->
					val press = elements[pressed] as AutoPlay.Element.On
					if (pack.soundGet(press.currChain, press.x, press.y, press.num)?.loop == -1L) looping.remove(element.x to element.y)
				}
				else -> Unit
			}
		}
		return looping.values.maxOrNull()
	}
}

/** The light animation press [num] shows, by its own place in the pad's list: presses rotate the queue. */
internal fun UniPack.lightOf(chain: Int, x: Int, y: Int, num: Int): LedAnimation? {
	val lights = ledAnimationTable?.getOrNull(chain)?.getOrNull(x)?.getOrNull(y) ?: return null
	if (lights.isEmpty()) return null
	val wanted = num % lights.size
	return lights.firstOrNull { it.num == wanted }
}
