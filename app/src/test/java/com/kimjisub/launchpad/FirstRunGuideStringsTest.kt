package com.kimjisub.launchpad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The empty pack list's first-run guide, the first-play tips, the Store's download states and the update check are shown
 * to everyone on first launch.
 * Every language translates the guide's button names, so it must translate the sentences around them too,
 * or English sentences end up with translated button names inside.
 */
class FirstRunGuideStringsTest {

	private val resDir = File("src/main/res")

	private fun strings(folder: String): Map<String, String> {
		val file = File(resDir, "$folder/strings.xml")
		val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
		val nodes = doc.getElementsByTagName("string")
		return (0 until nodes.length).associate { i ->
			val node = nodes.item(i)
			node.attributes.getNamedItem("name").nodeValue to node.textContent
		}
	}

	private fun placeholders(text: String) = PLACEHOLDER.findAll(text).map { it.value }.sorted().toList()

	/** Every translation the app ships, so a newly added language is checked too. */
	private fun languages() = resDir.listFiles { f -> f.name.startsWith("values-") && File(f, "strings.xml").exists() }!!
		.map { it.name }.sorted()

	@Test
	fun guideAndUpdateCheckAreTranslatedWithTheSamePlaceholders() {
		val english = strings("values")
		assertTrue(languages().toString(), "values-ko" in languages() && "values-zh-rCN" in languages())
		val problems = languages().flatMap { folder ->
			val local = strings(folder)
			(GUIDE + UPDATE_CHECK + FIRST_PLAY + STORE).mapNotNull { key ->
				val text = local[key]
				when {
					text.isNullOrBlank() -> "$folder: $key missing"
					text == english.getValue(key) -> "$folder: $key is still English"
					placeholders(text) != placeholders(english.getValue(key)) ->
						"$folder: $key has ${placeholders(text)}, English has ${placeholders(english.getValue(key))}"
					else -> null
				}
			}
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	@Test
	fun firstPlayCoverageIncludesEveryFirstPlayString() {
		assertEquals(strings("values").keys.filter { it.startsWith("first_play_") }.toSet(), FIRST_PLAY.toSet())
	}

	@Test
	fun storeCoverageIncludesEveryStoreString() {
		assertEquals(strings("values").keys.filter { it.startsWith("store_") }.toSet(), STORE.toSet())
	}

	/** The pack list failure replaced this sentence; a leftover copy in one language would show nowhere. */
	@Test
	fun replacedServerSentenceIsGoneFromEveryLanguage() {
		val leftovers = (languages() + "values").filter { "UnableToAccessServer" in strings(it) }
		assertTrue(leftovers.toString(), leftovers.isEmpty())
	}

	@Test
	fun updateCheckCoverageIncludesEveryUpdateState() {
		assertEquals(strings("values").keys.filter { it.startsWith("update_") }.toSet(), UPDATE_CHECK.toSet())
	}

	@Test
	fun updateStatesAreOneLineWithoutASecondSentence() {
		val problems = (listOf("values") + languages()).flatMap { folder ->
			val local = strings(folder)
			UPDATE_ONE_LINE.mapNotNull { key ->
				val text = local[key] ?: return@mapNotNull "$folder: $key missing"
				val inner = text.trimEnd('?', '？')
				when {
					SENTENCE_END.containsMatchIn(text) -> "$folder: $key has a full stop: $text"
					'?' in inner || '？' in inner -> "$folder: $key asks more than one thing: $text"
					'\n' in text -> "$folder: $key has a line break: $text"
					else -> null
				}
			}
		}
		assertTrue(problems.joinToString("\n"), problems.isEmpty())
	}

	@Test
	fun noLanguageKeepsAnUpdateStringTheAppNoLongerHas() {
		val english = strings("values").keys.filter { it.startsWith("update_") }.toSet()
		val leftovers = languages().flatMap { folder ->
			strings(folder).keys.filter { it.startsWith("update_") && it !in english }.map { "$folder: $it" }
		}
		assertTrue(leftovers.joinToString("\n"), leftovers.isEmpty())
	}

	private companion object {
		val PLACEHOLDER = Regex("%\\d+\\$[sd]")
		val GUIDE = listOf(
			"guide_empty_title", "guide_empty_step_get", "guide_empty_step_play", "guide_empty_step_pads",
			"guide_empty_link", "unipack_play",
		)
		/** The first-play guide's tips, the "No sound?" help, the play menu row and the Settings row. */
		val FIRST_PLAY = listOf(
			"first_play_step_tap", "first_play_coach_title_ring", "first_play_coach_title_any", "first_play_coach_title_short",
			"first_play_coach_help", "first_play_coach_close", "first_play_help_title", "first_play_help_volume",
			"first_play_help_output", "first_play_help_silent_pads", "first_play_help_back", "first_play_menu_help",
			"first_play_menu_help_desc", "first_play_set_title", "first_play_set_desc",
			"first_play_step_get", "first_play_step_open", "first_play_store_title", "first_play_store_body",
			"first_play_store_net", "first_play_store_hide",
		)
		/** The Store pack card's download, done and failed states and the pack list failure. */
		val STORE = listOf(
			"store_download_progress", "store_download_progress_unknown", "store_download_stay", "store_done_label",
			"store_done_list", "store_fail_title", "store_fail_body", "store_fail_retry", "store_fail_file",
			"store_listfail_title", "store_listfail_body", "store_listfail_retry",
		)
		val UPDATE_CHECK = listOf(
			"update_check", "update_offer_title", "update_download", "update_later",
			"update_downloading_title", "update_ready_title", "update_install", "update_none",
			"update_check_failed_title", "update_close", "update_failed_title", "update_retry",
			"update_check_in_store", "update_in_app_unavailable", "update_store_ask", "update_store_open",
			"update_store_open_failed",
		)
		/** The update states the notice and its dialogs say in one line, with the buttons doing the rest. */
		val UPDATE_ONE_LINE = listOf(
			"update_offer_title", "update_downloading_title", "update_ready_title", "update_failed_title",
			"update_check_failed_title", "update_in_app_unavailable", "update_store_ask", "update_store_open_failed",
		)
		/** A full stop in any of the shipped scripts; a question mark is allowed only at the end. */
		val SENTENCE_END = Regex("[.。।။!！]")
	}
}
