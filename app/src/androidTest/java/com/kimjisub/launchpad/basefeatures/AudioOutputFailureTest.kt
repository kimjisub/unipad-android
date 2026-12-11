package com.kimjisub.launchpad.basefeatures

import androidx.test.ext.junit.runners.AndroidJUnit4

import android.app.LocaleManager
import android.os.LocaleList
import android.view.accessibility.AccessibilityEvent
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.TestCaptures
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.core.module.Module
import org.koin.dsl.module
import java.util.Locale
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Injects engine failures; it does not simulate or establish a real phone-call failure. */
@RunWith(AndroidJUnit4::class)
class AudioOutputFailureTest {
    private lateinit var screen: FeatureScreen
    private lateinit var doubles: Module
    private val startGate = CountDownLatch(1)
    @Volatile private var failDuringDecode = false
    private lateinit var localeManager: LocaleManager
    private lateinit var originalLocales: LocaleList

    @Before fun setUp() {
        assumeTrue("Requires API 33: LocaleManager.applicationLocales", android.os.Build.VERSION.SDK_INT >= 33)
        screen = FeatureScreen()
        localeManager = screen.context.getSystemService(LocaleManager::class.java)
        originalLocales = localeManager.applicationLocales
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        screen.install()
        val recording = RecordingAudio()
        val engine = object : SoundRunner.Engine by recording {
            override fun start(): Boolean {
                check(startGate.await(10, TimeUnit.SECONDS)) { "Output failure was not released" }
                return failDuringDecode
            }

            override fun decode(file: File, interrupted: () -> Boolean): OboeAudioEngine.DecodedAudio? {
                check(!failDuringDecode) { "Deliberate sound decoding failure" }
                return recording.decode(file, interrupted)
            }
        }
        doubles = module { single<SoundRunner.Engine> { engine } }
        loadKoinModules(doubles)
    }

    @After fun tearDown() {
        startGate.countDown()
        try {
            if (::screen.isInitialized) screen.close()
        } finally {
            try {
                if (::doubles.isInitialized) unloadKoinModules(doubles)
            } finally {
                if (::originalLocales.isInitialized) localeManager.applicationLocales = originalLocales
            }
        }
    }

    @Test fun outputStartupFailureShowsEnglishNoticeAndClosesPlayback() =
        assertVisibleNotice(Locale.ENGLISH, "Couldn't open audio output.\nTry opening the pack again.")

    @Test fun outputStartupFailureShowsKoreanNoticeAndClosesPlayback() =
        assertVisibleNotice(Locale.KOREAN, "소리 출력을 시작하지 못했습니다.\n팩을 다시 열어 주세요.")

    @Test fun decodingFailureShowsEnglishReasonsAndKeepsRetry() = assertDecodeNotice(Locale.ENGLISH)

    @Test fun decodingFailureShowsKoreanReasonsAndKeepsRetry() = assertDecodeNotice(Locale.KOREAN)

    /**
     * Both sounds of the pack fail to decode. Nothing opens over the pads: the indicator's red mark and
     * the menu button say how many failed, the mark opens their list in the menu with each file's name
     * and reason, "Try again" there asks to load them again, and the menu's quit leads back to the pack
     * list. Every word is read from the app's own strings in the language the play screen uses.
     */
    private fun assertDecodeNotice(locale: Locale) {
        failDuringDecode = true
        localeManager.applicationLocales = LocaleList(locale)
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        val activity = screen.resumed()
        val resources = screen.onMain { activity.resources }
        assertEquals(locale.language, resources.configuration.locales[0].language)
        fun text(id: Int) = resources.getString(id)
        fun plural(id: Int, count: Int) = resources.getQuantityString(id, count, count)
        startGate.countDown()
        val files = listOf("silence.wav", "silence2.wav")
        val count = plural(R.plurals.sound_prep_failed, files.size)
        screen.node(By.res("play_indicator_problem").hasDescendant(By.desc(count)))
        screen.node(By.desc(plural(R.plurals.cd_menu_sounds_failed, files.size)))
        assertTrue("The failure must stay open for retry", !activity.isFinishing && !activity.isDestroyed)
        screen.capture("audio-decoding-mark-${locale.language}")

        screen.click(By.res("play_indicator_problem"))
        screen.node(By.res("menu_page_title").text(count))
        files.forEach { name -> screen.node(By.res("menu_sound_failure_list").hasDescendant(By.textContains(name))) }
        val reasons = screen.node(By.res("menu_sound_failure_list"))
            .findObjects(By.textContains(text(R.string.audio_load_reason_decode)))
        assertEquals("Each failed file must give its reason", files.size, reasons.size)
        screen.capture("audio-decoding-reasons-${locale.language}")

        // "Try again" asks once more before playback stops; cancelling keeps the pack open.
        screen.node(By.text(text(R.string.audio_load_retry)))
        screen.click(By.res("menu_sound_retry"))
        screen.node(By.res("menu_retry_confirm"))
        screen.node(By.text(text(R.string.sound_retry_load_again)))
        screen.click(By.res("menu_retry_cancel"))
        screen.node(By.res("menu_sound_failure_list"))
        assertTrue("Cancelling the retry must keep the pack open", !activity.isFinishing && !activity.isDestroyed)

        // Back on the menu's main page, its first row still leads to the list, and quit returns to the pack list.
        // The menu's own Back button, in the app's window: the system navigation bar's Back has the same description.
        screen.click(By.pkg(activity.packageName).desc(text(R.string.menu_back)))
        screen.node(By.res("menu_sound_failures"))
        screen.click(By.desc(text(R.string.quit)))
        screen.await("Quit did not close the failed pack") { activity.isFinishing || activity.isDestroyed }
    }

    private fun assertVisibleNotice(locale: Locale, expected: String) {
        failDuringDecode = false
        val captureName = "audio-output-failure"
        localeManager.applicationLocales = LocaleList(locale)
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        val activity = screen.resumed()
        assertEquals(locale.language, screen.onMain { activity.resources.configuration.locales[0].language })
        // Toasts are noninteractive system windows, so read their displayed accessibility event
        // rather than looking for an app view. Capture immediately while that same toast is visible.
        val shownMessages = CopyOnWriteArrayList<String>()
        val shown = try {
            screen.instrumentation.uiAutomation.executeAndWaitForEvent(
                {
                    startGate.countDown()
                    screen.await("Playback must close after the engine fails") {
                        screen.onMain { activity.isFinishing || activity.isDestroyed }
                    }
                    screen.capture("$captureName-closed-${locale.language}")
                },
                { event ->
                    val isToast = event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED &&
                        event.className?.toString() == "android.widget.Toast"
                    if (isToast) shownMessages += event.text.toString()
                    isToast && event.packageName?.toString() == screen.context.packageName &&
                        event.text.firstOrNull()?.toString() == expected
                },
                10000,
            )
        } catch (error: TimeoutException) {
            screen.capture("$captureName-missing-${locale.language}")
            throw AssertionError("No displayed toast with exact text: $expected; received: $shownMessages", error)
        }
        screen.instrumentation.uiAutomation.waitForIdle(100, 1000)
        screen.capture("$captureName-visible-${locale.language}")
        // Android also appends the application label; the first entry is the displayed message.
        assertEquals(expected, shown.text.first().toString())
        assertTrue(TestCaptures.save(screen.device, "basefeatures-captures/$captureName-${locale.language}-event.txt") {
            it.writeText(shown.toString())
            true
        })
        screen.await("Playback must still close after output startup fails") {
            screen.onMain { activity.isFinishing || activity.isDestroyed }
        }
    }
}
