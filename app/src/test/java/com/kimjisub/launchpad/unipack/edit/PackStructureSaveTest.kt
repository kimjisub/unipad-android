package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.UniPackFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.text.Normalizer

/** Saving another pack size and changed sound files: whole or not at all, and read back as the draft says. */
class PackStructureSaveTest {
	@get:Rule
	val tmp = TemporaryFolder()

	private val info = "title=Test\nproducerName=Tester\nbuttonX=4\nbuttonY=5\nchain=3\nlandscape=true\n"
	private val keySound = "1 1 1 a.wav\n1 1 1 kit/b.wav 0 2\n2 4 5 A.WAV\n3 1 1 kit\\b.wav\n9 9 9 a.wav\n"

	private fun pack(keySound: String = this.keySound, autoPlay: String? = "t 1 1\nd 200\nt 1 1\nd 300\nc 3\nt 1 1\n"): File {
		val root = tmp.newFolder()
		File(root, "info").writeText(info)
		File(root, "keySound").writeText(keySound)
		File(root, "sounds/kit").mkdirs()
		File(root, "sounds/a.wav").writeText("sound a")
		File(root, "sounds/kit/b.wav").writeText("sound bb")
		File(root, "sounds/not used.wav").writeText("spare")
		File(root, "keyLED").mkdir()
		for (name in listOf("1 1 1 1", "1 1 1 1 b", "3 4 5 1", "9 1 1 1", "note")) File(root, "keyLED/$name").writeText("o 1 1 a 5\n")
		if (autoPlay != null) File(root, "autoPlay").writeText(autoPlay)
		return root
	}

	private fun open(root: File) = PackEditSession.open(root, tmp.newFolder())
	private fun contents(root: File): Map<String, String> = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readText() }
	private fun read(root: File) = UniPackFolder(root).load().loadDetail()
	private fun newFile(content: String) = tmp.newFile().apply { writeText(content) }
	private fun PackDraft.sound(name: String) = sounds.find(name)!!
	private fun PackDraft.rename(name: String, base: String) = sound(name).let { withSound(it, sounds.renamed(it, base)!!) }

	// Size

	@Test
	fun aSmallerPackIsSavedAndTheOldSizeBringsEverythingBack() {
		val root = pack()
		val before = contents(root)
		val session = open(root)
		val small = PackGrid(chains = 1, rows = 2, columns = 2)
		assertEquals(OutsideGrid(sounds = 2, presses = 1, lights = 1), DraftReading(session.original).outside(small, session.original.lights.pads))
		val draft = session.original.withGrid(small)
		assertTrue(session.changed(draft))
		val saved = session.save(draft)
		assertEquals(small, saved.grid)
		read(root).let { pack ->
			assertEquals(listOf(1, 2, 2), listOf(pack.chain, pack.buttonX, pack.buttonY))
			assertEquals("A sound's move to a chain that is gone goes to the last one", 0, pack.soundGet(0, 0, 0, 1)!!.wormhole)
			assertEquals(DraftReading(draft).autoPlay!!.elements.size, pack.autoPlayTable!!.elements.size)
		}
		assertEquals("Only the size is written", before - "info", contents(root) - "info")
		assertEquals(info.replace("X=4", "X=2").replace("Y=5", "Y=2").replace("chain=3", "chain=1"), File(root, "info").readText())
		saved.save(saved.original.withGrid(PackGrid(3, 4, 5)))
		assertEquals(before, contents(root))
	}

	@Test
	fun aLargerPackTakesSoundsAndStepsOnItsNewPads() {
		val root = pack()
		val session = open(root)
		val grid = PackGrid(chains = 24, rows = 64, columns = 64)
		val large = session.original.withGrid(grid)
		assertEquals("A line for a pad the pack lacked comes to life", listOf("a.wav"), large.keySound.soundsOf(PadPlace(8, 8, 8)).map { it.name })
		val pad = PadPlace(23, 63, 63)
		val step = DraftReading(large.copy(keySound = large.keySound.add(pad, listOf("a.wav")))).changeSteps { it.withStep(null, after = true, pad).let { (next, id) -> next to mapOf(id to 23) } }
		session.save(step.draft)
		assertEquals("a.wav", read(root).soundGet(23, 63, 63)!!.file.name)
	}

	@Test
	fun thePadShapeIsSaved() {
		val root = pack()
		val session = open(root)
		val saved = session.save(session.original.copy(info = session.original.info.withSquareButton(false)))
		assertFalse(read(root).squareButton)
		saved.save(saved.original.copy(info = saved.original.info.withSquareButton(true)))
		assertTrue(read(root).squareButton)
	}

	// Sound files

	@Test
	fun aRenamedSoundKeepsItsPadsHoweverTheySpellIt() {
		val root = pack()
		val session = open(root)
		val draft = session.original.rename("a.wav", "kick").rename("kit/b.wav", "snare 1")
		val saved = session.save(draft)
		assertEquals("1 1 1 kick.wav\n1 1 1 kit/snare_1.wav 0 2\n2 4 5 kick.wav\n3 1 1 kit/snare_1.wav\n9 9 9 kick.wav\n", File(root, "keySound").readText())
		assertEquals(setOf("sounds/kick.wav", "sounds/kit/snare_1.wav", "sounds/not used.wav"), contents(root).keys.filterTo(HashSet()) { it.startsWith("sounds/") })
		assertEquals("sound bb", read(root).soundGet(2, 0, 0)!!.file.readText())
		assertEquals(listOf("kick.wav", "kit/snare_1.wav", "not used.wav"), saved.sounds.files.map { it.name })
	}

	@Test
	fun namesThatAreTakenOrEmptyAreRefusedAndOnesOwnIsNot() {
		val root = pack()
		File(root, "sounds/caf\u00e9.wav").writeText("c")
		val sounds = open(root).sounds
		val a = sounds.find("a.wav")!!
		for (taken in listOf("CAF\u00c9", "cafe\u0301", "", "...", "\u200B")) assertNull(taken, sounds.renamed(a, taken))
		assertNull("A folder has the name", sounds.renamed(sounds.plus(mapOf("x" to newFile("x"))).find("x")!!, "KIT"))
		assertSame(a.content, sounds.renamed(a, "a")!!.content)
		assertEquals("A.wav", sounds.renamed(a, "A")!!.name)
		assertEquals("b.wav", sounds.renamed(a, "b")!!.name)
		assertEquals("A sound stays in its folder", "kit/b_.._b.wav", sounds.renamed(sounds.find("kit/b.wav")!!, "b/../b")!!.name)
		assertEquals("a_b_c.wav", sounds.renamed(a, "a b/c")!!.name)
		assertEquals("not_used.wav", sounds.named(sounds.files.first { it.name == "not used.wav" }).name)
	}

	@Test
	fun aNameChangedOnlyInCaseOrCompositionIsSaved() {
		val root = pack(keySound = "1 1 1 a.wav\n")
		var session = open(root)
		session = session.save(session.original.rename("a.wav", "A"))
		assertTrue(File(root, "sounds").list()!!.contains("A.wav"))
		assertFalse(File(root, "sounds").list()!!.contains("a.wav"))
		assertEquals("1 1 1 A.wav\n", File(root, "keySound").readText())
		assertEquals("sound a", File(root, "sounds/A.wav").readText())
		val nfd = Normalizer.normalize("\u00e9.wav", Normalizer.Form.NFD)
		File(root, "sounds/$nfd").writeText("e")
		session = open(root)
		val sound = session.sounds.files.first { Normalizer.normalize(it.name, Normalizer.Form.NFC) == "\u00e9.wav" }
		session.save(session.original.withSound(sound, session.sounds.renamed(sound, "\u00e9")!!))
		assertEquals("e", File(root, "sounds/\u00e9.wav").readText())
	}

	@Test
	fun twoSoundsExchangeTheirNames() {
		val root = pack(keySound = "1 1 1 a.wav\n1 1 2 c.wav\n")
		File(root, "sounds/c.wav").writeText("sound c")
		val session = open(root)
		session.save(session.original.rename("a.wav", "x").rename("c.wav", "a").rename("x.wav", "c"))
		assertEquals("1 1 1 c.wav\n1 1 2 a.wav\n", File(root, "keySound").readText())
		assertEquals(listOf("sound c", "sound a"), listOf("a.wav", "c.wav").map { File(root, "sounds/$it").readText() })
	}

	@Test
	fun aReplacedSoundKeepsItsPadsAndAnotherKindOfFileItsOwnExtension() {
		val root = pack()
		val session = open(root)
		val draft = session.original.let { it.replaceSound(it.sound("a.wav"), newFile("new a"), "x y.WAV") }.let { it.replaceSound(it.sound("kit/b.wav"), newFile("new b"), "z.mp3") }
		assertEquals("1 1 1 a.wav\n1 1 1 kit/b.mp3 0 2\n2 4 5 A.WAV\n3 1 1 kit/b.mp3\n9 9 9 a.wav\n", draft.keySound.text.content())
		session.save(draft)
		assertEquals("new a", File(root, "sounds/a.wav").readText())
		assertEquals("new b", File(root, "sounds/kit/b.mp3").readText())
		assertFalse(File(root, "sounds/kit/b.wav").exists())
	}

	@Test
	fun aDeletedSoundTakesItsLinesAlongAndUnusedOnesAreKnown() {
		val root = pack()
		val session = open(root)
		assertEquals(listOf("not used.wav"), session.original.unusedSounds.map { it.name })
		assertEquals(3, session.original.uses.getValue(session.original.sound("a.wav")).size)
		val draft = session.original.withoutSounds(listOf(session.original.sound("a.wav")) + session.original.unusedSounds)
		session.save(draft)
		assertEquals("1 1 1 kit/b.wav 0 2\n3 1 1 kit\\b.wav\n", File(root, "keySound").readText())
		assertEquals(listOf("sounds/kit/b.wav"), contents(root).keys.filter { it.startsWith("sounds/") })
	}

	@Test
	fun aSoundThatNoPadPlaysAnyMoreStaysWhereItIs() {
		val root = pack()
		val session = open(root)
		val draft = session.original.copy(keySound = session.original.keySound.copyPad(PadPlace(1, 3, 4), PadPlace(0, 0, 0), move = true))
		session.save(draft)
		assertTrue(File(root, "sounds/kit/b.wav").exists())
	}

	@Test
	fun undoReachesPastSavesThatTookSoundsAway() {
		val root = pack()
		val before = contents(root)
		val first = open(root)
		val renamed = first.original.rename("a.wav", "kick")
		val replaced = renamed.replaceSound(renamed.sound("kick.wav"), newFile("other"), "k.wav")
		val removed = replaced.withoutSounds(replaced.sounds.all)
		var session = first
		val after = listOf(renamed, replaced, removed).map { draft ->
			session = session.save(draft)
			assertFalse(session.changed(draft))
			contents(root)
		}
		assertEquals("", after.last().getValue("keySound"))
		for ((draft, wanted) in listOf(replaced to after[1], first.original to before, removed to after[2], renamed to after[0], first.original to before)) {
			session = session.save(draft)
			assertEquals(wanted, contents(root))
		}
	}

	@Test
	fun soundsStoredUnderAnotherNameAreChangedToo() {
		val root = pack(keySound = "1 1 1 Kick.wav\n1 1 2 kick.wav\n")
		val sounds = File(root, "sounds")
		File(sounds, "kick.wav").writeText("lower")
		File(sounds, "${PackFileNames.ALIAS_PREFIX}1.wav").writeText("upper")
		PackFileNames.write(sounds, mapOf("kick.wav" to "kick.wav", "${PackFileNames.ALIAS_PREFIX}1.wav" to "Kick.wav"))
		val session = open(root)
		assertNull(session.sounds.renamed(session.sounds.find("kick.wav")!!, "KICK"))
		session.save(session.original.rename("Kick.wav", "snare"))
		assertEquals("1 1 1 snare.wav\n1 1 2 kick.wav\n", File(root, "keySound").readText())
		read(root).let { assertEquals(listOf("upper", "lower"), listOf(0, 1).map { y -> it.soundGet(0, 0, y)!!.file.readText() }) }
	}

	// Changed elsewhere

	@Test
	fun soundFilesChangedElsewhereAreNotTouched() {
		val changes = mapOf<String, (File) -> Unit>(
			"changed" to { File(it, "sounds/a.wav").writeText("longer than before") },
			"gone" to { File(it, "sounds/a.wav").delete() },
			"in the way" to { File(it, "sounds/KICK.wav").writeText("someone's") },
		)
		for ((what, change) in changes) {
			val root = pack()
			val session = open(root)
			val draft = session.original.rename("a.wav", "kick")
			change(root)
			val before = contents(root)
			val thrown = assertThrows(PackSaveException::class.java) { session.save(draft) }
			assertEquals(what, PackSaveException.Reason.CHANGED_OUTSIDE, thrown.reason)
			assertEquals(what, before, contents(root))
		}
	}

	// Auto play

	@Test
	fun aDeletedAutoPlayIsKeptAsTheEarlierOne() {
		val root = pack()
		val old = File(root, "autoPlay").readText()
		val session = open(root)
		val saved = session.save(session.original.copy(autoPlay = null))
		assertFalse(File(root, "autoPlay").exists())
		assertFalse(UniPackFolder(root).load().autoPlayExist)
		assertTrue(saved.hasPreviousAutoPlay)
		val back = saved.save(saved.original.copy(autoPlay = saved.previousAutoPlay()))
		assertEquals(old, File(root, "autoPlay").readText())
		assertNotNull(back.original.autoPlay)
	}

	// Stopping

	/** Changes the size, renames, replaces, deletes and adds sounds, changes case, and deletes the auto play. */
	private fun fullDraft(session: PackEditSession): PackDraft {
		val pad = PadPlace(1, 0, 0)
		return session.original.copy(autoPlay = null).withGrid(PackGrid(2, 4, 4))
			.rename("a.wav", "A").rename("c.wav", "kit")
			.let { it.replaceSound(it.sound("kit/b.wav"), newFile("new b"), "b.ogg") }
			.let { it.replaceSound(it.sound("d.wav"), newFile("new d"), "d.wav") }
			.let { it.withoutSounds(it.unusedSounds) }
			.let { it.copy(keySound = it.keySound.add(pad, listOf("n.wav")), sounds = it.sounds.plus(mapOf("n.wav" to newFile("n")))) }
	}

	private class Stopped : Error()

	@Test
	fun aStopAtAnyMoveReadsAsTheWholeOldOrTheWholeNewPack() {
		val template = pack(keySound + "1 2 2 c.wav\n1 2 3 d.wav\n")
		File(template, "sounds/c.wav").writeText("sound c")
		File(template, "sounds/d.wav").writeText("sound d")
		val before = contents(template)
		var stopAt = 0
		var after: Map<String, String>? = null
		while (after == null) {
			val root = tmp.newFolder().also { template.copyRecursively(it, overwrite = true) }
			val frozen = tmp.newFolder()
			var moves = 0
			val session = open(root)
			val draft = fullDraft(session)
			try {
				session.save(draft, PackFilesTransaction(move = { from, to ->
					if (moves++ == stopAt) {
						root.copyRecursively(frozen, overwrite = true)
						throw Stopped()
					}
					check(from.renameTo(to))
				}))
				after = contents(root)
			} catch (_: Stopped) {
				assertEquals("undone at once at move $stopAt", before, contents(root))
				stopWhileUndoing(frozen, before, "move $stopAt")
				stopAt++
			}
		}
		assertEquals(
			setOf("info", "keySound", "autoPlay_previous", "sounds/A.wav", "sounds/kit.wav", "sounds/kit/b.ogg", "sounds/d.wav", "sounds/n.wav"),
			after.keys.filterTo(HashSet()) { !it.startsWith("keyLED/") },
		)
		// The journal, five deleted files, eight written ones and the closing move.
		assertEquals(15, stopAt)
	}

	/** Undoes the interrupted save in [pack] after any number of its steps had already been undone once. */
	private fun stopWhileUndoing(pack: File, before: Map<String, String>, what: String) {
		val journal = File(pack, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}")
		val olds = journal.listFiles().orEmpty().map { it.name }.filter { it.startsWith("old-") }.sortedBy { it.removePrefix("old-").toInt() }
		for (undone in 0..olds.size) {
			val copy = tmp.newFolder().also { pack.copyRecursively(it, overwrite = true) }
			if (undone > 0) {
				val there = File(copy, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}")
				// What undoing does up to that point: the new files go, then the originals come back in order.
				val saved = tmp.newFolder().also { there.copyRecursively(it, overwrite = true) }
				PackFilesTransaction.recover(copy)
				there.mkdirs()
				saved.copyRecursively(there, overwrite = true)
				olds.take(undone).forEach { File(there, it).delete() }
				if (undone < olds.size) continueFrom(copy, there, olds.drop(undone))
			}
			UniPackFolder(copy).load()
			assertEquals("$what, $undone undone", before, contents(copy))
			assertFalse(File(copy, PackFilesTransaction.WORK).exists())
		}
	}

	/** The originals not yet back are still away. */
	private fun continueFrom(copy: File, journal: File, left: List<String>) {
		val paths = Regex("\"path\":\"([^\"]*)\"").findAll(File(journal, "manifest").readText()).map { it.groupValues[1] }.toList()
		for (old in left) File(copy, paths[old.removePrefix("old-").toInt()]).delete()
	}

	@Test
	fun aJournalFromBeforeFilesCouldBeDeletedIsStillUndone() {
		val root = pack()
		val before = contents(root)
		val journal = File(root, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}").apply { mkdirs() }
		File(journal, "manifest").writeText("""{"format":1,"files":[{"path":"info","existed":true},{"path":"sounds/new.wav","existed":false}],"folders":[]}""")
		File(journal, "old-0").writeText(info)
		File(root, "info").writeText("title=half\n")
		File(root, "sounds/new.wav").writeText("half")
		assertFalse(UniPackFolder(root).load().criticalError)
		assertEquals(before, contents(root))
	}

	@Test
	fun aDeletedFileIsWrittenInTheJournalAsAgreed() {
		val root = pack()
		var manifest = ""
		assertThrows(IOException::class.java) {
			PackFilesTransaction().run(root, listOf(PackFilesTransaction.Change.delete("sounds/a.wav"), PackFilesTransaction.Change.delete("sounds/none.wav"))) {
				manifest = File(root, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}/manifest").readText()
				assertFalse(File(root, "sounds/a.wav").exists())
				throw IOException("stop")
			}
		}
		assertEquals("""{"format":1,"files":[{"path":"sounds/a.wav","existed":true,"deleted":true},{"path":"sounds/none.wav","existed":false,"deleted":true}],"folders":[]}""", manifest)
		assertEquals("sound a", File(root, "sounds/a.wav").readText())
	}

	@Test
	fun runningOutOfSpaceForTheKeptSoundsChangesNothing() {
		val root = pack()
		val before = contents(root)
		// The place the leaving sounds are kept in cannot be written.
		val session = PackEditSession.open(root, File(newFile("no folder"), "x"))
		val draft = session.original.rename("a.wav", "kick")
		assertThrows(PackSaveException::class.java) { session.save(draft) }
		assertEquals(before, contents(root))
		assertEquals("sound a", draft.sound("kick.wav").file.readText())
	}
}
