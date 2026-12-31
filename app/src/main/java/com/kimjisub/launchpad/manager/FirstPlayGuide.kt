package com.kimjisub.launchpad.manager

import android.content.Context
import android.content.Context.MODE_PRIVATE
import androidx.core.content.edit
import com.kimjisub.launchpad.db.AppDatabase
import java.io.File

/**
 * The first-play guide: from an empty library through the Store to a first song (`StoreGuideStep`), then
 * the first phrase or first-pad tip on the play screen, and after it the tour of what else the app does
 * ([tour]). It shows on its own only to a new install, and until it is closed or has shown its part. Kept
 * on the device only; nothing here is sent anywhere.
 *
 * A new install is one with no packs and no record of an earlier launch. Anything unclear (a record
 * that cannot be read, a launch whose pack count never came) counts as an existing user, who gets no
 * guide until asking for it again in Settings.
 *
 * Closing it at any step ends all of it. A direct press that requests a sound and going on without the
 * first phrase or tip end only the first play, and the tour follows; only the direct press is counted.
 */
class FirstPlayGuide(private val store: Store) {

	interface Store {
		/** [INSTALL_NEW], [INSTALL_EXISTING], [INSTALL_PENDING], or null before the first launch of this version. */
		var install: String?
		var ended: Boolean
		var playTipShown: Boolean
		var directPressRequestedSound: Boolean
		/** The name of the [FeatureStep] the tour is at, or null while there is no tour. */
		var tour: String?
	}

	/**
	 * Called once per process before anything else touches the app's files. The first launch of a
	 * version with this guide decides from [hasEarlierLaunchRecord] whether an earlier version ran;
	 * later launches keep that answer.
	 */
	fun recordLaunch(hasEarlierLaunchRecord: () -> Boolean) = guarded {
		if (store.install != null) return@guarded
		val earlier = try {
			hasEarlierLaunchRecord()
		} catch (_: Exception) {
			true
		}
		store.install = if (earlier) INSTALL_EXISTING else INSTALL_PENDING
		if (earlier) store.ended = true
	}

	/** The pack list's count once it is known: a launch with no earlier record and no packs is a new install. */
	fun settle(packCount: Int) = guarded {
		if (store.install != INSTALL_PENDING) return@guarded
		val new = packCount == 0
		store.install = if (new) INSTALL_NEW else INSTALL_EXISTING
		store.ended = !new
	}

	/** The guide still runs: it was not closed and nothing else ended it. */
	val running: Boolean
		get() = read { store.install.let { it == INSTALL_NEW || it == INSTALL_EXISTING } && !store.ended }

	/** The play screen still owes its part, so the way there is shown too. */
	val playTipDue: Boolean
		get() = read { running && !store.playTipShown }

	fun playTipShown() = guarded { store.playTipShown = true }

	/** The guide's close button at any step: the first play and the tour are over for good. */
	fun end() = guarded {
		store.ended = true
		store.tour = null
	}

	/** The person went on without the first phrase or tip (auto play, another screen): the tour is next. */
	fun firstPlayOver() = guarded {
		store.ended = true
		store.tour = FeatureStep.PRACTICE.name
	}

	/** A person's own press requested a sound while the guide ran: the first play is over and the press is counted. */
	fun directPressRequestedSound() = guarded {
		store.directPressRequestedSound = true
		firstPlayOver()
	}

	/** Where the tour goes on, kept over a restart; null before the first play is over and once the tour is. */
	var tour: FeatureStep?
		get() = try {
			FeatureStep.entries.firstOrNull { it.name == store.tour }
		} catch (_: Exception) {
			null
		}
		set(value) = guarded { store.tour = value?.name }

	val directPressCounted: Boolean
		get() = read { store.directPressRequestedSound }

	/** Settings' "show again": the guide comes back at its next chance, from the Store on only while there are no packs. Opens nothing. */
	fun showAgain() = guarded {
		if (store.install == null || store.install == INSTALL_PENDING) store.install = INSTALL_EXISTING
		store.playTipShown = false
		store.ended = false
		store.tour = null
	}

	private inline fun read(block: () -> Boolean): Boolean = try {
		block()
	} catch (_: Exception) {
		false
	}

	private inline fun guarded(block: () -> Unit) {
		try {
			block()
		} catch (_: Exception) {
			// A guide that cannot save its state shows nothing new; it must never stop the app.
		}
	}

	companion object {
		const val INSTALL_NEW = "new"
		const val INSTALL_EXISTING = "existing"
		const val INSTALL_PENDING = "pending"

		/**
		 * Whether an earlier version of the app has run here. Every version since 4.0 opens the pack
		 * database (`UniPad.db`, for the open count on the main screen) and creates the pack folder
		 * (`UniPack` in the app's external files, or the older `Unipad`, or the internal `UniPack`) on
		 * its first main screen. Throws when the external files folder cannot be read, so the caller
		 * treats the launch as an existing user's.
		 */
		fun hasEarlierLaunchRecord(context: Context): Boolean {
			val external = context.getExternalFilesDir(null)
			val records = listOfNotNull(
				context.getDatabasePath(AppDatabase.DATABASE_NAME),
				File(context.filesDir, "UniPack"),
				external?.let { File(it, "UniPack") },
				external?.let { File(it, "Unipad") },
			)
			if (records.any { it.exists() }) return true
			check(external != null) { "App storage is not available" }
			return false
		}
	}
}

/** The tour's steps, in their order. The names are saved. */
enum class FeatureStep {
	/** Turning step practice on from the play menu, a few presses of it, and turning it off. */
	PRACTICE,

	// What else the play menu does, and the chain buttons.
	MODES, LIGHTS, HIDE_UI, TRACE, RECORD, CHAINS,

	// The main screen's tabs.
	LIBRARY, SETTINGS;

	val onMainScreen: Boolean get() = this >= LIBRARY

	companion object {
		val mainScreen = entries.filter { it.onMainScreen }
	}
}

class PreferenceFirstPlayGuideStore(context: Context) : FirstPlayGuide.Store {
	private val pref = context.getSharedPreferences(PREF_NAME, MODE_PRIVATE)

	override var install: String?
		get() = pref.getString(KEY_INSTALL, null)
		set(value) = pref.edit { putString(KEY_INSTALL, value) }

	override var ended: Boolean
		get() = pref.getBoolean(KEY_ENDED, true)
		set(value) = pref.edit { putBoolean(KEY_ENDED, value) }

	override var playTipShown: Boolean
		get() = pref.getBoolean(KEY_PLAY_TIP_SHOWN, false)
		set(value) = pref.edit { putBoolean(KEY_PLAY_TIP_SHOWN, value) }

	override var directPressRequestedSound: Boolean
		get() = pref.getBoolean(KEY_DIRECT_PRESS, false)
		set(value) = pref.edit { putBoolean(KEY_DIRECT_PRESS, value) }

	override var tour: String?
		get() = pref.getString(KEY_TOUR, null)
		set(value) = pref.edit { putString(KEY_TOUR, value) }

	private companion object {
		const val PREF_NAME = "first_play_guide"
		const val KEY_INSTALL = "install"
		const val KEY_ENDED = "ended"
		const val KEY_PLAY_TIP_SHOWN = "play_tip_shown"
		const val KEY_DIRECT_PRESS = "direct_press_requested_sound"
		const val KEY_TOUR = "tour"
	}
}
