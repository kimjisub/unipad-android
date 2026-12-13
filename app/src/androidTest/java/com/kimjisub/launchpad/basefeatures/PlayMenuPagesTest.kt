package com.kimjisub.launchpad.basefeatures

import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReader
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.dsl.module
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * The menu panel's pages and the play modes in it: a page opened from the menu starts at its title, going
 * back finds the menu where it was left, and with the audio output lost the modes that cannot start are
 * dimmed and say why.
 */
@RunWith(AndroidJUnit4::class)
class PlayMenuPagesTest : PlaybackScreenTest() {

    /** Opens a pack whose second sound cannot be read, so the menu has its failure row and list. */
    private fun openWithAFailedSound() {
        File(screen.pack(), "sounds/broken.wav").writeText("not an audio file")
        File(screen.pack(), "keySound").writeText("1 1 1 silence.wav\n1 1 2 broken.wav\n")
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        screen.await("Sounds did not finish loading") { screen.onMain { !screen.vm().soundLoadingActive && screen.vm().uiLoaded } }
    }

    private fun top(res: String): Int = screen.node(By.res(res)).visibleBounds.top

    @Test fun thisReleaseOffersNoFirstPlayEntryPoints() {
        // A person who asked for the tips in an earlier build must not see them in this release.
        FirstPlayGuide(PreferenceFirstPlayGuideStore(screen.context)).showAgain()
        openWithAFailedSound()
        screen.capture("play-first-pad-tip")
        assertFalse("This release must not offer the first-pad tip", screen.onMain { screen.vm().firstPlayTip.visible })

        screen.click(By.desc(screen.plural(R.plurals.cd_menu_sounds_failed, 1)))
        screen.node(By.res("play_options"))
        screen.capture("menu-without-first-play-help")
        assertFalse("This release must not offer the playing-help row", screen.has(By.res("play_help")))
    }

    @Test fun aMenuPageStartsAtItsTitleAndBackReturnsToTheSamePlace() {
        openWithAFailedSound()
        screen.click(By.desc(screen.plural(R.plurals.cd_menu_sounds_failed, 1)))
        val panel = screen.node(By.res("play_options")).visibleBounds
        // A slow drag, so it stops where the finger stops, short enough to keep the failure row on screen.
        val drag = (40 * screen.context.resources.displayMetrics.density).toInt()
        val before = top("menu_sound_failures")
        screen.device.swipe(panel.centerX(), panel.centerY() + drag / 2, panel.centerX(), panel.centerY() - drag / 2, 40)
        screen.await("The menu did not scroll") { top("menu_sound_failures") < before }
        SystemClock.sleep(300)
        val scrolled = top("menu_sound_failures")
        assertTrue("The drag scrolled the failure row away", screen.has(By.res("menu_sound_failures")))
        screen.capture("menu-scrolled")

        screen.click(By.res("menu_sound_failures"))
        screen.node(By.res("menu_sound_failure_list"))
        screen.await("The page's title did not take the focus") { screen.node(By.res("menu_page_title")).isFocused }
        screen.capture("menu-failure-page")

        screen.clickDescription(R.string.menu_back)
        screen.node(By.res("menu_sound_failures"))
        SystemClock.sleep(300)
        assertEquals("Back must return to where the menu was left", scrolled, top("menu_sound_failures"))
        screen.capture("menu-back-same-place")

        // The confirmation page is a page too.
        screen.click(By.res("menu_sound_failures"))
        screen.click(By.res("menu_sound_retry"))
        screen.node(By.res("menu_retry_confirm"))
        screen.await("The confirmation's title did not take the focus") { screen.node(By.res("menu_page_title")).isFocused }
    }

    @Test fun aScreenReaderStartsAMenuPageAtItsTitle() {
        openWithAFailedSound()
        ScreenReader.with(screen.device) {
            screen.onMain { screen.vm().openSoundFailures() }
            val title = screen.plural(R.plurals.sound_prep_failed, 1)
            var focused: AccessibilityNodeInfo? = null
            screen.await({ "Screen reader focus stayed on ${focused?.text ?: focused?.contentDescription}" }) {
                focused = ScreenReader.automation().rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                focused?.viewIdResourceName == "menu_page_title"
            }
            assertEquals(title, focused?.text?.toString())
            screen.capture("menu-failure-page-screen-reader")
        }
    }

    @Test fun withTheOutputLostTheOtherModesAreDimmedAndSayWhy() {
        // The output opens for the pack and then cannot be opened again.
        val starts = AtomicInteger()
        val engine = object : SoundRunner.Engine by audio {
            override fun start(): Boolean = if (starts.incrementAndGet() == 1) audio.start() else false
        }
        val binding = module { single<SoundRunner.Engine> { engine } }
        loadKoinModules(binding)
        try {
            checkModesWithTheOutputLost()
        } finally {
            try { screen.close() } finally { unloadKoinModules(binding) }
        }
    }

    private fun checkModesWithTheOutputLost() {
        screen.openPlay()
        val vm = screen.vm()
        screen.onMain { vm.soundRunner!!.pauseStream() }
        screen.await("Output did not close") { audio.stops.get() > 0 }
        screen.onMain { vm.soundRunner!!.resumeStream() }
        screen.await("The output was not lost") { screen.onMain { vm.audioOutputLost } }
        screen.assertIndicatorDrawsNoSentence()

        screen.options()
        // The menu's first row tells the state in a few words, beside the one thing that helps.
        val row = screen.node(By.res("menu_output_lost"))
        assertEquals(listOf(screen.text(R.string.sound_output_unavailable_state), screen.text(R.string.sound_retry_load_again)),
            row.findObjects(By.text(java.util.regex.Pattern.compile("(?s).+"))).map { it.text })
        screen.capture("menu-output-lost-modes")
        val reason = screen.text(R.string.sound_output_unavailable_state)
        for (mode in listOf(R.string.autoPlay, R.string.guidePlay, R.string.stepPractice)) {
            val label = screen.text(mode)
            // The option is the label's parent, which takes the press and merges the label.
            assertFalse("$label can still be chosen", screen.node(By.text(label)).parent.isEnabled)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // The state is on the option, which holds the label or is its parent.
                val nodes = withText(screen.automation().rootInActiveWindow, label).flatMap { listOfNotNull(it, it.parent) }
                assertTrue("$label does not say why: ${nodes.map { it.stateDescription }}", nodes.any { it.stateDescription?.toString() == reason })
            }
        }
        // Pressing one neither starts it nor closes the menu.
        screen.click(By.text(screen.text(R.string.guidePlay)))
        SystemClock.sleep(500)
        assertEquals(PlayMode.None, screen.onMain { vm.playMode })
        assertTrue("The menu closed", screen.has(By.text(screen.text(R.string.autoPlay))))

        // "Load again" opens the pack anew, as the failed sounds' retry does.
        screen.click(By.res("menu_output_reload"))
        screen.await("Load again did not open the pack again") { runCatching { screen.vm() !== vm }.getOrDefault(false) }
    }

    /** Nodes saying [text]; Compose's nodes are not found by a text search, so the tree is walked. */
    private fun withText(node: AccessibilityNodeInfo?, text: String): List<AccessibilityNodeInfo> {
        if (node == null) return emptyList()
        val found = if (node.text?.toString() == text) listOf(node) else emptyList()
        return found + (0 until node.childCount).flatMap { withText(node.getChild(it), text) }
    }
}
