package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.tool.AutoPlayFileReplacer
import com.kimjisub.launchpad.tool.SoundDurationReader
import com.kimjisub.launchpad.tool.UniPackAutoMapper
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** A save changes the edited files together or not at all, and the pack read back is the draft. */
class PackEditSessionTest {
	@get:Rule
	val tmp = TemporaryFolder()

	private val info = "title=Test\nproducerName=Tester\nbuttonX=4\nbuttonY=5\nchain=3\nextra=kept\n"
	private val keySound = "1 1 1 a.wav\n1 1 1 b.wav 0 2\n# note\n2 4 5 b.wav\n1 2 2 missing.wav\n"
	private val autoPlay = "t 1 1\nd 200\non 1 1\nd 300\noff 1 1\nt 4 5\n"

	private fun pack(autoPlay: String? = this.autoPlay): File {
		val root = tmp.newFolder()
		File(root, "info").writeText(info)
		File(root, "keySound").writeText(keySound)
		File(root, "sounds").mkdir()
		File(root, "sounds/a.wav").writeText("sound a")
		File(root, "sounds/b.wav").writeText("sound bb")
		File(root, "keyLED").mkdir()
		File(root, "keyLED/1 1 1 1").writeText("o 1 1 a 5\n")
		if (autoPlay != null) File(root, "autoPlay").writeText(autoPlay)
		return root
	}

	private fun newSound(content: String = "a new sound") = tmp.newFile().apply { writeText(content) }

	/** Every file of the pack with its bytes. */
	private fun contents(root: File): Map<String, List<Byte>> =
		root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }

	/** Changes all three files and adds a sound. */
	private fun PackEditSession.fullDraft(sound: File = newSound()): PackDraft {
		val keySound = original.keySound.add(PadPlace(2, 3, 4), listOf("new.wav"))
		val steps = DraftReading(original).autoPlay!!.steps
		return original.copy(
			info = original.info.with(InfoField.TITLE, "새 제목"),
			keySound = keySound.withLoop(keySound.soundsOf(PadPlace(0, 0, 0)).first().id, 2),
			autoPlay = original.autoPlay!!.withGaps(mapOf(steps[0].id to 555)),
			sounds = original.sounds.plus(mapOf("new.wav" to sound)),
		)
	}

	@Test
	fun openingAndThrowingADraftAwayLeavesEveryByte() {
		val root = pack()
		val before = contents(root)
		val session = PackEditSession.open(root)
		val draft = session.fullDraft()
		assertTrue(session.changed(draft))
		assertFalse(session.changed(session.original))
		assertEquals(before, contents(root))
	}

	@Test
	fun savingWithoutAChangeWritesNothing() {
		val root = pack()
		val before = contents(root)
		val session = PackEditSession.open(root)
		assertSame(session, session.save(session.original))
		// Edited and edited back.
		val back = session.original.copy(info = session.original.info.with(InfoField.TITLE, "x").with(InfoField.TITLE, "Test"))
		assertSame(session, session.save(back))
		assertEquals(before, contents(root))
	}

	@Test
	fun aSaveWritesEveryChangeAndNothingElse() {
		val root = pack()
		val before = contents(root)
		val session = PackEditSession.open(root)
		val saved = session.save(session.fullDraft())

		val after = contents(root)
		assertEquals(before.keys + "sounds/new.wav" + "autoPlay_previous", after.keys)
		assertEquals(before["autoPlay"], after["autoPlay_previous"])
		for (kept in listOf("sounds/a.wav", "sounds/b.wav", "keyLED/1 1 1 1")) assertEquals(before[kept], after[kept])
		assertEquals("title=새 제목\nproducerName=Tester\nbuttonX=4\nbuttonY=5\nchain=3\nextra=kept\n", File(root, "info").readText())
		assertEquals("1 1 1 a.wav 3\n1 1 1 b.wav 0 2\n# note\n2 4 5 b.wav\n1 2 2 missing.wav\n3 4 5 new.wav\n", File(root, "keySound").readText())
		assertEquals("t 1 1\nd 555\non 1 1\nd 300\noff 1 1\nt 4 5\n", File(root, "autoPlay").readText())
		assertTrue(saved.hasPreviousAutoPlay)

		val pack = UniPackFolder(root).load().loadDetail()
		assertEquals("새 제목", pack.title)
		assertEquals("new.wav", pack.soundGet(2, 3, 4)!!.file.name)
		assertEquals(2L, pack.soundGet(0, 0, 0)!!.loop)
	}

	@Test
	fun onlyTheEditedFileIsReplaced() {
		val root = pack()
		listOf("info", "keySound", "autoPlay").forEach { File(root, it).setLastModified(1_000_000_000_000) }
		val session = PackEditSession.open(root)
		session.save(session.original.copy(info = session.original.info.with(InfoField.PRODUCER, "Someone")))
		assertEquals(1_000_000_000_000, File(root, "keySound").lastModified())
		assertEquals(1_000_000_000_000, File(root, "autoPlay").lastModified())
		assertFalse(File(root, "autoPlay_previous").exists())
	}

	@Test
	fun anUntouchedOldEncodingStaysAndAnEditedOneBecomesUtf8() {
		val root = pack()
		val koreanInfo = info.replace("Tester", "만든이").toByteArray(charset("MS949"))
		val koreanKeySound = "1 1 1 소리.wav\r\n".toByteArray(charset("MS949"))
		File(root, "info").writeBytes(koreanInfo)
		File(root, "keySound").writeBytes(koreanKeySound)
		File(root, "sounds/소리.wav").writeText("k")
		val session = PackEditSession.open(root)
		session.save(session.original.copy(info = session.original.info.with(InfoField.TITLE, "제목")))
		assertArrayEquals(koreanKeySound, File(root, "keySound").readBytes())
		assertEquals(info.replace("Tester", "만든이").replace("title=Test", "title=제목"), File(root, "info").readText())

		val again = PackEditSession.open(root)
		again.save(again.original.copy(keySound = again.original.keySound.add(PadPlace(0, 0, 0), listOf("a.wav"))))
		assertEquals("1 1 1 소리.wav\r\n1 1 1 a.wav\r\n", File(root, "keySound").readText())
	}

	@Test
	fun aUtf16PackCanBeSaved() {
		val root = pack()
		File(root, "info").writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + info.toByteArray(Charsets.UTF_16LE))
		val session = PackEditSession.open(root)
		session.save(session.original.copy(info = session.original.info.with(InfoField.TITLE, "é")))
		assertEquals(info.replace("title=Test", "title=é"), File(root, "info").readText())
	}

	/** Every point where the app can be closed: opening the pack again reads all old or all new. */
	@Test
	fun aStopAtAnyMoveReadsAsTheWholeOldOrTheWholeNewPack() {
		class Stopped : Error()

		val template = pack()
		val before = contents(template)
		var stopAt = 0
		var finished = false
		while (!finished) {
			val root = tmp.newFolder().also { template.copyRecursively(it, overwrite = true) }
			val session = PackEditSession.open(root)
			val draft = session.fullDraft()
			var moves = 0
			// A stop leaves the files as they are at that moment: copy them away before anything is undone.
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
			} catch (_: Stopped) {
				UniPackFolder(frozen).load()
				assertEquals("stopped at move $stopAt", before, contents(frozen))
				assertFalse(File(frozen, PackFilesTransaction.WORK).exists())
				assertEquals("undone at once at move $stopAt", before, contents(root))
			}
			stopAt++
		}
		// The journal, four files, the added sound and the closing move were each stopped at.
		assertEquals(7, stopAt - 1)
	}

	@Test
	fun aStopWhileUndoingContinuesTheNextTime() {
		val root = pack()
		val before = contents(root)
		val session = PackEditSession.open(root)
		var moves = 0
		val frozen = tmp.newFolder()
		assertThrows(PackSaveException::class.java) {
			session.save(session.fullDraft(), PackFilesTransaction(move = { from, to ->
				if (moves++ == 4) {
					root.copyRecursively(frozen, overwrite = true)
					throw IOException("stopped")
				}
				check(from.renameTo(to))
			}))
		}
		// Undoing got as far as the first file.
		val journal = File(frozen, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}")
		check(File(journal, "old-0").renameTo(File(frozen, "info")))
		PackFilesTransaction.recover(frozen)
		assertEquals(before, contents(frozen))
	}

	@Test
	fun aStopAfterTheSaveWasClosedKeepsTheNewPack() {
		val root = pack()
		val session = PackEditSession.open(root)
		session.save(session.fullDraft())
		val after = contents(root)
		File(root, "${PackFilesTransaction.WORK}/committed").mkdirs()
		File(root, "${PackFilesTransaction.WORK}/committed/old-0").writeText(info)
		UniPackFolder(root).load()
		assertEquals(after, contents(root))
	}

	@Test
	fun aSaveThatReadsBackWrongIsUndone() {
		val root = pack()
		val before = contents(root)
		val session = PackEditSession.open(root)
		// The disk loses the end of the new keySound.
		val lossy = PackFilesTransaction(move = { from, to ->
			if (to.name == "keySound") from.writeText("1 1 1 a.wav\n")
			check(from.renameTo(to))
		})
		val thrown = assertThrows(PackSaveException::class.java) { session.save(session.fullDraft(), lossy) }
		assertEquals(PackSaveException.Reason.FAILED, thrown.reason)
		assertEquals(before, contents(root))
		// The draft can be saved again.
		session.save(session.fullDraft())
	}

	@Test
	fun runningOutOfSpaceIsNamedAndUndone() {
		val root = pack()
		val before = contents(root)
		val session = PackEditSession.open(root)
		val full = PackFilesTransaction(copy = { _, _ -> throw IOException("write failed: ENOSPC (No space left on device)") })
		val thrown = assertThrows(PackSaveException::class.java) { session.save(session.fullDraft(), full) }
		assertEquals(PackSaveException.Reason.NO_SPACE, thrown.reason)
		assertEquals(before, contents(root))
	}

	@Test
	fun aFileChangedOutsideIsNotOverwritten() {
		val root = pack()
		val session = PackEditSession.open(root)
		File(root, "keySound").writeText("1 1 1 b.wav\n")
		val before = contents(root)
		val thrown = assertThrows(PackSaveException::class.java) { session.save(session.fullDraft()) }
		assertEquals(PackSaveException.Reason.CHANGED_OUTSIDE, thrown.reason)
		assertEquals(before, contents(root))
	}

	@Test
	fun aReadOnlyFolderIsNamed() {
		val root = pack()
		val session = PackEditSession.open(root)
		assertTrue(root.setWritable(false))
		try {
			val thrown = assertThrows(PackSaveException::class.java) { session.save(session.fullDraft()) }
			assertEquals(PackSaveException.Reason.READ_ONLY, thrown.reason)
		} finally {
			root.setWritable(true)
		}
	}

	@Test
	fun aForgedJournalCannotReachOutsideThePack() {
		val root = pack()
		val outside = File(root.parentFile, "outside").apply { writeText("safe") }
		val journal = File(root, "${PackFilesTransaction.WORK}/${PackFilesTransaction.JOURNAL}").apply { mkdirs() }
		File(journal, "manifest").writeText("""{"format":1,"files":[{"path":"../outside","existed":false}],"folders":[]}""")
		assertFalse(UniPackFolder(root).load().criticalError)
		assertEquals("safe", outside.readText())
	}

	// Sounds

	@Test
	fun soundsGetASoundsFolderWhereThereWasNone() {
		val root = pack()
		File(root, "sounds").deleteRecursively()
		File(root, "keySound").writeText("")
		val before = contents(root)
		val session = PackEditSession.open(root)
		val draft = session.original.copy(
			keySound = session.original.keySound.add(PadPlace(0, 0, 0), listOf("n.wav")),
			sounds = session.original.sounds.plus(mapOf("n.wav" to newSound())),
		)
		var moves = 0
		assertThrows(PackSaveException::class.java) {
			session.save(draft, PackFilesTransaction(move = { from, to -> if (moves++ == 2) throw IOException("x") else check(from.renameTo(to)) }))
		}
		assertEquals(before, contents(root))
		assertFalse(File(root, "sounds").exists())
		session.save(draft)
		assertEquals("n.wav", UniPackFolder(root).load().loadDetail().soundGet(0, 0, 0)!!.file.name)
	}

	@Test
	fun anAddedSoundNoPadUsesIsNotCopiedAndARemovedOneIsKept() {
		val root = pack()
		val session = PackEditSession.open(root)
		val pad = PadPlace(0, 0, 0)
		val first = session.original.keySound.soundsOf(pad).first().id
		session.save(session.original.copy(keySound = session.original.keySound.remove(first), sounds = session.original.sounds.plus(mapOf("unused.wav" to newSound()))))
		assertFalse(File(root, "sounds/unused.wav").exists())
		assertTrue(File(root, "sounds/a.wav").exists())
	}

	@Test
	fun aStateFromBeforeASaveCanBeSavedAgain() {
		val root = pack()
		val session = PackEditSession.open(root)
		val draft = session.fullDraft()
		val second = session.save(draft)
		// Undo to before the save, then redo: the added sound is in the pack already.
		val third = second.save(session.original)
		assertEquals(info, File(root, "info").readText())
		third.save(draft)
		assertEquals("a new sound", File(root, "sounds/new.wav").readText())
	}

	@Test
	fun newNamesFitTheFormatAndMeetNoOtherSound() {
		val root = pack()
		File(root, "sounds/Kick.WAV").writeText("k")
		val sounds = PackEditSession.open(root).sounds
		assertEquals("my_long_sound.mp3", sounds.newName("my long\u3000sound.mp3", emptySet()))
		assertEquals("a_2.wav", sounds.newName("a.wav", emptySet()))
		assertEquals("a_3.wav", sounds.newName("a.wav", setOf("a_2.wav")))
		assertEquals("kick_2.wav", sounds.newName("kick.wav", emptySet()))
		assertEquals("b_c_.wav", sounds.newName("../x/b?c*.wav", emptySet()))
		val long = sounds.newName("가".repeat(300) + ".wav", emptySet())
		assertTrue(long, long.toByteArray().size <= 200 && long.endsWith(".wav"))
		for (name in listOf("", " ", "...", "\uFEFF")) assertTrue(PackSounds.nameable(sounds.newName(name, emptySet())))
	}

	// Auto play

	@Test
	fun aPackWithoutAutoPlayGetsOneAndNoEarlierVersion() {
		val root = pack(autoPlay = null)
		val session = PackEditSession.open(root)
		assertNull(session.original.autoPlay)
		val recorder = AutoPlayRecorder(session.grid) { _, _ -> Sound.NO_WORMHOLE }
		recorder.press(0, PadPlace(0, 0, 0), held = false)
		recorder.press(120, PadPlace(1, 3, 4), held = false)
		val saved = session.save(session.original.copy(autoPlay = recorder.finish()))
		assertEquals("c 1\nt 1 1\nd 120\nc 2\nt 4 5\n", File(root, "autoPlay").readText())
		assertFalse(saved.hasPreviousAutoPlay)
		assertTrue(UniPackFolder(root).load().autoPlayExist)
	}

	/** The earlier version is the play screen's own, one deep, whichever of the two screens made it. */
	@Test
	fun theEarlierAutoPlayIsSharedWithThePlayScreen() {
		val root = pack()
		val file = File(root, "autoPlay")
		AutoPlayFileReplacer().replace(file, "t 1 2\n")
		val session = PackEditSession.open(root)
		assertEquals(autoPlay, session.previousAutoPlay()!!.text.content())
		session.save(session.original.copy(autoPlay = session.previousAutoPlay()))
		assertEquals(autoPlay, file.readText())
		assertEquals("t 1 2\n", File(root, "autoPlay_previous").readText())
		AutoPlayFileReplacer().restore(file)
		assertEquals("t 1 2\n", file.readText())
	}

	/** The same waits the play screen's fitting writes, without losing the releases it drops. */
	@Test
	fun aFitGivesEveryPressTheTimeTheAutoMapperGivesIt() {
		val content = "c 1\nd 50\non 1 1\nd 10\noff 1 1\nd 20\nc 2\nd 5\nt 4 5\nd 7\nt 1 1\nt 1 2\nd 90\nc 1\nt 1 1\nd 40\nt 1 1\nd 400\nt 4 5\nd 33\n"
		val lengths = mapOf("a.wav" to 400.0, "b.wav" to 250.0)
		val reader = object : SoundDurationReader {
			override fun durationMs(file: File) = lengths[file.name]
			override fun close() {}
		}
		val quiet = object : UniPackAutoMapper.Listener {
			override fun onGetWorkSize(size: Int) {}
			override fun onProgress(progress: Int) {}
		}
		fun pressTimes(root: File): List<List<Int>> {
			var ms = 0
			return UniPackFolder(root).load().loadDetail().autoPlayTable!!.elements.mapNotNull {
				if (it is AutoPlay.Element.Delay) ms += it.delay
				(it as? AutoPlay.Element.On)?.let { on -> listOf(ms, on.currChain, on.x, on.y, on.num) }
			}
		}
		val mapped = pack(content)
		runBlocking { UniPackAutoMapper(UniPackFolder(mapped).load().loadDetail() as UniPackFolder, { reader }).run(quiet) }

		val edited = pack(content)
		val session = PackEditSession.open(edited)
		val fit = runBlocking { fitAutoPlay(session.original.autoPlay!!, DraftReading(session.original), { reader }, quiet) {} }
		session.save(session.original.copy(autoPlay = fit.after, fit = fit))

		assertEquals(pressTimes(mapped), pressTimes(edited))
		assertTrue(File(edited, "autoPlay").readText().contains("off 1 1"))
		assertEquals(35L, fit.oldGaps.values.first())
	}
}
