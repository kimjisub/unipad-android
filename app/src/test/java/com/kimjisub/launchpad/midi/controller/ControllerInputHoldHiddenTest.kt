package com.kimjisub.launchpad.midi.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A virtual MIDI app going on playing the pack while the play screen is out of sight. */
class ControllerInputHoldHiddenTest {
	private val calls = mutableListOf<String>()
	private var virtual = true
	private var multiWindow = false
	private var serviceStarts = true
	private var pausesBeside = false
	private val hold by lazy {
		ControllerInputHold(
			keepWhileUnfocused = { virtual && multiWindow },
			target = object : ControllerInputHold.Target {
				override fun take(redraw: Boolean) { calls += if (redraw) "take+redraw" else "take" }
				override fun release() { calls += "release" }
				override fun scheduleUnfocusedStop() { calls += "schedule" }
				override fun cancelUnfocusedStop() { calls += "cancel" }
			},
			hidden = object : ControllerInputHold.Hidden {
				override fun allowed() = virtual
				override fun begin(): Boolean { calls += "begin"; return serviceStarts }
				override fun end(outOfSight: Boolean) { calls += if (outOfSight) "end+close" else "end" }
			},
			pausesBesideOtherApp = pausesBeside,
		)
	}

	private fun front() {
		hold.onStart()
		hold.onResume()
		hold.onFocusChanged(true)
		calls.clear()
	}

	/** The other app full screen, Home or lock: focus goes, then the screen pauses and stops. */
	private fun hide() {
		hold.onFocusChanged(false)
		hold.onPause(finishing = false)
		hold.onStop()
	}

	@Test fun hiddenWithAVirtualDeviceBeginsWhileVisibleAndKeepsInputThroughTheStop() {
		front()
		hold.onFocusChanged(false)
		hold.onPause(finishing = false)
		assertEquals("Begins at the pause, while still visible", listOf("schedule", "cancel", "begin"), calls)
		hold.onStop()
		assertTrue(hold.receiving)
		assertTrue(hold.playingHidden)
		assertFalse("Input goes on out of sight", "release" in calls)
	}

	@Test fun hiddenWithoutAVirtualDeviceLetsGoAsBefore() {
		virtual = false
		front()
		hide()
		assertFalse(hold.receiving)
		assertFalse(hold.playingHidden)
		assertEquals(listOf("schedule", "cancel", "release"), calls)
	}

	@Test fun aServiceThatCannotStartLetsGoAsBefore() {
		serviceStarts = false
		front()
		hide()
		assertFalse(hold.receiving)
		assertFalse(hold.playingHidden)
		assertEquals("One release, at the pause", 1, calls.count { it == "release" })
	}

	@Test fun closingThePackNeverPlaysOutOfSight() {
		front()
		hold.onPause(finishing = true)
		hold.onStop()
		assertEquals(listOf("cancel", "release"), calls)
		assertFalse(hold.playingHidden)
	}

	@Test fun returningEndsItWithoutClosingOrRedrawing() {
		front()
		hide()
		calls.clear()
		hold.onStart()
		assertEquals("Ended as the screen shows again, output left open", listOf("end"), calls)
		hold.onResume()
		hold.onFocusChanged(true)
		assertEquals("Lights stayed current out of sight", listOf("end", "take", "cancel"), calls)
		assertFalse(hold.playingHidden)
	}

	@Test fun theVirtualDeviceGoingEndsItAndLetsGo() {
		front()
		hide()
		calls.clear()
		virtual = false
		hold.reevaluate()
		assertEquals(listOf("release", "end+close"), calls)
		assertFalse(hold.receiving)
		calls.clear()
		hold.onStart()
		hold.onResume()
		assertEquals("Nothing left to end on return; lights redrawn", listOf("take+redraw"), calls)
	}

	@Test fun leavingSplitScreenOutOfSightKeepsPlaying() {
		multiWindow = true
		front()
		hide()
		calls.clear()
		multiWindow = false
		hold.reevaluate()
		assertTrue(calls.isEmpty())
		assertTrue(hold.playingHidden)
	}

	@Test fun endingOutOfSightLetsGoOnceAndClosesTheOutput() {
		front()
		hide()
		calls.clear()
		hold.endHidden()
		hold.endHidden()
		assertEquals(listOf("release", "end+close"), calls)
		assertFalse(hold.receiving)
	}

	@Test fun endingBetweenThePauseAndTheStopLeavesTheCloseToTheStop() {
		front()
		hold.onPause(finishing = false)
		calls.clear()
		hold.endHidden()
		hold.onStop()
		assertEquals(listOf("release", "end"), calls)
		assertFalse(hold.receiving)
	}

	@Test fun aFocusLossAfterThePauseDoesNotScheduleAStopOutOfSight() {
		front()
		hold.onPause(finishing = false)
		hold.onFocusChanged(false)
		hold.onStop()
		assertFalse("schedule" in calls)
	}

	@Test fun android7To9BesideTheOtherAppBeginsOnlyOnceHidden() {
		pausesBeside = true
		multiWindow = true
		front()
		hold.onFocusChanged(false)
		hold.onPause(finishing = false)
		assertFalse("Still in sight beside the other app", "begin" in calls)
		assertTrue(hold.receiving)
		hold.onStop()
		assertEquals(1, calls.count { it == "begin" })
		assertTrue(hold.playingHidden)
		assertFalse("release" in calls)
	}

	// Android 9 reports the split ending to the paused screen before it stops behind the other app.
	@Test fun android7To9TheOtherAppGoingFullScreenKeepsPlaying() {
		pausesBeside = true
		multiWindow = true
		front()
		hold.onFocusChanged(false)
		hold.onPause(finishing = false)
		multiWindow = false
		hold.reevaluate()
		hold.onStop()
		assertEquals(1, calls.count { it == "begin" })
		assertTrue(hold.playingHidden)
		assertTrue(hold.receiving)
		assertFalse("release" in calls)
	}

	@Test fun android7To9LeavingSplitScreenFullScreenItselfEndsWhatBegan() {
		pausesBeside = true
		multiWindow = true
		front()
		hold.onFocusChanged(false)
		hold.onPause(finishing = false)
		multiWindow = false
		hold.reevaluate()
		hold.onResume()
		assertFalse(hold.playingHidden)
		assertEquals(listOf("begin", "end"), calls.filter { it == "begin" || it.startsWith("end") })
	}

	@Test fun android7To9LeavingSplitScreenWithAServiceThatCannotStartLetsGo() {
		pausesBeside = true
		multiWindow = true
		serviceStarts = false
		front()
		hold.onFocusChanged(false)
		hold.onPause(finishing = false)
		multiWindow = false
		hold.reevaluate()
		hold.onStop()
		assertFalse(hold.receiving)
		assertEquals(1, calls.count { it == "release" })
	}

	@Test fun android10BesideTheOtherAppBeginsAtThePause() {
		multiWindow = true
		front()
		hold.onFocusChanged(false)
		hold.onPause(finishing = false)
		assertEquals(1, calls.count { it == "begin" })
		hold.onStop()
		assertEquals("Not begun twice", 1, calls.count { it == "begin" })
	}

	@Test fun repeatedHidingAndReturningBeginsAndEndsInTurn() {
		front()
		repeat(5) {
			hide()
			hold.onStart()
			hold.onResume()
			hold.onFocusChanged(true)
		}
		val starts = calls.filter { it == "begin" || it.startsWith("end") }
		assertEquals(List(5) { listOf("begin", "end") }.flatten(), starts)
	}
}
