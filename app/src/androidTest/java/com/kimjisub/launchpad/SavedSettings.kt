package com.kimjisub.launchpad

import android.content.Context
import com.kimjisub.launchpad.manager.PreferenceManager
import kotlin.reflect.KMutableProperty1

/** The settings file [PreferenceManager] keeps its values in. */
private const val SETTINGS_FILE = "data"

/**
 * Puts back an app setting a test changed, and has it on disk before returning.
 *
 * [PreferenceManager]'s setters save with `apply()`, which writes the file later on a background
 * thread. The test orchestrator ends each test's process as soon as the test finishes, so a value
 * restored only that way can be lost, and the next test then starts from the value this test left
 * behind. The setter keeps the app's own key and type; the `commit()` that follows on the same
 * settings file waits for every write still queued and returns true only once the file holds the
 * values in memory, the restored one included.
 */
internal fun <T> PreferenceManager.restore(setting: KMutableProperty1<PreferenceManager, T>, value: T) {
    setting.set(this, value)
    check(context.getSharedPreferences(SETTINGS_FILE, Context.MODE_PRIVATE).edit().commit()) {
        "Could not write the restored ${setting.name}=$value to the settings file"
    }
    val saved = setting.get(this)
    check(saved == value) { "${setting.name} reads back $saved after restoring $value" }
}
