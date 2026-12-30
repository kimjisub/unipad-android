package com.kimjisub.launchpad.unipack.runner

import com.kimjisub.launchpad.tool.Log
import java.util.concurrent.Executor

/**
 * The main screen's pack preview: what the chosen row's preview control shows, and when the preview
 * plays. Every call and every [onChange] happens on the main thread.
 *
 * Choosing a row by touch starts the preview at once; moving the choice with a Launchpad starts it
 * once the choice has rested for [dwellMs], so passing rows stay silent. It does not start by itself
 * while [Platform.autoStartAllowed] says no (silent ringer, no media volume, other music, touch
 * exploration); the row's control still starts it. Everything that ends it goes through [stop].
 */
class PackPreviewController(
	private val platform: Platform,
	// Throws when the pack could not be read this time; a pack read without a sound to hear returns a
	// timeline that is not audible, or null.
	private val read: (path: String) -> PreviewTimeline?,
	private val background: Executor,
	private val main: Main,
	private val newPlayer: (PreviewTimeline, PackPreview.Listener) -> Player,
	private val onChange: (Display) -> Unit,
	private val dwellMs: Long = DWELL_MS,
) {
	/** What the chosen row shows: nothing, the control to listen, or the control to stop listening. */
	enum class State { HIDDEN, STOPPED, PLAYING }

	data class Display(val path: String?, val state: State)

	interface Platform {
		fun autoStartAllowed(): Boolean
		/** Asks for audio focus; [onLoss] is called on the main thread when another sound takes it. */
		fun requestFocus(onLoss: () -> Unit): Boolean
		fun abandonFocus()
		/** Watches for headphones being unplugged while the preview plays. */
		fun watchUnplug(onUnplug: () -> Unit)
		fun unwatchUnplug()
	}

	interface Main {
		fun post(task: Runnable)
		fun postDelayed(task: Runnable, delayMs: Long)
		fun cancel(task: Runnable)
	}

	interface Player {
		fun start()
		fun stop(handOverTo: String? = null)
	}

	var display = Display(null, State.HIDDEN)
		private set

	private var player: Player? = null
	// Changes with every start and stop, so a read or a preview that ends late is ignored.
	private var serial = 0
	private var holdingFocus = false
	private val silent = HashSet<String>()
	private val dwell = Runnable { begin() }

	/** The chosen pack changed to [path] (null: nothing chosen). */
	fun select(path: String?, hasAutoPlay: Boolean, byTouch: Boolean) {
		if (path == display.path) return
		stop()
		show(Display(path, if (path == null || !hasAutoPlay || path in silent) State.HIDDEN else State.STOPPED))
		if (display.state == State.HIDDEN || !platform.autoStartAllowed()) return
		if (byTouch) begin() else main.postDelayed(dwell, dwellMs)
	}

	/** The files of [path] may have changed: whether its auto play is heard is found out again. */
	fun reread(path: String, hasAutoPlay: Boolean) {
		silent.remove(path)
		if (path != display.path) return
		stop()
		show(Display(path, if (hasAutoPlay) State.STOPPED else State.HIDDEN))
	}

	/** The row's control: stops a playing preview, or starts it even where it does not start by itself. */
	fun toggle() {
		when (display.state) {
			State.PLAYING -> stop()
			State.STOPPED -> begin()
			State.HIDDEN -> {}
		}
	}

	/**
	 * The one way a preview ends early: another choice, Play, dragging the list, the screen hidden, the
	 * pack gone. Sound stops at once; the output is closed off the main thread.
	 */
	fun stop() = end(null)

	/** Play was pressed for [path]: the preview ends, and what it prepared is handed to the play screen. */
	fun handOver(path: String) = end(path.takeIf { it == display.path })

	private fun end(handOverTo: String?) {
		main.cancel(dwell)
		serial++
		player?.stop(handOverTo)
		player = null
		if (holdingFocus) {
			holdingFocus = false
			platform.unwatchUnplug()
			platform.abandonFocus()
		}
		if (display.state == State.PLAYING) show(display.copy(state = State.STOPPED))
	}

	private fun begin() {
		val path = display.path ?: return
		if (display.state != State.STOPPED) return
		if (!platform.requestFocus(onLoss = ::stop)) return
		holdingFocus = true
		platform.watchUnplug(::stop)
		val mine = ++serial
		show(display.copy(state = State.PLAYING))
		background.execute {
			val timeline = try {
				read(path)
			} catch (e: Exception) {
				// A read that failed this time (storage busy, a file being replaced) may succeed on the next
				// press, so the control stays.
				Log.err("Preview could not read the pack", e)
				main.post { if (mine == serial) stop() }
				return@execute
			}
			main.post { if (mine == serial) play(path, timeline, mine) }
		}
	}

	private fun play(path: String, timeline: PreviewTimeline?, mine: Int) {
		if (timeline == null || !timeline.audible) {
			// Known only now that the pack was read: nothing in its auto play would be heard.
			silent.add(path)
			stop()
			show(display.copy(state = State.HIDDEN))
			return
		}
		player = newPlayer(timeline, object : PackPreview.Listener {
			override fun onFinished() {
				main.post { if (mine == serial) stop() }
			}
		}).also { it.start() }
	}

	private fun show(next: Display) {
		if (next == display) return
		display = next
		onChange(next)
	}

	companion object {
		const val DWELL_MS = 250L
	}
}
