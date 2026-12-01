package com.kimjisub.launchpad

import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.db.AppDatabase
import com.kimjisub.launchpad.manager.PreferenceAppUpdateStore
import com.kimjisub.launchpad.manager.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * What a screen reader says, item by item, on the pack list: the list heading, search and sort, the pack
 * rows, then the side panel (the library and its update notice in each of its states, or the selected
 * pack) and the actions that stay in place, in English and Korean.
 *
 * Compose links the items in reading order only while a screen reader runs, so TalkBack is on
 * ([ScreenReader]); with it on a tap only moves its focus, so the pack is selected by its click action.
 */
class MainScreenReaderOrderTest : BaseUITest() {
    @Test fun english() = checkLanguage("en")
    @Test fun korean() = checkLanguage("ko")

    private class Expected(val label: String, val matches: (String) -> Boolean)

    private fun exactly(text: String) = Expected("\"$text\"") { it == text }
    private fun pattern(regex: Regex) = Expected("/${regex.pattern}/") { regex.matches(it) }

    /** A plural string with any count in it. */
    private fun plural(id: Int): Expected {
        val resources = AppLanguage.localized(context).resources
        val forms = listOf(1, 2, 5).map { resources.getQuantityString(id, it, it).replace(it.toString(), "%d") }.distinct()
        return Expected(forms.joinToString(" | ")) { said -> forms.any { Regex(it.split("%d").joinToString("\\d+") { part -> Regex.escape(part) }).matches(said) } }
    }

    private val row get() = "main_pack_${TestUniPack.FOLDER_NAME}"

    private val automation get() = ScreenReader.automation()

    private fun checkLanguage(language: String) = ScreenReader.with(device) { checkLanguageWithScreenReader(language) }

    private fun checkLanguageWithScreenReader(language: String) {
        val originalLanguage = AppLanguage.get()
        val source = ControlledSource()
        try {
            AppLanguage.set(language)
            // The expected row name has no bookmark; a saved row from an earlier test may carry one.
            AppDatabase.getInstance(context).unipackDAO().delete(TestUniPack.FOLDER_NAME)
            resetUpdatePrompts()
            MainActivity.appUpdateSourceForTest = { source }
            launchToMainScreen()
            findTestPackRow()
            checkLibraryOrder("idle", str(R.string.update_check))

            source.answer = UpdateStatus.Available
            resetUpdatePrompts()
            launchToMainScreen()
            checkLibraryOrder("offer", str(R.string.update_offer_title))
            for ((status, name) in listOf(
                UpdateStatus.Downloading(0.4f) to "${str(R.string.update_downloading_title)}, 40%",
                UpdateStatus.Downloaded to str(R.string.update_ready_title),
                UpdateStatus.Failed to str(R.string.update_failed),
            )) {
                source.push(status)
                checkLibraryOrder(status.toString(), name)
            }

            clickByAccessibility(row)
            awaitStops("selected") { stops ->
                val rowAt = stops.indexOfFirst { it.tag == row }
                val play = stops.getOrNull(rowAt + 1)
                when {
                    rowAt < 0 -> "selected row missing"
                    // Compose adds the system's word for the selected state after the row's own words.
                    !stops[rowAt].name.startsWith("${rowName()}, ") -> "the row does not say it is selected"
                    play?.tag != "main_play_${TestUniPack.FOLDER_NAME}" -> "the selected row's play button is not the next item"
                    play.name != str(R.string.main_play_pack).format(TestUniPack.TITLE) -> "the play button does not name the pack"
                    !play.actionable -> "the play button cannot be activated"
                    else -> null
                }
            }
            val selectedPanel = guideActions() + listOf(
                exactly(str(R.string.cd_logo)),
                exactly(str(R.string.main_selected_eyebrow)),
                exactly(TestUniPack.TITLE),
                exactly(TestUniPack.PRODUCER),
                exactly(str(R.string.main_pack_manage)),
            ) + fixedActions()
            awaitStops("selected side panel") { stops ->
                sidePanelMismatch(afterRows(stops.drop(stops.indexOfFirst { it.tag == row } + 2)), selectedPanel)
            }
        } finally {
            MainActivity.appUpdateSourceForTest = null
            AppLanguage.set(originalLanguage)
        }
    }

    /** Heading, search, sort, the rows and the guide actions after them, then the side panel's library with its [updateName] notice. */
    private fun checkLibraryOrder(state: String, updateName: String) {
        val panel = guideActions() + listOf(
            exactly(str(R.string.cd_logo)),
            exactly(str(R.string.main_library_eyebrow)),
            plural(R.plurals.main_library_packs),
            pattern(Regex("\\d+(\\.\\d+)? ${Regex.escape(str(R.string.mb))} · .*\\d+.*")),
            exactly(BuildConfig.VERSION_NAME),
            exactly(updateName),
        ) + fixedActions()
        val stops = awaitOrder(state, listControls()) { stops -> sidePanelMismatch(afterRows(stops.drop(listControls().size)), panel) }
        checkPackRows(stops.drop(listControls().size))
    }

    private fun afterRows(stops: List<ScreenReaderOrder.Stop>) = stops.dropWhile { it.tag?.startsWith("main_pack_") == true }

    private fun listControls(): List<Expected> = listOf(
        exactly(str(R.string.main_heading)),
        exactly(str(R.string.main_hint_pick)),
        exactly(str(R.string.transfer_search)),
        Expected("sort button") { it.startsWith("${str(R.string.main_sort)}, ") && it.contains(str(R.string.sort_order)) },
    )

    /** The guide actions that end the list, read right after its last row. */
    private fun guideActions(): List<Expected> = listOfNotNull(
        R.string.guide_download_new, R.string.guide_import_external,
        R.string.guide_restore_packs.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.R },
    ).map { exactly(str(it)) }

    private fun fixedActions(): List<Expected> =
        listOf(R.string.store, R.string.main_import, R.string.main_library_info, R.string.setting).map { exactly(str(it)) }

    /** What is wrong with the items read after the last row (the guide actions, then the side panel), or null when they match. */
    private fun sidePanelMismatch(stops: List<ScreenReaderOrder.Stop>, expected: List<Expected>): String? =
        expected.indices.firstNotNullOfOrNull { i ->
            val actual = stops.getOrNull(i)?.name
            if (actual != null && expected[i].matches(actual)) null
            else "item ${i + 1} after the rows should be ${expected[i].label}, was ${actual?.let { "\"$it\"" } ?: "missing"}"
        } ?: if (stops.size != expected.size) "${stops.size - expected.size} more items after Settings" else null

    private fun clickByAccessibility(tag: String) {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
            if (node.viewIdResourceName == tag) node
            else (0 until node.childCount).firstNotNullOfOrNull { i -> node.getChild(i)?.let(::find) }
        val node = find(ScreenReaderOrder.activeRoot(automation = automation))
        assertTrue("No node tagged $tag could be clicked", node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
    }

    private fun resetUpdatePrompts() {
        PreferenceAppUpdateStore(context).apply {
            lastAutoCheckAt = null; declinedAt = null; installPostponedAt = null; downloadRequested = false
        }
    }

    /** Reads until the first items say [expected] and [more] finds nothing wrong, then checks every item has a name. */
    private fun awaitOrder(
        state: String,
        expected: List<Expected>,
        more: (List<ScreenReaderOrder.Stop>) -> String? = { null },
    ): List<ScreenReaderOrder.Stop> {
        val stops = awaitStops(state) { stops ->
            expected.indices.firstNotNullOfOrNull { i ->
                val actual = stops.getOrNull(i)?.name
                if (actual != null && expected[i].matches(actual)) null
                else "item ${i + 1} should be ${expected[i].label}, was ${actual?.let { "\"$it\"" } ?: "missing"}"
            } ?: more(stops)
        }
        stops.filter { it.actionable && it.name.isBlank() }.forEach {
            fail("$state: a control has no name: $it\n${stops.joinToString("\n")}")
        }
        return stops
    }

    /** Reads until [mismatch] finds nothing wrong, as the screen may still be settling. */
    private fun awaitStops(state: String, mismatch: (List<ScreenReaderOrder.Stop>) -> String?): List<ScreenReaderOrder.Stop> {
        val deadline = SystemClock.uptimeMillis() + 10000L
        var stops: List<ScreenReaderOrder.Stop>
        var problem: String?
        do {
            stops = ScreenReaderOrder.read(automation = automation)
            problem = mismatch(stops)
            if (problem == null) return stops
            SystemClock.sleep(200)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("$state: $problem\n${stops.joinToString("\n")}")
    }

    /** What the test pack's row says while it is not selected: title, producer, then only its features. */
    private fun rowName() = "${TestUniPack.TITLE}, ${TestUniPack.PRODUCER}, ${str(R.string.led).uppercase()}, ${str(R.string.autoPlay)}"

    /** Each row is one item that says the pack's title, producer and only the features it has. */
    private fun checkPackRows(afterControls: List<ScreenReaderOrder.Stop>) {
        val everything = afterControls.joinToString("\n")
        val rows = afterControls.takeWhile { it.tag?.startsWith("main_pack_") == true }
        assertEquals("test pack row:\n$everything",
            listOf(rowName()),
            rows.filter { it.tag == row }.map { it.name })
        rows.forEach { assertTrue("a row is not actionable: $it", it.actionable) }
    }
}
