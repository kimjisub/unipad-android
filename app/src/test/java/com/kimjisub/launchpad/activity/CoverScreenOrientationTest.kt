package com.kimjisub.launchpad.activity

import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import org.junit.Assert.assertEquals
import org.junit.Test

class CoverScreenOrientationTest {
	@Test
	fun deviceWithoutHingeStaysLandscape() {
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(false, 411f, listOf(411f)))
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(false, 800f, listOf(800f)))
		// A second large screen alone does not make a foldable.
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(false, 411f, listOf(411f, 800f)))
	}

	@Test
	fun sidewaysFoldableTurnsWithTheDeviceWhileFolded() {
		assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, screenOrientation(true, 517f, listOf(517f, 790f)))
		assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, screenOrientation(true, 599.9f, listOf(600f, 599.9f)))
	}

	@Test
	fun sidewaysFoldableStaysLandscapeWhileOpen() {
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(true, 790f, listOf(790f, 517f)))
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(true, 600f, listOf(600f, 517f)))
	}

	@Test
	fun flipPhoneStaysLandscapeOpenAndFolded() {
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(true, 411f, listOf(411f, 260f)))
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(true, 260f, listOf(260f, 411f)))
	}

	@Test
	fun foldableWhoseOtherScreensAreUnknownStaysLandscape() {
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(true, 517f, emptyList()))
		assertEquals(SCREEN_ORIENTATION_SENSOR_LANDSCAPE, screenOrientation(true, 517f, listOf(517f)))
	}
}
