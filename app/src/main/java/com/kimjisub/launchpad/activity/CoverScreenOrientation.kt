package com.kimjisub.launchpad.activity

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.kimjisub.launchpad.ui.compose.barsAndCutout

/** The short side from which a screen counts as a large one, as in the `sw600dp` resources. */
private const val LARGE_SCREEN_DP = 600f

/**
 * Whether the screen in use is the cover screen of a device that folds sideways: the device has a
 * hinge, the screen in use is smaller than a large screen ([currentShortDp]) and one of the built-in
 * screens ([builtInShortDps]) is a large one. A phone that folds top to bottom has no large screen, so
 * it counts as any phone, as does a device whose other screens are not known.
 */
private fun isCoverScreen(hasHinge: Boolean, currentShortDp: Float, builtInShortDps: List<Float>): Boolean =
	hasHinge && currentShortDp < LARGE_SCREEN_DP && builtInShortDps.any { it >= LARGE_SCREEN_DP }

/** The orientation a screen other than the play screen asks for: left to the device on a cover screen, landscape anywhere else. */
internal fun screenOrientation(hasHinge: Boolean, currentShortDp: Float, builtInShortDps: List<Float>): Int =
	if (isCoverScreen(hasHinge, currentShortDp, builtInShortDps)) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
	else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

/**
 * Lets this screen turn with the device on a cover screen, now and whenever the device is folded or
 * opened. The manifest keeps every screen landscape; a device without a hinge is left to it.
 */
internal fun ComponentActivity.turnWithDeviceOnCoverScreen() {
	if (!hasHinge()) return
	fun update() {
		requestedOrientation = screenOrientation(hasHinge = true, currentShortDp(), builtInShortDps())
	}
	update()
	addOnConfigurationChangedListener { update() }
}

/** Whether the window stands upright on a cover screen, where a screen has little width and the camera at its top. */
@Composable
internal fun onUprightCoverScreen(): Boolean {
	val context = LocalContext.current
	val configuration = LocalConfiguration.current
	return remember(context, configuration) {
		configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
			context.hasHinge() && isCoverScreen(hasHinge = true, context.currentShortDp(), context.builtInShortDps())
	}
}

/** Keeps a screen laid out for landscape clear of the camera at the top of an upright cover screen. */
@Composable
internal fun Modifier.belowCoverScreenCamera(): Modifier =
	if (onUprightCoverScreen()) windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Top)) else this

// The names of the feature and, below, the display category are only looked up: a version that does not
// know them (before Android 11 and 16 QPR2) answers with no feature or no displays, which means landscape.
@SuppressLint("InlinedApi")
private fun Context.hasHinge(): Boolean = packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)

private fun Context.currentShortDp(): Float = displays().getDisplay(Display.DEFAULT_DISPLAY).shortDp()

/** Includes the screen that is off while the device is folded. */
@SuppressLint("InlinedApi")
private fun Context.builtInShortDps(): List<Float> =
	displays().getDisplays(DisplayManager.DISPLAY_CATEGORY_BUILT_IN_DISPLAYS).map { it.shortDp() }

// From the application: a display read through the screen can be cut to a letterboxed window.
private fun Context.displays() = applicationContext.getSystemService(DisplayManager::class.java)

private fun Display.shortDp(): Float {
	val metrics = DisplayMetrics()
	// WindowMetrics, its replacement, only describes the screen in use.
	@Suppress("DEPRECATION")
	getRealMetrics(metrics)
	return minOf(metrics.widthPixels, metrics.heightPixels) / metrics.density
}
