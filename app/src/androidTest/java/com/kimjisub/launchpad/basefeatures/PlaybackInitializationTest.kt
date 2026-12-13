package com.kimjisub.launchpad.basefeatures

import android.content.Intent
import android.os.SystemClock
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.TestCaptures
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.midi.controller.MidiController
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Checks initialization through the real screen, with the fixture decoder and recorded sound requests. */
class PlaybackInitializationTest : PlaybackScreenTest() {
    @Test fun roundPadsShowThePacksOwnLight() {
        val root = screen.pack()
        val info = File(root, "info")
        info.writeText(info.readText().replace("squareButton=true", "squareButton=false"))
        assertTrue(info.readText().contains("squareButton=false"))
        File(root, "keyLED/1 1 1 1").writeText("on 1 1 FF0000\ndelay 60000\noff 1 1\n")
        screen.openPlay()
        pressPad(0)
        screen.instrumentation.waitForIdleSync()
        SystemClock.sleep(200)
        screen.capture("round-pack-animation")
        assertTrue(screen.onMain { screen.vm().scbLed.checked })
        assertFalse(screen.onMain { screen.vm().scbFeedbackLight.checked })
        assertEquals(Channel.LED, screen.onMain { screen.vm().channelManager.get(0, 0)?.channel })
    }

    @Test fun startingAutoPlayRestoresThePacksLight() {
        File(screen.pack(), "autoPlay").writeText("on 1 1\ndelay 60000\noff 1 1\n")
        File(screen.pack(), "keyLED/1 1 1 1").writeText("on 1 1 FF0000\ndelay 60000\noff 1 1\n")
        screen.openPlay()
        screen.onMain {
            screen.vm().scbLed.setChecked(false)
            screen.vm().scbFeedbackLight.setChecked(true)
            screen.vm().switchPlayMode(PlayMode.AutoPlay)
        }
        screen.await("Auto play did not press the first pad") { audio.plays.isNotEmpty() }
        screen.instrumentation.waitForIdleSync()
        SystemClock.sleep(200)
        screen.capture("autoplay-start-lights")
        assertTrue(screen.onMain { screen.vm().scbLed.checked })
        assertFalse(screen.onMain { screen.vm().scbFeedbackLight.checked })
        assertEquals(Channel.LED, screen.onMain { screen.vm().channelManager.get(0, 0)?.channel })
    }

    @Test fun selectingAChainOutsideThePackLeavesTheCurrentChainAlone() {
        screen.openPlay()
        screen.onMain {
            val vm = screen.vm()
            vm.scbProLightMode.setChecked(true)
            val activity = screen.resumed() as PlayActivity
            @Suppress("UNCHECKED_CAST")
            val views = PlayActivity::class.java.getDeclaredField("chainViews")
                .apply { isAccessible = true }.get(activity) as Array<com.kimjisub.design.view.ChainView?>
            assertTrue(requireNotNull(views[14]).click())
        }
        screen.instrumentation.waitForIdleSync()
        screen.capture("absent-chain-button")
        assertEquals("An absent chain button must not select the last chain", 0, screen.onMain { screen.vm().chain.value })
    }

    @Test fun unplayablePackOffersRetryAndKeepsThePadsAndLights() {
        File(screen.pack(), "sounds").listFiles().orEmpty().filter { it.isFile }.forEach { it.writeBytes(byteArrayOf()) }
        screen.launch(MainActivity::class.java)
        val intent = Intent(screen.context, PlayActivity::class.java).putExtra("path", screen.pack().path)
        val mainActivity = screen.resumed()
        // Preserve the library task as a normal pack launch does; a second ActivityScenario
        // clears that task and sends the user to the launcher when the play screen closes.
        screen.onMain { mainActivity.startActivity(intent) }
        screen.awaitActivity(PlayActivity::class.java)
        // The indicator marks the failure with a red "!" alone, and draws no sentence about it.
        screen.node(By.pkg(screen.context.packageName).res("play_indicator_problem"))
        val report = requireNotNull(screen.onMain { screen.vm().soundLoadReport })
        screen.node(By.res("play_indicator_problem").hasDescendant(By.desc(screen.plural(R.plurals.sound_prep_failed, report.failures.size))))
        screen.assertIndicatorDrawsNoSentence()
        assertTrue("Every used sound file must have failed", report.allFailed)
        assertEquals(report.usedFiles, report.failures.size)
        // Nothing opens over the pads: the menu carries the "!", and its first row lists every file.
        assertTrue("A notice opened over the pads", !screen.has(By.text(screen.text(R.string.warning))))
        screen.click(By.desc(screen.plural(R.plurals.cd_menu_sounds_failed, report.failures.size)))
        screen.click(By.res("menu_sound_failures"))
        report.failures.groupBy { it.reason }.forEach { (reason, files) ->
            screen.node(By.text(screen.text(failureReason(reason)) + " · " + files.size))
        }
        screen.node(By.text(screen.text(R.string.audio_load_retry)))
        assertTrue("Pads must stay usable without sound", screen.onMain { screen.vm().enable })
        assertTrue("No sound may be requested", audio.plays.isEmpty())
        screen.capture("unplayable-pack-notice")

        screen.clickDescription(R.string.menu_back)
        screen.device.pressBack()
        screen.node(By.res("play_indicator_problem"))
        assertTrue("Leaving the list must stay on the play screen", screen.resumed() is PlayActivity)
        assertTrue("No sound may be requested", audio.plays.isEmpty())
        SystemClock.sleep(300)
        val capture = "${TestCaptures.DIRECTORY}/basefeatures-captures/unplayable-pack-result.png"
        screen.device.executeShellCommand("screencap -p $capture")
        assertTrue("System screenshot was not saved", screen.device.executeShellCommand("stat -c %s $capture")
            .trim().toLongOrNull()?.let { it > 0 } == true)
    }

    private fun failureReason(reason: SoundRunner.FailureReason) = when (reason) {
        SoundRunner.FailureReason.LIMIT -> R.string.audio_load_reason_limit
        SoundRunner.FailureReason.UNREADABLE -> R.string.audio_load_reason_unreadable
        SoundRunner.FailureReason.DECODE -> R.string.audio_load_reason_decode
        SoundRunner.FailureReason.MEMORY -> R.string.audio_load_reason_memory
    }

    @Test fun controllerAttachPreservesTheNextSoundAndLight() {
        val root = screen.pack()
        File(root, "sounds/third.wav").writeBytes(File(root, "sounds/silence.wav").readBytes())
        File(root, "keySound").writeText("1 1 1 silence.wav\n1 1 1 silence2.wav\n1 1 1 third.wav\n")
        File(root, "keyLED/1 1 1 1").writeText("on 1 1 FF0000\ndelay 60000\noff 1 1\n")
        File(root, "keyLED/1 1 1 1 b").writeText("on 1 1 00FF00\ndelay 60000\noff 1 1\n")
        File(root, "keyLED/1 1 1 1 c").writeText("on 1 1 0000FF\ndelay 60000\noff 1 1\n")
        screen.openPlay()
        pressPad(0)
        pressPad(0)
        screen.onMain {
            val activity = screen.resumed() as PlayActivity
            val controller = PlayActivity::class.java.getDeclaredField("midiController")
                .apply { isAccessible = true }.get(activity) as MidiController
            controller.onAttach()
        }
        pressPad(0)
        screen.instrumentation.waitForIdleSync()
        SystemClock.sleep(200)
        screen.capture("controller-attach-third-mapping")
        assertEquals("Attaching must not restart the sound order", audio.loaded.getValue("third.wav"), audio.plays.last())
        assertEquals("Attaching must not restart the animation order", 0xff0000ff.toInt(),
            screen.onMain { screen.vm().channelManager.get(0, 0)?.color })
    }

    @Test fun unplayableSoundsKeepManualAndAutoPlayLights() {
        val root = screen.pack()
        File(root, "sounds").listFiles().orEmpty().filter { it.isFile }.forEach { it.writeBytes(byteArrayOf()) }
        File(root, "keySound").writeText("1 1 1 silence.wav\n")
        File(root, "keyLED/1 1 1 1").writeText("on 1 1 FF0000\ndelay 60000\noff 1 1\n")
        File(root, "autoPlay").writeText("on 1 1\ndelay 60000\noff 1 1\n")
        screen.launch(PlayActivity::class.java) { putExtra("path", root.path) }
        screen.await("The failed sounds did not settle") {
            screen.onMain { screen.vm().uiLoaded && !screen.vm().soundLoadingActive && screen.vm().soundLoadReport?.allFailed == true }
        }
        assertTrue("Pads must stay usable without sound", screen.onMain { screen.vm().enable })
        screen.tapPad(0)
        screen.await("A silent manual press did not light the pad") {
            screen.onMain { screen.vm().channelManager.get(0, 0)?.color == 0xffff0000.toInt() }
        }
        assertTrue("No sound may be requested", audio.plays.isEmpty())
        screen.capturePads("all-failed-manual-light", setOf(0))
        screen.onMain { screen.vm().scbLed.setChecked(false); screen.vm().scbFeedbackLight.setChecked(true) }
        screen.await("The old pad light did not clear") { screen.onMain { screen.vm().channelManager.get(0, 0)?.color != 0xffff0000.toInt() } }
        screen.onMain { screen.vm().switchPlayMode(PlayMode.AutoPlay) }
        screen.await("Silent auto play did not light the first pad") {
            screen.onMain { screen.vm().isAutoPlayPlaying && screen.vm().channelManager.get(0, 0)?.color == 0xffff0000.toInt() }
        }
        assertTrue("No sound may be requested by auto play", audio.plays.isEmpty())
        assertEquals(Channel.LED, screen.onMain { screen.vm().channelManager.get(0, 0)?.channel })
        screen.capturePads("all-failed-autoplay-light", setOf(0))
    }

}
