package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.text.Normalizer
import kotlin.random.Random

/** Lights are saved as files whose names keep the draft's order and repeats, together with the rest of the pack. */
class PackLightsSessionTest {
	@get:Rule
	val tmp = TemporaryFolder()

	private val first = PadPlace(0, 0, 0)

	/** Each file lights pad 1 1 in its own colour, so a light can be told by it. */
	private fun pack(vararg files: String, folder: String? = "keyLED"): File {
		val root = tmp.newFolder()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=4\nbuttonY=5\nchain=3\n")
		File(root, "keySound").writeText("1 1 1 a.wav\n")
		File(root, "sounds").mkdir()
		File(root, "sounds/a.wav").writeText("sound a")
		if (folder != null) {
			File(root, folder).mkdir()
			files.forEachIndexed { i, name -> File(root, "$folder/$name").writeText(light(i + 1)) }
		}
		return root
	}

	private fun light(color: Int) = "o 1 1 a $color\nd 10\n"
	private fun new(color: Int, loop: Int = 1) = PackLight.new(LedDocument.read(light(color).toByteArray()), loop)
	private fun contents(root: File): Map<String, List<Byte>> =
		root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }
	private fun names(root: File) = File(root, "keyLED").list()!!.sorted()

	private fun PackEditSession.save(change: (PackLights) -> PackLights) = save(original.copy(lights = change(original.lights)))

	/** What the play screen reads: each light of the pad as its colour and repeats. */
	private fun played(root: File, pad: PadPlace = first): List<Pair<Int, Int>> =
		UniPackFolder(root).load().loadDetail().ledAnimationTable!![pad.chain][pad.x][pad.y].orEmpty()
			.map { (it.ledEvents.first() as LedAnimation.LedEvent.On).velocity to it.loop }

	private fun drafted(lights: PackLights, pad: PadPlace = first) =
		lights.of(pad).map { (it.read().frames.first().entries.first().event as LedAnimation.LedEvent.On).velocity to it.loop }

	// Opening

	@Test
	fun openingReadsNamesOnlyAndKeepsTheirOrder() {
		val root = pack("1 1 1 1 b", "1 1 1", "1 1 1 1 A", "1 1 1 0", "2 4 5 3 x", "keyLED.exe", "9 1 1 1", "1 1", "a b c")
		val lights = PackEditSession.open(root).original.lights
		assertEquals(listOf(1, 0, 1, 1), lights.of(first).map { it.loop })
		assertEquals(played(root), drafted(lights))
		assertEquals(listOf(3), lights.of(PadPlace(1, 3, 4)).map { it.loop })
		assertTrue(lights.of(first).all { it.document == null })
	}

	// Saving

	@Test
	fun aChangedLightIsWrittenAndEveryOtherFileStays() {
		val root = pack("1 1 1 1 a", "1 1 1 1 b", "2 1 1 1", "keyLED.exe")
		val before = contents(root)
		val session = PackEditSession.open(root)
		val saved = session.save { lights -> lights.change(first, lights.of(first)[1].id) { it.with(document = it.read().paint(0, LedCell(2, 2), LedColor.PALETTE[9])) } }
		val after = contents(root)
		assertEquals(before.keys, after.keys)
		assertEquals(setOf("keyLED/1 1 1 1 b"), after.keys.filter { after[it] != before[it] }.toSet())
		assertEquals("o 1 1 a 2\no 3 3 a 9\nd 10\n", File(root, "keyLED/1 1 1 1 b").readText())
		assertFalse(saved.changed(saved.original))
		assertSame("Nothing to write", saved, saved.save(saved.original))
	}

	@Test
	fun lightsAreAddedBetweenOthersWithoutRenamingThem() {
		val root = pack("1 1 1 1", "1 1 1 1 a", "1 1 1 1 b")
		PackEditSession.open(root).save { it.add(first, new(9), 1).add(first, new(10), 3).add(first, new(11)) }
		assertEquals(listOf(1, 9, 2, 10, 3, 11), played(root).map { it.first })
		assertTrue(names(root).containsAll(listOf("1 1 1 1", "1 1 1 1 a", "1 1 1 1 b")))
	}

	@Test
	fun removingAndChangingTheOnlyLight() {
		val root = pack("1 1 1 1", "2 1 1 1 x")
		val second = PadPlace(1, 0, 0)
		PackEditSession.open(root).save { it.remove(first, it.of(first).single().id).change(second, it.of(second).single().id) { light -> light.with(loop = 0) } }
		assertEquals(listOf("2 1 1 0"), names(root))
		assertEquals(listOf(2 to 0), played(root, second))
	}

	@Test
	fun aPackWithoutLightsGetsAFolder() {
		val root = pack(folder = null)
		val session = PackEditSession.open(root)
		val before = contents(root)
		val draft = session.original.copy(lights = session.original.lights.add(PadPlace(2, 3, 4), new(5)))
		var moves = 0
		assertThrows(PackSaveException::class.java) {
			session.save(draft, PackFilesTransaction(move = { from, to -> if (moves++ == 1) throw IOException("x") else check(from.renameTo(to)) }))
		}
		assertEquals(before, contents(root))
		assertFalse(File(root, "keyLED").exists())
		val saved = session.save(draft)
		assertEquals(listOf("3 4 5 1"), names(root))
		saved.save { it.add(first, new(6)) }
		assertEquals(listOf(6 to 1), played(root))
	}

	@Test
	fun aFolderSpelledAnotherWayIsUsedAsItIs() {
		val root = pack("1 1 1 1", folder = "KeyLed")
		PackEditSession.open(root).save { it.add(first, new(7)) }
		assertEquals(1, root.list()!!.count { it.lowercase() == "keyled" })
		assertEquals(listOf(1, 7), played(root).map { it.first })
	}

	/** Whatever order and repeats a pad's lights are given, the files read back in it. */
	@Test
	fun everyOrderAndRepeatReadsBackAsDrafted() {
		val random = Random(385)
		repeat(60) { round ->
			val root = pack("1 1 1", "1 1 1 1 A", "1 1 1 1 b", "1 1 1 2 " + Normalizer.normalize("é", Normalizer.Form.NFD), "1 1 1 0", "2 1 1 1")
			var session = PackEditSession.open(root)
			var color = 20
			repeat(6) { step ->
				var lights = session.original.lights
				repeat(random.nextInt(1, 5)) {
					val list = lights.of(first)
					lights = when (random.nextInt(4)) {
						0 -> lights.add(first, new(color++, random.nextInt(4)), random.nextInt(list.size + 1))
						1 -> if (list.isEmpty()) lights else lights.remove(first, list.random(random).id)
						2 -> if (list.isEmpty()) lights else lights.move(first, random.nextInt(list.size), random.nextInt(list.size))
						else -> if (list.isEmpty()) lights else lights.change(first, list.random(random).id) { it.with(loop = random.nextInt(12)) }
					}
				}
				val wanted = drafted(lights)
				session = session.save(session.original.copy(lights = lights))
				assertEquals("round $round step $step ${names(root)}", wanted, played(root))
				val again = PackEditSession.open(root).original.lights
				assertEquals(wanted, drafted(again))
				assertEquals(names(root).size, names(root).map(PackFileNames::folded).toSet().size)
				assertEquals(1, again.of(PadPlace(1, 0, 0)).size)
			}
		}
	}

	@Test
	fun manyLightsInAnyOrderKeepShortNames() {
		val loops = List(60) { if (it % 2 == 0) 2 else 1 } + List(30) { 0 }
		val names = LightNames(first, emptySet(), emptySet()).choose(loops, loops.map { null }, emptyList())
		assertEquals(names, names.sorted())
		assertEquals(names.size, names.toSet().size)
		assertTrue(names.toString(), names.all { it.length < 80 })
	}

	/** Files stored under another name because of their case keep their mapping. */
	@Test
	fun aliasedFilesKeepTheirPlace() {
		val root = pack("1 1 1 1 a", PackFileNames.ALIAS_PREFIX + "1")
		PackFileNames.write(File(root, "keyLED"), mapOf("1 1 1 1 a" to "1 1 1 1 a", PackFileNames.ALIAS_PREFIX + "1" to "1 1 1 1 B"))
		val session = PackEditSession.open(root)
		assertEquals(listOf(1, 2), drafted(session.original.lights).map { it.first })
		val saved = session.save { it.add(first, new(9)) }
		assertEquals(listOf(1, 2, 9), played(root).map { it.first })
		saved.save { it.move(first, 0, 2) }
		assertEquals(listOf(2, 9, 1), played(root).map { it.first })
	}

	// Undo past a save

	@Test
	fun whatASaveRemovedRenamedAndReplacedCanBeSavedBack() {
		val root = pack("1 1 1 1 a", "1 1 1 1 b", "1 1 1 1 c")
		val session = PackEditSession.open(root)
		val old = session.original
		val lights = old.lights
		val (a, b, c) = lights.of(first)
		val changed = lights.move(first, 2, 0).remove(first, a.id).change(first, b.id) { it.with(document = it.read().withLength(0, 77)) }
		val saved = session.save(old.copy(lights = changed))
		assertEquals(listOf(3, 2), played(root).map { it.first })
		assertTrue(saved.changed(old))
		val back = saved.save(old)
		assertEquals(listOf(1, 2, 3), played(root).map { it.first })
		assertEquals(light(2), String(back.original.lights.of(first)[1].bytes()))
		assertFalse(back.changed(old))
		assertEquals(c.id, back.original.lights.of(first)[2].id)
	}

	// Changes from outside

	@Test
	fun aLightChangedAddedOrRemovedOutsideIsNotOverwritten() {
		for (outside in listOf<(File) -> Unit>(
			{ File(it, "1 1 1 1").writeText("o 1 1 a 99\nd 1000\n") },
			{ File(it, "1 1 1 1 z").writeText(light(9)) },
			{ File(it, "1 1 1 1").delete() },
		)) {
			val root = pack("1 1 1 1", "2 1 1 1")
			val session = PackEditSession.open(root)
			outside(File(root, "keyLED"))
			val before = contents(root)
			val thrown = assertThrows(PackSaveException::class.java) { session.save { it.add(first, new(7)) } }
			assertEquals(PackSaveException.Reason.CHANGED_OUTSIDE, thrown.reason)
			assertEquals(before, contents(root))
			// Another pad's lights are not in the way.
			session.save { it.add(PadPlace(1, 0, 0), new(8)) }
		}
	}

	@Test
	fun aLightChangedBeforeItWasReadIsNotShownAsThePacks() {
		val root = pack("1 1 1 1")
		val session = PackEditSession.open(root)
		File(root, "keyLED/1 1 1 1").writeText("o 1 1 a 100\nd 1\n")
		assertThrows(PackSaveException::class.java) { session.original.lights.of(first).single().read() }
	}

	@Test
	fun aFolderThatAppearedOutsideIsNotMixedInto() {
		val root = pack(folder = null)
		val session = PackEditSession.open(root)
		File(root, "keyled").mkdir()
		assertEquals(PackSaveException.Reason.CHANGED_OUTSIDE, assertThrows(PackSaveException::class.java) { session.save { it.add(first, new(7)) } }.reason)
	}

	// Stops

	private fun PackEditSession.fullDraft(): PackDraft {
		val lights = original.lights
		val (a, b, c) = lights.of(first)
		return original.copy(
			info = original.info.with(InfoField.TITLE, "New"),
			lights = lights.remove(first, a.id).change(first, b.id) { it.with(document = it.read().withLength(0, 500)) }
				.change(first, c.id) { it.with(loop = 0) }.add(PadPlace(1, 1, 1), new(50)),
		)
	}

	/** Deleting, replacing, renaming and adding files, with the app closed before each move: all old, or in the end all new. */
	@Test
	fun aStopAtAnyMoveReadsAsTheWholeOldOrTheWholeNewPack() {
		class Stopped : Error()

		val template = pack("1 1 1 1 a", "1 1 1 1 b", "1 1 1 1 c", "2 1 1 1")
		val before = contents(template)
		var stopAt = 0
		var finished = false
		while (!finished) {
			val root = tmp.newFolder().also { template.copyRecursively(it, overwrite = true) }
			val session = PackEditSession.open(root)
			val draft = session.fullDraft()
			var moves = 0
			val frozen = tmp.newFolder()
			val transaction = PackFilesTransaction(move = { from, to ->
				if (moves++ == stopAt) {
					root.copyRecursively(frozen, overwrite = true)
					throw Stopped()
				}
				check(from.renameTo(to))
			})
			try {
				session.save(draft, transaction)
				finished = true
				assertEquals("New", UniPackFolder(root).load().title)
				assertEquals(listOf(2 to 1, 3 to 0), played(root))
				assertEquals(listOf(50 to 1), played(root, PadPlace(1, 1, 1)))
			} catch (_: Stopped) {
				UniPackFolder(frozen).load()
				assertEquals("stopped at move $stopAt", before, contents(frozen))
				assertFalse(File(frozen, PackFilesTransaction.WORK).exists())
				assertEquals("undone at once at move $stopAt", before, contents(root))
				// The same draft can be saved after all.
				session.save(draft)
				assertEquals(listOf(2 to 1, 3 to 0), played(root))
			}
			stopAt++
		}
		assertTrue("$stopAt moves", stopAt > 7)
	}

	/** The journal of the app before lights could be edited, which knew no deletion. */
	@Test
	fun anOlderJournalIsStillUndone() {
		val root = pack("1 1 1 1")
		val before = contents(root)
		val journal = File(root, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}").apply { mkdirs() }
		File(root, "info").copyTo(File(journal, "old-0"))
		File(root, "info").writeText("new")
		File(root, "sounds/new.wav").writeText("new")
		File(journal, "manifest").writeText("""{"format":1,"files":[{"path":"info","existed":true},{"path":"sounds/new.wav","existed":false}],"folders":[]}""")
		UniPackFolder(root).load()
		assertEquals(before, contents(root))
	}

	/** Deletions are written so that the older app's undo, which only puts copies back, restores them. */
	@Test
	fun aDeletionIsJournaledLikeAReplacement() {
		val root = pack("1 1 1 1")
		var manifest = ""
		assertThrows(IOException::class.java) {
			PackFilesTransaction().run(root, listOf(PackFilesTransaction.Change.delete("keyLED/1 1 1 1"))) {
				val journal = File(root, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}")
				manifest = File(journal, "manifest").readText()
				assertEquals(light(1), File(journal, "old-0").readText())
				assertFalse(File(root, "keyLED/1 1 1 1").exists())
				throw IOException("stop")
			}
		}
		assertEquals("""{"format":1,"files":[{"path":"keyLED/1 1 1 1","existed":true,"deleted":true}],"folders":[]}""", manifest)
		assertEquals(light(1), File(root, "keyLED/1 1 1 1").readText())
	}

	@Test
	fun aLightThatReadsBackWrongIsUndone() {
		val root = pack("1 1 1 1", "1 1 1 1 b")
		val before = contents(root)
		val session = PackEditSession.open(root)
		val lossy = PackFilesTransaction(move = { from, to ->
			if (to.name == "1 1 1 1 c") from.writeText("")
			check(from.renameTo(to))
		})
		val draft = session.original.copy(lights = session.original.lights.add(first, new(9)))
		assertEquals(PackSaveException.Reason.FAILED, assertThrows(PackSaveException::class.java) { session.save(draft, lossy) }.reason)
		assertEquals(before, contents(root))
		session.save(draft)
		assertEquals(listOf(1, 2, 9), played(root).map { it.first })
	}

	/** Runs only on a machine that has the pack: `LED_SAMPLE` names its keyLED folder. */
	@Test
	fun aRealPackKeepsEveryFileButTheOneThatChanged() {
		val sample = System.getenv("LED_SAMPLE")?.let { File(it).parentFile } ?: return
		val root = tmp.newFolder().also { sample.copyRecursively(it, overwrite = true) }
		val before = contents(root)
		val session = PackEditSession.open(root)
		val lights = session.original.lights
		println("LED_SAMPLE: ${lights.byPad.values.sumOf { it.size }} lights on ${lights.byPad.size} pads")
		lights.byPad.values.flatten().forEach { it.read() }
		val pad = lights.byPad.keys.first()
		val light = lights.of(pad).first()
		session.save { it.change(pad, light.id) { old -> old.with(document = old.read().paint(0, LedCell.LOGO, LedColor.PALETTE[5])) } }
		val after = contents(root)
		assertEquals(before.keys, after.keys)
		assertEquals(1, after.keys.count { after[it] != before[it] })
	}
}
