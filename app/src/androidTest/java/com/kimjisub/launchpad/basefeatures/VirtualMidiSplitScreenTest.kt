package com.kimjisub.launchpad.basefeatures

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Point
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.midi.MidiConnection
import com.kimjisub.launchpad.midi.MidiFixturePadActivity
import com.kimjisub.launchpad.midi.VirtualMidiConnection
import com.kimjisub.launchpad.midi.VirtualMidiFixture
import com.kimjisub.launchpad.midi.driver.Matrix
import com.kimjisub.launchpad.midi.driver.Noting
import com.kimjisub.launchpad.service.BackgroundPlayService
import com.kimjisub.launchpad.splitscreen.stackAndTaskLines
import com.kimjisub.launchpad.splitscreen.stackIds
import com.kimjisub.launchpad.splitscreen.stackOfTask
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import com.kimjisub.launchpad.viewmodel.PlayMode
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

/**
 * Another app on the same phone plays the pack through a virtual MIDI device, beside the play screen
 * in split screen or with the play screen out of sight. Pads pressed in that app's window keep
 * playing and lighting the pack while the play screen stays visible. Android 7–9 pause the window
 * that lost focus and Android 10 and later keep it resumed; each run checks the state its Android
 * version uses. With the play screen hidden (that app full screen, Home, lock) the pack goes on
 * playing while one playback notification shows; its Stop, the device disconnecting, another player
 * taking sound output, closing the pack and returning each end it, and nothing then plays or starts
 * it again out of sight. Losing sound output, rotating, resizing or the other app exiting while
 * visible still lets go of a held pad. A controller that is not a virtual device keeps the earlier
 * rules: its held pad stops once the other window has focus, and going Home lets go of it.
 */
@RunWith(AndroidJUnit4::class)
class VirtualMidiSplitScreenTest : PlaybackScreenTest() {
	private val fixture by lazy { VirtualMidiFixture(screen.context) }
	private val fingers by lazy { Fingers(screen) }
	private var connection: VirtualMidiConnection? = null
	private lateinit var scenario: ActivityScenario<PlayActivity>
	private lateinit var play: PlayActivity
	private lateinit var vm: PlayActivityViewModel
	private var resized = false

	// The playback notification is read from the notification list, which Android 13+ fill only once allowed.
	@Before fun allowNotifications() {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			screen.instrumentation.uiAutomation.grantRuntimePermission(screen.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
		}
	}

	// Each step runs even when an earlier one fails, so the display is always restored.
	@After fun leaveSplitScreen() {
		val failures = listOf(
			runCatching { fingers.cancelRemaining() },
			runCatching { connection?.let { fixture.close(it) } },
			runCatching { endSplitScreen() },
			runCatching { screen.await("The playback service outlived the test") { !serviceRunning() && playNotifications().isEmpty() } },
			runCatching { screen.onMain { MidiConnection.driver = Noting() } },
			runCatching { if (resized) screen.device.executeShellCommand("wm size reset") },
			runCatching { screen.device.setOrientationNatural() },
			runCatching { screen.device.unfreezeRotation() },
		).mapNotNull { it.exceptionOrNull() }
		failures.drop(1).forEach { failures.first().addSuppressed(it) }
		failures.firstOrNull()?.let { throw it }
	}

	/**
	 * The next test must start without this split screen: a split left behind opens its play screen
	 * in one half, beside a stale pad window that holds focus.
	 */
	private fun endSplitScreen() {
		runCatching { fixture.call("closePad") }
		if (::play.isInitialized) screen.onMain { if (!play.isDestroyed) play.finish() }
		// Before Android 9 the docked stack outlives the other half; removing it closes the play screen.
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) screen.device.executeShellCommand("am stack remove $DOCKED_STACK")
		// A pad window being recreated (a display change, or its process restarted after a test killed
		// it) misses a single close request, so it is asked again while one is shown.
		screen.await("The other app's window stayed open after the test") {
			val open = screen.device.hasObject(By.desc(PAD))
			if (open) runCatching { fixture.call("closePad") }
			!open
		}
		if (::play.isInitialized) screen.await("The play screen stayed open after the test") { screen.onMain { play.isDestroyed } }
	}

	@Test fun connectingBesideAnOpenEightByEightPackKeepsTheConnectionAndRedrawsTheLights() {
		openWithVirtualDevice()
		// Clearing and redrawing 64 pads and the 32-button ring, before any pad is pressed. The lights
		// are written on another thread, so they are counted once they have had time to arrive.
		val expected = 96 + 64 + 32
		runCatching { screen.await("The attach-time redraw did not reach the peer") { fixture.lights().size >= expected } }
		val lights = fixture.lights()
		Log.i(TAG, "API ${Build.VERSION.SDK_INT}: lights the peer received while connecting to the open 8x8 pack: ${lights.size}")
		assertTrue("The attach-time redraw did not reach the peer (${lights.size} of $expected messages)", lights.size >= expected)
		SystemClock.sleep(2_000)
		assertEquals("The connection must survive the attach-time redraw",
			VirtualMidiConnection.State.Connected(true), fixture.main { connection!!.state })
	}

	@Test fun padsPressedInTheOtherWindowKeepPlayingAndLighting() {
		openBesideTheVirtualApp()
		fixture.call("clear")
		val finger = fingers.down(otherAppPad())
		screen.await("The other window's press did not reach the play screen") { audio.plays.size == 1 }
		// Longer than the delayed stop of an ordinary unfocused window.
		SystemClock.sleep(1_500)
		assertBesideTheOtherApp()
		assertEquals("The held pad must keep looping while the play screen is visible", 1, audio.ringingLoops().size)
		screen.await("The pack's light did not reach the other app") { lightOn() >= 0 }
		screen.capture("virtual-midi-split-held")
		fingers.up(finger)
		screen.await("Releasing in the other window did not stop the loop") { audio.ringingLoops().isEmpty() }
		screen.await("The light-off did not follow the light-on at the other app") { lightOffAfter(lightOn()) }
		assertEquals("One press must play once", 1, audio.plays.size)
		fingers.up(fingers.down(otherAppPad()))
		screen.await("A second press in the other window did not play") { audio.plays.size == 2 }
		screen.capture("virtual-midi-split-released")
	}

	/**
	 * Home beside the other app: wherever the system puts the play screen (hidden, or minimized beside
	 * the launcher by the docked split of Android 7–12), what the other app sends keeps playing.
	 */
	@Test fun goingHomeBesideTheVirtualAppKeepsPlaying() {
		openBesideTheVirtualApp()
		val finger = holdOtherAppPad()
		// pressHome reports whether the window list changed in time, which the minimized dock delays.
		screen.device.pressHome()
		screen.await("Home did not cover the other app's window") { !screen.device.hasObject(By.desc(PAD)) }
		val hidden = screen.within(HOME_HIDE_MS) { screen.onMain { !vm.screenVisible } }
		Log.i(TAG, "API ${Build.VERSION.SDK_INT}: Home ${if (hidden) "hid the play screen" else "left the play screen docked beside the launcher"}")
		liftHeldFinger(finger, "going Home")
		if (hidden) assertPlayingOutOfSight("going Home") else assertPlaysPress("going Home beside the minimized dock")
		screen.capture("virtual-midi-split-after-going-Home")
	}

	/** The reporter's case, without split screen: Home keeps playing until the notification's Stop. */
	@Test fun goingHomeWithTheVirtualAppKeepsPlayingUntilTheNotificationsStop() {
		openWithVirtualDevice()
		hideByHome()
		assertPlayingOutOfSight("going Home")
		val shown = playNotifications().single().notification
		assertEquals("The notification names the pack", vm.unipack.title, shown.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
		val stop = shown.actions.single()
		assertEquals(screen.context.getString(R.string.background_play_stop), stop.title.toString())
		stop.actionIntent.send()
		assertBackgroundPlayEnded("the notification's Stop")
	}

	/** As a person sees it: the notification pulled down from the status bar, and its Stop tapped there. */
	@Test fun tappingStopInTheNotificationShadeEndsBackgroundPlay() {
		openWithVirtualDevice()
		hideByHome()
		assertPlayingOutOfSight("going Home")
		val title = playNotifications().single().notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
		// Some versions show action labels in capitals.
		val stopLabel = Pattern.compile(Pattern.quote(screen.context.getString(R.string.background_play_stop)), Pattern.CASE_INSENSITIVE)
		withNotificationShade {
			whereATapReachesIt(By.text(title), "the pack's notification")
			// A low-priority notification can be collapsed, hiding its action until it is expanded.
			expandNotification(By.text(title), By.text(stopLabel))
			val stop = whereATapReachesIt(By.text(stopLabel), "the notification's Stop")
			screen.capture("background-play-notification")
			stop.click()
			assertBackgroundPlayEnded("tapping Stop in the notification shade")
		}
	}

	/**
	 * A window over the play screen (a permission or system dialog) pauses it without hiding it. Auto
	 * play stops as on any switch away, and waits for Play after returning; nothing stays running.
	 */
	@Test fun aWindowOverThePlayScreenStopsAutoPlay() {
		File(screen.pack(), "autoPlay").writeText("on 1 1\ndelay 60000\n")
		openWithVirtualDevice()
		screen.onMain { vm.switchPlayMode(PlayMode.AutoPlay) }
		screen.await("Auto play did not start") { screen.onMain { vm.isAutoPlayPlaying } }
		// ActivityScenario pauses the screen under a floating window of its own, as a dialog would.
		scenario.moveToState(Lifecycle.State.STARTED)
		screen.await("The window over the play screen did not pause it") {
			screen.onMain { play.lifecycle.currentState == Lifecycle.State.STARTED }
		}
		screen.await("A window over the play screen left auto play running") { screen.onMain { !vm.isAutoPlayPlaying } }
		scenario.moveToState(Lifecycle.State.RESUMED)
		screen.await("The play screen did not return") { screen.onMain { play.lifecycle.currentState == Lifecycle.State.RESUMED } }
		screen.await("Returning left the playback service") { !serviceRunning() && playNotifications().isEmpty() }
		SystemClock.sleep(1_000)
		screen.onMain {
			assertFalse("Coming back must wait for Play", vm.isAutoPlayPlaying)
			assertTrue("Coming back keeps the chosen auto play", vm.playMode == PlayMode.AutoPlay)
		}
	}

	/** Without a virtual device, going Home lets go of the controller's held pad; nothing plays out of sight. */
	@Test fun goingHomeWithoutAVirtualDeviceLetsGoOfTheHeldPad() {
		loopTopLeftPad()
		screen.openPlay()
		play = screen.resumed() as PlayActivity
		vm = screen.vm()
		val driver = Matrix()
		// The controller path a USB device uses, without a virtual connection.
		screen.onMain {
			MidiConnection.initConnection(Intent(), screen.context.getSystemService(UsbManager::class.java), screen.context)
			MidiConnection.driver = driver
		}
		screen.onMain { driver.getSignal(9, 0x90, 64, 127) }
		screen.await("The controller press did not play") { audio.ringingLoops().size == 1 }
		screen.goHome { screen.onMain { !vm.screenVisible } }
		screen.await("Going Home left the controller's pad looping") { audio.ringingLoops().isEmpty() }
		screen.await("Going Home left the sound stream open") { !streamOpen() }
		assertFalse("Going Home without a virtual device started the playback service", serviceRunning())
		assertTrue("Going Home without a virtual device showed the playback notification", playNotifications().isEmpty())
		assertNull("The hidden play screen kept the controller", screen.onMain { MidiConnection.controller })
		screen.onMain { driver.getSignal(8, 0x80, 64, 0) }
	}

	@Test fun theOtherAppGoingFullScreenKeepsPlayingItsPads() {
		openBesideTheVirtualApp()
		val finger = holdOtherAppPad()
		exitSplitScreen()
		screen.await("The full-screen app did not hide the play screen") { screen.onMain { !vm.screenVisible } }
		liftHeldFinger(finger, "the other app going full screen")
		assertPlayingOutOfSight("the other app going full screen")
		screen.capture("virtual-midi-split-after-the-other-app-going-full-screen")
	}

	@Test fun theVirtualAppDisconnectingOutOfSightEndsBackgroundPlay() {
		openWithVirtualDevice()
		hideByHome()
		assertPlayingOutOfSight("going Home")
		fixture.close(connection!!)
		connection = null
		assertBackgroundPlayEnded("the virtual app disconnecting")
	}

	// The stream-type request exists on every supported version, as in losingSoundOutputLetsGoOfTheHeldPad.
	@Suppress("DEPRECATION")
	@Test fun anotherPlayerTakingSoundOutOfSightEndsBackgroundPlay() {
		openWithVirtualDevice()
		hideByHome()
		assertPlayingOutOfSight("going Home")
		val audioManager = screen.context.getSystemService(AudioManager::class.java)
		val otherPlayer = AudioManager.OnAudioFocusChangeListener { }
		try {
			assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
				audioManager.requestAudioFocus(otherPlayer, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN))
			assertBackgroundPlayEnded("another player taking sound output")
		} finally {
			audioManager.abandonAudioFocus(otherPlayer)
		}
	}

	@Test fun closingThePackOutOfSightEndsBackgroundPlay() {
		openWithVirtualDevice()
		hideByHome()
		assertPlayingOutOfSight("going Home")
		screen.onMain { play.finish() }
		screen.await("The play screen did not close") { screen.onMain { play.isDestroyed } }
		assertBackgroundPlayEnded("closing the pack")
	}

	/**
	 * Hiding and returning in quick turns, by the notification as a person would: each return reaches
	 * the same play screen and ends the service, which never runs twice.
	 */
	@Test fun hidingAndReturningInTurnsKeepsOneServiceAtMostAndReturnsToTheSameScreen() {
		openWithVirtualDevice()
		repeat(5) { round ->
			hideByHome()
			screen.await("Round $round: going Home did not show one playback notification") {
				serviceRunning() && playNotifications().size == 1
			}
			playNotifications().single().notification.contentIntent.send()
			screen.await("Round $round: the notification did not return to the play screen") {
				screen.onMain { play.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
			}
			assertSame("Round $round: the notification opened another play screen", play, screen.resumed())
			screen.await("Round $round: returning left the playback service running") {
				!serviceRunning() && playNotifications().isEmpty()
			}
		}
		assertTrue("Returning left the sound stream closed", streamOpen())
		assertPlaysPress("returning by the notification")
	}

	/**
	 * A closing play screen lets go as it pauses, before the screen shown next takes the device;
	 * letting go only at its stop would clear the next screen's lights. Android 10 and later report
	 * the moment right after the pause.
	 */
	@Test fun closingThePlayScreenLetsGoOfTheHeldPad() = holdThenLeave("closing the play screen") {
		// -1 until the play screen pauses, then 1 if it still held the device.
		val heldAfterPause = java.util.concurrent.atomic.AtomicInteger(-1)
		val callbacks = object : Application.ActivityLifecycleCallbacks {
			override fun onActivityPostPaused(activity: Activity) {
				if (activity === play) heldAfterPause.compareAndSet(-1, if (MidiConnection.controller != null) 1 else 0)
			}
			override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
			override fun onActivityStarted(activity: Activity) = Unit
			override fun onActivityResumed(activity: Activity) = Unit
			override fun onActivityPaused(activity: Activity) = Unit
			override fun onActivityStopped(activity: Activity) = Unit
			override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
			override fun onActivityDestroyed(activity: Activity) = Unit
		}
		screen.onMain { play.application.registerActivityLifecycleCallbacks(callbacks) }
		try {
			screen.onMain { play.finish() }
			screen.await("The play screen did not close") { screen.onMain { play.isDestroyed } }
		} finally {
			screen.onMain { play.application.unregisterActivityLifecycleCallbacks(callbacks) }
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			assertEquals("The closing play screen still held the device after its pause", 0, heldAfterPause.get())
		}
	}

	// The stream-type request exists on every supported version; AudioFocusRequest is API 26+, and a
	// lambda capturing one would keep this class from loading on Android 7.
	@Suppress("DEPRECATION")
	@Test fun losingSoundOutputLetsGoOfTheHeldPad() {
		val audioManager = screen.context.getSystemService(AudioManager::class.java)
		val otherPlayer = AudioManager.OnAudioFocusChangeListener { }
		try {
			// The earlier rule for sound output: silence, while the press itself stays held.
			holdThenLeave("another player taking sound output", lightsOff = false) {
				assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
					audioManager.requestAudioFocus(otherPlayer, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN))
			}
		} finally {
			audioManager.abandonAudioFocus(otherPlayer)
		}
	}

	// The exited app has no light port left to read.
	@Test fun theOtherAppExitingLetsGoOfTheHeldPad() = holdThenLeave("the other app exiting", lightsOff = false) {
		fixture.call("exit")
		// The exited app's window took the finger's gesture with it.
		fingers.forgetCancelled()
		screen.await("The other app's exit did not end the connection") {
			fixture.main { connection!!.state is VirtualMidiConnection.State.Failed }
		}
		// A light written as the peer dies can report the end before its status checks do.
		Log.i(TAG, "API ${Build.VERSION.SDK_INT}: the other app's exit ended the connection as ${fixture.main { connection!!.state }}")
	}

	@Test fun lockingKeepsPlayingAndNothingIsStuckOnReturn() {
		openBesideTheVirtualApp()
		val finger = holdOtherAppPad()
		screen.device.sleep()
		screen.await("Locking did not hide the play screen") { screen.onMain { !vm.screenVisible } }
		liftHeldFinger(finger, "locking")
		assertPlayingOutOfSight("locking")
		screen.device.wakeUp()
		// `wm dismiss-keyguard` arrived in Android 8; the menu key dismisses an insecure lock before it.
		screen.device.executeShellCommand(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "wm dismiss-keyguard" else "input keyevent 82")
		screen.await("Unlocking did not show the play screen again") { screen.onMain { vm.screenVisible } }
		screen.await("Returning left the playback service running") { !serviceRunning() && playNotifications().isEmpty() }
		SystemClock.sleep(1_000)
		assertTrue("Nothing may loop after returning", audio.ringingLoops().isEmpty())
		assertBesideTheOtherApp()
		assertPlaysPress("returning")
	}

	// The split can stand upright or on its side ([enterSplitScreen]); either way the display must turn.
	@Test fun rotatingWhileHeldLeavesNothingStuck() = changeWindowWhileHeld("rotating") {
		if (screen.device.isNaturalOrientation) screen.device.setOrientationLeft() else screen.device.setOrientationNatural()
	}

	@Test fun resizingWhileHeldLeavesNothingStuck() = changeWindowWhileHeld("resizing the display", restore = {
		screen.device.executeShellCommand("wm size reset")
		resized = false
	}) {
		resized = true
		screen.device.executeShellCommand("wm size 900x2000")
	}

	@Test fun aControllerThatIsNotAVirtualDeviceStillStopsWhenTheOtherWindowHasFocus() {
		loopTopLeftPad()
		screen.openPlay()
		play = screen.resumed() as PlayActivity
		vm = screen.vm()
		val driver = Matrix()
		// The controller path a USB device uses, without a virtual connection.
		screen.onMain {
			MidiConnection.initConnection(Intent(), screen.context.getSystemService(UsbManager::class.java), screen.context)
			MidiConnection.driver = driver
		}
		enterSplitScreen()
		// Focus the play screen again, then hold its pad from the controller.
		fingers.up(fingers.down(playScreenCentre()))
		screen.await("The play screen did not take focus back") { screen.onMain { play.hasWindowFocus() } }
		screen.onMain { driver.getSignal(9, 0x90, 64, 127) }
		screen.await("The controller press did not play") { audio.ringingLoops().size == 1 }
		fingers.up(fingers.down(otherAppPad()))
		screen.await("The other window did not take focus") { screen.onMain { !play.hasWindowFocus() } }
		screen.await("A controller that is not a virtual device must stop once the other window has focus") {
			audio.ringingLoops().isEmpty()
		}
		screen.onMain { driver.getSignal(8, 0x80, 64, 0) }
	}

	private fun hideByHome() = screen.goHome { screen.onMain { !vm.screenVisible } }

	/**
	 * [what] in the open notification shade, where a tap reaches it. Below other notifications it
	 * starts past the shade's edge, where it cannot be found at all, or under the shade's footer
	 * (Android 9 Samsung), where a tap lands on the footer. The list is then pushed up, slowly so it
	 * scrolls rather than closing the shade, until [what] is clear or the list has reached its end,
	 * where nothing lies under the footer. Rows move while the shade opens, so [what] must also stay put.
	 */
	private fun whereATapReachesIt(selector: BySelector, what: String): UiObject2 {
		val height = screen.device.displayHeight
		val minHeight = (16 * screen.context.resources.displayMetrics.density).toInt()
		var last: android.graphics.Rect? = null
		screen.device.wait(Until.hasObject(selector), 5_000)
		repeat(SHADE_PUSHES) {
			val at = screen.device.findObject(selector)?.let { runCatching { it.visibleBounds }.getOrNull() }
				?.takeIf { it.height() >= minHeight }
			val clear = at != null && at.bottom <= height * 3 / 4
			if (at != null && (clear || at == last)) stillAt(selector, at)?.let { return it }
			last = at
			if (!clear) {
				val x = screen.device.displayWidth / 2
				drag(x, height * 3 / 4, x, height * 9 / 20)
				screen.device.waitForIdle()
			}
		}
		screen.capture("background-play-notification-out-of-reach")
		throw AssertionError("The notification shade does not show $what where a tap reaches it " +
			"(last at $last on a $height px display); it shows " +
			screen.device.findObjects(By.pkg("com.android.systemui").text(Pattern.compile(".+", Pattern.DOTALL)))
				.mapNotNull { runCatching { it.text }.getOrNull() })
	}

	/** The object of [selector] if it is still at [bounds] a moment later. */
	private fun stillAt(selector: BySelector, bounds: android.graphics.Rect): UiObject2? {
		SystemClock.sleep(SHADE_STILL_MS)
		return screen.device.findObject(selector)?.takeIf { runCatching { it.visibleBounds }.getOrNull() == bounds }
	}

	/**
	 * Drags within the shade through the system's own `input` command. UiDevice.swipe waits for a display
	 * frame at every step, and an app out of sight may get none: each step then takes 5 seconds, and a
	 * run stopped meanwhile leaves its finger down for the whole phone, which refuses every later touch.
	 */
	private fun drag(fromX: Int, fromY: Int, toX: Int, toY: Int) {
		screen.device.executeShellCommand("input swipe $fromX $fromY $toX $toY $SHADE_DRAG_MS")
	}

	/**
	 * Expands the notification showing [title] until [action] shows, by its expand button or by pulling
	 * it down. This is the system's screen, where a press can be lost while rows still move, so it is
	 * pressed again; the app's own controls never are. A row still being laid out has no button yet, so
	 * the pull waits for the later tries.
	 */
	private fun expandNotification(title: BySelector, action: BySelector) {
		repeat(EXPAND_TRIES) { attempt ->
			if (screen.device.hasObject(action)) return
			val shown = whereATapReachesIt(title, "the pack's notification")
			try {
				val button = expandButton(shown)
				Log.i(TAG, "Expanding the notification, try ${attempt + 1}: ${button?.visibleBounds ?: "no expand button"}")
				if (button != null) button.click() else if (attempt >= EXPAND_TRIES / 2) {
					// A tap on the notification would open it, so the pull is long and slow.
					val at = shown.visibleCenter
					drag(at.x, at.y, at.x, at.y + screen.device.displayHeight / 3)
				}
			} catch (_: StaleObjectException) {
				// The row was laid out again; the next try reads it afresh.
			}
			if (screen.device.wait(Until.hasObject(action), EXPAND_WAIT_MS) == true) return
		}
	}

	/** The expand button of the notification showing [title], never the one of another notification in the list. */
	private fun expandButton(title: UiObject2): UiObject2? {
		val expand = By.res("android", "expand_button")
		var row: UiObject2? = title
		while (row != null && row.resourceName != SHADE_LIST) {
			val buttons = row.findObjects(expand)
			if (buttons.isNotEmpty()) return buttons.singleOrNull()
			row = row.parent
		}
		return null
	}

	/** Runs [block] with the notification shade open, and leaves it closed for the tests after this one. */
	private fun withNotificationShade(block: () -> Unit) {
		var failure: Throwable? = null
		try {
			assertTrue("The notification shade did not open", screen.device.openNotification())
			block()
		} catch (e: Throwable) {
			failure = e
			throw e
		} finally {
			try {
				closeNotificationShade()
			} catch (e: Throwable) {
				failure?.addSuppressed(e) ?: throw e
			}
		}
	}

	private fun closeNotificationShade() {
		screen.device.executeShellCommand("cmd statusbar collapse")
		if (screen.within(SHADE_CLOSE_MS) { !shadeHasFocus() }) return
		// A shade stuck half open ignores that command; turning the screen off and on closes it.
		screen.device.sleep()
		ActivityReadiness.wakeForTest(screen.device)
		screen.await("The notification shade did not close") { !shadeHasFocus() }
	}

	/** Another system window, such as a charger notice, can hold focus too; only the shade has the list. */
	private fun shadeHasFocus(): Boolean = screen.automation().windows.any { window ->
		window.isFocused && window.root?.findAccessibilityNodeInfosByViewId(SHADE_LIST).orEmpty().isNotEmpty()
	}

	private fun serviceRunning(): Boolean = screen.onMain { BackgroundPlayService.isRunning }

	private fun playNotifications() = screen.context.getSystemService(NotificationManager::class.java)
		.activeNotifications.filter { it.id == BackgroundPlayService.NOTIFICATION_ID }

	/** The recording engine counts every open and close of the output stream; it opens once per pack. */
	private fun streamOpen(): Boolean = audio.starts.get() > audio.stops.get()

	/** Lifts [finger], whose window [context] may have cancelled, and lets go of its pad. */
	private fun liftHeldFinger(finger: Int, context: String) {
		runCatching { fingers.up(finger) }
		fingers.forgetCancelled()
		fixture.send(0x81, 64, 64)
		screen.await("After $context, releasing the held pad did not stop its loop") { audio.ringingLoops().isEmpty() }
	}

	/** A press and release from the other app play and light the pad at that app. */
	private fun assertPlaysPress(context: String) {
		val played = audio.plays.size
		val lit = lightOn()
		fixture.send(0x91, 64, 127)
		screen.await("A press after $context did not play") { audio.plays.size == played + 1 }
		screen.await("A press after $context did not light the pad at the other app") { lightOn() > lit }
		fixture.send(0x81, 64, 64)
		screen.await("A release after $context did not stop the loop") { audio.ringingLoops().isEmpty() }
		screen.await("After $context the light-off did not follow the light-on at the other app") { lightOffAfter(lightOn()) }
	}

	/** Hidden by [context], the screen goes on playing with one notification and its stream open. */
	private fun assertPlayingOutOfSight(context: String) {
		screen.await("After $context the playback service did not show one notification") {
			serviceRunning() && playNotifications().size == 1
		}
		// Longer than the delayed stop of an unfocused window; a closed stream would show by then.
		SystemClock.sleep(1_000)
		assertTrue("$context closed the sound stream", streamOpen())
		assertFalse("$context must keep the screen hidden", screen.onMain { vm.screenVisible })
		assertPlaysPress(context)
	}

	/** [context] ended playing out of sight: nothing runs, sounds, listens or starts again. */
	private fun assertBackgroundPlayEnded(context: String) {
		screen.await("$context left the playback service running") { !serviceRunning() }
		screen.await("$context left the playback notification") { playNotifications().isEmpty() }
		screen.await("$context left the sound stream open out of sight") { !streamOpen() }
		screen.await("$context left a pad looping") { audio.ringingLoops().isEmpty() }
		assertNull("$context left the hidden play screen taking controller input", screen.onMain { MidiConnection.controller })
		val played = audio.plays.size
		fixture.send(0x91, 64, 127)
		fixture.send(0x81, 64, 64)
		SystemClock.sleep(1_000)
		assertEquals("Input after $context must not play out of sight", played, audio.plays.size)
		assertFalse("Input after $context must not start the playback service again", serviceRunning())
	}

	private fun holdThenLeave(context: String, lightsOff: Boolean = true, leave: () -> Unit) {
		openBesideTheVirtualApp()
		holdOtherAppPad()
		leave()
		assertLetGo(context, lightsOff)
		screen.capture("virtual-midi-split-after-${context.replace(' ', '-')}")
	}

	/** [restore] undoes the change before the closing screenshot, which some sizes cannot take. */
	private fun changeWindowWhileHeld(context: String, restore: () -> Unit = {}, change: () -> Unit) {
		openBesideTheVirtualApp()
		val finger = holdOtherAppPad()
		change()
		releaseAfterChange(context, finger, restore)
	}

	/** Lifts [finger] after [context] changed the window and checks the pad stops and is not played again. */
	private fun releaseAfterChange(context: String, finger: Int, restore: () -> Unit = {}) {
		SystemClock.sleep(1_500)
		Log.i(TAG, "$context while held: play screen ${screen.onMain { play.lifecycle.currentState }}, " +
			"multi-window ${screen.onMain { play.isInMultiWindowMode }}, looping ${audio.ringingLoops().size}")
		// The finger may have been cancelled by the change; lifting ends it either way.
		runCatching { fingers.up(finger) }
		fingers.forgetCancelled()
		fixture.send(0x81, 64, 64)
		screen.await("After $context and releasing, the pad kept looping") { audio.ringingLoops().isEmpty() }
		SystemClock.sleep(500)
		assertEquals("After $context the held press must not play again", 1, audio.plays.size)
		screen.await("After $context the pad's light stayed on at the other app") { lightOffAfter(lightOn()) }
		restore()
		screen.capture("virtual-midi-split-after-${context.replace(' ', '-')}")
	}

	private fun holdOtherAppPad(): Int {
		fixture.call("clear")
		val presses = padPresses()
		val finger = fingers.down(otherAppPad())
		// Separates a press the emulator never delivered from one the play screen did not play.
		screen.await("The other app's window did not receive the press") { padPresses() > presses }
		screen.await("The other window's press did not start the looping pad") { audio.ringingLoops().size == 1 }
		SystemClock.sleep(1_000)
		assertBesideTheOtherApp()
		assertEquals("The held pad must keep looping beside the other app", 1, audio.ringingLoops().size)
		return finger
	}

	private fun assertLetGo(context: String, lightsOff: Boolean = true) {
		screen.await("$context with the other app's pad held left the pad looping") { audio.ringingLoops().isEmpty() }
		if (lightsOff) screen.await("$context left the pad lit at the other app") { lightOffAfter(lightOn()) }
		assertFalse("A hidden play screen must not take controller input after $context",
			screen.onMain { !vm.screenVisible && MidiConnection.controller != null })
		assertEquals("$context must not play the held press again", 1, audio.plays.size)
	}

	/** Android 7–9 pause the visible window that lost focus; Android 10 and later keep it resumed. */
	private fun assertBesideTheOtherApp() {
		val state = screen.onMain { play.lifecycle.currentState }
		Log.i(TAG, "API ${Build.VERSION.SDK_INT}: play screen beside the other app is $state, " +
			"focused ${screen.onMain { play.hasWindowFocus() }}, multi-window ${screen.onMain { play.isInMultiWindowMode }}")
		assertFalse("The other window must have focus", screen.onMain { play.hasWindowFocus() })
		assertTrue("The play screen must share the display", screen.onMain { play.isInMultiWindowMode })
		val expected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Lifecycle.State.RESUMED else Lifecycle.State.STARTED
		assertEquals("Play screen state beside the other app on API ${Build.VERSION.SDK_INT}", expected, state)
	}

	/** Index of the latest light-on for the top-left pad at the other app, or -1. */
	private fun lightOn(): Int = fixture.lights().indexOfLast { it.size == 3 && it[1] == 64.toByte() && it[0] == 0x91.toByte() && it[2] != 0.toByte() }

	private fun lightOffAfter(index: Int): Boolean = fixture.lights().drop(index + 1)
		.any { it.size == 3 && it[1] == 64.toByte() && it[0] == 0x91.toByte() && it[2] == 0.toByte() }

	/** The pack's top-left pad loops while held, so letting go of it is a loop that stops. */
	private fun loopTopLeftPad() {
		val keySound = File(screen.pack(), "keySound")
		keySound.writeText(keySound.readLines().joinToString("\n") {
			if (it.startsWith("1 1 1 ")) "1 1 1 silence.wav 0" else it
		} + "\n")
	}

	private fun openWithVirtualDevice() {
		loopTopLeftPad()
		scenario = screen.openPlay()
		screen.onMain { screen.vm().scbFeedbackLight.setChecked(true) }
		play = screen.resumed() as PlayActivity
		vm = screen.vm()
		val opened = fixture.connection().also { connection = it }
		val selected = fixture.selection(opened)
		fixture.call("clear")
		fixture.main { assertTrue(opened.connect(selected, Matrix())) }
		fixture.await("The virtual device did not connect") {
			fixture.main { opened.state == VirtualMidiConnection.State.Connected(true) }
		}
	}

	private fun openBesideTheVirtualApp() {
		openWithVirtualDevice()
		enterSplitScreen()
	}

	/**
	 * Opens the other app's pad window and puts it beside the play screen. Android 12L and later
	 * split through the system UI's window manager shell; earlier versions dock the play screen.
	 * Launched as an adjacent window from here, the other window would land in the docked stack, on
	 * top of the play screen; before Android 9 it goes into the full-screen stack by its id instead.
	 */
	private fun enterSplitScreen() {
		val pad = Intent().setClassName(screen.instrumentation.context.packageName, MidiFixturePadActivity::class.java.name)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
		val playTask = screen.onMain { play.taskId }
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
			screen.context.startActivity(pad)
			screen.await("The other app's window did not open") { screen.device.hasObject(By.desc(PAD)) }
			screen.device.executeShellCommand("dumpsys activity service SystemUIService WMShell splitscreen moveToSideStage $playTask 0")
		} else {
			// The docked stack of Android 7–12; the launcher's recents fill the other half until a launch.
			if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
				screen.device.executeShellCommand("am stack movetask $playTask $DOCKED_STACK true")
			} else {
				keepDisplayOnItsSide()
				// From Android 9 stacks are numbered as created, so the system docks the top task itself,
				// as when the user long-presses Overview.
				assertTrue("The system refused to split the screen",
					screen.instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN))
			}
			screen.await("The play screen was not docked") { screen.onMain { play.isInMultiWindowMode } }
			// Opened before them, the other app's window would be covered by those recents.
			// Android 7–8 can reuse an already-visible, empty recents window without taking focus
			// from the docked play screen, so there the recents filling the other half also counts.
			// A recents window still leaving full screen overlaps the docked play screen and does not.
			screen.await("The recents did not take the other half") {
				screen.onMain { !play.hasWindowFocus() } ||
					(Build.VERSION.SDK_INT < Build.VERSION_CODES.P && recentsBesideThePlayScreen())
			}
			screen.device.waitForIdle()
			if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
				screen.device.executeShellCommand("am start --stack $FULL_SCREEN_STACK -f ${pad.flags} -n ${pad.component!!.flattenToShortString()}")
			} else {
				// From Android 9 a new task opened beside the dock fills the other half by itself.
				screen.context.startActivity(pad)
			}
		}
		screen.await({ "The play screen did not share the display with the other app: ${splitState()}" }) {
			screen.onMain { play.isInMultiWindowMode && !play.isDestroyed } && screen.device.hasObject(By.desc(PAD))
		}
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
			// The recents above may have been accepted without focus leaving the play screen; the other
			// app's window, opened over them, must still take it.
			screen.await("The other app's window did not take focus from the play screen") {
				screen.onMain { !play.hasWindowFocus() }
			}
		}
		screen.device.waitForIdle()
		screen.capture("virtual-midi-split-entered")
	}

	/**
	 * The play screen turns the display on its side by itself, and no longer once it is docked: a
	 * display locked upright then turns back while the split is forming. Android 9 (Samsung) places the
	 * two windows by the display as it was before that turn as often as after it, leaving the play
	 * screen partly off the display or the other app's window wholly below it. Locked as the play
	 * screen turned it, the display does not turn. [leaveSplitScreen] and the closing screen undo it.
	 */
	private fun keepDisplayOnItsSide() {
		screen.await("The play screen did not turn the display on its side") {
			screen.device.displayWidth > screen.device.displayHeight
		}
		screen.device.freezeRotation()
	}

	/**
	 * What the system shows when the split did not form: the windows in their order, which has focus
	 * and, before Android 12L, which stack holds each task, so a failure names the window that is
	 * missing or covered.
	 */
	private fun splitState(): String {
		val playScreen = screen.onMain {
			"multi-window ${play.isInMultiWindowMode}, destroyed ${play.isDestroyed}, focused ${play.hasWindowFocus()}"
		}
		val pad = runCatching { screen.device.findObject(By.desc(PAD))?.visibleBounds }.getOrNull()
		// The windows top first, then the one with focus.
		val windows = screen.device.executeShellCommand("dumpsys window windows").lines()
			.filter { "Window #" in it || "mCurrentFocus" in it || "mFocusedApp" in it }.joinToString("\n") { it.trim() }
		val stacks = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) "" else stackAndTaskLines(stackList())
			.joinToString("") { "\n" + it }
		return "play screen $playScreen; other app's pad ${pad ?: "not shown"}\n$windows$stacks"
	}

	/** Whether the system recents are shown in the half the docked play screen does not cover. */
	private fun recentsBesideThePlayScreen(): Boolean {
		// The window can go stale between finding it and reading it; the next check reads it again.
		val recents = runCatching {
			screen.device.findObject(By.res("com.android.systemui", "recents_view"))?.visibleBounds
		}.getOrNull() ?: return false
		val playScreen = screen.onMain { screen.bounds(play.window.decorView) }
		return !recents.isEmpty && !android.graphics.Rect.intersects(recents, playScreen)
	}

	private fun exitSplitScreen() {
		val padTask = fixture.call("read").getInt("padTask")
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
			screen.device.executeShellCommand("dumpsys activity service SystemUIService WMShell splitscreen exitSplitScreen $padTask")
		} else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
			// Android 12L–13 have no exit command; taking the play screen out of its side ends the split.
			val playTask = screen.onMain { play.taskId }
			screen.device.executeShellCommand("dumpsys activity service SystemUIService WMShell splitscreen removeFromSideStage $playTask")
		} else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			// Emptying the docked stack ends the split; behind the other app, the play screen is hidden.
			moveOutOfSplit(screen.onMain { play.taskId }, behind = stackOfTask(stackList(), padTask))
		} else {
			// Emptying the docked stack ends the split; the other app stays on top, full screen.
			val playTask = screen.onMain { play.taskId }
			screen.device.executeShellCommand("am stack movetask $playTask $FULL_SCREEN_STACK false")
			screen.device.executeShellCommand("am stack movetask $padTask $FULL_SCREEN_STACK true")
		}
	}

	/**
	 * Moves [task] out of its split stack into the stack [behind] the other app's window. Android 10
	 * refuses the older `movetask` spelling, and a refusal is printed only to the error output, which
	 * the shell command does not return, so the stack list shows whether the task left. Android 10 puts
	 * it in [behind]; Samsung's Android 12 ends the split and gives it a full-screen stack of its own.
	 */
	private fun moveOutOfSplit(task: Int, behind: Int) {
		val before = stackList()
		val split = stackOfTask(before, task)
		screen.device.executeShellCommand("am stack move-task $task $behind false")
		var list = ""
		var moved: Int? = null
		screen.await({ "Task $task stayed in its split stack $split:\n$list" }) {
			list = stackList()
			moved = runCatching { stackOfTask(list, task) }.getOrNull()
			moved.let { it != null && it != split }
		}
		assertTrue("Task $task moved into stack $moved, neither $behind behind the other app nor a new stack of its own:\n$list",
			moved == behind || moved !in stackIds(before))
	}

	private fun stackList(): String = screen.device.executeShellCommand("am stack list")

	private fun padPresses(): Int = fixture.call("read").getInt("padPresses")

	/** The centre of the other app's pad once its window has stopped moving (a split settles after it opens). */
	private fun otherAppPad(): Point {
		var last: android.graphics.Rect? = null
		screen.await("The other app's window did not settle") {
			val now = screen.device.findObject(By.desc(PAD))?.visibleBounds
			(now != null && now == last).also { last = now; if (!it) SystemClock.sleep(150) }
		}
		return last!!.let { Point(it.centerX(), it.centerY()) }
	}

	private fun playScreenCentre(): Point = screen.onMain { screen.bounds(play.window.decorView) }.let { Point(it.centerX(), it.centerY()) }

	private companion object {
		const val PAD = "Fixture pad"
		// Samsung's Android 12 hid the play screen about 1.3 s after Home; the margin covers a busy phone.
		const val HOME_HIDE_MS = 5_000L
		const val SHADE_LIST = "com.android.systemui:id/notification_stack_scroller"
		// Each push moves the shade's list by about a third of the display.
		const val SHADE_PUSHES = 12
		// Slow enough that the list scrolls instead of flinging the shade closed.
		const val SHADE_DRAG_MS = 700
		const val SHADE_STILL_MS = 250L
		const val SHADE_CLOSE_MS = 5_000L
		const val EXPAND_TRIES = 4
		const val EXPAND_WAIT_MS = 2_000L
		// Fixed stack ids before Android 9 (ActivityManager.StackId).
		const val FULL_SCREEN_STACK = 1
		const val DOCKED_STACK = 3
		const val TAG = "VirtualMidiSplitScreen"
	}
}
