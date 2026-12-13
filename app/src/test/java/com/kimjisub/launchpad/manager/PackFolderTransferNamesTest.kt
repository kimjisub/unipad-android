package com.kimjisub.launchpad.manager

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.kimjisub.launchpad.assertOriginalNamesPack
import com.kimjisub.launchpad.tool.SafMigrationHelper
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A pack installed on case-sensitive internal storage before names were allocated holds "end.wav"
 * and "END.wav" side by side. Copying or moving it to shared storage must not merge them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PackFolderTransferNamesTest {
	@get:Rule val tmp = TemporaryFolder()

	@After fun tearDown() {
		Dispatchers.resetMain()
		unmockkAll()
	}

	/**
	 * Shows [file] under [shown] and its children under the names [names] gives their stored names,
	 * so a folder that only a case-sensitive file system can hold is read on any host. Children are
	 * listed by stored name, [descending] or not: the host's own listing order differs between
	 * machines, and keyLED files with equal sort keys queue in listing order.
	 */
	private class CaseSensitiveView(
		file: File,
		private val shown: String,
		private val names: Map<String, String>,
		private val descending: Boolean,
	) : File(file.path) {
		override fun getName(): String = shown
		override fun listFiles(): Array<File>? = super.listFiles()
			?.sortedBy { it.name }?.let { if (descending) it.asReversed() else it }
			?.map { CaseSensitiveView(it, names[it.name] ?: it.name, names, descending) }
			?.toTypedArray()
	}

	private val stored = mapOf(
		"end.wav" to "end.wav", "end-upper.wav" to "END.wav",
		"cafe-composed.wav" to "café.wav", "cafe-decomposed.wav" to "café.wav",
		"led-composed" to "1 1 1 1 café", "led-decomposed" to "1 1 1 1 café",
		"autoPlay" to "autoPlay", "autoplay-upper" to "AUTOPLAY",
	)

	private fun installedBeforeNameAllocation(descending: Boolean = false): File {
		val root = tmp.newFolder("installed")
		File(root, "info").writeText("title=Pack\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\n")
		File(root, "keySound").writeText("1 1 1 end.wav\n1 1 2 END.wav\n1 1 3 café.wav\n1 1 4 café.wav\n")
		File(root, "sounds").mkdir()
		mapOf("end.wav" to "lower", "end-upper.wav" to "upper",
			"cafe-composed.wav" to "composed", "cafe-decomposed.wav" to "decomposed")
			.forEach { (name, text) -> File(root, "sounds/$name").writeText(text) }
		File(root, "keyLED").mkdir()
		File(root, "keyLED/led-composed").writeText("on 1 1 auto 5\n")
		File(root, "keyLED/led-decomposed").writeText("on 1 1 auto 6\n")
		File(root, "autoPlay").writeText("delay 10\n")
		File(root, "autoplay-upper").writeText("delay 20\n")
		return CaseSensitiveView(root, root.name, stored, descending)
	}

	/** [ledVelocities] is the queue of the two keyLED files as the source pack listed them. */
	private fun assertEveryOriginalSurvives(dir: File, ledVelocities: List<Int> = listOf(5, 6)) {
		dir.walkTopDown().filter { it.isDirectory }.forEach { folder ->
			val folded = folder.listFiles()!!.map { PackFileNames.folded(it.name) }
			assertEquals("Shared storage merges names in $folder: $folded", folded.distinct(), folded)
		}
		val pack = UniPackFolder(dir)
		pack.load().loadDetail()
		assertNull(pack.errorDetail)
		assertEquals(listOf("lower", "upper", "composed", "decomposed"),
			(0..3).map { pack.soundTable!![0][0][it]!!.first().file.readText() })
		assertEquals(listOf("end.wav", "END.wav", "café.wav", "café.wav"),
			(0..3).map { pack.soundTable!![0][0][it]!!.first().originalName })
		assertEquals(ledVelocities, pack.ledAnimationTable!![0][0][0]!!.map {
			(it.ledEvents.first() as LedAnimation.LedEvent.On).velocity
		})
		assertEquals("delay 10\n", pack.autoPlayFile!!.readText())
		assertEquals(1, dir.walkTopDown().count { it.isFile && it.readText() == "delay 20\n" })
	}

	@Test fun copyKeepsNamesThatDifferOnlyInCaseOrComposition() {
		val target = File(tmp.newFolder(), "copied")
		FileManager.copyDirectory(installedBeforeNameAllocation(), target)
		assertEveryOriginalSurvives(target)
	}

	@Test fun moveKeepsNamesThatDifferOnlyInCaseOrComposition() {
		val source = installedBeforeNameAllocation()
		val target = File(tmp.newFolder(), "moved")
		FileManager.moveDirectory(source, target)
		assertEveryOriginalSurvives(target)
		assertFalse(File(source.path).exists())
	}

	@Test fun moveKeepsTheSourceQueueOfLedFilesWithEqualSortKeys() {
		val source = installedBeforeNameAllocation(descending = true)
		val target = File(tmp.newFolder(), "moved")
		FileManager.moveDirectory(source, target)
		assertEveryOriginalSurvives(target, ledVelocities = listOf(6, 5))
	}

	@Test fun originalNamesCheckAcceptsTheAscendingSourceQueue() {
		checkOriginalNamesRoundTrip(descending = false)
	}

	@Test fun originalNamesCheckAcceptsTheDescendingSourceQueue() {
		checkOriginalNamesRoundTrip(descending = true)
	}

	private fun checkOriginalNamesRoundTrip(descending: Boolean) {
		val source = installedBeforeNameAllocation(descending)
		val original = UniPackFolder(source).load().loadDetail()
		assertNull(original.errorDetail)
		val before = original.ledAnimationTable!![0][0][0]!!.map {
			(it.ledEvents.first() as LedAnimation.LedEvent.On).velocity
		}
		assertEquals(if (descending) listOf(6, 5) else listOf(5, 6), before)
		val target = File(tmp.newFolder(), "restored")
		FileManager.moveDirectory(source, target)
		assertOriginalNamesPack(target, before)
	}

	@Test fun originalNamesCheckRejectsAReversedRestoredQueue() {
		val before = listOf(5, 6)
		val target = File(tmp.newFolder(), "restored")
		FileManager.copyDirectory(installedBeforeNameAllocation(), target)
		val leds = File(target, "keyLED")
		PackFileNames.write(leds, PackFileNames.names(leds).entries.reversed().associate { it.toPair() })
		val reversed = UniPackFolder(target).load().loadDetail().ledAnimationTable!![0][0][0]!!.map {
			(it.ledEvents.first() as LedAnimation.LedEvent.On).velocity
		}
		assertEquals(listOf(6, 5), reversed)
		assertThrows(AssertionError::class.java) {
			assertOriginalNamesPack(target, before)
		}
	}

	@Test fun aPackMovedAgainKeepsTheSameStoredNames() {
		val first = File(tmp.newFolder(), "first")
		FileManager.copyDirectory(installedBeforeNameAllocation(), first)
		val stored = tree(first)
		val second = File(tmp.newFolder(), "second")
		FileManager.moveDirectory(first, second)
		assertEquals(stored, tree(second))
		assertEveryOriginalSurvives(second)
	}

	private fun tree(dir: File): Map<String, String> = dir.walkTopDown().filter { it.isFile }
		.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }

	@Test fun foldersWithoutCollisionsKeepTheirExactNamesAndShape() {
		val source = tmp.newFolder("plain")
		File(source, "info").writeText("title=Pack\n")
		File(source, "keySound").writeText("1 1 1 Kick.wav\n")
		File(source, "sounds/sub").mkdirs()
		File(source, "sounds/Kick.wav").writeText("kick")
		File(source, "sounds/sub/.hidden").writeText("hidden")
		File(source, "keyLED").mkdir()
		val expected = tree(source)
		val copied = File(tmp.newFolder(), "copied")
		FileManager.copyDirectory(source, copied)
		assertEquals(expected, tree(copied))
		assertEquals(listOf("keyLED"), copied.listFiles()!!.filter { it.isDirectory && it.name != "sounds" }.map { it.name })
		val moved = File(tmp.newFolder(), "moved")
		FileManager.moveDirectory(copied, moved)
		assertEquals(expected, tree(moved))
		assertEquals(true, File(moved, "keyLED").isDirectory)
	}

	@Test fun moveIntoAFolderWithStoredNamesKeepsThoseNames() {
		val target = tmp.newFolder("target")
		File(target, "end.wav").writeText("lower")
		File(target, ".unipad-entry-1.wav").writeText("upper")
		PackFileNames.write(target, mapOf("end.wav" to "end.wav", ".unipad-entry-1.wav" to "END.wav"))
		val source = tmp.newFolder("source")
		File(source, "kick.wav").writeText("kick")
		File(source, "kick-upper.wav").writeText("KICK")
		File(source, "snare.wav").writeText("snare")
		FileManager.moveDirectory(CaseSensitiveView(source, source.name, mapOf("kick-upper.wav" to "KICK.wav"), false), target)

		val folded = target.list()!!.map(PackFileNames::folded)
		assertEquals(folded.distinct(), folded)
		assertEquals(mapOf("end.wav" to "lower", "END.wav" to "upper", "kick.wav" to "kick", "KICK.wav" to "KICK", "snare.wav" to "snare"),
			PackFileNames.children(target).associate { it.name to it.file.readText() })
	}

	private fun targetWithStoredNames(vararg extra: Pair<String, String>): File {
		val target = tmp.newFolder("target")
		File(target, "end.wav").writeText("lower")
		File(target, ".unipad-entry-1.wav").writeText("upper")
		extra.forEach { (stored, text) -> File(target, stored).writeText(text) }
		PackFileNames.write(target, mapOf("end.wav" to "end.wav", ".unipad-entry-1.wav" to "END.wav") +
			extra.associate { (stored, _) -> stored to stored.uppercase().replace(".WAV", ".wav") })
		return target
	}

	private fun movedWithCollision(vararg extra: Pair<String, String>): File {
		val source = tmp.newFolder("source")
		File(source, "kick.wav").writeText("kick")
		File(source, ".unipad-entry-1.wav").writeText("KICK")
		extra.forEach { (name, text) -> File(source, name).writeText(text) }
		PackFileNames.write(source, mapOf("kick.wav" to "kick.wav", ".unipad-entry-1.wav" to "KICK.wav"))
		return source
	}

	private fun shown(dir: File): Map<String, String> =
		PackFileNames.children(dir).associate { it.name to it.file.readText() }

	@Test fun aMovedNameReplacesTheChildWhoseStoredNameItMatches() {
		val target = targetWithStoredNames("x.wav" to "old x")
		FileManager.moveDirectory(movedWithCollision("x.wav" to "new x"), target)

		assertEquals(mapOf("end.wav" to "lower", "END.wav" to "upper", "kick.wav" to "kick", "KICK.wav" to "KICK", "x.wav" to "new x"),
			shown(target))
	}

	@Test fun aMovedNameReplacesTheChildWithTheSameOriginalName() {
		val target = targetWithStoredNames()
		FileManager.moveDirectory(movedWithCollision("END.wav" to "new upper"), target)

		val folded = target.list()!!.map(PackFileNames::folded)
		assertEquals(folded.distinct(), folded)
		assertEquals(mapOf("end.wav" to "lower", "END.wav" to "new upper", "kick.wav" to "kick", "KICK.wav" to "KICK"),
			shown(target))
		assertEquals(4, PackFileNames.children(target).size)
	}

	@Test fun aMoveWithoutItsOwnCollisionsStillUpdatesTheMappingItReplaces() {
		val target = targetWithStoredNames("x.wav" to "old x")
		val source = tmp.newFolder("source")
		File(source, "x.wav").writeText("new x")
		File(source, "END.wav").writeText("new upper")
		FileManager.moveDirectory(source, target)

		assertEquals(mapOf("end.wav" to "lower", "END.wav" to "new upper", "x.wav" to "new x"), shown(target))
		assertEquals(3, target.list()!!.count { it != PackFileNames.MANIFEST })
	}

	@Test fun aMovedNameThatDiffersOnlyInCaseKeepsItsOwnSpellingWhereNothingIsMapped() {
		val plain = tmp.newFolder("plain")
		val unmapped = PackFileNames.allocateInto(plain, arrayOf(File(plain, "sound.wav")), listOf("SOUND.WAV"))
		assertEquals(listOf("SOUND.WAV"), unmapped.stored)
		assertNull(unmapped.manifest)
	}

	@Test fun aMovedNameThatDiffersOnlyInCaseFromAKeptChildOfAMappedFolderGetsAnAlias() {
		val target = targetWithStoredNames()
		val mapped = PackFileNames.allocateInto(target, target.listFiles()!!, listOf("End.wav"))
		assertEquals(listOf(".unipad-entry-2.wav"), mapped.stored)
		assertEquals(mapOf("end.wav" to "end.wav", ".unipad-entry-1.wav" to "END.wav", ".unipad-entry-2.wav" to "End.wav"),
			mapped.manifest)
	}

	@Test fun movedNamesThatCollideWithAKeptChildKeepTheMappingReadable() {
		val target = targetWithStoredNames()
		val source = tmp.newFolder("source")
		File(source, "a.wav").writeText("eNd")
		File(source, "b.wav").writeText("ENd")
		FileManager.moveDirectory(CaseSensitiveView(source, source.name, mapOf("a.wav" to "eNd.wav", "b.wav" to "ENd.wav"), false), target)

		val folded = target.list()!!.map(PackFileNames::folded)
		assertEquals(folded.distinct(), folded)
		assertEquals(mapOf("end.wav" to "lower", "END.wav" to "upper", "eNd.wav" to "eNd", "ENd.wav" to "ENd"), shown(target))
		assertEquals(4, PackFileNames.children(target).size)
	}

	@Test fun aMovedFileNamedLikeAnAliasLeavesThatAliasMapped() {
		val target = targetWithStoredNames()
		val source = tmp.newFolder("source")
		File(source, ".unipad-entry-1.wav").writeText("moved")
		FileManager.moveDirectory(source, target)

		assertEquals(mapOf("end.wav" to "lower", "END.wav" to "upper", ".unipad-entry-1.wav" to "moved"), shown(target))
	}

	@Test fun aMappedNameIsReadFromTheChildSpelledExactlyLikeIt() {
		val dir = tmp.newFolder("listed")
		PackFileNames.write(dir, mapOf("end.wav" to "end.wav", ".unipad-entry-1.wav" to "END.wav"))
		// Storage that tells case apart lists "End.wav" beside "end.wav"; the host here cannot hold both.
		val listed = listOf("End.wav", "end.wav", ".unipad-entry-1.wav", PackFileNames.MANIFEST).map { File(dir, it) }
		for (order in listOf(listed, listed.asReversed())) {
			assertEquals(listOf("end.wav" to "end.wav", "END.wav" to ".unipad-entry-1.wav", "End.wav" to "End.wav"),
				PackFileNames.children(dir, order.toTypedArray()).map { it.name to it.file.name })
		}
	}

	@Test fun backupFolderMoveKeepsNamesThatDifferOnlyInCaseOrComposition() = runBlocking {
		val context = backupFolderContext()
		val backup = tmp.newFolder("backup")
		val source = installedBeforeNameAllocation()
		val result = SafMigrationHelper(context).transferFileToSaf(listOf(source), caseInsensitiveProvider(backup), true) { _, _, _ -> }
		assertEquals(SafMigrationHelper.TransferResult(1, 1, 0, 0, emptyList()), result)
		assertFalse(File(source.path).exists())
		assertEveryOriginalSurvives(restore(context, File(backup, source.name)))
	}

	@Test fun aBackupFolderThatRenamesAnEntryKeepsTheSource() = runBlocking {
		val context = backupFolderContext()
		val backup = tmp.newFolder("backup")
		val source = tmp.newFolder("installed")
		File(source, "info").writeText("title=Pack\n")
		File(source, "sounds").mkdir()
		File(source, "sounds/kick.wav").writeText("kick")
		val provider = caseInsensitiveProvider(backup, renamed = mapOf("kick.wav" to "kick (1).wav"))
		val result = SafMigrationHelper(context).transferFileToSaf(listOf(source), provider, true) { _, _, _ -> }
		assertEquals(0, result.transferred)
		assertEquals(1, result.failed)
		assertTrue(result.errors.single(), result.errors.single().contains("kick (1).wav"))
		assertEquals("kick", File(source, "sounds/kick.wav").readText())
		assertEquals(emptyList<String>(), backup.list()!!.toList())
	}

	@Test fun storedNamesSurviveABackupFolderAndArchiveRoundTrip() = runBlocking {
		val context = backupFolderContext()
		val original = installedBeforeNameAllocation()
		for (route in listOf("folder", "zip")) {
			val installed = File(tmp.newFolder(), "installed")
			FileManager.copyDirectory(original, installed)
			val backup = tmp.newFolder("backup-$route")
			val helper = SafMigrationHelper(context)
			val provider = caseInsensitiveProvider(backup)
			val exported = if (route == "folder") helper.transferFileToSaf(listOf(installed), provider, true) { _, _, _ -> }
				else helper.transferFileToSafZip(listOf(installed), provider, true) { _, _, _ -> }
			assertEquals(route, SafMigrationHelper.TransferResult(1, 1, 0, 0, emptyList()), exported)
			val restored = if (route == "folder") restore(context, File(backup, "installed")) else {
				val workspace = tmp.newFolder("restored-$route")
				val imported = helper.transferSafZipToFile(listOf(DocumentFile.fromFile(File(backup, "installed.zip"))), workspace, false) { _, _, _ -> }
				assertEquals(route, 1, imported.transferred)
				File(workspace, "installed").also { FileManager.removeDoubleFolder(it.path) }
			}
			assertEveryOriginalSurvives(restored)
		}
	}

	private fun restore(context: Context, backupPack: File): File {
		val restored = File(tmp.newFolder(), backupPack.name)
		FileManager.copyDocumentTreeToFile(context, DocumentFile.fromFile(backupPack), restored)
		return restored
	}

	/** Real file I/O behind the Android URI, MIME and resolver helpers a backup folder uses. */
	private fun backupFolderContext(): Context {
		Dispatchers.setMain(UnconfinedTestDispatcher())
		mockkStatic(Uri::class)
		every { Uri.fromFile(any()) } answers {
			val file = firstArg<File>()
			mockk<Uri> {
				every { path } returns file.path
				every { scheme } returns "file"
			}
		}
		mockkStatic(MimeTypeMap::class)
		val mimeTypes = mockk<MimeTypeMap>()
		every { mimeTypes.getMimeTypeFromExtension(any()) } returns null
		every { mimeTypes.getExtensionFromMimeType(any()) } returns null
		every { MimeTypeMap.getSingleton() } returns mimeTypes
		val resolver = mockk<ContentResolver>()
		every { resolver.openOutputStream(any()) } answers { File(firstArg<Uri>().path!!).outputStream() }
		every { resolver.openInputStream(any()) } answers { File(firstArg<Uri>().path!!).inputStream() }
		return mockk {
			every { cacheDir } returns tmp.newFolder()
			every { contentResolver } returns resolver
		}
	}

	/**
	 * A backup folder on shared storage, whatever the host's file system: like the system's storage
	 * provider it gives a new entry whose name folds onto an existing one the next free "name (n)",
	 * and it names an entry as [renamed] says.
	 */
	private fun caseInsensitiveProvider(dir: File, renamed: Map<String, String> = emptyMap()): DocumentFile {
		fun free(name: String): File {
			val taken = dir.list()!!.map(PackFileNames::folded).toSet()
			val base = name.substringBeforeLast('.')
			val extension = name.removePrefix(base)
			var candidate = renamed[name] ?: name
			var index = 0
			while (PackFileNames.folded(candidate) in taken) candidate = "$base (${++index})$extension"
			return File(dir, candidate)
		}
		return spyk(DocumentFile.fromFile(dir)) {
			every { createDirectory(any()) } answers {
				free(firstArg()).takeIf { it.mkdir() }?.let { caseInsensitiveProvider(it, renamed) }
			}
			every { createFile(any(), any()) } answers {
				free(secondArg()).takeIf { it.createNewFile() }?.let { DocumentFile.fromFile(it) }
			}
		}
	}
}
