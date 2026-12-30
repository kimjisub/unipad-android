package com.kimjisub.launchpad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.ui.theme.PlayPalette
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Reads the open play menu off the screen, per skin, and checks that its text (4.5:1) and its close icon
 * (graphics, 3:1) stand out from what is actually drawn behind them.
 *
 * Every kind of plain text is measured: the pack's title and maker, a mode's name chosen and not, a
 * switch's name and Quit. On #808080 the dark/white pick alone gave 3.84, and the fill under the chosen
 * mode held its text at 4.37; with that fill thinned every text there must reach 4.5:1. #787878 sits in
 * the band where the bare panel falls short over a white play screen, so its fill stays full and no
 * colour in the text's direction gives 4.5:1 on it; there the text must reach at least what its colour
 * guarantees over every backdrop, and the measured value is printed as a known limit. Over the dark play
 * screen drawn here its panel text must still give 4.5:1.
 */
@RunWith(AndroidJUnit4::class)
class PlayOptionPanelSkinContrastTest : BaseUITest() {

    private val prefs by lazy { context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE) }
    private var originalTheme: String? = null
    private var themeChanged = false

    @After
    fun restoreTheme() {
        if (themeChanged) {
            prefs.edit().apply {
                if (originalTheme == null) remove(KEY_SELECTED_THEME) else putString(KEY_SELECTED_THEME, originalTheme)
            }.commit()
        }
        skinFolder().deleteRecursively()
    }

    @Test
    fun defaultSkin() = checkPanel("default", context.packageName)

    @Test
    fun darkSkin() = checkPanel("dark", installSkin("#424242"))

    @Test
    fun midGreySkin() = checkPanel("midgrey", installSkin("#808080"))

    @Test
    fun knownLimitGreySkin() = checkPanel("limitgrey", installSkin("#787878"), fillLimits(0xFF787878))

    /** On these panels even the full fill leaves no colour in the text's direction at 4.5:1. */
    private fun fillLimits(optionWindow: Long) = mapOf(
        CHOSEN_MODE_LABEL to guaranteed(optionWindow, PlayPalette.PLAY_MODE_FILL_ALPHA) { it.primary },
    )

    private fun skinFolder() = File(context.getExternalFilesDir(null), "themes/$SKIN_FOLDER")

    /** A skin that sets only the option panel colour, like the one the issue was found with. */
    private fun installSkin(optionWindow: String): String {
        skinFolder().apply {
            deleteRecursively()
            mkdirs()
            File(this, "theme.json").writeText("""{"name":"UI test panel $optionWindow","author":"UniPad UI Test"}""")
            File(this, "colors.json").writeText("""{"option_window":"$optionWindow"}""")
        }
        return "zip://$SKIN_FOLDER"
    }

    /** Worst contrast of the chosen text colour over every backdrop PlayActivity may draw behind it. */
    private fun guaranteed(optionWindow: Long, nominalFill: Float, pick: (PlayPalette.OptionPanelText) -> Color): Float {
        val panel = Color(optionWindow).copy(alpha = PlayPalette.SKIN_PANEL_ALPHA)
        val fill = PlayPalette.optionPanelFill(panel, nominalFill)
        return PlayPalette.worstContrast(pick(fill.text), PlayPalette.optionPanelFillBackdrops(panel, fill.alpha))
    }

    private fun checkPanel(name: String, themeId: String, knownLimits: Map<String, Float> = emptyMap()) {
        originalTheme = prefs.getString(KEY_SELECTED_THEME, null)
        themeChanged = true
        prefs.edit().putString(KEY_SELECTED_THEME, themeId).commit()

        launchToMainScreen()
        openTestPackInPlay()
        openPlayOptions()
        Thread.sleep(PANEL_SETTLE_MS)
        takeScreenshot("option_panel_$name")

        val text = PlayPalette.MIN_TEXT_CONTRAST
        measureAll(
            name,
            screenshot(),
            knownLimits,
            Triple("pack title", By.text(TestUniPack.TITLE), text),
            Triple("pack maker", By.text(TestUniPack.PRODUCER), text),
            Triple(CHOSEN_MODE_LABEL, By.text(str(R.string.play_menu_free_play)), text),
            Triple("mode label", By.text(str(R.string.guidePlay)), text),
            Triple("switch label", By.text(str(R.string.feedbackLight)), text),
            Triple("Quit", By.text(str(R.string.quit)), text),
            Triple("Close", By.desc(str(R.string.close)), PlayPalette.MIN_GRAPHIC_CONTRAST),
        ).forEach { it.assertReadable(name) }

        quitPlayToMain()
    }

    private fun screenshot(): Bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) { "Screenshot failed" }

    /** The most common colour; glyph edges are anti-aliased, so it is the colour behind the text. */
    private fun background(pixels: IntArray): Int = pixels.toList().groupingBy { it }.eachCount().maxBy { it.value }.key

    private fun pixels(frame: Bitmap, bounds: Rect): IntArray {
        val area = Rect(bounds)
        if (!area.intersect(0, 0, frame.width, frame.height)) return IntArray(0)
        return IntArray(area.width() * area.height()).also { frame.getPixels(it, 0, area.width(), area.left, area.top, area.width(), area.height()) }
    }

    private class Contrast(val label: String, val ratio: Float, val ink: Int, val required: Float) {
        fun assertReadable(skin: String) =
            assertTrue("[$skin] $label contrast %.2f is below %.2f".format(ratio, required), ratio >= required)
    }

    /**
     * Contrast of the strongest ink pixel against the background inside each node. The background is
     * the most common colour there; glyph edges are anti-aliased, so the ink is the pixel that differs most.
     */

    /** Find the same user-visible label by scrolling the existing option list, in either direction. */
    private fun panelItem(selector: BySelector): Pair<UiObject2?, Boolean> {
        val visible = device.wait(Until.findObject(selector), 3000L)
        if (visible != null && !visible.visibleBounds.isEmpty) return visible to false
        for (direction in listOf(Direction.UP, Direction.DOWN)) {
            val found = scrollUntilFound(By.res("play_options"), direction, selector)
            if (found != null && !found.visibleBounds.isEmpty) {
                Thread.sleep(PANEL_SETTLE_MS)
                return device.wait(Until.findObject(selector), 3000L) to true
            }
        }
        return null to true
    }

    private fun measureAll(name: String, shot: Bitmap, knownLimits: Map<String, Float>, vararg items: Triple<String, BySelector, Float>): List<Contrast> {
        var frame = shot
        return items.mapIndexed { index, (label, selector, min) ->
            val (node, scrolled) = panelItem(selector)
            assertNotNull("[$name] $label not found in the option panel", node)
            if (scrolled) {
                frame = screenshot()
                takeScreenshot("option_panel_${name}_scrolled_$index")
            }
            val pixels = pixels(frame, node!!.visibleBounds)
            assertTrue("[$name] $label is outside the screenshot", pixels.isNotEmpty())
            val background = Color(background(pixels))
            val ink = pixels.maxBy { PlayPalette.contrastRatio(Color(it), background) }
            val ratio = PlayPalette.contrastRatio(Color(ink), background)
            val floor = knownLimits[label]
            val required = floor?.let { minOf(min, it - FLOOR_TOLERANCE) } ?: min
            val limit = floor?.let { " KNOWN LIMIT: guaranteed %.2f over every backdrop".format(it) } ?: ""
            println(
                "[$name] $label contrast=%.2f ink=#%06X bg=#%06X required=%.2f$limit"
                    .format(ratio, ink and 0xFFFFFF, background.toArgb() and 0xFFFFFF, required)
            )
            Contrast(label, ratio, ink, required)
        }
    }

    companion object {
        private const val PREF_NAME = "data"
        private const val KEY_SELECTED_THEME = "SelectedTheme"
        private const val SKIN_FOLDER = "zz_ui_test_panel_skin"
        private const val PANEL_SETTLE_MS = 800L
        private const val FLOOR_TOLERANCE = 0.05f
        private const val CHOSEN_MODE_LABEL = "chosen mode label"
    }
}
