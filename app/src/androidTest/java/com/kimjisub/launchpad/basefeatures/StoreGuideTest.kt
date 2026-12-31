package com.kimjisub.launchpad.basefeatures

import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
 * The Store's part of the first-play guide, entered the way a new player does: from the empty library, by
 * the rail's store tab or the button under the list. The guide state is set as a new install's and put
 * back afterwards. The pack to receive opens with a chord, so the play screen gives its first-pad tip.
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
        installWithAnOpeningChord()
        network = FakeNetwork(screen.zip())
        screen.cleanPacks()
        loadKoinModules(network.module)
        assertTrue(
            "Could not store a new install's guide",
            guidePrefs.edit().clear().putString("install", FirstPlayGuide.INSTALL_NEW).putBoolean("ended", false).commit(),
        )
        assertTrue(guide.playTipDue)
    }

    private fun installWithAnOpeningChord() = File(screen.install(), "autoPlay").writeText("o 1 1\no 2 2\nd 300\nf 1 1\nf 2 2\n")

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

    private fun bubble(text: Int) = By.text(screen.text(text)).hasAncestor(By.res("guide_bubble"))

    /** Over the store as it is; it follows the chosen pack, and leaving the store or the app only puts it off. */
    @Test fun theGuideFollowsTheChosenPackAndGoesOnWhereItWas() {
        openStoreByItsTab()
        screen.node(bubble(R.string.first_play_store_title))
        screen.node(By.res("store_summary"))
        assertBubbleBeside("store-guide-pick", "store_list")

        screen.node(By.text(STORE_TITLE)).click()
        screen.node(bubble(R.string.first_play_store_get))
        screen.node(By.res("store_detail"))
        assertFalse(screen.has(bubble(R.string.first_play_store_title)))
        assertBubbleBeside("store-guide-get", "store_action")

        screen.node(By.text(STORE_TITLE)).click()
        screen.node(bubble(R.string.first_play_store_title))
        screen.node(By.text(STORE_TITLE)).click()
        screen.node(bubble(R.string.first_play_store_get))
        screen.click(By.res("main_tab_library"))
        screen.node(bubble(R.string.first_play_store_open))
        screen.click(By.res("main_tab_store"))
        screen.node(bubble(R.string.first_play_store_get))

        screen.close()
        mainOpen = false
        openStoreByItsTab()
        screen.node(bubble(R.string.first_play_store_title))
        assertTrue(guide.running)
    }

    @Test fun theButtonUnderTheEmptyListLeadsToTheSameGuide() {
        openStoreFromTheEmptyList()
        screen.node(bubble(R.string.first_play_store_title))
        screen.node(By.text(STORE_TITLE)).click()
        screen.node(bubble(R.string.first_play_store_get))
    }

    /** Closing ends the whole guide, so the play screen's tip will not show either. */
    @Test fun closingTheGuideEndsItSoThePlayTipDoesNotShow() {
        openStoreFromTheEmptyList()
        screen.node(bubble(R.string.first_play_store_title))
        screen.click(By.res("guide_close"))
        assertGuideEndedInTheStore()
        screen.node(By.text(STORE_TITLE)).click()
        screen.node(screen.storeDownloadButton())
        assertFalse("the guide came back for the chosen pack", screen.within(1000) { screen.has(By.res("guide_bubble")) })
        screen.close()
        mainOpen = false
        openStoreByItsTab()
        assertFalse("a closed guide came back after a restart", screen.within(1000) { screen.has(By.res("guide_bubble")) })
    }

    /** Back takes the guide away first and stays in the store. */
    @Test fun backEndsTheGuideAndStaysInTheStore() {
        openStoreFromTheEmptyList()
        screen.node(bubble(R.string.first_play_store_title))
        screen.device.pressBack()
        assertGuideEndedInTheStore()
        screen.device.pressBack()
        screen.node(By.res("main_get_packs"))
    }

    private fun assertGuideEndedInTheStore() {
        screen.await("the guide stayed") { !screen.has(By.res("guide_bubble")) }
        screen.node(By.res("store_summary"))
        assertFalse("the guide still runs", guide.running)
        assertFalse("the play tip is still owed", guide.playTipDue)
        assertFalse("closing counted as a direct press", guide.directPressCounted)
    }

    /** A system window over the store, such as the notification question, never has the guide showing behind it. */
    @Test fun theGuideStepsAsideForASystemWindow() {
        openStoreFromTheEmptyList()
        screen.node(bubble(R.string.first_play_store_title))
        val main = screen.resumed()
        val density = main.resources.displayMetrics.density
        val inBubble = screen.node(By.res("guide_bubble")).visibleBounds.let { Point(it.left + (6 * density).toInt(), it.centerY()) }
        val shown = pixel(inBubble)
        screen.onMain { android.app.AlertDialog.Builder(main).setMessage("window").create().also { window = it }.show() }
        try {
            screen.await("the window did not take the focus") { screen.onMain { !main.hasWindowFocus() } }
            screen.await("the guide shows behind the window") { pixel(inBubble) != shown }
            screen.capture("store-guide-behind-window")
        } finally {
            screen.onMain { window?.dismiss() }
        }
        screen.node(bubble(R.string.first_play_store_title))
    }

    private var window: android.app.Dialog? = null

    private fun pixel(at: Point): Int = screen.instrumentation.uiAutomation.takeScreenshot().let { shot ->
        shot.getPixel(at.x, at.y).also { shot.recycle() }
    }

    /** The download is not covered while it runs; then the play button opens that pack, and the first-pad tip follows. */
    @Test fun theGuideLeadsThroughTheDownloadToTheFirstPad() {
        network.downloadRelease = CountDownLatch(1)
        openStoreFromTheEmptyList()
        screen.node(By.text(STORE_TITLE)).click()
        screen.node(bubble(R.string.first_play_store_get))
        screen.clickWhenStationary(screen.storeDownloadButton())
        assertTrue(network.downloadStarted.await(10, TimeUnit.SECONDS))
        screen.await("the guide covers the running download") { !screen.has(By.res("guide_bubble")) }
        screen.capture("store-guide-downloading")
        network.downloadRelease!!.countDown()
        screen.node(bubble(R.string.first_play_store_play))
        assertBubbleBeside("store-guide-play", "store_action")
        screen.clickDescription(R.string.unipack_play)
        screen.awaitActivity(PlayActivity::class.java)
        val opened = (screen.resumed() as PlayActivity).intent.getStringExtra("path")
        assertEquals(File(screen.workspace, FeatureScreen.STORE_ID).path, opened)
        screen.await("the first-pad tip did not follow") { FIRST_PAD.any { screen.has(bubble(it)) } }
        screen.capture("store-guide-first-pad")

        val target = screen.onMain { screen.vm().firstPlayTip.target }!!
        val pad = screen.padBounds()[target.x * 8 + target.y]
        assertFalse("the bubble covers its pad", Rect.intersects(pad, screen.node(By.res("guide_bubble")).visibleBounds))
        screen.tapPad(target.x * 8 + target.y)
        screen.await("the tip stayed after its pad was pressed") { !screen.has(By.res("guide_bubble")) }
        assertTrue("the press was not counted", guide.directPressCounted)
    }

    /** Back on the first-pad tip ends the tip and stays on the pads. */
    @Test fun backEndsTheFirstPadTip() {
        installWithAnOpeningChord()
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE)).click()
        screen.clickDescription(R.string.unipack_play)
        screen.awaitActivity(PlayActivity::class.java)
        screen.await("the first-pad tip did not show") { FIRST_PAD.any { screen.has(bubble(it)) } }
        screen.device.pressBack()
        screen.await("the tip stayed") { !screen.has(By.res("guide_bubble")) }
        assertFalse(guide.running)
        assertFalse("back opened the menu as well", screen.onMain { screen.vm().isOptionWindowVisible })
        assertTrue(screen.resumed() is PlayActivity)
    }

    /** The bubble is whole on the screen, its close button is 48 dp, and it does not lie over what it points at. */
    private fun assertBubbleBeside(case: String, target: String) {
        SystemClock.sleep(400) // The scrim and the panel fade in.
        screen.capture(case)
        val bubble = screen.node(By.res("guide_bubble")).visibleBounds
        val close = screen.node(By.res("guide_close")).visibleBounds
        val pointed = screen.node(By.res(target)).visibleBounds
        val density = screen.onMain { screen.resumed().resources.displayMetrics.density }
        println("guide_bubble $case bubble=$bubble close=$close target=$pointed density=$density")
        assertTrue("$case: the close button is cut to $close", close.width() >= 48 * density - 1 && close.height() >= 48 * density - 1)
        assertTrue("$case: the close button $close is outside the bubble $bubble", bubble.contains(close))
        assertFalse("$case: the bubble $bubble covers $target $pointed", Rect.intersects(bubble, pointed))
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
        screen.node(openFile)
        assertFalse("the guide points at a list that failed", screen.has(By.res("guide_bubble")))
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

    /** With packs the store has nothing to lead to (also after a file import); the play screen's part is still owed. */
    @Test fun theStoreBesideExistingPacksIsNotGuided() {
        screen.install()
        screen.launch(MainActivity::class.java)
        screen.clickDescription(R.string.store)
        screen.node(By.desc(screen.text(R.string.STP_downloadedCount)))
        assertFalse("the guide showed beside existing packs", screen.within(1000) { screen.has(By.res("guide_bubble")) })
        assertTrue(guide.playTipDue)
    }

    @Test fun theStoreTabFromTheSettingsIsGuidedToo() {
        screen.launch(MainActivity::class.java)
        screen.clickDescription(R.string.setting)
        screen.await("the guide stayed over the settings") { !screen.has(By.res("guide_bubble")) }
        screen.clickDescription(R.string.store)
        screen.node(bubble(R.string.first_play_store_title))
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
        assertFalse("the guide covers the running download", screen.within(1000) { screen.has(By.res("guide_bubble")) })
        assertTrue(guide.playTipDue)
        screen.capture("store-guide-library-during-download")
        network.downloadRelease!!.countDown()
        screen.node(By.text(FeatureScreen.TITLE)).click()
        screen.clickDescription(R.string.unipack_play)
        screen.awaitActivity(PlayActivity::class.java)
        screen.await("the guide did not continue after the library download") { FIRST_PAD.any { screen.has(bubble(it)) } }
        screen.capture("store-guide-library-play-tip")
    }

    /** The bubble at the phone sizes and a tablet's, in short and long languages and with large text. */
    @Test fun guideAtTheRequiredSizes() {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        val oldRotation = screen.device.executeShellCommand("settings get system accelerometer_rotation").trim()
        try {
            screen.device.executeShellCommand("settings put system accelerometer_rotation 1")
            for ((name, dimensions, density) in SIZES) {
                DisplaySettings.withPhoneDisplay(screen.device, dimensions, density) {
                    for ((language, scale) in listOf("ko" to 1f, "de" to 1f, "ko" to 2f, "de" to 2f)) {
                        screen.close()
                        mainOpen = false
                        AppLanguage.set(language)
                        screen.device.executeShellCommand("settings put system font_scale $scale")
                        openStoreFromTheEmptyList()
                        screen.node(bubble(R.string.first_play_store_title))
                        assertBubbleBeside("store-guide-$name-$language-$scale-pick", "store_list")
                        screen.node(By.text(STORE_TITLE)).click()
                        screen.node(bubble(R.string.first_play_store_get))
                        assertBubbleBeside("store-guide-$name-$language-$scale-get", "store_action")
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
     * A failed list on a small phone keeps both of its actions reachable, also at the largest text size
     * and with the guide still owed, each at least 48 dp, named for screen readers and working.
     * The larger phone keeps them one above the other.
     */
    @Test fun failedListKeepsBothActionsReachableAtTheRequiredSizes() {
        val oldLanguage = AppLanguage.get()
        val oldScale = screen.device.executeShellCommand("settings get system font_scale").trim()
        val oldRotation = screen.device.executeShellCommand("settings get system accelerometer_rotation").trim()
        try {
            screen.device.executeShellCommand("settings put system accelerometer_rotation 1")
            if (screen.context.resources.configuration.smallestScreenWidthDp >= 600) {
                checkFailedList("tablet", "ko", 1f, stacked = true)
                return
            }
            DisplaySettings.withPhoneDisplay(screen.device, 1080 to 2400, 420) {
                checkFailedList("914x411", "ko", 1f, stacked = true)
            }
            DisplaySettings.withPhoneDisplay(screen.device, 720 to 1280, 320) {
                for (scale in listOf(1f, 2f)) for (language in listOf("ko", "en")) {
                    checkFailedList("640x360", language, scale, stacked = false)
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

    private fun checkFailedList(size: String, language: String, scale: Float, stacked: Boolean) {
        val case = "$size-$language-$scale"
        screen.close()
        mainOpen = false
        AppLanguage.set(language)
        screen.device.executeShellCommand("settings put system font_scale $scale")
        assertTrue(guidePrefs.edit().putBoolean("ended", false).putBoolean("play_tip_shown", false).commit())
        network.catalog.silent = true
        screen.launch(MainActivity::class.java)
        mainOpen = true
        val storeButton = By.res("main_get_packs")
        repeat(5) {
            if (!screen.has(storeButton)) screen.device.findObjects(By.pkg(screen.context.packageName).scrollable(true))
                .maxByOrNull { it.visibleBounds.centerX() }?.scroll(Direction.DOWN, 0.8f)
        }
        screen.click(storeButton)
        assertTrue("$case: the list failure never showed", screen.within(LIST_FAILURE_MS) { screen.has(By.res("store_unreachable")) })
        val panel = screen.node(By.res("store_summary")).visibleBounds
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

    private fun openStoreByItsTab() {
        if (!mainOpen) screen.launch(MainActivity::class.java).also { mainOpen = true }
        screen.click(By.res("main_tab_store"))
        screen.node(By.text(STORE_TITLE))
    }

    private fun openStoreFromTheEmptyList() {
        enterStoreFromTheEmptyList()
        screen.node(By.text(STORE_TITLE))
    }

    private fun enterStoreFromTheEmptyList() {
        if (!mainOpen) screen.launch(MainActivity::class.java).also { mainOpen = true }
        val storeButton = By.res("main_get_packs")
        repeat(5) {
            if (!screen.has(storeButton)) screen.device.findObjects(By.pkg(screen.context.packageName).scrollable(true))
                .maxByOrNull { it.visibleBounds.centerX() }?.scroll(Direction.DOWN, 0.8f)
        }
        screen.click(storeButton)
    }

    private companion object {
        const val GUIDE_PREFS = "first_play_guide"
        val FIRST_PAD = listOf(R.string.first_play_coach_title_ring, R.string.first_play_coach_title_any)
        val SIZES = listOf(
            Triple("914x411", 1080 to 2400, 420), Triple("640x360", 720 to 1280, 320), Triple("1280x800", 1600 to 2560, 320),
        )
        const val STORE_TITLE = "Offline Store Fixture"
        // The Store gives its list 10 s before saying it failed.
        const val LIST_FAILURE_MS = 20000L
        val PICKER: Pattern = Pattern.compile(".*documentsui")
    }
}
