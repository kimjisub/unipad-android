package com.kimjisub.launchpad

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The tap-order numbers are chosen in the play menu and in Settings; both name the choice in a
 * short title of their own in every language, with no sentence under the Settings row.
 */
class TraceLogClassicStringsTest {

	private val resDir = File("src/main/res")

	private fun localeStrings(): Map<String, Map<String, String>> =
		resDir.listFiles { f -> f.isDirectory && f.name.startsWith("values") }!!
			.mapNotNull { dir -> File(dir, "strings.xml").takeIf { it.exists() }?.let { dir.name to parse(it) } }
			.toMap()

	private fun parse(file: File): Map<String, String> {
		val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
		val nodes = doc.getElementsByTagName("string")
		return (0 until nodes.length).associate { i ->
			val node = nodes.item(i)
			node.attributes.getNamedItem("name").nodeValue to node.textContent.replace("\\'", "'")
		}
	}

	@Test
	fun everyLocaleSeparatesTraceRecordingStyleAndClear() {
		val required = listOf("traceLog", "trace_display_style", "trace_numbers", "trace_lines", "trace_clear_all")
		val missing = localeStrings().filter { (_, strings) -> required.any { strings[it].isNullOrBlank() } }.keys
		assertTrue("Missing trace menu labels in $missing", missing.isEmpty())
		val repeated = localeStrings().filter { (_, strings) -> required.map { strings[it] }.toSet().size != required.size }.keys
		assertTrue("Trace controls must have distinct labels in $repeated", repeated.isEmpty())
	}

	@Test
	fun everyLocaleDefinesTheTitleAlone() {
		val strings = localeStrings()
		val missing = strings.filter { (_, s) -> s["trace_log_classic"].isNullOrBlank() }.keys
		assertTrue("Missing trace_log_classic in $missing", missing.isEmpty())
		val described = strings.filter { (_, s) -> s.containsKey("trace_log_classic_desc") }.keys
		assertTrue("The Settings row has a description again in $described", described.isEmpty())
	}

	@Test
	fun titleStaysShortEnoughForOneSettingsRow() {
		val tooLong = localeStrings().filter { (_, s) -> (s["trace_log_classic"]?.length ?: 0) > MAX_TITLE_LENGTH }
			.mapValues { it.value["trace_log_classic"] }
		assertTrue("Titles longer than $MAX_TITLE_LENGTH chars: $tooLong", tooLong.isEmpty())
	}

	@Test
	fun titleSaysItShowsNumbers() {
		val strings = localeStrings()
		assertTrue(strings.getValue("values").getValue("trace_log_classic").contains("number", ignoreCase = true))
		assertTrue(strings.getValue("values-ko").getValue("trace_log_classic").contains("숫자"))
	}

	private companion object {
		const val MAX_TITLE_LENGTH = 40
	}
}
