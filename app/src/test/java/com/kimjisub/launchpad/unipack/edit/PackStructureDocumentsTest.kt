package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.struct.Sound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changing the pack's size, whole pads and single auto play steps, and what that leaves as it was written. */
class PackStructureDocumentsTest {
	private val grid = PackGrid(chains = 6, rows = 8, columns = 8)
	private val stay: (PadPlace, Int) -> Int = { _, _ -> Sound.NO_WORMHOLE }

	private fun info(content: String) = InfoDocument(PackText.of(content))
	private fun keySound(content: String) = KeySoundDocument(PackText.of(content), grid)
	private fun autoPlay(content: String) = AutoPlayDocument.of(content, grid)
	private fun InfoDocument.content() = text.content()
	private fun KeySoundDocument.content() = text.content()
	private fun AutoPlayDocument.content() = text.content()
	private fun AutoPlayDocument.steps(wormholes: (PadPlace, Int) -> Int = stay) = read(wormholes).steps
	private fun AutoPlayDocument.id(step: Int) = steps()[step].id

	/** The time each step comes at. */
	private fun AutoPlayDocument.times(): List<Long> = read(stay).let { it.steps.runningFold(it.leadMs) { at, step -> at + (step.gapMs ?: 0) }.dropLast(1) }

	// Info

	@Test
	fun theSizeIsReadAsThePackReadersDoAndOnlyWhatDiffersIsWritten() {
		val info = info("title=a\r\nbuttonX = 08\r\nbuttonY=8\r\nchain=2\r\nchain=6\r\nlandscape=true")
		assertEquals(PackGrid(6, 8, 8), info.grid)
		assertSame(info, info.withGrid(PackGrid(6, 8, 8)))
		assertEquals("title=a\r\nbuttonX = 08\r\nbuttonY=5\r\nchain=2\r\nchain=4\r\nlandscape=true", info.withGrid(PackGrid(4, 8, 5)).content())
		assertEquals(0, info("buttonX=x\n").grid.rows)
	}

	@Test
	fun thePadShapeIsSquareUnlessThePackSaysOtherwise() {
		val info = info("title=a\n")
		assertTrue(info.squareButton)
		assertSame(info, info.withSquareButton(true))
		assertEquals("title=a\nsquareButton=false\n", info.withSquareButton(false).content())
		assertFalse(info("squareButton=TRUE").squareButton)
		assertEquals("squareButton=true", info("squareButton=TRUE").withSquareButton(true).content())
	}

	// keySound

	@Test
	fun soundsOutsideASmallerSizeStayWrittenAndComeBack() {
		val content = "1 1 1 a.wav 1 6\n# note\n6 8 8 b.wav\n1 8 1 c.wav\n"
		val small = keySound(content).withGrid(PackGrid(2, 4, 4))
		assertEquals(listOf("a.wav"), small.all.map { it.name })
		assertEquals("A chain that is gone is read as the last one there is", 1, small.all.single().wormhole)
		assertEquals(3, small.lines.size)
		assertEquals(content, small.content())
		assertEquals(listOf(5, Sound.NO_WORMHOLE, Sound.NO_WORMHOLE), small.withGrid(grid).lines.map { it.wormhole })
	}

	@Test
	fun aPadIsCopiedMovedAndClearedWithEverythingItsLinesSay() {
		val doc = keySound("1 1 1 a.wav 3 2\n1 2 2 x.wav\n1\t1 1  b.wav\n1 3 3 y.wav\n")
		val from = PadPlace(0, 0, 0)
		val to = PadPlace(1, 1, 1)
		assertEquals("1 1 1 a.wav 3 2\n1 2 2 x.wav\n1\t1 1  b.wav\n1 3 3 y.wav\n2 2 2 a.wav 3 2\n2\t2 2  b.wav\n", doc.copyPad(from, to, move = false).content())
		assertEquals("What the target played gives way", "1 1 1 a.wav 3 2\n1\t1 1  b.wav\n1 3 3 y.wav\n1 2 2 a.wav 3 2\n1\t2 2  b.wav\n", doc.copyPad(from, PadPlace(0, 1, 1), move = false).content())
		assertEquals("2 2 2 a.wav 3 2\n1 2 2 x.wav\n2\t2 2  b.wav\n1 3 3 y.wav\n", doc.copyPad(from, to, move = true).content())
		assertEquals("1 2 2 x.wav\n1 3 3 y.wav\n", doc.clear(from).content())
		assertSame(doc, doc.copyPad(from, from, move = true))
	}

	@Test
	fun aChainIsCopiedOverAnother() {
		val doc = keySound("1 1 1 a.wav\n2 5 5 old.wav\n1 9 1 outside.wav\n1 2 2 b.wav 0 3\n3 1 1 c.wav\n")
		assertEquals("1 1 1 a.wav\n1 9 1 outside.wav\n1 2 2 b.wav 0 3\n3 1 1 c.wav\n2 1 1 a.wav\n2 2 2 b.wav 0 3\n", doc.copyChain(0, 1).content())
		assertSame(doc, doc.copyChain(1, 1))
	}

	@Test
	fun anotherNameKeepsTheRestOfTheLine() {
		val doc = keySound("1 1 1  a.wav  2 0 extra\n9 9 9 a.wav\n")
		assertEquals("1 1 1  b.wav  2 0 extra\n9 9 9 b.wav\n", doc.withName(doc.lines.mapTo(HashSet()) { it.id }, "b.wav").content())
	}

	// Auto play: size

	@Test
	fun anAutoPlayOutsideASmallerSizeStaysWrittenAndComesBack() {
		val content = "t 1 1\nd 100\nc 6\nt 8 8\nd 100\nt 1 2\n"
		val small = autoPlay(content).withGrid(PackGrid(2, 4, 4))
		assertEquals("The player skips a chain and pads the pack lacks", listOf(PadPlace(0, 0, 0), PadPlace(0, 0, 1)), small.steps().map { it.pad })
		assertEquals(content, small.content())
		assertEquals(autoPlay(content).steps().map { it.pad }, small.withGrid(grid).steps().map { it.pad })
	}

	// Auto play: reading

	@Test
	fun holdsLeadAndChainLinesAreRead() {
		val reading = autoPlay("d 300\nc 2\no 1 1\nd 100\nt 1 2\nd 50\nf 1 1\no 1 3\nd 10\no 1 3\n").read(stay)
		assertEquals(300L, reading.leadMs)
		assertEquals(listOf(true to 150L, false to null, true to null, true to null), reading.steps.map { it.held to it.holdMs })
		assertEquals(listOf(1, null, null, null, null), reading.rows.map { (it as? ChainMove)?.chain })
	}

	// Auto play: steps

	@Test
	fun aStepIsAddedHalfwayAndEverythingElseKeepsItsTime() {
		val doc = autoPlay("t 1 1\nd 100\nf 5 5\nd 60 \nt 1 2\n")
		val (after, id) = doc.withStep(doc.id(0), after = true, PadPlace(0, 2, 2))
		assertEquals("t 1 1\nd 80\nt 3 3\nd 20\nf 5 5\nd 60 \nt 1 2\n", after.content())
		assertEquals(id, after.id(1))
		assertEquals(after.content(), doc.withStep(doc.id(1), after = false, PadPlace(0, 2, 2)).first.content())
		assertEquals(listOf(0L, 80L, 160L), after.times())
	}

	@Test
	fun aStepIsAddedAtEitherEnd() {
		val doc = autoPlay("d 100\nt 1 1\r\nd 50\nt 1 2")
		assertEquals("d 50\nt 3 3\nd 50\nt 1 1\r\nd 50\nt 1 2", doc.withStep(doc.id(0), after = false, PadPlace(0, 2, 2)).first.content())
		assertEquals("d 100\nt 1 1\r\nd 50\nt 1 2\nd 200\nt 3 3", doc.withStep(doc.id(1), after = true, PadPlace(0, 2, 2)).first.content())
		val none = autoPlay("t 1 1\nt 1 2\nd 70\n")
		assertEquals("t 3 3\nd 200\nt 1 1\nt 1 2\nd 70\n", none.withStep(none.id(0), after = false, PadPlace(0, 2, 2)).first.content())
		assertEquals("t 1 1\nt 3 3\nt 1 2\nd 70\n", none.withStep(none.id(1), after = false, PadPlace(0, 2, 2)).first.content())
		assertEquals("The wait at the end is used", "t 1 1\nt 1 2\nd 70\nt 3 3\n", none.withStep(none.id(1), after = true, PadPlace(0, 2, 2)).first.content())
	}

	@Test
	fun theFirstStepOfAnEmptyAutoPlay() {
		val (doc, id) = emptyAutoPlay(grid).withStep(null, after = true, PadPlace(2, 0, 3))
		assertEquals("c 3\nt 1 4\n", doc.withChains(mapOf(id to 2), stay).content())
	}

	@Test
	fun aStepIsHeldRetimedAndTouchedAgainWithoutLeavingPieces() {
		val doc = autoPlay("t 1 1\nd 100\nt 1 2\nd 100\ntouch 1 3\n")
		val first = doc.id(0)
		val held = doc.withHold(first, 150)
		assertEquals("o 1 1\nd 100\nt 1 2\nd 50\nf 1 1\nd 50\ntouch 1 3\n", held.content())
		assertEquals(150L, held.steps()[0].holdMs)
		assertEquals("o 1 1\nd 30\nf 1 1\nd 70\nt 1 2\nd 100\ntouch 1 3\n", held.withHold(first, 30).content())
		assertEquals(doc.content(), held.withHold(first, 30).withHold(first, null).content())
		assertEquals("t 1 1\nd 100\nt 1 2\nd 100\non 1 3\nd 40\nf 1 3\n", doc.withHold(doc.id(2), 40).content())
		assertEquals(doc.times(), held.times())
	}

	@Test
	fun aHoldEndsAtThePadsNextPress() {
		val doc = autoPlay("t 1 1\nd 100\nt 1 1\n")
		assertEquals("o 1 1\nd 100\nf 1 1\nt 1 1\n", doc.withHold(doc.id(0), 5000).content())
	}

	@Test
	fun anotherPadTakesItsReleaseAlong() {
		val doc = autoPlay("o 1 1 # x\nd 100\nf 1 1\nd 50\nt 1 2\n")
		assertEquals("o 3 4 # x\nd 100\nf 3 4\nd 50\nt 1 2\n", doc.withPad(doc.id(0), PadPlace(0, 2, 3)).content())
		assertSame(doc, doc.withPad(doc.id(0), PadPlace(0, 0, 0)))
	}

	@Test
	fun stepsExchangeTheirPlacesInTheOrderAndKeepTheirHolds() {
		val doc = autoPlay("c 1\nt 1 1\nd 100\no 1 2\nd 30\nf 1 2\nd 70\nt 1 3\n")
		val ids = doc.steps().map { it.id }
		val moved = doc.withNextFirst(ids[0])
		assertEquals("c 1\no 1 2\nd 30\nf 1 2\nd 70\nt 1 1\nd 100\nt 1 3\n", moved.content())
		assertEquals(listOf(ids[1], ids[0], ids[2]), moved.steps().map { it.id })
		assertEquals(doc.times(), moved.times())
		assertEquals(doc.content(), moved.withNextFirst(ids[1]).content())
		assertSame(doc, doc.withNextFirst(ids[2]))
	}

	// Auto play: chains

	@Test
	fun aStepOnAnotherChainLeavesTheOthersOnTheirs() {
		val doc = autoPlay("c 2\nt 1 1\nd 100\nt 1 2\nd 100\nt 1 3\n")
		val chains = doc.steps().associate { it.id to it.pad.chain }
		assertSame(doc, doc.withChains(chains, stay))
		assertEquals("c 2\nt 1 1\nd 100\nc 5\nt 1 2\nd 100\nc 2\nt 1 3\n", doc.withChains(chains + (doc.id(1) to 4), stay).content())
		assertEquals("A chain line right before it is corrected", "c 5\nt 1 1\nd 100\nc 2\nt 1 2\nd 100\nt 1 3\n", doc.withChains(chains + (doc.id(0) to 4), stay).content())
	}

	@Test
	fun removingTheStepWhoseSoundMovedTheChainKeepsTheOthersWhereTheyWere() {
		val wormhole: (PadPlace, Int) -> Int = { pad, _ -> if (pad == PadPlace(0, 0, 0)) 4 else Sound.NO_WORMHOLE }
		val doc = autoPlay("t 1 1\nd 200\nt 1 2\nd 300\nt 1 3\n")
		val chains = doc.steps(wormhole).associate { it.id to it.pad.chain }
		val removed = doc.removeStep(doc.id(0)).withChains(chains, wormhole)
		assertEquals("d 200\nc 5\nt 1 2\nd 300\nt 1 3\n", removed.content())
		// Coming before the sound's move takes effect, the next press would stay on the old chain.
		val closer = doc.withGaps(mapOf(doc.id(0) to 50)).withChains(chains, wormhole)
		assertEquals("t 1 1\nd 50\nc 5\nt 1 2\nd 300\nt 1 3\n", closer.content())
		assertEquals(listOf(0, 4, 4), closer.steps(wormhole).map { it.pad.chain })
	}

	@Test
	fun chainLinesAreAddedChangedAndRemoved() {
		val doc = autoPlay("t 1 1\nd 100\nt 1 2\nt 1 3\n")
		val added = doc.withChainMove(doc.id(1), 3)
		assertEquals("t 1 1\nd 100\nc 4\nt 1 2\nt 1 3\n", added.content())
		assertEquals(listOf(0, 3, 3), added.steps().map { it.pad.chain })
		assertEquals("The line that is there is used", "t 1 1\nd 100\nc 2\nt 1 2\nt 1 3\n", added.withChainMove(doc.id(1), 1).content())
		val move = added.read(stay).rows.filterIsInstance<ChainMove>().single()
		assertEquals("t 1 1\nd 100\nc 6\nt 1 2\nt 1 3\n", added.withChain(move.id, 5).content())
		assertEquals(doc.content(), added.withoutChain(move.id).content())
	}

	/** Every way to change a step, on every step: nobody else's chain or time moves. */
	@Test
	fun noChangeOfOneStepMovesAnother() {
		val wormhole: (PadPlace, Int) -> Int = { pad, turn -> if (pad.x == 0 && turn == 0) (pad.chain + 1) % 6 else Sound.NO_WORMHOLE }
		val doc = autoPlay("d 40\nt 1 1\nd 120\no 2 2\nd 30\nt 1 2\nd 90\nf 2 2\nt 3 3\nd 0\nc 1\nd 200\no 1 1\nd 20\nt 2 2\nd 300\nt 1 1\nf 1 1\nd 5\nt 4 4\nd 70\n")
		fun AutoPlayDocument.where() = read(wormhole).let { reading ->
			var at = reading.leadMs
			reading.steps.associate { step -> step.id to (step.pad to at).also { at += step.gapMs ?: 0 } }
		}
		val before = doc.where()
		val chains = before.mapValues { it.value.first.chain }
		val pad = PadPlace(3, 6, 6)
		for (step in doc.steps(wormhole)) {
			val changes = mutableMapOf(
				"hold" to (doc.withHold(step.id, 75) to emptySet<Int>()), "touch" to (doc.withHold(step.id, null) to emptySet()),
				"remove" to (doc.removeStep(step.id) to setOf(step.id)), "pad" to (doc.withPad(step.id, pad) to setOf(step.id)),
			)
			for (after in listOf(true, false)) doc.withStep(step.id, after, pad).let { (next, id) -> changes["add $after"] = next to setOf(id) }
			for ((what, change) in changes) {
				val (changed, own) = change
				val after = changed.withChains(chains + own.associateWith { pad.chain }, wormhole).where()
				assertEquals("$what of ${step.id}", before - own, after - own)
				if (what != "remove") for (id in own) assertEquals("$what of ${step.id}", pad, after.getValue(id).first)
			}
		}
	}
}
