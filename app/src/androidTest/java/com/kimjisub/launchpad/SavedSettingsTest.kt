package com.kimjisub.launchpad

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kimjisub.launchpad.manager.PreferenceManager
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SavedSettingsTest {
    /**
     * A restored setting is in the settings file itself, not only in memory, when [restore] returns,
     * so the test process can end right after and the next test still reads it.
     */
    @Test fun restoredSettingIsInTheSettingsFileWhenRestoreReturns() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = PreferenceManager(context)
        val original = prefs.watermark
        val file = File(context.dataDir, "shared_prefs/data.xml")
        try {
            repeat(WRITES) { index ->
                val value = if (index % 2 == 0) !original else original
                prefs.restore(PreferenceManager::watermark, value)
                val saved = file.readText()
                assertTrue("Write ${index + 1} of $WRITES: Watermark=$value is not in the file yet: $saved",
                    """<boolean name="Watermark" value="$value" />""" in saved)
            }
        } finally {
            prefs.restore(PreferenceManager::watermark, original)
        }
    }

    private companion object {
        const val WRITES = 20
    }
}
