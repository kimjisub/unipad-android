package com.kimjisub.launchpad.basefeatures

import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.test.filters.SdkSuppress
import androidx.lifecycle.ViewModelProvider
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.viewmodel.StoreViewModel
import com.kimjisub.launchpad.unipack.UniPackFolder
import org.koin.dsl.module
import android.Manifest
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.AppLanguage
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ScreenReaderOrder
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
        ActivityReadiness.wakeForTest(screen.device)
        // Starting a download asks for notifications on Android 13+, and that system window would cover the Store.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            screen.instrumentation.uiAutomation.grantRuntimePermission(screen.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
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
        network.downloadRelease?.countDown()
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
        assertTrue("the tip was not recorded as shown", guidePrefs.getBoolean("store_tip_shown", false))
        screen.capture("store-guide-tip")

        screen.node(By.text(STORE_TITLE)).click()
        screen.await("the pick-a-song tip stayed after picking a pack") { !screen.has(By.text(screen.text(R.string.first_play_store_title))) }
        assertFalse("steps stayed after picking", screen.has(By.text(screen.text(R.string.first_play_step_get))))
        screen.capture("store-guide-picked")
        assertTrue("picking a pack ended the guide", guide.running && guide.playTipDue)

        screen.node(By.text(STORE_TITLE)).click()
        screen.node(By.desc(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the tip came back after closing the pack", screen.has(By.text(screen.text(R.string.first_play_store_title))))
        screen.device.pressBack()
        openStoreFromTheEmptyList()
        screen.node(By.desc(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the tip showed a second time", screen.has(By.text(screen.text(R.string.first_play_store_title))))
    }

    /** "Hide tip" ends the whole guide, so the play screen's tip will not show either. */
    @Test fun hideTipEndsTheGuideSoThePlayTipDoesNotShow() {
        openStoreFromTheEmptyList()
        screen.clickText(R.string.first_play_store_hide)
        screen.await("the tip stayed after Hide tip") { !screen.has(By.text(screen.text(R.string.first_play_store_title))) }
        screen.node(By.desc(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the guide still runs", guide.running)
        assertFalse("the play tip is still owed", guide.playTipDue)
        assertFalse("hiding counted as a direct press", guide.directPressCounted)
        screen.node(By.text(STORE_TITLE)).click()
        assertFalse("the steps stayed on the pack card", screen.has(By.text(screen.text(R.string.first_play_step_get))))
    }

    /** After the download, "Play now" opens that pack, and the guide's first-pad tip follows. */
    @Test fun playNowOpensTheDownloadedPackWithTheFirstPadTip() {
        openStoreFromTheEmptyList()
        screen.node(By.text(STORE_TITLE)).click()
        screen.clickWhenStationary(screen.storeDownloadButton())
        screen.node(By.text(screen.text(R.string.downloaded)))
        assertFalse("steps stayed after downloading", screen.has(By.text(screen.text(R.string.first_play_step_open))))
        screen.capture("store-guide-downloaded")
        screen.clickDescription(R.string.unipack_play)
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
        enterStoreFromTheEmptyList()
        val openFile = By.text(screen.text(R.string.import_unipack))
        val failureShown = screen.within(LIST_FAILURE_MS) { screen.has(openFile) }
        screen.capture("store-guide-list-failure-check")
        ActivityReadiness.captureState(screen.context, screen.device, "basefeatures-captures", "store-guide-list-failure-check")
        println("Store failure check: catalogAttached=${network.catalog.attached} shown=$failureShown")
        assertTrue("the list failure never showed", failureShown)
        screen.click(openFile)
        try {
            screen.node(By.pkg(PICKER))
            screen.capture("store-guide-open-file")
        } finally {
            closeFilePicker()
        }
        screen.awaitActivity(MainActivity::class.java)
        screen.node(By.text(screen.text(R.string.first_play_store_title)))
        assertFalse("the picker opened a second time", screen.within(1500) { screen.device.hasObject(By.pkg(PICKER)) })
    }

    /** Back visits parent folders before cancelling a picker opened below the storage root. */
    @SdkSuppress(minSdkVersion = 26) // EXTRA_INITIAL_URI was added in API 26.
    @Test fun cancelFilePickerFromANestedFolderReturnsToMain() {
        val folder = "unipad-picker-cancel-${UUID.randomUUID()}"
        val path = "/sdcard/Documents/$folder"
        try {
            screen.device.executeShellCommand("mkdir -p $path/nested")
            assertEquals("Could not create the picker fixture", "$path/nested",
                screen.device.executeShellCommand("ls -d $path/nested").trim())
            screen.launch(MainActivity::class.java)
            val main = screen.resumed() as MainActivity
            screen.onMain {
                main.startActivity(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                            "primary:Documents/$folder/nested")))
            }
            try {
                try {
                    screen.node(By.pkg(PICKER))
                    screen.node(By.text("nested").hasAncestor(By.res(Pattern.compile(".*:id/toolbar"))))
                    screen.capture("store-guide-nested-picker")
                } finally {
                    closeFilePicker()
                }
                screen.awaitActivity(MainActivity::class.java)
                screen.capture("store-guide-nested-picker-cancelled")
            } finally {
                ActivityReadiness.capture(screen.context, screen.device, "nested-picker-cancel-result")
            }
        } finally {
            screen.device.executeShellCommand("rm -rf $path")
        }
    }

    /** A picker result may finish while the failed Store tab stays selected. Retry rereads it. */
    @Test fun retryRecognizesAFileImportedWhileTheStoreTabStaysOpen() {
        val code = "font-scale-import"
        val imported = File(screen.workspace, code)
        assertFalse("test import folder already exists", imported.exists())
        var attaches = 0
        val feed = module {
            single<StoreCatalog> { object : StoreCatalog {
                override fun attach(listener: StoreCatalog.Listener) {
                    attaches++
                    if (attaches == 1) listener.onFailed()
                    else listener.onAdded(StoreVO(code = code, title = STORE_TITLE), code)
                }
                override fun detach() {}
            } }
        }
        val uri = Uri.parse("content://com.kimjisub.launchpad.dev.test.fontimport/pack")
        // Use the real document provider and the same callback as a completed file picker.
        screen.install()
        val archive = screen.zip()
        screen.cleanPacks()
        loadKoinModules(feed)
        try {
            screen.context.contentResolver.call(uri, "prepare", "input", Bundle().apply { putByteArray("archive", archive) })
            screen.context.contentResolver.call(uri, "release", null, null)
            screen.launch(MainActivity::class.java)
            screen.click(By.res("empty_settings"))
            screen.node(By.res("main_tab_store"))
            screen.clickDescription(R.string.store)
            screen.node(By.text(screen.text(R.string.update_retry)))
            screen.capture("store-retry-file-failed-list")
            val main = screen.resumed() as MainActivity
            val store = screen.onMain { ViewModelProvider(main)[StoreViewModel::class.java] }
            screen.onMain {
                MainActivity::class.java.getDeclaredMethod("importUniPack", Uri::class.java)
                    .apply { isAccessible = true }.invoke(main, uri)
            }
            screen.node(By.text(screen.text(R.string.importPlayNow)))
            assertEquals(FeatureScreen.TITLE, UniPackFolder(imported).load().title)
            screen.device.pressBack()
            ActivityReadiness.awaitMainLibraryRead(10000)
            screen.node(By.text(screen.text(R.string.update_retry)))
            assertTrue("file import left the store tab", store.visible)
            screen.clickText(R.string.update_retry)
            screen.node(By.text(STORE_TITLE)).click()
            try {
                screen.node(By.text(screen.text(R.string.downloaded)))
            } finally {
                screen.capture("store-retry-file-result")
            }
            assertEquals("retry replaced the store's view model", store,
                screen.onMain { ViewModelProvider(main)[StoreViewModel::class.java] })
            assertEquals(2, attaches)
            screen.clickDescription(R.string.unipack_play)
            screen.awaitActivity(PlayActivity::class.java)
            assertEquals(imported.path, (screen.resumed() as PlayActivity).intent.getStringExtra("path"))
            screen.await("the imported pack did not finish preparing", screen::ready)
            assertTrue("the imported pack has no playable sounds", UniPackFolder(imported).load().loadDetail().soundCount > 0)
            screen.await("the imported sounds did not finish loading") { screen.onMain { screen.vm().soundLoadReport != null } }
            assertTrue("the imported sounds failed to load", screen.onMain { screen.vm().soundLoadReport!!.failures.isEmpty() })
            assertTrue("no imported sounds were loaded", screen.onMain { screen.vm().soundLoadReport!!.loadedFiles > 0 })
            screen.tapPad(0)
            screen.capture("store-retry-file-play")
        } finally {
            screen.context.contentResolver.call(uri, "release", null, null)
            screen.close()
            unloadKoinModules(feed)
            imported.deleteRecursively()
        }
    }

    /** With packs, the list's own Store button is not the guide's way in, so no tip (also after a file import). */
    @Test fun storeButtonBesideExistingPacksShowsNoTip() {
        screen.install()
        screen.launch(MainActivity::class.java)
        screen.clickDescription(R.string.store)
        screen.node(By.desc(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the tip showed outside the guide's way in", screen.has(By.text(screen.text(R.string.first_play_store_title))))
        assertFalse("the tip was used up", guidePrefs.getBoolean("store_tip_shown", false))
    }

    @Test fun storeTabFromSettingsWithEmptyLibraryLeavesTheTipOwed() {
        screen.launch(MainActivity::class.java)
        screen.clickDescription(R.string.setting)
        screen.clickDescription(R.string.store)
        screen.node(By.text(STORE_TITLE))
        screen.node(By.desc(screen.text(R.string.STP_downloadedCount)))
        assertFalse(screen.has(By.text(screen.text(R.string.first_play_store_title))))
        assertFalse(guidePrefs.getBoolean("store_tip_shown", false))
    }

    @Test fun aRelaunchDoesNotShowTheTipAgain() {
        openStoreFromTheEmptyList()
        screen.node(By.text(screen.text(R.string.first_play_store_title)))
        screen.close()
        mainOpen = false
        openStoreFromTheEmptyList()
        screen.node(By.desc(screen.text(R.string.STP_downloadedCount)))
        assertFalse(screen.has(By.text(screen.text(R.string.first_play_store_title))))
    }

    @Test fun failedPackFolderOpensTheSameFilePicker() {
        network.invalidDownload = true
        openStoreFromTheEmptyList()
        screen.node(By.text(STORE_TITLE)).click()
        screen.clickWhenStationary(screen.storeDownloadButton())
        screen.node(By.text(screen.text(R.string.failed)))
        screen.clickDescription(R.string.import_unipack)
        try {
            screen.node(By.pkg(PICKER))
            screen.capture("store-guide-failed-pack-file")
        } finally {
            closeFilePicker()
        }
    }

    @Test fun guideContinuesAfterReceivingWhileTheLibraryIsOpen() {
        network.downloadRelease = CountDownLatch(1)
        openStoreFromTheEmptyList()
        screen.node(By.text(STORE_TITLE)).click()
        screen.clickWhenStationary(screen.storeDownloadButton())
        assertTrue(network.downloadStarted.await(10, TimeUnit.SECONDS))
        screen.clickDescription(R.string.main_tab_library)
        assertFalse(screen.has(By.text(screen.text(R.string.first_play_store_title))))
        assertTrue(guide.playTipDue)
        screen.capture("store-guide-library-during-download")
        network.downloadRelease!!.countDown()
        screen.node(By.text(FeatureScreen.TITLE)).click()
        screen.clickDescription(R.string.unipack_play)
        screen.awaitActivity(PlayActivity::class.java)
        val tips = listOf(R.string.first_play_coach_title_ring, R.string.first_play_coach_title_any, R.string.first_play_coach_title_short)
        screen.await("the guide did not continue after the library download") { tips.any { screen.has(By.text(screen.text(it))) } }
        screen.capture("store-guide-library-play-tip")
    }

    /** Same main-screen actions at the phone sizes and languages named by the guide specification. */
    @Test fun guideAtTheRequiredSizes() {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        val oldRotation = screen.device.executeShellCommand("settings get system accelerometer_rotation").trim()
        try {
            screen.device.executeShellCommand("settings put system accelerometer_rotation 1")
            if (screen.context.resources.configuration.smallestScreenWidthDp >= 600) {
                AppLanguage.set("ko")
                openStoreFromTheEmptyList()
                screen.node(By.text(screen.text(R.string.first_play_store_title)))
                screen.capture("store-guide-tablet-ko")
                return
            }
            for ((name, dimensions, density) in listOf(Triple("914x411", 1080 to 2400, 420), Triple("640x360", 720 to 1280, 320))) {
                DisplaySettings.withPhoneDisplay(screen.device, dimensions, density) {
                    val cases = if (name == "914x411") listOf("ko" to 1f, "en" to 1f) else listOf("en" to 1f, "ko" to 2f)
                    for ((language, scale) in cases) {
                        screen.close()
                        mainOpen = false
                        AppLanguage.set(language)
                        screen.device.executeShellCommand("settings put system font_scale $scale")
                        assertTrue(guidePrefs.edit().putBoolean("store_tip_shown", false).commit())
                        openStoreFromTheEmptyList()
                        screen.node(By.text(screen.text(R.string.first_play_store_title)))
                        screen.capture("store-guide-$name-$language-$scale-top")
                        screen.scrollTo(By.text(screen.text(R.string.first_play_store_hide)), Direction.DOWN)
                        screen.capture("store-guide-$name-$language-$scale-end")
                    }
                }
            }
        } finally {
            screen.close()
            mainOpen = false
            screen.device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
            screen.device.executeShellCommand(if (oldRotation == "null") "settings delete system accelerometer_rotation" else "settings put system accelerometer_rotation $oldRotation")
            AppLanguage.set(oldLanguage)
        }
    }

    /**
     * A failed list on a small phone keeps both of its actions reachable, with or without the tip under
     * it and at the largest text size, each at least 48 dp, named for screen readers and working.
     * The larger phone keeps them one above the other.
     */
    @Test fun failedListKeepsBothActionsReachableAtTheRequiredSizes() {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        val oldRotation = screen.device.executeShellCommand("settings get system accelerometer_rotation").trim()
        try {
            screen.device.executeShellCommand("settings put system accelerometer_rotation 1")
            if (screen.context.resources.configuration.smallestScreenWidthDp >= 600) {
                checkFailedList("tablet", "ko", 1f, tip = true, stacked = true)
                return
            }
            DisplaySettings.withPhoneDisplay(screen.device, 1080 to 2400, 420) {
                checkFailedList("914x411", "ko", 1f, tip = true, stacked = true)
            }
            DisplaySettings.withPhoneDisplay(screen.device, 720 to 1280, 320) {
                for (tip in listOf(true, false)) for (scale in listOf(1f, 2f)) for (language in listOf("ko", "en")) {
                    checkFailedList("640x360", language, scale, tip, stacked = false)
                }
            }
        } finally {
            screen.close()
            mainOpen = false
            screen.device.executeShellCommand(if (oldScale == "null") "settings delete system font_scale" else "settings put system font_scale $oldScale")
            screen.device.executeShellCommand(if (oldRotation == "null") "settings delete system accelerometer_rotation" else "settings put system accelerometer_rotation $oldRotation")
            AppLanguage.set(oldLanguage)
        }
    }

    private fun checkFailedList(size: String, language: String, scale: Float, tip: Boolean, stacked: Boolean) {
        val case = "$size-$language-$scale-${if (tip) "tip" else "no-tip"}"
        screen.close()
        mainOpen = false
        AppLanguage.set(language)
        screen.device.executeShellCommand("settings put system font_scale $scale")
        assertTrue(guidePrefs.edit().putBoolean("ended", !tip).putBoolean("store_tip_shown", !tip).putBoolean("play_tip_shown", !tip).commit())
        network.catalog.silent = true
        screen.launch(MainActivity::class.java)
        mainOpen = true
        val getPack = By.res("empty_get_pack")
        repeat(5) {
            if (!screen.has(getPack)) screen.device.findObjects(By.pkg(screen.context.packageName).scrollable(true))
                .maxByOrNull { it.visibleBounds.centerX() }?.scroll(Direction.DOWN, 0.8f)
        }
        screen.click(getPack)
        assertTrue("$case: the list failure never showed", screen.within(LIST_FAILURE_MS) { screen.has(By.res("store_unreachable")) })
        val panel = screen.node(By.res(if (tip) "store_guide" else "store_summary")).visibleBounds
        val density = screen.context.resources.displayMetrics.density
        val retry = reachable(case, R.string.update_retry, panel, density)
        val import = reachable(case, R.string.import_unipack, panel, density)
        screen.capture("store-failed-list-$case")
        if (stacked) {
            assertTrue("$case: the actions are no longer one above the other: $retry, $import", import.top >= retry.bottom)
        } else {
            // The short place puts the two actions side by side; read both where they are now, after
            // any scrolling that brought the second one in.
            val nowRetry = actionBounds(R.string.update_retry)
            val nowImport = actionBounds(R.string.import_unipack)
            assertTrue("$case: the actions are not side by side: $nowRetry, $nowImport",
                nowRetry != null && nowImport != null && nowRetry.top == nowImport.top && !Rect.intersects(nowRetry, nowImport))
        }

        val stops = ScreenReaderOrder.read()
        println("store_failed_list $case reading order: $stops")
        val names = listOf(R.string.store_listfail_title, R.string.update_retry, R.string.import_unipack).map(screen::text)
        val at = names.map { name -> stops.indexOfFirst { it.name == name } }
        assertTrue("$case: the screen reader does not read ${names.zip(at)} in this order: $stops", at.all { it >= 0 } && at == at.sorted())
        assertTrue("$case: an action is not offered as one: $stops", at.drop(1).all { stops[it].actionable })

        screen.device.click(import.centerX(), import.centerY())
        try {
            screen.node(By.pkg(PICKER))
        } finally {
            closeFilePicker()
        }
        screen.awaitActivity(MainActivity::class.java)
        val again = reachable(case, R.string.update_retry, panel, density)
        val asked = network.catalog.attaches
        screen.device.click(again.centerX(), again.centerY())
        screen.await("$case: Try again did not ask for the list again") { network.catalog.attaches > asked }
        screen.await("$case: Try again did not leave the failure") { !screen.has(By.res("store_unreachable")) }
    }

    /**
     * Scrolls the failure's place until the button named [label] is wholly in it, clear of the panel,
     * and returns where it is. The button is the pressable node that carries the name.
     *
     * A node's visible bounds are already cut at the edge of the scrolling place, so a button partly
     * out of view still reports a rectangle inside it, and at the largest text size the part left can
     * be 48 dp or more. A cut rectangle ends on the place's edge; a whole button never does, because the
     * place keeps a margin round its content. So the button must sit strictly inside the place.
     */
    private fun reachable(case: String, label: Int, panel: Rect, density: Float): Rect {
        val name = screen.text(label)
        var last: Rect? = null
        var lastArea: Rect? = null
        repeat(6) {
            val area = screen.node(By.res("store_unreachable")).visibleBounds
            val bounds = actionBounds(label)
            last = bounds
            lastArea = area
            if (bounds != null && bounds.height() >= 48 * density - 1 && bounds.width() >= 48 * density - 1 &&
                bounds.top > area.top && bounds.bottom < area.bottom && bounds.left > area.left && bounds.right < area.right &&
                !Rect.intersects(bounds, panel)
            ) {
                println("store_failed_list $case \"$name\" bounds=$bounds dp=${dp(bounds, density)} area=$area")
                return bounds
            }
            screen.device.findObject(By.scrollable(true).hasAncestor(By.res("store_unreachable")))?.scroll(Direction.DOWN, 0.8f)
                ?: screen.device.findObject(By.res("store_unreachable").scrollable(true))?.scroll(Direction.DOWN, 0.8f)
        }
        screen.capture("missing-reachable-$case")
        throw AssertionError(
            "$case: \"$name\" is not wholly on screen at 48 dp or more, even after scrolling: $last " +
                "(${last?.let { dp(it, density) }} dp seen) in $lastArea (panel $panel)",
        )
    }

    /** Where the pressable node carrying the name [label] is shown now, or null when it is not on screen. */
    private fun actionBounds(label: Int): Rect? {
        var button = screen.device.findObject(By.text(screen.text(label)))
        while (button != null && !button.isClickable) button = button.parent
        return button?.visibleBounds
    }

    private fun dp(bounds: Rect, density: Float) = "%.1fx%.1f".format(bounds.width() / density, bounds.height() / density)

    /** Back first visits parent folders; stop cancelling as soon as the picker is gone. */
    private fun closeFilePicker() =
        screen.dismissDocumentPicker(maxBackPresses = 8, disappearanceTimeoutMs = 500)

    private fun openStoreFromTheEmptyList() {
        enterStoreFromTheEmptyList()
        screen.node(By.text(STORE_TITLE))
    }

    private fun enterStoreFromTheEmptyList() {
        if (!mainOpen) screen.launch(MainActivity::class.java).also { mainOpen = true }
        // The English progress label is also "Get a pack"; only this tagged node is the action.
        val getPack = By.res("empty_get_pack")
        repeat(5) {
            if (!screen.has(getPack)) screen.device.findObjects(By.pkg(screen.context.packageName).scrollable(true))
                .maxByOrNull { it.visibleBounds.centerX() }?.scroll(Direction.DOWN, 0.8f)
        }
        screen.click(getPack)
    }

    private companion object {
        const val GUIDE_PREFS = "first_play_guide"
        const val STORE_TITLE = "Offline Store Fixture"
        // The Store gives its list 10 s before saying it failed.
        const val LIST_FAILURE_MS = 20000L
        val PICKER: Pattern = Pattern.compile(".*documentsui")
    }
}
