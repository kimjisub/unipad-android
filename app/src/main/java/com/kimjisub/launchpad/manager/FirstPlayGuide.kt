package com.kimjisub.launchpad.manager

import android.content.Context
import android.content.Context.MODE_PRIVATE
import androidx.core.content.edit
import com.kimjisub.launchpad.db.AppDatabase
import java.io.File

/**
 * The first-play guide: the Store's pick-a-song tip and the play screen's first-pad tip, shown on
 * their own only to a new install, once each. Kept on the device only; nothing here is sent anywhere.
 *
 * A new install is one with no packs and no record of an earlier launch. Anything unclear (a record
 * that cannot be read, a launch whose pack count never came) counts as an existing user, who gets no
 * guide until asking for it again in Settings.
 *
 * Ending the guide and counting a direct press are separate: closing either tip, a direct press that
 * requests a sound and turning on auto play all end it, but only the direct press is counted.
 */
class FirstPlayGuide(private val store: Store, private val tipsOffered: Boolean = offered) {

	interface Store {
		/** [INSTALL_NEW], [INSTALL_EXISTING], [INSTALL_PENDING], or null before the first launch of this version. */
		var install: String?
		var ended: Boolean
		var storeTipShown: Boolean
		var playTipShown: Boolean
		var directPressRequestedSound: Boolean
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

	/**
	 * The pack list's count once it is known: a launch with no earlier record and no packs is a new install.
	 * A build that does not offer the tips leaves the answer pending, so the first build that offers them
	 * decides from the pack count it sees then, not from this install's empty first list.
	 */
	fun settle(packCount: Int) = guarded {
		if (!tipsOffered || store.install != INSTALL_PENDING) return@guarded
		val new = packCount == 0
		store.install = if (new) INSTALL_NEW else INSTALL_EXISTING
		store.ended = !new
	}

	/** The guide still runs: neither tip was closed and nothing else ended it. */
	val running: Boolean
		get() = read { store.install.let { it == INSTALL_NEW || it == INSTALL_EXISTING } && !store.ended }

	/** The empty pack list's three steps, shown while the guide still has a tip to show. */
	val progressVisible: Boolean
		get() = read { running && !store.playTipShown }

	fun storeTipDue(packCount: Int): Boolean = read { running && !store.storeTipShown && packCount == 0 }

	fun storeTipShown() = guarded { store.storeTipShown = true }

	val playTipDue: Boolean
		get() = read { running && !store.playTipShown }

	fun playTipShown() = guarded { store.playTipShown = true }

	/** Either tip's close button, or auto play turned on: the guide ends without counting a direct press. */
	fun end() = guarded { store.ended = true }

	/** A person's own press requested a sound while the guide ran: the guide ends and the press is counted. */
	fun directPressRequestedSound() = guarded {
		store.directPressRequestedSound = true
		store.ended = true
	}

	val directPressCounted: Boolean
		get() = read { store.directPressRequestedSound }

	/** Settings' "show again": both tips come back once each, at their next chance. Opens nothing. */
	fun showAgain() = guarded {
		if (store.install == null || store.install == INSTALL_PENDING) store.install = INSTALL_EXISTING
		store.storeTipShown = false
		store.playTipShown = false
		store.ended = false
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
		 * Whether this build offers the first-play tips: the tip on the play screen, the "No sound?"
		 * row in the play menu and the Settings row that shows the tips again. When it is off, the
		 * first launch is still recorded (an install from an earlier version stays an existing user),
		 * but a fresh install is left undecided until a build that offers the tips sees its packs.
		 *
		 * False only on the 4.4.0 release branch; the main branch keeps it true.
		 */
		val offered: Boolean = false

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

class PreferenceFirstPlayGuideStore(context: Context) : FirstPlayGuide.Store {
	private val pref = context.getSharedPreferences(PREF_NAME, MODE_PRIVATE)

	override var install: String?
		get() = pref.getString(KEY_INSTALL, null)
		set(value) = pref.edit { putString(KEY_INSTALL, value) }

	override var ended: Boolean
		get() = pref.getBoolean(KEY_ENDED, true)
		set(value) = pref.edit { putBoolean(KEY_ENDED, value) }

	override var storeTipShown: Boolean
		get() = pref.getBoolean(KEY_STORE_TIP_SHOWN, false)
		set(value) = pref.edit { putBoolean(KEY_STORE_TIP_SHOWN, value) }

	override var playTipShown: Boolean
		get() = pref.getBoolean(KEY_PLAY_TIP_SHOWN, false)
		set(value) = pref.edit { putBoolean(KEY_PLAY_TIP_SHOWN, value) }

	override var directPressRequestedSound: Boolean
		get() = pref.getBoolean(KEY_DIRECT_PRESS, false)
		set(value) = pref.edit { putBoolean(KEY_DIRECT_PRESS, value) }

	private companion object {
		const val PREF_NAME = "first_play_guide"
		const val KEY_INSTALL = "install"
		const val KEY_ENDED = "ended"
		const val KEY_STORE_TIP_SHOWN = "store_tip_shown"
		const val KEY_PLAY_TIP_SHOWN = "play_tip_shown"
		const val KEY_DIRECT_PRESS = "direct_press_requested_sound"
	}
}
