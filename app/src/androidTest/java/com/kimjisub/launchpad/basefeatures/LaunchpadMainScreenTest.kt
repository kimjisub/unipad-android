package com.kimjisub.launchpad.basefeatures

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

/**
 * A Launchpad alone can choose a pack on the main screen and open it: its first two top keys step
 * through the list and the third opens the chosen pack, the same three keys as before the screen
 * was redrawn. Connecting it also shows the connection banner over the main screen.
 */
@RunWith(AndroidJUnit4::class)
class LaunchpadMainScreenTest : PlaybackScreenTest() {
    @Test fun launchpadTopKeysChooseAPackAndOpenIt() {
        try {
            repeat(3) { index ->
                val target = File(screen.workspace, "launchpad-pack-$index")
                screen.pack().copyRecursively(target, overwrite = true)
                File(target, "info").appendText("\ntitle=Launchpad Pack $index\n")
            }
            screen.launch(MainActivity::class.java)
            screen.node(By.textStartsWith("Launchpad Pack"))
            launchpad = VirtualLaunchpad(screen)
            // The banner every screen shows when a controller connects.
            screen.node(By.text("Virtual Launchpad"))
            screen.capture("launchpad-main-connected")

            topKey(1)
            val first = awaitChosen()
            assertNotNull("Choosing by Launchpad shows Play", screen.node(By.res("main_play")))
            topKey(1)
            val second = awaitChosen { it != first }
            assertNotEquals(first, second)
            topKey(0)
            assertEquals("The previous key goes back to the earlier pack", first, awaitChosen { it == first })
            screen.capture("launchpad-main-chosen")

            topKey(2)
            screen.awaitActivity(PlayActivity::class.java)
        } finally {
            if (::launchpad.isInitialized) launchpad.close()
            screen.close()
            // Later tests refuse a workspace with packs they do not know.
            screen.workspace.listFiles().orEmpty().filter { it.name.startsWith("launchpad-pack-") }
                .forEach { it.deleteRecursively(); screen.repo.delete(it.name) }
        }
    }

    private lateinit var launchpad: VirtualLaunchpad

    /** Presses and releases top key [f] (0 = previous, 1 = next, 2 = open), as a Launchpad S sends it. */
    private fun topKey(f: Int) {
        screen.onMain { launchpad.driver.getSignal(11, -80, 104 + f, 127) }
        screen.onMain { launchpad.driver.getSignal(11, -80, 104 + f, 0) }
    }

    /** The resource name of the one row read as chosen, once [accept] takes it. */
    private fun awaitChosen(accept: (String) -> Boolean = { true }): String {
        var chosen: List<String> = emptyList()
        screen.await({ "Expected one chosen pack row, found $chosen" }) {
            chosen = screen.device.findObjects(By.res(Pattern.compile("main_pack_.*")))
                .filter { runCatching { it.isSelected || it.isChecked }.getOrDefault(false) }
                .map { it.resourceName }
            chosen.size == 1 && accept(chosen.single())
        }
        return chosen.single()
    }
}
