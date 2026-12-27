package com.kimjisub.launchpad

import android.os.Build
import android.os.SystemClock
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.db.AppDatabase
import com.kimjisub.launchpad.manager.PreferenceAppUpdateStore
import com.kimjisub.launchpad.manager.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * What a screen reader says, item by item, on the pack list: the tool rail, the pack rows, then the
 * information panel with the small update notice in each of its states and, once a pack is chosen,
 * Play as the panel's last item, in English and Korean.
 */
class MainScreenReaderOrderTest : BaseUITest() {
    @Test fun english() = checkLanguage("en")
    @Test fun korean() = checkLanguage("ko")

    private class Expected(val label: String, val matches: (String) -> Boolean)

    private fun exactly(text: String) = Expected("\"$text\"") { it == text }
    private fun oneOf(texts: List<String>) = Expected(texts.joinToString(" | ") { "\"$it\"" }) { it in texts }
    private fun pattern(regex: Regex) = Expected("/${regex.pattern}/") { regex.matches(it) }

    private fun checkLanguage(language: String) {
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
            checkPackRows(awaitOrder("idle", str(R.string.update_check)))

            source.answer = UpdateStatus.Available
            resetUpdatePrompts()
            launchToMainScreen()
            awaitOrder("offer", str(R.string.update_offer_title))
            for ((status, name) in listOf(
                UpdateStatus.Downloading(0.4f) to "${str(R.string.update_downloading_title)}, 40%",
                UpdateStatus.Downloaded to str(R.string.update_ready_title),
                UpdateStatus.Failed to str(R.string.update_failed_title),
            )) {
                source.push(status)
                awaitOrder(status.toString(), name)
            }

            selectTestPack()
            awaitStops("selected") { stops ->
                val row = stops.indexOfFirst { it.tag == "main_pack_${TestUniPack.FOLDER_NAME}" }
                val unselected = "${TestUniPack.TITLE}, ${TestUniPack.PRODUCER}, ${str(R.string.led)}, ${str(R.string.autoPlay)}"
                val title = stops.indexOfFirst { it.name == TestUniPack.TITLE }
                val play = stops.indexOfFirst { it.name == str(R.string.unipack_play) }
                when {
                    row < 0 -> "selected row missing"
                    // Compose adds its own word for the selected state after the row's name.
                    !stops[row].name.startsWith("$unselected, ") -> "the chosen row does not say it is selected"
                    title <= row -> "the pack's panel does not follow the list"
                    play < 0 -> "the panel has no Play button"
                    play != stops.lastIndex -> "Play is not the panel's last item"
                    !stops[play].actionable -> "the Play button cannot be activated"
                    // The screen reader's Play item is the whole 64dp button, not the icon inside it.
                    minOf(stops[play].bounds.width(), stops[play].bounds.height()) < 48 * context.resources.displayMetrics.density ->
                        "the Play item is smaller than 48dp: ${stops[play].bounds}"
                    else -> null
                }
            }
        } finally {
            MainActivity.appUpdateSourceForTest = null
            AppLanguage.set(originalLanguage)
        }
    }

    private fun resetUpdatePrompts() {
        PreferenceAppUpdateStore(context).apply {
            lastAutoCheckAt = null; declinedAt = null; installPostponedAt = null; downloadRequested = false
        }
    }

    private fun q(id: Int) = Regex.escape(str(id))

    /** The rail top to bottom: the library and store tabs, the library's tools, the settings tab. */
    private fun rail(): List<Expected> {
        val sorts = listOf(R.string.sort_title, R.string.sort_producer, R.string.sort_download_date).joinToString("|", transform = ::q)
        val orders = listOf(R.string.sort_ascending, R.string.sort_descending).joinToString("|", transform = ::q)
        return listOf(
            exactly(str(R.string.main_tab_library)),
            exactly(str(R.string.store)),
            exactly(str(R.string.transfer_search)),
            pattern(Regex("${q(R.string.sort_order)}, ($sorts), ($orders)")),
            exactly(str(R.string.import_unipack)),
            exactly(str(R.string.setting)),
        )
    }

    /** The information panel before a pack is chosen, top to bottom with the update notice last. */
    private fun libraryPanel(updateName: String): List<Expected> = listOf(
        exactly(str(R.string.cd_logo)),
        exactly(BuildConfig.VERSION_NAME),
        pattern(Regex("${q(R.string.MTP_count)}, \\d+")),
        pattern(Regex("${q(R.string.MTP_size)}, \\d+ ${q(R.string.mb)}")),
        pattern(Regex("${q(R.string.MPT_playCount)}, \\d+")),
        exactly(updateName),
    )

    private fun mismatch(stops: List<ScreenReaderOrder.Stop>, from: Int, expected: List<Expected>, part: String): String? =
        expected.indices.firstNotNullOfOrNull { i ->
            val actual = stops.getOrNull(from + i)?.name
            if (actual != null && expected[i].matches(actual)) null
            else "$part item ${i + 1} should be ${expected[i].label}, was ${actual?.let { "\"$it\"" } ?: "missing"}"
        }

    /**
     * Reads until the rail comes first and the library panel, ending in [updateName], comes last, then
     * checks every item has a name. Returns what lies between them: the rows and the guide actions.
     */
    private fun awaitOrder(state: String, updateName: String): List<ScreenReaderOrder.Stop> {
        val rail = rail()
        val panel = libraryPanel(updateName)
        val stops = awaitStops(state) { stops ->
            mismatch(stops, 0, rail, "rail")
                ?: if (stops.size < rail.size + panel.size) "too few items"
                else mismatch(stops, stops.size - panel.size, panel, "panel")
        }
        stops.filter { it.actionable && it.name.isBlank() }.forEach {
            fail("$state: a control has no name: $it\n${stops.joinToString("\n")}")
        }
        return stops.subList(rail.size, stops.size - panel.size)
    }

    /** Reads until [mismatch] finds nothing wrong, as the screen may still be settling. */
    private fun awaitStops(state: String, mismatch: (List<ScreenReaderOrder.Stop>) -> String?): List<ScreenReaderOrder.Stop> {
        val deadline = SystemClock.uptimeMillis() + 10000L
        var stops: List<ScreenReaderOrder.Stop>
        var problem: String?
        do {
            stops = ScreenReaderOrder.read()
            problem = mismatch(stops)
            if (problem == null) return stops
            SystemClock.sleep(200)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("$state: $problem\n${stops.joinToString("\n")}")
    }

    /** The list's name and tools, then rows that say the pack before anything else, then the guide actions. */
    private fun checkPackRows(list: List<ScreenReaderOrder.Stop>) {
        val header = listOf(str(R.string.folders_back), str(R.string.folders_all), str(R.string.folders_select_packs))
        assertEquals(header, list.take(header.size).map { it.name })
        val afterControls = list.drop(header.size)
        val everything = afterControls.joinToString("\n")
        val rows = afterControls.takeWhile { it.tag?.startsWith("main_pack_") == true }
        // The signs are named only for what the pack has; the test pack has LED and AutoPlay.
        assertEquals("test pack row:\n$everything",
            listOf("${TestUniPack.TITLE}, ${TestUniPack.PRODUCER}, ${str(R.string.led)}, ${str(R.string.autoPlay)}"),
            rows.filter { it.tag == "main_pack_${TestUniPack.FOLDER_NAME}" }.map { it.name })
        rows.forEach { assertTrue("a row is not actionable: $it", it.actionable) }
        val guides = listOfNotNull(
            str(R.string.guide_download_new), str(R.string.guide_import_external),
        )
        val rest = afterControls.drop(rows.size).map { it.name }
        assertTrue("after the rows only the guide actions should follow, in order:\n$everything",
            rest == guides.take(rest.size))
    }
}
