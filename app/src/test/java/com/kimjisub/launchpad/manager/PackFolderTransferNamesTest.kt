package com.kimjisub.launchpad.manager

import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A pack installed on case-sensitive internal storage before names were allocated holds "end.wav"
 * and "END.wav" side by side. Copying or moving it to shared storage must not merge them.
 */
class PackFolderTransferNamesTest {
	@get:Rule val tmp = TemporaryFolder()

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
}
