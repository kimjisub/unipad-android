package com.kimjisub.launchpad.basefeatures

import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.activity.PlayActivity
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File

/** Real pack loading and visible notices, with ordinary WAV and unreadable bytes. */
class SoundLoadingNoticeTest {
    private lateinit var screen: FeatureScreen
    @Before fun setUp() {
        screen = FeatureScreen()
        ActivityReadiness.wakeForTest(screen.device)
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        screen.install()
    }
    @After fun tearDown() { if (::screen.isInitialized) screen.close() }

    /** The indicator's red mark, which says how many sounds failed to screen readers and draws no words. */
    private fun failedCount(failed: Int) = failedMark(screen.plural(R.plurals.sound_prep_failed, failed))

    /** The red mark saying [count]: the drawn circle inside it carries the words its button reads. */
    private fun failedMark(count: String) = By.res("play_indicator_problem").hasDescendant(By.desc(count))

    /**
     * Nothing opens over the pads by itself: the menu button carries the "!", and the menu's first row
     * opens the list of files that failed inside the menu panel.
     */
    private fun openFailureList(failed: Int) {
        org.junit.Assert.assertFalse("A failure notice opened by itself", screen.has(By.text(screen.text(R.string.warning))))
        screen.click(By.desc(screen.plural(R.plurals.cd_menu_sounds_failed, failed)))
        screen.click(By.res("menu_sound_failures"))
        screen.node(By.res("menu_sound_failure_list"))
    }

    /** Asks for the retry in the menu and confirms it there, which reopens the pack. */
    private fun confirmRetry() {
        screen.click(By.res("menu_sound_retry"))
        screen.node(By.res("menu_retry_confirm"))
        screen.clickText(R.string.sound_retry_load_again)
    }

    @Test fun aPartialFailureShowsItsCountAndFileDetails() {
        File(screen.pack(), "sounds/broken.wav").writeText("not an audio file")
        File(screen.pack(), "keySound").writeText("1 1 1 silence.wav\n1 1 2 broken.wav\n")
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        screen.await("Audio did not finish loading") { screen.onMain { !screen.vm().soundLoadingActive && screen.vm().uiLoaded } }
        screen.capture("audio-partial-before-details")
        screen.node(failedCount(1))
        screen.assertIndicatorDrawsNoSentence()
        openFailureList(1)
        screen.node(By.textContains("broken.wav"))
        screen.node(By.text(screen.text(R.string.audio_load_reason_unreadable) + " · 1"))
        screen.capture("audio-partial-details")
        screen.clickDescription(R.string.menu_back)
        screen.node(By.res("menu_sound_failures"))
    }

    @Test fun aliasedFailuresKeepOriginalFileNamesInDetails() {
        val archive = File(screen.context.cacheDir, "colliding-failures.zip")
        try {
            java.util.zip.ZipOutputStream(archive.outputStream()).use { zip ->
                for ((path, text) in linkedMapOf(
                    "keySound" to "1 1 1 silence.wav\n1 1 2 end.wav\n1 1 3 END.wav\n",
                    "sounds/end.wav" to "unreadable lower", "sounds/END.wav" to "unreadable upper")) {
                    zip.putNextEntry(java.util.zip.ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry()
                }
            }
            com.kimjisub.launchpad.manager.PackArchive.extract(archive, screen.pack())
            screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
            screen.node(failedCount(2))
            openFailureList(2)
            screen.node(By.textContains("end.wav"))
            screen.capture("audio-colliding-filename-details")
            screen.node(By.textContains("END.wav"))
            org.junit.Assert.assertFalse(screen.has(By.textContains(".unipad-entry-")))
        } finally { archive.delete() }
    }

    @Test fun anAllFailedPackOffersRetryAndReturnsToTheSameSelection() {
        File(screen.pack(), "sounds/broken.wav").writeText("not an audio file")
        File(screen.pack(), "keySound").writeText("1 1 1 broken.wav\n")
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        screen.capture("audio-all-failed-before-notice")
        screen.node(failedCount(1))
        screen.assertIndicatorDrawsNoSentence()
        openFailureList(1)
        screen.node(By.text(screen.text(R.string.audio_load_retry)))
        screen.capture("audio-all-failed-notice")
        // Asking is not enough: playback stops only once the retry is confirmed.
        screen.click(By.res("menu_sound_retry"))
        screen.node(By.res("menu_retry_confirm"))
        screen.capture("audio-retry-confirm")
        val before = screen.onMain { screen.vm() }
        screen.clickText(R.string.cancel)
        screen.node(By.res("menu_sound_failure_list"))
        org.junit.Assert.assertTrue(screen.onMain { screen.vm() === before && before.enable })
        confirmRetry()
        // While one screen replaces the other, no play screen is resumed for a moment.
        screen.await("The retry did not open the pack again") { runCatching { screen.vm() !== before }.getOrDefault(false) }
        screen.node(failedCount(1))
    }

    @Test fun retryReinspectsTheFileAndCanOpenTheRecoveredPack() {
        val file = File(screen.pack(), "sounds/broken.wav")
        file.writeText("not an audio file")
        File(screen.pack(), "keySound").writeText("1 1 1 broken.wav\n")
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        screen.node(failedCount(1))
        org.junit.Assert.assertEquals("not an audio file", file.readText())
        // A user repairing the source is external to the app. Retry must not reuse the old rejection.
        file.writeBytes(File(screen.pack(), "sounds/silence.wav").readBytes())
        openFailureList(1)
        confirmRetry()
        screen.node(By.desc(screen.text(R.string.menu)))
        screen.await("The recovered pack did not finish loading") { screen.onMain { screen.vm().soundLoadReport != null } }
        org.junit.Assert.assertEquals(1, screen.onMain { screen.vm().soundLoadReport!!.loadedFiles })
        org.junit.Assert.assertTrue(screen.onMain { screen.vm().soundLoadReport!!.failures.isEmpty() })
        screen.capture("audio-retry-recovered")
    }

    @Test fun aLargeFailureReportCanOpenDetailsWithoutBuildingEveryRow() {
        File(screen.pack(), "sounds/broken.wav").writeText("not audio")
        File(screen.pack(), "keySound").writeText("1 1 1 silence.wav\n1 1 2 broken.wav\n")
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        screen.node(failedCount(1))
        // Exercise report rendering independently of disk/decoder cost. This is not a physical
        // low-memory device measurement, and no production hook is added for the synthetic report.
        val failures = List(100_000) { index ->
            com.kimjisub.launchpad.unipack.runner.SoundRunner.FileFailure(
                File("missing-$index.wav"), com.kimjisub.launchpad.unipack.runner.SoundRunner.FailureReason.UNREADABLE)
        }
        screen.onMain {
            val vm = screen.vm()
            @Suppress("UNCHECKED_CAST")
            val state = vm.javaClass.getDeclaredField("soundLoadReport\$delegate").apply { isAccessible = true }.get(vm)
                as androidx.compose.runtime.MutableState<com.kimjisub.launchpad.unipack.runner.SoundRunner.LoadReport?>
            state.value = com.kimjisub.launchpad.unipack.runner.SoundRunner.LoadReport(100_001, 1, failures, 0)
        }
        screen.node(failedCount(100_000))
        openFailureList(100_000)
        screen.node(By.textContains("missing-0.wav"))
        screen.capture("audio-large-failure-list")
        screen.clickDescription(R.string.menu_back)
        screen.node(By.res("menu_sound_failures"))
    }

    @Test fun multipleReasonsAreCountedOnceAndSurviveRecreation() = checkMixed("en")
    @Test fun koreanShowsTheApprovedReasonsAndReturnsFromDetails() = checkMixed("ko")

    private fun checkMixed(language: String) {
        val original = com.kimjisub.launchpad.AppLanguage.get()
        val decoded = java.util.concurrent.CopyOnWriteArrayList<String>()
        val engine = object : com.kimjisub.launchpad.unipack.runner.SoundRunner.Engine by com.kimjisub.launchpad.unipack.runner.SoundRunner.OboeEngine {
            override fun decode(file: File, interrupted: () -> Boolean): com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio? {
                decoded += file.name
                // This verifies cause reporting. It does not reproduce physical device memory pressure.
                if (file.name == "memory.wav") throw OutOfMemoryError("injected allocation failure")
                if (file.name == "decode.wav") return null
                return com.kimjisub.launchpad.unipack.runner.SoundRunner.OboeEngine.decode(file, interrupted)
            }
        }
        val binding = org.koin.dsl.module { single<com.kimjisub.launchpad.unipack.runner.SoundRunner.Engine> { engine } }
        org.koin.core.context.loadKoinModules(binding)
        try {
            com.kimjisub.launchpad.AppLanguage.set(language)
            val folder = File(screen.pack(), "sounds")
            File(folder, "broken.wav").writeText("not audio")
            for (name in listOf("decode.wav", "memory.wav")) File(folder, name).writeBytes(File(folder, "silence.wav").readBytes())
            wave("long.wav", 700, 60)
            File(screen.pack(), "keySound").writeText("1 1 1 silence.wav\n1 1 2 broken.wav\n1 1 3 long.wav\n1 1 4 decode.wav\n1 1 5 memory.wav\n1 1 6 broken.wav\n")
            val scenario = screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
            val failedLine = if (language == "ko") "소리 4개 준비 실패" else "4 sounds didn't load"
            val details = if (language == "ko") listOf("너무 길거나 큰 소리", "읽을 수 없는 파일", "재생할 수 없는 소리", "기기 메모리 부족")
                else listOf("Too long or too large", "Can\'t be read", "Can\'t be played", "Not enough memory")
            screen.node(failedMark(failedLine))
            screen.assertIndicatorDrawsNoSentence()
            org.junit.Assert.assertEquals(listOf("silence.wav", "decode.wav", "memory.wav"), decoded.toList())
            org.junit.Assert.assertEquals(5, screen.onMain { screen.vm().soundLoadReport!!.usedFiles })
            org.junit.Assert.assertEquals(4, screen.onMain { screen.vm().soundLoadReport!!.failures.size })
            screen.capture("audio-multiple-$language")
            scenario.recreate()
            screen.node(failedMark(failedLine))
            screen.click(By.desc(if (language == "ko") "메뉴, 소리 4개 준비 실패" else "Menu, 4 sounds didn't load"))
            screen.click(By.res("menu_sound_failures"))
            // Each reason heads one group with its count; only file names are listed below. A phone shows
            // only part of the list at once, so it is read from the top down.
            screen.node(By.res("menu_sound_failure_list"))
            screen.capture("audio-multiple-details-$language")
            val rows = listOf("broken.wav" to details[1], "long.wav" to details[0], "decode.wav" to details[2], "memory.wav" to details[3])
            for ((name, reason) in rows) {
                screen.scrollTo(By.text(reason + " · 1"), androidx.test.uiautomator.Direction.DOWN)
                screen.scrollTo(By.textContains(name), androidx.test.uiautomator.Direction.DOWN)
            }
            scenario.recreate()
            // The list stays open in the menu across recreation, and Back leads out of it step by step.
            screen.node(By.res("menu_sound_failure_list"))
            screen.click(By.desc(if (language == "ko") "뒤로" else "Back"))
            screen.node(By.res("menu_sound_failures"))
        } finally {
            screen.close()
            org.koin.core.context.unloadKoinModules(binding)
            com.kimjisub.launchpad.AppLanguage.set(original)
        }
    }

    private fun wave(name: String, actualSeconds: Int, claimedSeconds: Int) {
        val size = actualSeconds * 48_000 * 4
        val header = java.nio.ByteBuffer.allocate(56).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(size + 48).put("WAVEfmt ".toByteArray()).putInt(16)
        header.putShort(1).putShort(2).putInt(48_000).putInt(192_000).putShort(4).putShort(16)
        header.put("fact".toByteArray()).putInt(4).putInt(claimedSeconds * 48_000)
        header.put("data".toByteArray()).putInt(size)
        java.io.RandomAccessFile(File(screen.pack(), "sounds/$name"), "rw").use {
            it.write(header.array()); it.setLength(56L + size)
        }
    }

    @Test fun physicalLengthWinsOverFalseDurationBeforeTheRealDecoderRuns() {
        wave("claimed-700.wav", 5, 700)
        wave("claimed-60.wav", 700, 60)
        File(screen.pack(), "keySound").writeText("1 1 1 claimed-700.wav\n1 1 2 claimed-60.wav\n")
        val decoded = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Int>>()
        val engine = object : com.kimjisub.launchpad.unipack.runner.SoundRunner.Engine by com.kimjisub.launchpad.unipack.runner.SoundRunner.OboeEngine {
            override fun decode(file: File, interrupted: () -> Boolean) = com.kimjisub.launchpad.unipack.runner.SoundRunner.OboeEngine.decode(file, interrupted)?.also {
                decoded += file.name to it.numFrames
            }
        }
        val binding = org.koin.dsl.module { single<com.kimjisub.launchpad.unipack.runner.SoundRunner.Engine> { engine } }
        org.koin.core.context.loadKoinModules(binding)
        try {
            screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
            screen.node(failedCount(1))
            org.junit.Assert.assertEquals(listOf("claimed-700.wav" to 240_000), decoded.toList())
            org.junit.Assert.assertEquals(480_000L, screen.onMain { screen.vm().soundLoadReport!!.reservedCost })
            org.junit.Assert.assertTrue(screen.onMain { screen.vm().unipack.soundTable!![0][0][0]!![0].id >= 0 })
            screen.capture("audio-physical-duration")
            screen.node(By.desc(screen.plural(R.plurals.cd_menu_sounds_failed, 1)))
        } finally {
            screen.close()
            org.koin.core.context.unloadKoinModules(binding)
        }
    }

    @Test fun aDecoderTheSystemBreaksIsReplacedAndEverySoundLoads() {
        val folder = File(screen.pack(), "sounds")
        for (name in listOf("second.wav", "third.wav")) File(folder, name).writeBytes(File(folder, "silence.wav").readBytes())
        File(screen.pack(), "keySound").writeText("1 1 1 silence.wav\n1 1 2 second.wav\n1 1 3 third.wav\n")
        val created = java.util.concurrent.atomic.AtomicInteger()
        // The first decoder is already released when the app configures it, as after the media
        // service reports UNKNOWN_ERROR while setting it up.
        com.kimjisub.launchpad.audio.OboeAudioEngine.createDecodersWith { mime ->
            android.media.MediaCodec.createDecoderByType(mime).also { if (created.getAndIncrement() == 0) it.release() }
        }
        try {
            screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
            screen.await("Audio did not finish loading") {
                screen.onMain { !screen.vm().soundLoadingActive && screen.vm().uiLoaded && screen.vm().soundLoadReport != null }
            }
            val failures = screen.onMain { screen.vm().soundLoadReport!!.failures.size }
            val menu = By.desc(screen.text(R.string.menu))
            val notice = failedCount(failures)
            // Loading state can finish before Compose draws its result. Wait for the actual window;
            // a decoder without retries must also leave a visible failure before its value check fails.
            screen.await("The completed audio result was not shown") {
                !screen.has(By.text(screen.text(R.string.loading))) &&
                    !screen.has(By.descStartsWith(screen.text(R.string.sound_prep_progress_spoken).substringBefore('%'))) &&
                    (if (failures > 0) screen.has(notice) else screen.has(menu) && !screen.has(failedCount(1)))
            }
            screen.capture("audio-decoder-replaced")
            org.junit.Assert.assertEquals(3, screen.onMain { screen.vm().soundLoadReport!!.loadedFiles })
            org.junit.Assert.assertEquals("one decoder per file and one replacement", 4, created.get())
            screen.node(menu)
            org.junit.Assert.assertTrue(screen.onMain { screen.vm().soundLoadReport!!.failures.isEmpty() })
            org.junit.Assert.assertFalse(screen.onMain { screen.vm().isOptionWindowVisible })
            org.junit.Assert.assertTrue(screen.onMain { (0 until 3).all { y -> screen.vm().unipack.soundTable!![0][0][y]!![0].id >= 0 } })
        } finally {
            screen.close()
            com.kimjisub.launchpad.audio.OboeAudioEngine.createDecodersWith(null)
        }
    }

    @Test fun aLightOnlyPackOpensWithoutASoundFailureNotice() {
        File(screen.pack(), "keySound").writeText("")
        screen.openPlay()
        screen.capture("audio-light-only")
        org.junit.Assert.assertFalse(screen.has(By.res("play_indicator_problem")))
    }
}
