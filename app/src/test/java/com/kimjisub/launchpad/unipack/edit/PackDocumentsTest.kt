package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Editing a pack's text files changes what was edited and keeps every other character. */
class PackDocumentsTest {
	private val grid = PackGrid(chains = 6, rows = 8, columns = 8)

	private fun keySound(content: String) = KeySoundDocument(PackText.of(content), grid)
	private fun KeySoundDocument.content() = text.content()
	private fun AutoPlayDocument.content() = text.content()
	private fun autoPlay(content: String) = AutoPlayDocument.of(content, grid)
	private val stay: (PadPlace, Int) -> Int = { _, _ -> Sound.NO_WORMHOLE }
	private fun AutoPlayDocument.steps(wormholes: (PadPlace, Int) -> Int = stay) = read(wormholes).steps

	// Text

	@Test
	fun everyLineEndingAndAnOpenEndSurviveReadingAndWriting() {
		for (content in listOf("", "a", "a\n", "a\r\nb\rc\n\nd", "\n\r\n\r", " a \t\n")) {
			assertArrayEquals(content, content.toByteArray(), PackText.read(content.toByteArray()).bytes())
		}
	}

	@Test
	fun linesAreSplitAsTheReadersSplitThem() {
		val content = "a\r\nb\rc\n\nd\r"
		assertEquals(content.reader().readLines(), PackText.of(content).lines.map { it.text })
	}

	@Test
	fun oldEncodingsAreWrittenAsUtf8WithTheSameLetters() {
		val content = "title=한글 제목\r\n"
		val utf16le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + content.toByteArray(Charsets.UTF_16LE)
		val utf16be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + content.toByteArray(Charsets.UTF_16BE)
		val cp949 = content.toByteArray(charset("MS949"))
		for (bytes in listOf(utf16le, utf16be, cp949)) assertEquals(content, String(PackText.read(bytes).bytes(), Charsets.UTF_8))
	}

	@Test
	fun aUtf8MarkIsKept() {
		val bytes = "\uFEFFtitle=a\n".toByteArray()
		assertArrayEquals(bytes, PackText.read(bytes).bytes())
		assertEquals("a", InfoDocument(PackText.read(bytes))[InfoField.TITLE])
	}

	// Info

	@Test
	fun changingAValueKeepsSpacingUnknownKeysAndTextLines() {
		val info = InfoDocument(PackText.of("  title =  Old  \r\n# note\r\nmyKey=1\r\nproducerName=Me\r\nbuttonX=8"))
		val changed = info.with(InfoField.TITLE, "New=1").with(InfoField.PRODUCER, " You ")
		assertEquals("  title =  New=1  \r\n# note\r\nmyKey=1\r\nproducerName=You\r\nbuttonX=8", changed.text.content())
	}

	@Test
	fun theLastOfRepeatedKeysIsTheOneReadAndChanged() {
		val info = InfoDocument(PackText.of("title=first\ntitle=second\n"))
		assertEquals("second", info[InfoField.TITLE])
		assertEquals("title=first\ntitle=new\n", info.with(InfoField.TITLE, "new").text.content())
	}

	@Test
	fun aMissingKeyIsAddedOnItsOwnLineAndAnEmptyOneAddsNothing() {
		val info = InfoDocument(PackText.of("title=a\r\nchain=1"))
		assertEquals("title=a\r\nchain=1\r\nwebsite=unipad.io", info.with(InfoField.WEBSITE, "unipad.io").text.content())
		assertEquals("title=a\r\nchain=1", info.with(InfoField.WEBSITE, " ").text.content())
		assertEquals("website=", InfoDocument(PackText.of("website=x.io")).with(InfoField.WEBSITE, "").text.content())
	}

	@Test
	fun aValueNeverBreaksIntoLines() {
		assertEquals("title=a b\n", InfoDocument(PackText.of("title=x\n")).with(InfoField.TITLE, "a\r\nb\n").text.content())
	}

	@Test
	fun websitesTheAppCannotOpenAreRefused() {
		for (good in listOf("", " ", "unipad.io", "https://unipad.io/a?b=c")) assertTrue(good, InfoDocument.websiteAccepted(good))
		for (bad in listOf("javascript:alert(1)", "/path", "a b c")) assertFalse(bad, InfoDocument.websiteAccepted(bad))
	}

	// keySound

	@Test
	fun loopAndWormholeAreReadZeroBasedAndWrittenOneBased() {
		val doc = keySound("1 1 1 a.wav 0 3\n1 1 1 b.wav\n")
		val (a, b) = doc.soundsOf(PadPlace(0, 0, 0))
		assertEquals(listOf(-1L to 2, 0L to Sound.NO_WORMHOLE), listOf(a, b).map { it.loop to it.wormhole })
		assertEquals("1 1 1 a.wav 4 3\n1 1 1 b.wav 1 6\n", doc.withLoop(a.id, 3).withWormhole(b.id, 5).content())
		assertEquals("1 1 1 a.wav 0 0\n1 1 1 b.wav\n", doc.withWormhole(a.id, Sound.NO_WORMHOLE).withWormhole(b.id, Sound.NO_WORMHOLE).content())
	}

	@Test
	fun changingOneFieldKeepsTheLinesSpacingAndExtraFields() {
		val doc = keySound(" 1\t1  1 a.wav  2 0 extra \n")
		assertEquals(" 1\t1  1 a.wav  5 0 extra \n", doc.withLoop(doc.all.single().id, 4).content())
	}

	@Test
	fun aNewSoundGoesUnderThePadsOthersAndUnreadLinesStay() {
		val doc = keySound("# kick\r\n1 1 1 a.wav\r\n9 1 1 gone.wav\r\n1 1 2 b.wav")
		assertEquals(
			"# kick\r\n1 1 1 a.wav\r\n1 1 1 c.wav\r\n1 1 1 d.wav\r\n9 1 1 gone.wav\r\n1 1 2 b.wav",
			doc.add(PadPlace(0, 0, 0), listOf("c.wav", "d.wav")).content(),
		)
		assertEquals(
			"# kick\r\n1 1 1 a.wav\r\n9 1 1 gone.wav\r\n1 1 2 b.wav\r\n2 3 4 e.wav",
			doc.add(PadPlace(1, 2, 3), listOf("e.wav")).content(),
		)
		assertEquals("1 1 1 a.wav\n", keySound("").add(PadPlace(0, 0, 0), listOf("a.wav")).content())
	}

	@Test
	fun changingTheOrderExchangesOnlyThePadsLines() {
		val doc = keySound("1 1 1 a.wav\n1 1 2 x.wav\n1 1 1 b.wav 2\n# c\n1 1 1 c.wav")
		val pad = PadPlace(0, 0, 0)
		val moved = doc.move(pad, 0, 2)
		assertEquals("1 1 1 b.wav 2\n1 1 2 x.wav\n1 1 1 c.wav\n# c\n1 1 1 a.wav", moved.content())
		assertEquals(listOf("b.wav", "c.wav", "a.wav"), moved.soundsOf(pad).map { it.name })
		assertEquals(doc.content(), moved.move(pad, 2, 0).content())
		assertEquals(doc.content(), doc.move(pad, 0, 3).content())
	}

	@Test
	fun removingASoundRemovesOnlyItsLine() {
		val doc = keySound("1 1 1 a.wav\n\n1 1 1 b.wav\n")
		assertEquals("\n1 1 1 b.wav\n", doc.remove(doc.soundsOf(PadPlace(0, 0, 0)).first().id).content())
	}

	// autoPlay

	@Test
	fun stepsCountPressesWithTheWaitUntilTheNext() {
		val steps = autoPlay("c 2\nd 500\non 1 1\nd 100\noff 1 1\nd 50\nt 2 3\nt 2 4\nd 70\n").steps()
		assertEquals(listOf(PadPlace(1, 0, 0), PadPlace(1, 1, 2), PadPlace(1, 1, 3)), steps.map { it.pad })
		assertEquals(listOf(150L, 0L, null), steps.map { it.gapMs })
	}

	@Test
	fun aChainMovedByASoundShowsInTheStepsAndIsNeverWritten() {
		val doc = autoPlay("t 1 1\nd 200\nt 1 2\nd 300\nt 1 3\n")
		val wormhole: (PadPlace, Int) -> Int = { pad, _ -> if (pad == PadPlace(0, 0, 0)) 4 else Sound.NO_WORMHOLE }
		val steps = doc.steps(wormhole)
		assertEquals(listOf(0, 4, 4), steps.map { it.pad.chain })
		val changed = doc.withGaps(mapOf(steps[1].id to 900))
		assertEquals("t 1 1\nd 200\nt 1 2\nd 900\nt 1 3\n", changed.content())
		assertTrue(changed.read(wormhole).elements.any { it is AutoPlay.Element.Chain && it.scheduled })
	}

	@Test
	fun aNewWaitGoesToTheLastDelayAndKeepsReleasesAndOtherLines() {
		val doc = autoPlay("on 1 1\ndelay 100\noff 1 1\n# mid\nd  50 \nchain 2\non 1 2\n")
		val id = doc.steps().first().id
		assertEquals("on 1 1\ndelay 100\noff 1 1\n# mid\nd  400 \nchain 2\non 1 2\n", doc.withGaps(mapOf(id to 500)).content())
		assertEquals("on 1 1\ndelay 30\noff 1 1\n# mid\nd  0 \nchain 2\non 1 2\n", doc.withGaps(mapOf(id to 30)).content())
		for (ms in listOf(0L, 30L, 150L, 9999L)) assertEquals(ms, doc.withGaps(mapOf(id to ms)).steps().first().gapMs)
	}

	@Test
	fun aWaitIsAddedWhereThereWasNoneAndNegativeOnesStay() {
		val none = autoPlay("t 1 1\r\nt 1 2")
		assertEquals("t 1 1\r\nd 80\r\nt 1 2", none.withGaps(mapOf(none.steps().first().id to 80)).content())
		val negative = autoPlay("t 1 1\nd -50\nd 200\nt 1 2\n")
		val id = negative.steps().first().id
		assertEquals("t 1 1\nd -50\nd 50\nt 1 2\n", negative.withGaps(mapOf(id to 0)).content())
	}

	@Test
	fun aRemovedStepLeavesTheSongItsLength() {
		val doc = autoPlay("on 1 1\nd 100\noff 1 1\nd 50\nt 1 2\nd 70\nt 1 3\n")
		val steps = doc.steps()
		assertEquals("d 100\nd 50\nt 1 2\nd 70\nt 1 3\n", doc.removeStep(steps[0].id).content())
		assertEquals(listOf(220L, null), doc.removeStep(steps[1].id).steps().map { it.gapMs })
	}

	@Test
	fun aReleaseOfAnEarlierPressStays() {
		val doc = autoPlay("on 1 1\nd 10\non 1 1\nd 10\noff 1 1\n")
		assertEquals("on 1 1\nd 10\nd 10\noff 1 1\n", doc.removeStep(doc.steps()[1].id).content())
	}

	// Recording

	@Test
	fun aRecordingStartsAtTheFirstPressAndKeepsTimesAndHolds() {
		val recorder = AutoPlayRecorder(grid, stay)
		recorder.chain(900, 3)
		recorder.press(1000, PadPlace(3, 0, 0), held = false)
		recorder.press(1250, PadPlace(3, 1, 1), held = true)
		recorder.release(1300, 1, 1)
		recorder.chain(1400, 0)
		recorder.press(1500, PadPlace(0, 2, 2), held = false)
		assertEquals("c 4\nt 1 1\nd 250\no 2 2\nd 50\nf 2 2\nd 100\nc 1\nd 100\nt 3 3\n", recorder.finish()!!.content())
	}

	@Test
	fun anEmptyRecordingIsNothing() {
		assertNull(AutoPlayRecorder(grid, stay).apply { chain(5, 1); release(9, 0, 0) }.finish())
	}

	@Test
	fun aRecordingLeavesChainMovesOfSoundsToTheSoundsAndPlaysEveryPressOnItsChain() {
		val wormhole: (PadPlace, Int) -> Int = { pad, _ -> if (pad == PadPlace(0, 0, 0)) 4 else Sound.NO_WORMHOLE }
		val recorder = AutoPlayRecorder(grid, wormhole)
		val pressed = listOf(PadPlace(0, 0, 0), PadPlace(4, 1, 1), PadPlace(4, 2, 2))
		listOf(0L, 300L, 500L).zip(pressed).forEach { (at, pad) -> recorder.press(at, pad, held = false) }
		val doc = recorder.finish()!!
		assertEquals("c 1\nt 1 1\nd 300\nt 2 2\nd 200\nt 3 3\n", doc.content())
		assertEquals(pressed, doc.steps(wormhole).map { it.pad })
	}

	/** The screen follows a sound's chain move a little late; a press in between was heard on the old chain. */
	@Test
	fun aPressTheScreenStillHadOnTheOldChainIsRecordedThere() {
		val wormhole: (PadPlace, Int) -> Int = { pad, _ -> if (pad == PadPlace(0, 0, 0)) 4 else Sound.NO_WORMHOLE }
		val recorder = AutoPlayRecorder(grid, wormhole)
		val pressed = listOf(PadPlace(0, 0, 0), PadPlace(0, 1, 1), PadPlace(4, 2, 2))
		listOf(0L, 104L, 500L).zip(pressed).forEach { (at, pad) -> recorder.press(at, pad, held = false) }
		assertEquals(pressed, recorder.finish()!!.steps(wormhole).map { it.pad })
	}

	// History

	@Test
	fun undoAndRedoWalkTheEditsAndTypingUndoesAsOne() {
		val history = EditHistory("0")
		history.edit("1")
		history.edit("a", merge = "title")
		history.edit("ab", merge = "title")
		history.edit("abc", merge = "title")
		assertTrue(history.undo())
		assertEquals("1", history.current)
		assertTrue(history.redo())
		assertEquals("abc", history.current)
		// Typing after an undo or redo is a new step.
		history.edit("abcd", merge = "title")
		assertTrue(history.undo())
		assertEquals("abc", history.current)
		history.edit("x")
		assertFalse(history.canRedo)
		repeat(9) { history.undo() }
		assertEquals("0", history.current)
		assertFalse(history.canUndo)
	}

	@Test
	fun theHistoryForgetsTheOldestStepsFirst() {
		val history = EditHistory(0, limit = 3)
		(1..5).forEach { history.edit(it) }
		repeat(9) { history.undo() }
		assertEquals(2, history.current)
	}
}
