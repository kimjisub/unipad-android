package com.kimjisub.launchpad.unipack.challenge

import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/**
 * Lists every stretch of real packs that can be played one pad at a time, for choosing the entries
 * of the section list. Packs stay out of the repository: the test runs only when given a folder of
 * pack archives with `-PsectionPacks=<folder>`, and writes `sections.tsv` to its build folder.
 */
class StorePackSectionSurveyTest {
	@get:Rule val tmp = TemporaryFolder()

	@Test fun survey() {
		val packs = File(System.getProperty("sections.packs").orEmpty()).listFiles { f -> f.extension == "zip" }.orEmpty().sorted()
		assertTrue("no packs", packs.isNotEmpty())
		val out = File("build/section-survey").apply { mkdirs() }
		File(out, "sections.tsv").printWriter().use { tsv ->
			tsv.println("pack\ttitle\tchain\tstart\tend\ttargets\tstartMs\tlengthMs\tfiles\tlayout\tsounds\tearlier\tstoppedBy")
			File(out, "packs.tsv").printWriter().use { summary ->
				for (zip in packs) {
					val folder = tmp.newFolder()
					try {
						unzip(zip, folder)
						val pack = UniPackFolder(folder).load().loadDetail()
						val elements = pack.autoPlayTable?.elements.orEmpty()
						val runs = runs(pack, elements)
						summary.println("${zip.name}\t${pack.title}\t${pack.buttonX}x${pack.buttonY}\t${elements.count { it is AutoPlay.Element.On }}\t${runs.size}\t${runs.maxOfOrNull { it.first.targets.size } ?: 0}")
						for ((section, stoppedBy) in runs) {
							if (section.targets.size < MIN_TARGETS) continue
							val print = SectionFingerprint
							// Presses before the section and their sounds, for finding ones that still ring at its start.
							var t = 0L
							val earlier = StringBuilder()
							var startMs = 0L
							var endMs = 0L
							elements.forEachIndexed { i, e ->
								if (i == section.start) startMs = t
								if (i == section.end) endMs = t
								if (e is AutoPlay.Element.Delay) t += e.delay
								if (e is AutoPlay.Element.On && i < section.start) pack.soundGet(e.currChain, e.x, e.y, e.num)?.let { earlier.append("$t:${it.file.relativeTo(folder)};") }
							}
							tsv.println(listOf(zip.name, pack.title, section.chain, section.start, section.end, section.targets.size, startMs, endMs - startMs,
								print.soundFiles(pack, section).size, print.layout(pack, section), print.sounds(pack, section), earlier, stoppedBy).joinToString("\t"))
						}
					} catch (e: Exception) {
						summary.println("${zip.name}\tERROR\t$e")
					} finally {
						folder.deleteRecursively()
					}
				}
			}
		}
	}

	/** The longest acceptable stretches, none inside another, with what ended each. */
	private fun runs(pack: UniPack, elements: List<AutoPlay.Element>): List<Pair<Section, String>> {
		val presses = elements.indices.filter { elements[it] is AutoPlay.Element.On }
		val found = mutableListOf<Pair<Section, String>>()
		var i = 0
		while (i < presses.size) {
			var best: Section? = null
			var stop = "end"
			var j = i
			while (j < presses.size) {
				val result = SectionInspector.inspect(pack, presses[i], presses[j])
				if (result is SectionInspector.Result.Accepted) best = result.section
				else { stop = (result as SectionInspector.Result.Refused).reason.name; break }
				j++
			}
			if (best != null) found += best to stop
			i = if (j > i) j else i + 1
		}
		return found
	}

	private fun unzip(zip: File, into: File) {
		ZipFile(zip, Charsets.ISO_8859_1).use { archive ->
			for (entry in archive.entries()) {
				val target = File(into, entry.name).canonicalFile
				require(target.path.startsWith(into.canonicalPath + File.separator) || entry.isDirectory)
				if (entry.isDirectory) target.mkdirs()
				else {
					target.parentFile?.mkdirs()
					archive.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
				}
			}
		}
	}

	private companion object {
		const val MIN_TARGETS = 12
	}
}
