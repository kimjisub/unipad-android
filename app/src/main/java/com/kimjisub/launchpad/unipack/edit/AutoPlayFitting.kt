package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.tool.SoundDurationReader
import com.kimjisub.launchpad.tool.UniPackAutoMapper
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound

/** A fitting of the auto play that has not been saved: the waits it replaced, by step id. */
class AutoPlayFit(val before: AutoPlayDocument, val after: AutoPlayDocument, val oldGaps: Map<Int, Long>)

/**
 * Fits [document]'s waits to the lengths of its sounds, as [UniPackAutoMapper] does for the play screen,
 * and gives the result as an edit of the document: every press comes when the mapper's would, and the
 * lines the mapper drops stay.
 */
internal suspend fun fitAutoPlay(
	document: AutoPlayDocument,
	reading: DraftReading,
	openDurationReader: () -> SoundDurationReader,
	listener: UniPackAutoMapper.Listener,
	awaitScreenVisible: suspend () -> Unit,
): AutoPlayFit {
	val autoPlay = reading.autoPlay ?: AutoPlayReading(emptyList(), emptyList())
	val fitted = UniPackAutoMapper.fit(
		autoPlay.elements,
		{ on ->
			reading.soundAt(PadPlace(on.currChain, on.x, on.y), on.num)?.let { sound ->
				sound.file?.let { Sound(it, sound.mapped.loop, sound.mapped.wormhole) }
			}
		},
		openDurationReader, listener, awaitScreenVisible,
	)
	// The waits before each press of the result; the presses are the document's own, in its order.
	val before = ArrayList<Long>()
	var waits = 0L
	for (element in fitted) when (element) {
		is AutoPlay.Element.Delay -> waits += element.delay
		is AutoPlay.Element.On -> {
			before.add(waits)
			waits = 0
		}
		else -> {}
	}
	val steps = autoPlay.steps
	val gaps = steps.dropLast(1).withIndex().associate { (i, step) -> step.id to before[i + 1] }
	return AutoPlayFit(
		before = document,
		after = document.withGaps(gaps, lead = before.firstOrNull()),
		oldGaps = steps.mapNotNull { step -> step.gapMs?.takeIf { it != gaps[step.id] }?.let { step.id to it } }.toMap(),
	)
}
