package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.LaunchpadColor
import com.kimjisub.launchpad.unipack.PackGrid
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Editing a light changes the frame it is about and keeps every other line. */
class LedDocumentTest {
	private val grid = PackGrid(chains = 4, rows = 8, columns = 8)
	private val red = LedColor.PALETTE[5]
	private val blue = LedColor.PALETTE[45]
	private val pad = LedCell(0, 0)

	private fun led(content: String) = LedDocument.read(content.toByteArray())
	private fun LedDocument.content() = String(bytes(), Charsets.UTF_8)
	private fun LedDocument.pictures() = LedReading(this, grid).pictures.map { it.lit() }

	// Reading

	@Test
	fun everyFileIsWrittenBackAsItWasRead() {
		for (content in listOf("", "\n", "o 1 1 a 5", "o 1 1 a 5\r\nd 10\r\n", "# note\n\nx y\no 9 9 a 3\nd ten\nd 5\r\rf 1 1", "\uFEFFo 1 1 a 5\n", "d 1\nd 2\n\n")) {
			assertArrayEquals(content, content.toByteArray(), led(content).bytes())
		}
	}

	@Test
	fun framesEndAtTheirWaitAndNothingAfterTheLastWaitIsNoFrame() {
		assertEquals(listOf(10, 20), led("o 1 1 a 5\nd 10\nf 1 1\nd 20\n\n# end\n").frames.map { it.lengthMs })
		assertEquals(listOf(10, null), led("o 1 1 a 5\nd 10\nf 1 1\n").frames.map { it.lengthMs })
		assertEquals("An empty light still has a frame", listOf<Int?>(null), led("").frames.map { it.lengthMs })
		assertEquals("A negative wait takes no time", 30L, led("d 10\nd -5\nd 20\n").lengthMs)
	}

	@Test
	fun aPictureHoldsEverythingLitSoFar() {
		val light = led("o 1 1 a 5\non 2 3 FF8000 9\no mc 1 a 45\no * 32 a 45\no l a 3\nd 10\nf 1 1\noff mc 1\no 2 3 a 0\no 9 9 a 5\no mc 33 a 5\nd 10\nc 3\no l _ 00ff00\n")
		val (first, second, third) = light.pictures()
		assertEquals(
			mapOf(
				pad to red, LedCell(1, 2) to LedColor(0xFFFF8000.toInt(), 9), LedCell.round(0) to blue, LedCell.round(31) to blue,
				LedCell.LOGO to LedColor.PALETTE[3],
			),
			first,
		)
		assertEquals("a 0 is dark, and places the pack lacks do not show", setOf(LedCell.round(31), LedCell.LOGO), second.keys)
		assertEquals(0xFF00FF00.toInt(), third.getValue(LedCell.LOGO).argb)
		assertEquals(listOf(null, null, 2L), light.frames.map { it.chain })
	}

	@Test
	fun startingOverShowsWhatTheEndLeftLit() {
		val reading = LedReading(led("o 1 1 a 5\nd 10\nf 1 1\no 2 2 a 5\nd 10\n"), grid)
		assertEquals(setOf(pad), reading.pictures[0].lit().keys)
		assertEquals(setOf(pad, LedCell(1, 1)), reading.again[0].lit().keys)
	}

	// Painting

	@Test
	fun paintingWritesOneLineInTheFrame() {
		val light = led("# a\r\no 1 1 a 5\r\nd 10\r\nf 1 1\r\nd 20\r\n")
		assertEquals("# a\r\no 1 1 a 5\r\nd 10\r\nf 1 1\r\no 3 4 a 45\r\nd 20\r\n", light.paint(1, LedCell(2, 3), blue).content())
		assertEquals("A line for the pad is replaced", "# a\r\no 1 1 a 45\r\nd 10\r\nf 1 1\r\nd 20\r\n", light.paint(0, pad, blue).content())
		assertEquals("Where the frame before shows it already no line is needed", "# a\r\no 1 1 a 5\r\nd 10\r\nd 20\r\n", light.paint(1, pad, red).content())
		assertSame(light, light.paint(0, pad, red))
		assertSame(light, light.paint(1, pad, null))
		assertEquals("# a\r\nd 10\r\nf 1 1\r\nd 20\r\n", light.paint(0, pad, null).content())
	}

	@Test
	fun roundButtonsTheLogoAndTypedColoursAreWrittenAsTheFormatHasThem() {
		val typed = LedColor.of(0xF05050)
		val light = led("d 10\n").paint(0, LedCell.round(8), blue).paint(0, LedCell.LOGO, typed).paint(0, LedCell.round(31), blue)
		assertEquals("o mc 9 a 45\no l _ F05050 5\no mc 32 a 45\nd 10\n", light.content())
		assertEquals(mapOf(LedCell.round(8) to blue, LedCell.LOGO to typed, LedCell.round(31) to blue), led(light.content()).pictures()[0])
		assertEquals("d 10\n", light.paint(0, LedCell.round(8), null).paint(0, LedCell.LOGO, null).paint(0, LedCell.round(31), null).content())
	}

	@Test
	fun turningOffWhatAnEarlierFrameLitWritesAnOff() {
		val light = led("o 1 1 a 5\nd 10\nd 20\nd 30\n")
		val off = light.paint(1, pad, null)
		assertEquals("o 1 1 a 5\nd 10\nf 1 1\nd 20\nd 30\n", off.content())
		assertEquals(light.content(), off.paint(1, pad, red).content())
	}

	@Test
	fun theFirstFrameOfARepeatingLightIsTurnedOffForTheNextTimeToo() {
		val light = led("o 1 1 a 5\nd 10\no 1 1 a 45\nd 10\n")
		assertEquals("d 10\no 1 1 a 45\nd 10\n", light.paint(0, pad, null).content())
		assertEquals("f 1 1\nd 10\no 1 1 a 45\nd 10\n", light.paint(0, pad, null, repeats = true).content())
	}

	@Test
	fun paintingAndTakingItBackLeavesTheFileAsItWasEvenWithAnOpenEnd() {
		for (content in listOf("o 1 1 a 5\nd 10\nf 1 1", "o 1 1 a 5", "", "d 10", "# x\nd 5\n")) {
			val light = led(content)
			val last = light.frames.lastIndex
			val painted = light.paint(last, LedCell(4, 4), blue)
			assertFalse(painted.sameContent(light))
			assertEquals(content, painted.paint(last, LedCell(4, 4), null).content())
			assertTrue(painted.paint(last, LedCell(4, 4), null).sameContent(painted.original))
		}
	}

	/** A last frame without a wait is only its lines: it keeps one where the frame before looks the same. */
	@Test
	fun theLastFrameDoesNotVanishUnderTheBrush() {
		val light = led("o 1 1 a 5\nd 10\nf 1 1\n").paint(1, pad, red)
		assertEquals("o 1 1 a 5\nd 10\no 1 1 a 5\n", light.content())
		assertEquals(2, light.frames.size)
	}

	// Frames

	@Test
	fun aLengthChangesItsOwnWaitAndGivesTheLastFrameOne() {
		val light = led("o 1 1 a 5\n  delay\t10\nf 1 1\n")
		assertEquals("o 1 1 a 5\n  delay\t25\nf 1 1\n", light.withLength(0, 25).content())
		val timed = light.withLength(1, 40)
		assertEquals("o 1 1 a 5\n  delay\t10\nf 1 1\nd 40\n", timed.content())
		assertEquals(listOf(10, 40), timed.frames.map { it.lengthMs })
		assertEquals("The frame is still the same one", light.frames[1].id, timed.frames[1].id)
	}

	@Test
	fun anAddedFrameIsDarkAndADuplicateLooksTheSame() {
		val light = led("o 1 1 a 5\no 2 2 a 45\nd 10\nf 1 1\nd 20\n")
		val before = light.pictures()
		assertEquals(listOf(before[0], emptyMap(), before[1]), light.addFrame(0, grid).pictures())
		assertEquals(listOf(before[0], before[0], before[1]), light.duplicateFrame(0).pictures())
		assertEquals(listOf(10, 10, 20), light.duplicateFrame(0).frames.map { it.lengthMs })
		assertEquals(listOf(before[0], before[1], emptyMap()), light.addFrame(1, grid).pictures())
		val open = led("o 1 1 a 5\n").addFrame(0, grid)
		assertEquals("o 1 1 a 5\nd 100\nf 1 1\nd 100\n", open.content())
	}

	@Test
	fun aRemovedFrameTakesItsTimeAndLeavesTheOthersAsTheyLooked() {
		val light = led("o 1 1 a 5\nd 10\n# note\nf 1 1\no 2 2 a 5\nc 2\nd 20\no 2 2 a 45\nd 30\n")
		val before = light.pictures()
		assertEquals("# note\nf 1 1\no 2 2 a 5\nc 2\nd 20\no 2 2 a 45\nd 30\n", light.removeFrame(0).content())
		val middle = light.removeFrame(1)
		assertEquals("o 1 1 a 5\nd 10\n# note\nf 1 1\no 2 2 a 45\nd 30\n", middle.content())
		assertEquals(listOf(before[0], before[2]), middle.pictures())
		assertEquals(before.dropLast(1), light.removeFrame(2).pictures())
		val only = led("o 1 1 a 5\nd 10\n")
		assertSame("One frame stays", only, only.removeFrame(0))
	}

	@Test
	fun aChainMoveIsAddedChangedAndRemoved() {
		val light = led("o 1 1 a 5\nd 10\n")
		val moved = light.withChain(0, 2)
		assertEquals("o 1 1 a 5\nc 3\nd 10\n", moved.content())
		assertEquals("o 1 1 a 5\nc 1\nd 10\n", moved.withChain(0, 0).content())
		assertEquals(light.content(), moved.withChain(0, null).content())
		assertSame(moved, moved.withChain(0, 2))
	}

	/** Many random edits: each does what it says to its frame, and the others keep their looks and text. */
	@Test
	fun randomEditsKeepTheOtherFrames() {
		val random = Random(7760)
		repeat(300) { round ->
			val content = buildString {
				repeat(random.nextInt(1, 30)) {
					append(when (random.nextInt(6)) {
						0, 1 -> "o ${random.nextInt(1, 10)} ${random.nextInt(1, 4)} a ${random.nextInt(0, 128)}"
						2 -> "f ${random.nextInt(1, 10)} ${random.nextInt(1, 4)}"
						3 -> "d ${random.nextInt(0, 50)}"
						4 -> "o mc ${random.nextInt(0, 34)} ff00ff"
						else -> "# ${random.nextInt()}"
					}).append(if (random.nextInt(9) == 0) "\r\n" else "\n")
				}
			}
			var light = led(content)
			repeat(12) {
				val before = light.pictures()
				val at = random.nextInt(light.frames.size)
				val unread = light.content().lines().filter { it.startsWith("#") }
				when (random.nextInt(4)) {
					0 -> {
						val cell = LedCell(random.nextInt(8), random.nextInt(3))
						val color = LedColor.PALETTE[random.nextInt(1, 128)].takeIf { random.nextBoolean() }
						val next = light.paint(at, cell, color)
						assertEquals(color, next.pictures()[at][cell])
						assertEquals(before.take(at), next.pictures().take(at))
						assertEquals(before[at] - cell, next.pictures()[at] - cell)
						light = next
					}
					1 -> {
						light = light.addFrame(at, grid)
						assertEquals(before.take(at + 1) + listOf(emptyMap()) + before.drop(at + 1), light.pictures())
					}
					2 -> if (light.frames.size > 1) {
						light = light.removeFrame(at)
						assertEquals("round $round", before.filterIndexed { i, _ -> i != at }, light.pictures())
					}
					else -> {
						light = light.duplicateFrame(at)
						assertEquals(before.take(at + 1) + before.drop(at), light.pictures())
					}
				}
				assertEquals(unread, light.content().lines().filter { it.startsWith("#") })
				assertEquals("What is written reads the same", light.pictures(), led(light.content()).pictures())
			}
		}
	}

	// Colours

	@Test
	fun aTypedColourGetsTheNearestPaletteNumber() {
		for (velocity in listOf(5, 45, 87, 124)) assertEquals(LedColor.PALETTE[velocity], LedColor.of(LaunchpadColor.ARGB[velocity].toInt() and 0xFFFFFF).copy(argb = LedColor.PALETTE[velocity].argb))
		assertEquals(0, LedColor.of(0).velocity)
		assertNull(led("o 1 1 a 0\n").pictures()[0][pad])
	}

	/** Runs only on a machine that has the pack: `LED_SAMPLE` names a keyLED folder. */
	@Test
	fun aRealPacksLightsAreReadAndWrittenUnchanged() {
		val folder = System.getenv("LED_SAMPLE")?.let(::File) ?: return
		val files = folder.listFiles()!!.filter { it.isFile && it.extension != "exe" }
		var frames = 0
		for (file in files) {
			val light = LedDocument.read(file.readBytes())
			assertArrayEquals(file.name, file.readBytes(), light.bytes())
			frames += light.frames.size
			LedReading(light, grid).again
		}
		println("LED_SAMPLE: ${files.size} files, $frames frames")
	}
}
