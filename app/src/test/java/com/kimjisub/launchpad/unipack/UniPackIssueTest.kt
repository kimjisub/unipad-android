package com.kimjisub.launchpad.unipack

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UniPackIssueTest {
	@get:Rule val temp = TemporaryFolder()

	@Test fun problemsKeepPhysicalLinesAndDoNotChangePlayableTablesOrDiagnostics() {
		val root = temp.newFolder()
		File(root, "info").writeText("title=Demo\nproducerName=Demo\nbuttonX=2\nbuttonY=2\nchain=1\n")
		File(root, "sounds").mkdir()
		File(root, "sounds/a.wav").writeText("audio")
		File(root, "keySound").writeText("\n1 1 1 a.wav\n  bad 1 1 a.wav  \n1 1 2 missing.wav\n")
		File(root, "keyLED").mkdir()
		File(root, "keyLED/1 1 1").writeText("o 1 1 a 5\n\nbad led\nd 100\nf 1 1\n")
		File(root, "autoPlay").writeText("o 1 1\n\nbad auto\nd 100\nf 1 1\n")
		val pack = UniPackFolder(root).load().loadDetail()
		assertFalse(pack.criticalError)
		assertEquals(1, pack.soundCount)
		assertEquals(3, pack.ledGet(0, 0, 0)!!.ledEvents.size)
		assertEquals(3, pack.autoPlayTable!!.elements.size)
		assertEquals("keySound : [bad 1 1 a.wav] format is incorrect\nkeySound : [1 1 2 missing.wav] sound was not found\nkeyLed : [1 1 1].[bad led] format is incorrect\nautoPlay : [bad auto] format is incorrect", pack.errorDetail)
		// Reflection lets this exact regression run on the previous build, which has no structured input.
		val issues = pack.javaClass.getMethod("getIssues").invoke(pack) as List<*>
		fun field(index: Int, name: String) = issues[index]!!.javaClass.getMethod(name).invoke(issues[index])
		assertEquals(4, issues.size)
		assertEquals(listOf(3, 4, 3, 3), issues.indices.map { field(it, "getLineNumber") })
		assertEquals("  bad 1 1 a.wav  ", field(0, "getLine"))
		assertEquals("MISSING_SOUND", field(1, "getReason")!!.toString())
		assertEquals("1 1 1", field(2, "getFileName"))
	}
	@Test fun rereadingAutoplayRefreshesOnlyItsDisplayedIssuesAndKeepsDiagnostics() {
		val root = temp.newFolder()
		File(root, "info").writeText("title=Demo\nproducerName=Demo\nbuttonX=2\nbuttonY=2\nchain=1\n")
		File(root, "keySound").writeText("1 1 1 missing.wav 1 3\n")
		File(root, "autoPlay").writeText("bad auto\n")
		val pack = UniPackFolder(root).apply { load(); loadDetail() }
		assertEquals(3, pack.issues.size)
		assertEquals("Two problems on one keySound line count as one line", 2, pack.issueLineCount)
		val diagnostic = pack.errorDetail
		File(root, "autoPlay").writeText("o 1 1\nd 100\nf 1 1\n")
		pack.reloadAutoPlay()
		assertEquals(diagnostic, pack.errorDetail)
		assertEquals(2, pack.issues.size)
		assertEquals(1, pack.issueLineCount)
		assertEquals(3, pack.autoPlayTable!!.elements.size)
	}

}
