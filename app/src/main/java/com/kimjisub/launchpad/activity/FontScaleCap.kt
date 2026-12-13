package com.kimjisub.launchpad.activity

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/**
 * The largest system font size the app's screens follow. Android 13 and earlier offer at most 1.3;
 * Android 14 adds 1.5, 1.8 and 2.0, and with those the app draws as it does at 1.3. The phone's
 * own setting is not changed, and display size, bold text and magnification are not capped.
 */
const val MAX_FONT_SCALE = 1.3f

/** The font scale the app's screens draw with when the system font size is [system]. */
fun cappedFontScale(system: Float): Float = if (system > MAX_FONT_SCALE) MAX_FONT_SCALE else system

internal fun fontScaleAboveCap(system: Float): Boolean = system > MAX_FONT_SCALE

/**
 * [base] with its font scale held at [MAX_FONT_SCALE], or [base] itself when the setting is within it.
 * Only the font scale is overridden, so Android 14's non-linear text scaling, language, display size
 * and later system changes still come from [base].
 */
internal fun capFontScale(base: Context): Context {
	if (!fontScaleAboveCap(base.resources.configuration.fontScale)) return base
	// Set explicitly: on Android 7 an empty Configuration starts at fontScale 1, not unset.
	return base.createConfigurationContext(Configuration().apply { fontScale = MAX_FONT_SCALE })
}

/**
 * Every screen of the app draws text at [cappedFontScale] of the system setting. The cap is applied to
 * the screen's base context, so dialogs, popups and menus opened from it follow it as well.
 *
 * The screens handle font size changes themselves (manifest `configChanges`), so a change that moves
 * the setting across the cap recreates the screen; a change on the same side of it needs nothing. Work a
 * recreated screen would cancel holds that back until it ends ([fontScaleRecreateBlocked]).
 */
open class FontCappedActivity : AppCompatActivity() {
	private var fontScaleCapped = false
	private var fontScaleRecreatePending = false

	override fun attachBaseContext(newBase: Context) {
		fontScaleCapped = fontScaleAboveCap(newBase.resources.configuration.fontScale)
		super.attachBaseContext(capFontScale(newBase))
	}

	/**
	 * True while the screen runs work that recreating it would cancel. Read as Compose state where it
	 * can be, so a held-back change is applied as soon as the work ends; it is checked again on resume.
	 */
	protected open fun fontScaleRecreateBlocked(): Boolean = false

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		// From onStart, so subclasses have finished onCreate before fontScaleRecreateBlocked is read.
		lifecycleScope.launch {
			repeatOnLifecycle(Lifecycle.State.STARTED) {
				snapshotFlow { fontScaleRecreateBlocked() }.collect { blocked ->
					if (!blocked) applyPendingFontScale()
				}
			}
		}
	}

	override fun onConfigurationChanged(newConfig: Configuration) {
		// newConfig carries the system setting; this screen's resources carry the capped one.
		fontScaleRecreatePending = fontScaleAboveCap(newConfig.fontScale) != fontScaleCapped
		super.onConfigurationChanged(newConfig)
		applyPendingFontScale()
	}

	override fun onResume() {
		super.onResume()
		applyPendingFontScale()
	}

	protected fun applyPendingFontScale() {
		if (!fontScaleRecreatePending || isFinishing || isChangingConfigurations) return
		if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
		if (fontScaleRecreateBlocked()) return
		fontScaleRecreatePending = false
		recreate()
	}
}
