package com.kimjisub.launchpad.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.kimjisub.launchpad.unipack.runner.PackPreviewController

/** What the main screen's preview asks of the device; see [PackPreviewController]. */
class PreviewPlatform(private val context: Context) : PackPreviewController.Platform {

	private val audioManager = context.getSystemService(AudioManager::class.java)
	private val accessibility = context.getSystemService(AccessibilityManager::class.java)
	private var onFocusLoss: (() -> Unit)? = null
	// For a moment only, so the music another app was playing goes on after the preview.
	private val focus = AudioFocusController(audioManager, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) { change ->
		if (change != AudioManager.AUDIOFOCUS_GAIN) onFocusLoss?.invoke()
	}
	private var unplug: BroadcastReceiver? = null

	/**
	 * Not with a silent or vibrating ringer, no media volume, a screen reader exploring by touch, or
	 * other music playing. Our own output, left open between two previews, would count as music.
	 */
	override fun autoStartAllowed(): Boolean {
		if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
		if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return false
		if (accessibility.isTouchExplorationEnabled) return false
		if (ownOutputClosed() && audioManager.isMusicActive) return false
		return true
	}

	private fun ownOutputClosed(): Boolean = try {
		OboeAudioEngine.outputToken() == null
	} catch (_: Throwable) {
		true
	}

	override fun requestFocus(onLoss: () -> Unit): Boolean {
		onFocusLoss = onLoss
		return focus.request()
	}

	override fun abandonFocus() {
		onFocusLoss = null
		focus.abandon()
	}

	override fun abandonFocusForGood() {
		onFocusLoss = null
		focus.abandonForGood()
	}

	override fun watchUnplug(onUnplug: () -> Unit) {
		unwatchUnplug()
		val receiver = object : BroadcastReceiver() {
			override fun onReceive(context: Context, intent: Intent) {
				if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) onUnplug()
			}
		}
		ContextCompat.registerReceiver(
			context, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
		)
		unplug = receiver
	}

	override fun unwatchUnplug() {
		unplug?.let { context.unregisterReceiver(it) }
		unplug = null
	}

	/** Runs the controller's tasks on the main thread. */
	class MainThread : PackPreviewController.Main {
		private val handler = Handler(Looper.getMainLooper())
		override fun post(task: Runnable) {
			handler.post(task)
		}

		override fun postDelayed(task: Runnable, delayMs: Long) {
			handler.postDelayed(task, delayMs)
		}

		override fun cancel(task: Runnable) = handler.removeCallbacks(task)
	}
}
