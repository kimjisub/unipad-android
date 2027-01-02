package com.kimjisub.launchpad

import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.kimjisub.launchpad.unipack.runner.PackPreviewController
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.adapter.UniPackItem
import com.kimjisub.launchpad.audio.PreviewPlatform
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel
import com.kimjisub.launchpad.db.AppDatabase
import com.kimjisub.launchpad.db.ent.Unipack
import com.kimjisub.launchpad.manager.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MainActivity Tests
 * Tests for main screen functionality (action buttons, sorting, deletion, store navigation)
 *
 * The main screen is Compose: the old FAB menu (floatingMenu, store, setting, loadUniPack) was
 * replaced by the sort bar's Store / Import icons, the total panel's Settings icon and the guide
 * chips under the list. Elements are found by content description or text, not view id.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTest : BaseUITest() {

    private val prefs by lazy { PreferenceManager(context) }

    companion object {
        /** A saved row for a pack that is not the one being deleted. */
        private const val OTHER_PACK_ID = "zz_ui_test_other_pack"
    }

    /** Former FAB menu: every entry it offered is now a button on the main screen. */
    @Test
    fun testMainNavigationButtonsAndSettingsReturn() {
        launchToMainScreen()
        takeScreenshot("fab_menu_before")

        assertNotNull("Store button not found", device.findObject(By.desc(str(R.string.store))))
        assertNotNull("Import UniPack button not found", device.findObject(By.desc(str(R.string.import_unipack))))
        assertNotNull("Settings button not found", device.findObject(By.desc(str(R.string.setting))))

        device.findObject(By.desc(str(R.string.setting))).click()
        assertTrue(
            "Settings button did not open settings",
            device.wait(Until.hasObject(By.text(str(R.string.settings_storage))), 5000L)
        )
        takeScreenshot("fab_menu_opened")

        device.pressBack()
        assertTrue("Could not return to the main screen", waitForMainScreen())
        takeScreenshot("fab_menu_closed")
    }

    @Test
    fun testMainScreenSorting() {
        val originalMethod = prefs.sortMethod
        val originalOrder = prefs.sortOrder
        try {
            launchToMainScreen()
            takeScreenshot("sorting_main_screen")

            val titles = listOf(
                str(R.string.sort_title),
                str(R.string.sort_producer),
                str(R.string.sort_download_date),
            )

            for ((index, title) in titles.withIndex()) {
                chooseSort(title)
                assertTrue(
                    "Sort method did not change to '$title'",
                    waitUntil { prefs.sortMethod == index }
                )
                assertEquals("The menu does not mark '$title' as chosen", title, chosenSortName(titles))
                device.pressBack()
                takeScreenshot("sort_by_$index")
            }

            // Choosing the sort in use again turns its direction around, and closes the menu.
            val orderBefore = prefs.sortOrder
            chooseSort(titles.last())
            assertTrue("Sort order did not toggle", waitUntil { prefs.sortOrder != orderBefore })
            assertTrue("Sort menu stayed open", waitUntil { titles.none { device.hasObject(By.text(it)) } })
            takeScreenshot("sort_order_changed")

            chooseSort(titles.last())
            assertTrue("Sort order did not toggle back", waitUntil { prefs.sortOrder == orderBefore })
            assertEquals("Turning the direction changed the sort", titles.size - 1, prefs.sortMethod)
            takeScreenshot("sort_order_restored")

            assertTrue("Main screen lost after sorting", waitForMainScreen(3000L))
            takeScreenshot("sorting_test_end")
        } finally {
            prefs.restore(PreferenceManager::sortMethod, originalMethod)
            prefs.restore(PreferenceManager::sortOrder, originalOrder)
        }
    }

    /**
     * Choosing UniPad's language in the system settings (Android 13+) changes the sort bar and its
     * list right away, while the main screen's view model survives the change, and after a relaunch.
     * Below Android 13 there is no per-app language; the sort bar shows the device language.
     */
    @Test
    fun testSortNamesFollowAppLanguageChange() {
        val originalMethod = prefs.sortMethod
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                prefs.sortMethod = 2
                launchToMainScreen()
                val titles = listOf(R.string.sort_title, R.string.sort_producer, R.string.sort_download_date).map(::str)
                assertEquals("Sort menu does not choose the download date", titles[2], chosenSortName(titles))
                device.pressBack()
            } finally {
                prefs.restore(PreferenceManager::sortMethod, originalMethod)
            }
            return
        }
        val sortRes = listOf(R.string.sort_title, R.string.sort_producer, R.string.sort_download_date)
        val english = sortRes.map { strIn(Locale.ENGLISH, it) }
        val korean = sortRes.map { strIn(Locale.KOREAN, it) }
        val originalLocales = AppLanguage.get()
        try {
            AppLanguage.set("en")
            prefs.sortMethod = 2
            launchToMainScreen()
            assertEquals("Sort menu does not choose '${english[2]}'", english[2], chosenSortName(english))
            device.pressBack()

            AppLanguage.set("ko")
            assertTrue(
                "Sort button is not named in Korean after switching",
                device.wait(Until.hasObject(By.desc(strIn(Locale.KOREAN, R.string.sort_order))), 10000L)
            )
            assertEquals("Sort list is not in Korean", korean[2], chosenSortName(korean))
            takeScreenshot("sort_names_korean_without_relaunch")
            device.pressBack()

            launchToMainActivity()
            assertTrue("Main screen did not appear", waitForMainScreen())
            assertEquals("Sort list is not Korean after a relaunch", korean[2], chosenSortName(korean))
            takeScreenshot("sort_names_korean_after_relaunch")
            device.pressBack()
        } finally {
            AppLanguage.set(originalLocales)
            prefs.restore(PreferenceManager::sortMethod, originalMethod)
        }
    }

    private fun strIn(locale: Locale, resId: Int): String {
        val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return context.createConfigurationContext(configuration).getString(resId)
    }

    @Test
    fun testUnipackDeletion() {
        seedHistory(TestUniPack.FOLDER_NAME)
        seedHistory(OTHER_PACK_ID)
        try {
            launchToMainScreen()
            takeScreenshot("before_unipack_deletion")

            confirmDeleteOfTestPack(accept = true)
            takeScreenshot("after_deletion_confirm")

            assertTrue("Test pack folder was not deleted", waitUntil(10000L) { !TestUniPack.exists(context) })
            assertTrue(
                "Deleted pack is still listed",
                device.wait(Until.gone(By.textContains(TestUniPack.TITLE)), 10000L)
            )
            assertTrue("Saved row of the deleted pack remains", waitUntil(5000L) { history(TestUniPack.FOLDER_NAME) == null })
            assertEquals("Another pack's history changed", 1L to true, history(OTHER_PACK_ID))
            assertTrue("Main screen lost after deletion", waitForMainScreen(5000L))
            takeScreenshot("after_unipack_deletion")

            // Reinstall under the same folder name: the list reload recreates the row without the old history.
            TestUniPack.install(context)
            launchToMainScreen()
            findTestPackRow()
            assertTrue("Reinstalled pack has no row", waitUntil(5000L) { history(TestUniPack.FOLDER_NAME) != null })
            assertEquals("Reinstalled pack kept the old history", 0L to false, history(TestUniPack.FOLDER_NAME))
            takeScreenshot("after_unipack_reinstall")
        } finally {
            unipackDao.delete(OTHER_PACK_ID)
            unipackDao.delete(TestUniPack.FOLDER_NAME)
        }
    }

    @Test
    fun testUnipackDeletionCancel() {
        seedHistory(TestUniPack.FOLDER_NAME)
        try {
            launchToMainScreen()

            confirmDeleteOfTestPack(accept = false)
            takeScreenshot("after_deletion_cancel")

            assertTrue(
                "Delete dialog stayed open after cancel",
                device.wait(Until.gone(By.text(deleteTitle())), 5000L)
            )
            assertTrue("Cancel deleted the pack files", TestUniPack.exists(context))
            assertEquals("Cancel changed the pack's history", 1L to true, history(TestUniPack.FOLDER_NAME))
            findTestPackRow()
        } finally {
            unipackDao.delete(TestUniPack.FOLDER_NAME)
        }
    }

    /** A folder the app cannot empty: the error is shown, the history stays, and Try again deletes the same pack. */
    @Test
    fun testUnipackDeletionFailureKeepsHistory() {
        val unreachable = UnreachableFolder(File(TestUniPack.folder(context), "sounds"))
        try {
            assertTrue("Failure fixture must nest a folder beyond the path limit", unreachable.create())
            seedHistory(TestUniPack.FOLDER_NAME)
            launchToMainScreen()

            confirmDeleteOfTestPack(accept = true)

            assertTrue(
                "Delete failure was not reported",
                device.wait(Until.hasObject(By.text(str(R.string.deleteFailed))), 10000L)
            )
            takeScreenshot("after_deletion_failure")
            assertTrue("Pack files are gone", TestUniPack.folder(context).exists())
            assertEquals("History was dropped although the files remain", 1L to true, history(TestUniPack.FOLDER_NAME))
            assertTrue("Failure fixture left folders behind", unreachable.remove())

            device.findObject(By.text(str(R.string.update_retry))).click()
            assertTrue(
                "Delete failure stayed open after Try again",
                device.wait(Until.gone(By.text(str(R.string.deleteFailed))), 5000L)
            )
            assertTrue("Try again did not delete the pack", waitUntil(10000L) { !TestUniPack.exists(context) })
            assertTrue("Try again left the pack's history", waitUntil(5000L) { history(TestUniPack.FOLDER_NAME) == null })
            takeScreenshot("after_deletion_retry")
        } finally {
            unreachable.remove()
            unipackDao.delete(TestUniPack.FOLDER_NAME)
        }
    }

    /** A deletion failure run stopped before its cleanup must not break the next test's pack. */
    @Test
    fun testTestPackInstallClearsLeftoverDeletionFixture() {
        val sounds = File(TestUniPack.folder(context), "sounds")
        for (stranded in listOf(false, true)) {
            val unreachable = UnreachableFolder(sounds)
            try {
                assertTrue("Failure fixture must nest a folder beyond the path limit", unreachable.create())
                if (stranded) assertTrue("Fixture could not be moved under its spare folder", unreachable.strandUnderSpare())
                assertFalse("Fixture must survive a delete by path", TestUniPack.folder(context).deleteRecursively())

                TestUniPack.install(context)

                assertEquals(
                    "Test pack install left part of the fixture (stranded=$stranded)",
                    listOf("silence.wav"),
                    sounds.list()?.sorted()
                )
            } finally {
                unreachable.remove()
            }
        }
    }

    private val unipackDao by lazy { AppDatabase.getInstance(context).unipackDAO() }

    /**
     * One play and a bookmark, the history a reinstall must not bring back. A test that seeds it
     * deletes the row again: the files are reinstalled for every test but the row is not, and a
     * bookmark left on the test pack changes how the next test's pack list reads it.
     */
    private fun seedHistory(id: String) {
        unipackDao.delete(id)
        unipackDao.insert(Unipack.create(id))
        unipackDao.addOpenCount(id)
        unipackDao.toggleBookmark(id)
    }

    /** (openCount, bookmark) of the saved row, or null when there is none. */
    private fun history(id: String): Pair<Long, Boolean>? =
        AppDatabase.getInstance(context).openHelper.readableDatabase
            .query("SELECT openCount, bookmark FROM Unipack WHERE id=?", arrayOf(id)).use {
                if (it.moveToFirst()) it.getLong(0) to (it.getInt(1) == 1) else null
            }

    private fun confirmDeleteOfTestPack(accept: Boolean) {
        selectTestPack()
        deleteSelectedPack()
        assertTrue(
            "Delete confirmation dialog did not appear",
            device.wait(Until.hasObject(By.text(deleteTitle())), 5000L)
        )
        takeScreenshot("delete_dialog")
        device.findObject(By.text(str(if (accept) R.string.delete else R.string.cancel))).click()
    }

    /** The delete confirmation's title, which names the test pack. */
    private fun deleteTitle(): String = str(R.string.pack_files_deleted)

    @Test
    fun testStoreActivityNavigation() {
        launchToMainScreen()
        takeScreenshot("before_store_navigation")

        device.findObject(By.desc(str(R.string.store))).click()
        assertTrue("Did not transition to the store screen", waitForStoreScreen())
        assertTrue("The store tab is not the chosen one", waitForTab("store"))
        takeScreenshot("store_activity")

        // Back leads from the store tab to the library tab beside the same rail.
        device.pressBack()
        assertTrue("Could not return to the library", waitForTab("library"))
        takeScreenshot("back_from_store")
    }

    /** A long press on the chosen row's preview control shows its name, as the rail buttons do. */
    @Test
    fun testPreviewControlShowsItsNameOnLongPress() {
        launchToMainScreen()
        selectTestPack()
        val control = device.wait(Until.findObject(By.res("main_preview_button")), 5000L)
        assertNotNull("The chosen row has no preview control", control)
        val name = By.text(str(R.string.preview_name))
        assertFalse("The name shows before the long press", device.hasObject(name))
        // The name stays up for a moment only, and the playing preview keeps the screen from settling,
        // so it is looked for at once while the finger is still down.
        whilePressing(control!!.visibleCenter) {
            val shown = withShortIdleWait(0L) { waitUntil(3000L) { device.hasObject(name) } }
            if (shown) takeScreenshot("preview_name_on_long_press")
            assertTrue("A long press did not show the control's name", shown)
        }
    }

    /** A preview playing in the library ends when another tab opens, and stays ended on coming back. */
    @Test
    fun testPreviewStopsWhenAnotherTabOpens() {
        launchToMainScreen()
        selectTestPack()
        startPreview()

        device.findObject(By.desc(str(R.string.store))).click()
        assertTrue("Did not transition to the store tab", waitForStoreScreen())
        assertTrue("The preview kept playing in the store tab", waitForPreview(PackPreviewController.State.STOPPED))

        device.pressBack()
        assertTrue("Could not return to the library", waitForTab("library"))
        SystemClock.sleep(1000)
        assertEquals("The preview started again on coming back", PackPreviewController.State.STOPPED, previewState())
    }

    /** Another app's sound pauses for a preview and comes back when it ends, by its control or by itself. */
    @Test
    fun testAnotherAppsSoundComesBackAfterAPreview() = withAnotherPlayer { heard ->
        launchToMainScreen()
        selectTestPack()
        startPreview()
        assertTrue("The other sound did not pause: $heard", waitUntil { heard.lastOrNull() == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT })
        device.findObject(By.res("main_preview_button")).click()
        assertTrue("The other sound did not come back: $heard", waitUntil { heard.lastOrNull() == AudioManager.AUDIOFOCUS_GAIN })

        startPreview()
        assertTrue("The other sound did not pause again: $heard", waitUntil { heard.lastOrNull() == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT })
        // At most 30 seconds of auto play, after the pack is read.
        assertTrue("The preview did not end by itself", waitForPreview(PackPreviewController.State.STOPPED, 45_000L))
        assertTrue("The other sound did not come back: $heard", waitUntil { heard.lastOrNull() == AudioManager.AUDIOFOCUS_GAIN })
    }

    /** A sound taken for a moment, as by a call, or for good, as by a music app, ends a running preview. */
    @Suppress("DEPRECATION")
    @Test
    fun testAnotherAppTakingTheSoundEndsAPreview() = withAnotherPlayer { heard ->
        launchToMainScreen()
        selectTestPack()
        val audioManager = context.getSystemService(AudioManager::class.java)
        for (gain in listOf(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioManager.AUDIOFOCUS_GAIN)) {
            startPreview()
            val taker = AudioManager.OnAudioFocusChangeListener { }
            try {
                assertEquals(
                    AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                    audioManager.requestAudioFocus(taker, AudioManager.STREAM_MUSIC, gain)
                )
                assertTrue("The preview went on after gain $gain", waitForPreview(PackPreviewController.State.STOPPED, 3000L))
                if (gain == AudioManager.AUDIOFOCUS_GAIN) {
                    assertTrue("The first sound was not stopped: $heard", waitUntil { heard.lastOrNull() == AudioManager.AUDIOFOCUS_LOSS })
                }
            } finally {
                audioManager.abandonAudioFocus(taker)
            }
            val expected = if (gain == AudioManager.AUDIOFOCUS_GAIN) afterLossForGood else listOf(AudioManager.AUDIOFOCUS_GAIN)
            assertTrue("After gain $gain the other sound was told $heard", waitUntil { heard.takeLast(expected.size) == expected })
        }
    }

    /** What the preview does when headphones are pulled out: the other sound is stopped, not let back in. */
    @Test
    fun testAnotherAppsSoundStaysOutWhenThePreviewGivesItBackForGood() = withAnotherPlayer { heard ->
        launchToMainScreen()
        val platform = PreviewPlatform(context)
        assertTrue("The preview did not get the sound", platform.requestFocus {})
        assertTrue("The other sound did not pause: $heard", waitUntil { heard.lastOrNull() == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT })
        platform.abandonFocusForGood()
        assertTrue("The other sound was not stopped: $heard", waitUntil { AudioManager.AUDIOFOCUS_LOSS in heard })
        SystemClock.sleep(1000)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) + afterLossForGood, heard.toList())
    }

    /** Before Android 9 the system keeps a player it told to stop for good, and gives it the focus back later. */
    private val afterLossForGood =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) listOf(AudioManager.AUDIOFOCUS_LOSS)
        else listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_GAIN)

    /** Play pressed during a preview: the other sound is not let back in between, and stays stopped. */
    @Test
    fun testAnotherAppsSoundStaysOutWhenPlayFollowsAPreview() = withAnotherPlayer { heard ->
        launchToMainScreen()
        selectTestPack()
        startPreview()
        openTestPackInPlay()
        assertTrue("The play screen did not take the sound: $heard", waitUntil { heard.lastOrNull() == AudioManager.AUDIOFOCUS_LOSS })
        SystemClock.sleep(1000)
        assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS), heard.toList())
        quitPlayToMain()
    }

    /** Play pressed during a preview, but no play screen opens: leaving the app lets the other sound back in. */
    @Test
    fun testAnotherAppsSoundComesBackWhenThePlayScreenNeverOpens() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val swallowed = instrumentation.addMonitor(PlayActivity::class.java.name, null, true)
        try {
            withAnotherPlayer { heard ->
                launchToMainScreen()
                selectTestPack()
                startPreview()
                pressTestPackPlayFlag()
                assertTrue("Play was not pressed", waitUntil { swallowed.hits == 1 })
                assertTrue("The preview went on", waitForPreview(PackPreviewController.State.STOPPED))
                SystemClock.sleep(500)
                assertEquals(listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT), heard.toList())
                device.pressHome()
                assertTrue("The other sound did not come back: $heard", waitUntil(10_000L) { heard.lastOrNull() == AudioManager.AUDIOFOCUS_GAIN })
            }
        } finally {
            instrumentation.removeMonitor(swallowed)
        }
    }

    private fun startPreview() {
        val control = device.wait(Until.findObject(By.res("main_preview_button")), 5000L)
        assertNotNull("The chosen row has no preview control", control)
        if (previewState() != PackPreviewController.State.PLAYING) control!!.click()
        assertTrue("The preview did not start", waitForPreview(PackPreviewController.State.PLAYING))
    }

    /**
     * Runs [block] while a listener of its own holds the sound as a music app does, with the focus changes
     * it is told. The stream-type request exists on every supported version.
     */
    @Suppress("DEPRECATION")
    private fun withAnotherPlayer(block: (heard: List<Int>) -> Unit) {
        val audioManager = context.getSystemService(AudioManager::class.java)
        val heard = CopyOnWriteArrayList<Int>()
        val listener = AudioManager.OnAudioFocusChangeListener { heard += it }
        assertEquals(
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            audioManager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        )
        try {
            block(heard)
        } finally {
            audioManager.abandonAudioFocus(listener)
        }
    }

    private fun previewState(): PackPreviewController.State? {
        var state: PackPreviewController.State? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            state = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().singleOrNull()?.previewState
        }
        return state
    }

    private fun waitForPreview(state: PackPreviewController.State, timeoutMillis: Long = 10_000L): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() < deadline) {
            if (previewState() == state) return true
            SystemClock.sleep(100)
        }
        return false
    }

    /** Coming back from the store or settings tab reads the pack list once. */
    @Test
    fun testReturningToMainReadsThePackListOnce() {
        launchToMainScreen()
        val start = settledListRefreshes()

        device.findObject(By.desc(str(R.string.store))).click()
        assertTrue("Did not transition to the store screen", waitForStoreScreen())
        device.pressBack()
        assertTrue("Could not return to the library", waitForTab("library"))
        val afterStore = settledListRefreshes()
        assertEquals("returning from the store must re-read the list once", start + 1, afterStore)

        openSettings()
        device.pressBack()
        assertTrue("Could not return to the library", waitForTab("library"))
        assertEquals("returning from settings must re-read the list once", afterStore + 1, settledListRefreshes())
    }

    /** Opening Main and recreating it (rotation, language or dark mode) read the pack list once each. */
    @Test
    fun testLaunchAndRecreateReadThePackListOnce() {
        launchToMainScreen()
        assertEquals("opening the main screen must read the list once", 1, settledListRefreshes())

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().single().recreate()
        }
        assertTrue("Could not return to the main screen", waitForMainScreen())
        assertEquals("a recreated main screen must read the list once", 1, settledListRefreshes())
    }

    /** An old scan may finish during deletion; queued scans must still wait for the files to be gone. */
    @Test
    fun testRefreshWaitsForDeletionEvenWhenAnEarlierReadFinishes() {
        val scanStarted = CountDownLatch(1)
        val allowScan = CountDownLatch(1)
        val deleteStarted = CountDownLatch(1)
        val allowDelete = CountDownLatch(1)
        val firstComparison = AtomicBoolean(true)
        val secondFolder = File(TestUniPack.folder(context).parentFile, OTHER_PACK_ID)
        try {
            assertTrue("Could not create a second sortable pack", TestUniPack.folder(context).copyRecursively(secondFolder))
            launchToMainScreen()
            val start = settledListRefreshes()
            lateinit var main: MainActivity
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                main = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().single()
                @Suppress("UNCHECKED_CAST")
                val items = MainActivity::class.java.getDeclaredField("unipackList")
                    .apply { isAccessible = true }.get(main) as List<UniPackItem>
                val item = items.single { it.unipack.id == TestUniPack.FOLDER_NAME }
                val pack = item.unipack
                // Hold only the real deletion's file step; WorkspaceManager still removes its saved row.
                val heldPack = object : UniPack() {
                    override val id = pack.id
                    override fun lastModified() = pack.lastModified()
                    override fun loadInfo() = this
                    override fun loadDetail() = this
                    override fun checkFile() = pack.checkFile()
                    override fun getPathString() = pack.getPathString()
                    override fun getByteSize() = pack.getByteSize()
                    override fun delete(): Boolean {
                        deleteStarted.countDown()
                        check(allowDelete.await(15, TimeUnit.SECONDS)) { "Deletion gate was not released" }
                        return pack.delete()
                    }
                }
                @Suppress("UNCHECKED_CAST")
                val sort = delegate(main, "currentSort") as MutableState<Pair<MainTotalPanelViewModel.SortMethod, Boolean>?>
                val original = sort.value!!
                sort.value = original.first.copy(comparator = Comparator { a, b ->
                    if (firstComparison.compareAndSet(true, false)) {
                        scanStarted.countDown()
                        check(allowScan.await(15, TimeUnit.SECONDS)) { "List scan gate was not released" }
                    }
                    original.first.comparator.compare(a, b)
                }) to original.second
                requestRefresh(main)
                @Suppress("UNCHECKED_CAST")
                val target = delegate(main, "deleteTargetItem") as MutableState<UniPackItem?>
                target.value = item.copy(unipack = heldPack)
            }
            assertTrue("List scan never reached sorting", scanStarted.await(5, TimeUnit.SECONDS))
            assertTrue("Delete confirmation did not open", device.wait(Until.hasObject(By.text(str(R.string.delete))), 5000L))
            device.findObject(By.text(str(R.string.delete))).click()
            assertTrue("Deletion never started", deleteStarted.await(5, TimeUnit.SECONDS))
            InstrumentationRegistry.getInstrumentation().runOnMainSync { requestRefresh(main) }
            allowScan.countDown()
            assertEquals("a queued read must wait while files are being deleted", start + 1, settledListRefreshes())
            assertTrue("Pack files must remain behind the deletion gate", TestUniPack.exists(context))
            allowDelete.countDown()
            assertTrue("Pack files were not deleted", waitUntil(10000L) { !TestUniPack.exists(context) })
            assertEquals("all queued reads must coalesce into one after deletion", start + 2, settledListRefreshes())
            assertEquals("Deleted pack history remains", null, history(TestUniPack.FOLDER_NAME))
        } finally {
            allowScan.countDown()
            allowDelete.countDown()
            secondFolder.deleteRecursively()
            unipackDao.delete(OTHER_PACK_ID)
        }
    }

    private fun requestRefresh(main: MainActivity) {
        MainActivity::class.java.getDeclaredMethod("update", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(main, false)
    }

    /** Completed list reads of the resumed main screen, once no read is running or starts for a while. */
    private fun settledListRefreshes(): Int {
        val deadline = SystemClock.uptimeMillis() + 15_000
        var last = -1
        var stableSince = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() < deadline) {
            var count = -1
            var refreshing = true
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val main = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().singleOrNull() ?: return@runOnMainSync
                count = (delegate(main, "listReads") as MutableIntState).intValue
                refreshing = (delegate(main, "listRefreshing") as MutableState<*>).value as Boolean
            }
            if (count != last || refreshing) {
                last = count
                stableSince = SystemClock.uptimeMillis()
            } else if (SystemClock.uptimeMillis() - stableSince >= 2_000) {
                return count
            }
            SystemClock.sleep(100)
        }
        throw AssertionError("main screen list did not settle (last count $last)")
    }

    private fun delegate(main: MainActivity, property: String): Any =
        MainActivity::class.java.getDeclaredField("$property\$delegate").apply { isAccessible = true }.get(main)!!

    /** Open the rail's sort menu; it lists every sort choice. */
    private fun openSortMenu(titles: List<String>) {
        assertTrue("Sort button not found", clickFresh { device.findObject(By.desc(str(R.string.sort_order))) })
        assertTrue("Sort menu did not open", waitUntil(3000L) { titles.all { device.hasObject(By.text(it)) } })
    }

    private fun chooseSort(title: String) {
        openSortMenu(listOf(title))
        assertTrue("Sort choice '$title' could not be tapped", clickFresh { device.findObject(By.text(title)) })
    }

    /** Opens the sort menu and returns the name of the choice it marks as in use; the menu stays open. */
    private fun chosenSortName(titles: List<String>): String? {
        openSortMenu(titles)
        var chosen: String? = null
        waitUntil(3000L) {
            chosen = titles.firstOrNull { title ->
                // Compose gives a selected item that is not a tab to accessibility as checked.
                device.findObject(By.text(title))?.let { clickableAncestor(it).run { isSelected || isChecked } } == true
            }
            chosen != null
        }
        return chosen
    }
}
