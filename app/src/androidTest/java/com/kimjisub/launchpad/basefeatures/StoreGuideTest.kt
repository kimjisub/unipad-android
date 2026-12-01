package com.kimjisub.launchpad.basefeatures

import android.Manifest
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.manager.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import java.io.File
import java.util.regex.Pattern

/**
 * The Store's part of the first-play guide, entered the way a new player does: from the empty pack
 * list's "get a pack" button. The guide state is set as a new install's and put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class StoreGuideTest {
    private val screen = FeatureScreen()
    private val guidePrefs = screen.context.getSharedPreferences(GUIDE_PREFS, 0)
    private val savedGuide = guidePrefs.all.toMap()
    private val guide = FirstPlayGuide(PreferenceFirstPlayGuideStore(screen.context))
    private val prefs = PreferenceManager(screen.context)
    private val oldCount = prefs.prevStoreCount
    private lateinit var network: FakeNetwork
    private var mainOpen = false

    @Before
    fun newInstallWithAnEmptyLibrary() {
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
        screen.install()
        network = FakeNetwork(screen.zip())
        screen.cleanPacks()
        loadKoinModules(network.module)
        assertTrue(
            "Could not store a new install's guide",
            guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", false).commit(),
        )
        assertTrue(guide.storeTipDue(packCount = 0) && guide.playTipDue)
    }

    @After
    fun restore() {
        screen.close()
        unloadKoinModules(network.module)
        prefs.prevStoreCount = oldCount
        guidePrefs.edit().clear().apply {
            savedGuide.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
        }.commit()
    }

    /** Shown once on the way in from the empty list; picking a pack hides it but the guide goes on. */
    @Test fun pickTipShowsOnceFromTheEmptyListAndPickingAPackKeepsTheGuide() {
        openStoreFromTheEmptyList()
        screen.node(By.text(screen.text(R.string.first_play_store_title)))
        screen.node(By.text(screen.text(R.string.first_play_store_net)))
        assertTrue("the tip was not recorded as shown", guidePrefs.getBoolean("store_tip_shown", false))
        screen.capture("store-guide-tip")

        screen.node(By.text(STORE_TITLE)).click()
        screen.await("the pick-a-song tip stayed after picking a pack") { !screen.has(By.text(screen.text(R.string.first_play_store_title))) }
        screen.node(By.text(screen.text(R.string.first_play_step_get)))
        screen.capture("store-guide-picked")
        assertTrue("picking a pack ended the guide", guide.running && guide.playTipDue)

        screen.device.pressBack()
        screen.node(By.text(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the tip came back after closing the pack", screen.has(By.text(screen.text(R.string.first_play_store_title))))
        screen.device.pressBack()
        openStoreFromTheEmptyList()
        screen.node(By.text(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the tip showed a second time", screen.has(By.text(screen.text(R.string.first_play_store_title))))
    }

    /** "Hide tip" ends the whole guide, so the play screen's tip will not show either. */
    @Test fun hideTipEndsTheGuideSoThePlayTipDoesNotShow() {
        openStoreFromTheEmptyList()
        screen.clickText(R.string.first_play_store_hide)
        screen.await("the tip stayed after Hide tip") { !screen.has(By.text(screen.text(R.string.first_play_store_title))) }
        screen.node(By.text(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the guide still runs", guide.running)
        assertFalse("the play tip is still owed", guide.playTipDue)
        assertFalse("hiding counted as a direct press", guide.directPressCounted)
        screen.node(By.text(STORE_TITLE)).click()
        assertFalse("the steps stayed on the pack card", screen.has(By.text(screen.text(R.string.first_play_step_get))))
    }

    /** After the download, "Play now" opens that pack, and the guide's first-pad tip follows. */
    @Test fun playNowOpensTheDownloadedPackWithTheFirstPadTip() {
        if (Build.VERSION.SDK_INT >= 33) {
            screen.instrumentation.uiAutomation.grantRuntimePermission(screen.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        openStoreFromTheEmptyList()
        screen.node(By.text(STORE_TITLE)).click()
        screen.clickText(R.string.download)
        screen.node(By.text(screen.text(R.string.store_done_label)))
        screen.node(By.text(screen.text(R.string.first_play_step_open)))
        screen.capture("store-guide-downloaded")
        screen.clickText(R.string.importPlayNow)
        screen.awaitActivity(PlayActivity::class.java)
        val opened = (screen.resumed() as PlayActivity).intent.getStringExtra("path")
        assertEquals(File(screen.workspace, FeatureScreen.STORE_ID).path, opened)
        val tips = listOf(R.string.first_play_coach_title_ring, R.string.first_play_coach_title_any, R.string.first_play_coach_title_short)
        screen.await("the first-pad tip did not follow Play now") { tips.any { screen.has(By.text(screen.text(it))) } }
        screen.capture("store-guide-play-now")
    }

    /** "Open a file" in the Store returns to the list and opens the file picker there, once. */
    @Test fun openAFileFromTheFailedListOpensThePickerOnTheMainScreen() {
        network.catalog.silent = true
        screen.launch(MainActivity::class.java)
        screen.clickText(R.string.guide_download_new)
        val openFile = By.text(screen.text(R.string.store_fail_file))
        assertTrue("the list failure never showed", screen.within(LIST_FAILURE_MS) { screen.has(openFile) })
        screen.click(openFile)
        try {
            screen.node(By.pkg(PICKER))
            screen.capture("store-guide-open-file")
        } finally {
            if (screen.device.hasObject(By.pkg(PICKER))) screen.device.pressBack()
        }
        screen.awaitActivity(MainActivity::class.java)
        screen.node(By.text(screen.text(R.string.guide_download_new)))
        assertFalse("the picker opened a second time", screen.within(1500) { screen.device.hasObject(By.pkg(PICKER)) })
    }

    /** With packs, the list's own Store button is not the guide's way in, so no tip (also after a file import). */
    @Test fun storeButtonBesideExistingPacksShowsNoTip() {
        screen.install()
        screen.launch(MainActivity::class.java)
        screen.clickDescription(R.string.store)
        screen.node(By.text(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the tip showed outside the guide's way in", screen.has(By.text(screen.text(R.string.first_play_store_title))))
        assertFalse("the tip was used up", guidePrefs.getBoolean("store_tip_shown", false))
    }

    private fun openStoreFromTheEmptyList() {
        if (!mainOpen) screen.launch(MainActivity::class.java).also { mainOpen = true }
        screen.clickText(R.string.guide_download_new)
        screen.node(By.text(STORE_TITLE))
    }

    private companion object {
        const val GUIDE_PREFS = "first_play_guide"
        const val STORE_TITLE = "Offline Store Fixture"
        // The Store gives its list 10 s before saying it failed.
        const val LIST_FAILURE_MS = 15000L
        val PICKER: Pattern = Pattern.compile(".*documentsui")
    }
}
