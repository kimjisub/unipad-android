package com.kimjisub.launchpad.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.accessibility.AccessibilityManager
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import io.mockk.EqMatcher
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * How long each screen says it needs the sound. The preview asks for a moment, so another app's music
 * goes on after it; the play screen asks for good, so that music stays stopped.
 *
 * Local tests run with SDK_INT 0, so [AudioFocusController.request] takes the way of Android 7 here; the
 * request built for Android 8 and later is read from the controller itself.
 */
class AudioFocusKindTest {
	private val audioManager = mockk<AudioManager>(relaxed = true)
	private lateinit var play: PlayActivity

	@Before
	fun setUp() {
		ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
			override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
			override fun postToMainThread(runnable: Runnable) = runnable.run()
			override fun isMainThread() = true
		})
		@Suppress("DEPRECATION")
		every { audioManager.requestAudioFocus(any(), any(), any()) } returns AudioManager.AUDIOFOCUS_REQUEST_GRANTED
		play = PlayActivity()
		mockkObject(play)
		every { play.getSystemService(Context.AUDIO_SERVICE) } returns audioManager
		PlayActivity::class.java.getDeclaredField("vm").apply { isAccessible = true }
			.set(play, mockk<PlayActivityViewModel>(relaxed = true))
	}

	@After
	fun tearDown() {
		unmockkObject(play)
		ArchTaskExecutor.getInstance().setDelegate(null)
	}

	@Test
	fun thePreviewAsksForAMomentOnAndroid7() {
		assertTrue(preview().requestFocus {})
		verifyLegacyRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
	}

	@Test
	fun thePlayScreenAsksForGoodOnAndroid7() {
		assertTrue(playFocus().request())
		verifyLegacyRequest(AudioManager.AUDIOFOCUS_GAIN)
	}

	@Test
	fun thePreviewAsksForAMomentSinceAndroid8() =
		assertRequestBuiltWith(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, previewFocus())

	@Test
	fun thePlayScreenAsksForGoodSinceAndroid8() =
		assertRequestBuiltWith(AudioManager.AUDIOFOCUS_GAIN, playFocus())

	/** Headphones pulled out: the other app's focus is ended for good before the preview's is given back. */
	@Suppress("DEPRECATION")
	@Test
	fun thePreviewCanGiveTheSoundBackWithOtherMusicLeftPausedOnAndroid7() {
		var lost = false
		val preview = preview()
		assertTrue(preview.requestFocus { lost = true })
		preview.abandonFocusForGood()
		val listeners = mutableListOf<AudioManager.OnAudioFocusChangeListener>()
		verifyOrder {
			audioManager.requestAudioFocus(capture(listeners), AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
			audioManager.requestAudioFocus(capture(listeners), AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
			audioManager.abandonAudioFocus(capture(listeners))
		}
		// Another listener would be another holder of the focus to the system.
		assertEquals(1, listeners.toSet().size)
		assertFalse(lost)
	}

	private fun preview(): PreviewPlatform {
		val context = mockk<Context>(relaxed = true)
		every { context.getSystemService(AudioManager::class.java) } returns audioManager
		every { context.getSystemService(AccessibilityManager::class.java) } returns mockk(relaxed = true)
		return PreviewPlatform(context)
	}

	private fun previewFocus() = PreviewPlatform::class.java.getDeclaredField("focus")
		.apply { isAccessible = true }.get(preview()) as AudioFocusController

	private fun playFocus() = PlayActivity::class.java.getDeclaredMethod("getAudioFocus")
		.apply { isAccessible = true }.invoke(play) as AudioFocusController

	@Suppress("DEPRECATION")
	private fun verifyLegacyRequest(gain: Int) {
		verify(exactly = 1) { audioManager.requestAudioFocus(any(), any(), any()) }
		verify(exactly = 1) { audioManager.requestAudioFocus(any(), AudioManager.STREAM_MUSIC, gain) }
	}

	/** Only a builder made with [gain] is given a request to return; any other one fails the test. */
	private fun assertRequestBuiltWith(gain: Int, controller: AudioFocusController) {
		mockkConstructor(AudioFocusRequest.Builder::class, AudioAttributes.Builder::class)
		try {
			val attributes = mockk<AudioAttributes.Builder>()
			every { anyConstructed<AudioAttributes.Builder>().setUsage(any()) } returns attributes
			every { attributes.setContentType(any()) } returns attributes
			every { attributes.build() } returns mockk()
			val request = mockk<AudioFocusRequest>()
			val builder = mockk<AudioFocusRequest.Builder>()
			every { constructedWith<AudioFocusRequest.Builder>(EqMatcher(gain)).setAudioAttributes(any()) } returns builder
			every { builder.setOnAudioFocusChangeListener(any(), any()) } returns builder
			every { builder.build() } returns request
			val built = AudioFocusController::class.java.getDeclaredMethod("getFocusRequest")
				.apply { isAccessible = true }.invoke(controller)
			assertSame(request, built)
		} finally {
			unmockkConstructor(AudioFocusRequest.Builder::class, AudioAttributes.Builder::class)
		}
	}
}
