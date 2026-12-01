package com.kimjisub.launchpad

import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.adapter.UniPackItem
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MainActivity Tests
 * Tests for main screen functionality (action buttons, sorting, deletion, store navigation)
 *
 * The main screen is Compose: the old FAB menu (floatingMenu, store, setting, loadUniPack) was
 * replaced by the Store, Import, Library info and Settings buttons in the side panel (or the bar
 * under the list with large text), and sorting by the sort button above the list.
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

        assertNotNull("Store button not found", device.findObject(mainAction(R.string.store)))
        assertNotNull("Import UniPack button not found", device.findObject(mainAction(R.string.main_import)))
        assertNotNull("Settings button not found", device.findObject(mainAction(R.string.setting)))

        clickMainAction(R.string.setting)
        assertTrue(
            "Settings button did not open settings",
            device.wait(Until.hasObject(By.text(str(R.string.settings_storage))), 5000L)
        )
        takeScreenshot("fab_menu_opened")

        device.pressBack()
        assertTrue("Could not return to the main screen", waitForMainScreen())
        takeScreenshot("fab_menu_closed")
    }

    /** Opened with a keyboard or D-pad, the screen gives some control focus; not the search, which opens its keyboard. */
    @Test
    fun openingWithAKeyboardDoesNotStartASearch() {
        launchToMainScreen()
        device.pressKeyCode(android.view.KeyEvent.KEYCODE_TAB)
        repeat(5) { round ->
            launchToMainScreen()
            findTestPackRow()
            device.waitForIdle()
            if (Build.VERSION.SDK_INT >= 34) ScreenReader.automation().clearCache()
            val focused = device.findObject(By.focused(true))
            if (focused?.className == "android.widget.EditText") takeScreenshot("search_focused_on_launch")
            assertNotNull("launch $round: nothing has keyboard focus", focused)
            assertFalse("launch $round: the search field has focus", focused!!.className == "android.widget.EditText")
        }
    }

    /** Letting go of the search must not hand keyboard focus straight back to it, or Back could never leave it. */
    @Test
    fun backLeavesTheSearchReachedWithAKeyboard() {
        launchToMainScreen()
        findTestPackRow()
        val search = By.clazz("android.widget.EditText").focused(true)
        var tabs = 0
        do {
            device.pressKeyCode(android.view.KeyEvent.KEYCODE_TAB)
        } while (!device.wait(Until.hasObject(search), 1000L) && ++tabs < 20)
        assertTrue("Tab does not reach the search", device.hasObject(search))
        // One Back for the on-screen keyboard where it opened, one for the search itself.
        repeat(2) {
            if (device.hasObject(search)) {
                device.pressBack()
                device.wait(Until.gone(search), 2000L)
            }
        }
        takeScreenshot("search_left_with_back")
        assertFalse("the search field keeps focus after Back", device.hasObject(search))
        assertTrue("Back left the main screen", waitForMainScreen())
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
                sortButton().click()
                val option = device.wait(Until.findObject(By.text(title).clickable(true)), 3000L)
                    ?: device.wait(Until.findObject(By.text(title)), 1000L)
                assertNotNull("Sort option '$title' not in the menu", option)
                option!!.click()
                assertTrue(
                    "Sort method did not change to '$title'",
                    waitUntil { prefs.sortMethod == index }
                )
                assertTrue("Sort menu did not close", device.wait(Until.gone(By.res("main_sort_order")), 3000L))
                assertTrue("Sort button does not say '$title'", waitUntil { sortButton().contentDescription.contains(title) })
                takeScreenshot("sort_by_$index")
            }

            // The menu's last item reverses the order and closes the menu.
            val orderBefore = prefs.sortOrder
            toggleSortOrder()
            assertTrue("Sort order did not toggle", waitUntil { prefs.sortOrder != orderBefore })
            takeScreenshot("sort_order_changed")

            toggleSortOrder()
            assertTrue("Sort order did not toggle back", waitUntil { prefs.sortOrder == orderBefore })
            takeScreenshot("sort_order_restored")

            assertTrue("Main screen lost after sorting", waitForMainScreen(3000L))
            takeScreenshot("sorting_test_end")
        } finally {
            prefs.sortMethod = originalMethod
            prefs.sortOrder = originalOrder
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
                assertTrue(
                    "Sort button does not say '${str(R.string.sort_download_date)}'",
                    waitUntil(5000L) { sortButton().contentDescription.contains(str(R.string.sort_download_date)) }
                )
            } finally {
                prefs.sortMethod = originalMethod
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
            assertTrue("Sort button does not say '${english[2]}'", sortButtonSays(english[2], 5000L))

            AppLanguage.set("ko")
            assertTrue("Sort button still says '${english[2]}' after switching to Korean", sortButtonSays(korean[2], 10000L))
            sortButton().click()
            assertTrue(
                "Sort list is not in Korean",
                waitUntil(3000L) { korean.all { device.hasObject(By.text(it)) } }
            )
            takeScreenshot("sort_names_korean_without_relaunch")
            device.pressBack()

            launchToMainActivity()
            assertTrue("Sort button is not Korean after a relaunch", sortButtonSays(korean[2], 10000L))
            takeScreenshot("sort_names_korean_after_relaunch")
        } finally {
            AppLanguage.set(originalLocales)
            prefs.sortMethod = originalMethod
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
                device.wait(Until.gone(By.text(str(R.string.doYouWantToDeleteUniPack))), 5000L)
            )
            assertTrue("Cancel deleted the pack files", TestUniPack.exists(context))
            assertEquals("Cancel changed the pack's history", 1L to true, history(TestUniPack.FOLDER_NAME))
            findTestPackRow()
        } finally {
            unipackDao.delete(TestUniPack.FOLDER_NAME)
        }
    }

    /** A folder the app cannot empty: the error is shown and the history stays. */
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
                device.wait(Until.hasObject(By.text(str(R.string.errOccur))), 10000L)
            )
            takeScreenshot("after_deletion_failure")
            assertTrue("Pack files are gone", TestUniPack.folder(context).exists())
            assertEquals("History was dropped although the files remain", 1L to true, history(TestUniPack.FOLDER_NAME))
            device.findObject(By.text(str(android.R.string.ok))).click()
            assertTrue("Failure fixture left folders behind", unreachable.remove())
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
        openTestPackManage()
        device.findObject(By.desc(str(R.string.cd_delete))).click()
        assertTrue(
            "Delete confirmation dialog did not appear",
            device.wait(Until.hasObject(By.text(str(R.string.doYouWantToDeleteUniPack))), 5000L)
        )
        takeScreenshot("delete_dialog")
        device.findObject(By.text(str(if (accept) R.string.accept else R.string.cancel))).click()
    }

    @Test
    fun testStoreActivityNavigation() {
        launchToMainScreen()
        takeScreenshot("before_store_navigation")

        clickMainAction(R.string.store)
        assertTrue("Did not transition to the store screen", waitForStoreScreen())
        takeScreenshot("store_activity")

        device.pressBack()
        assertTrue("Could not return to the main screen", waitForMainScreen())
        takeScreenshot("back_from_store")
    }

    /** Coming back from Store or Settings reads the pack list once. */
    @Test
    fun testReturningToMainReadsThePackListOnce() {
        launchToMainScreen()
        val start = settledListRefreshes()

        clickMainAction(R.string.store)
        assertTrue("Did not transition to the store screen", waitForStoreScreen())
        device.pressBack()
        assertTrue("Could not return to the main screen", waitForMainScreen())
        val afterStore = settledListRefreshes()
        assertEquals("returning from the store must re-read the list once", start + 1, afterStore)

        openSettings()
        device.pressBack()
        assertTrue("Could not return to the main screen", waitForMainScreen())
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
            assertTrue("Delete confirmation did not open", device.wait(Until.hasObject(By.text(str(R.string.accept))), 5000L))
            device.findObject(By.text(str(R.string.accept))).click()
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
        MainActivity::class.java.getDeclaredMethod("update").apply { isAccessible = true }.invoke(main)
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
                count = (delegate(main, "scrollToTopTrigger") as MutableIntState).intValue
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

    /** The sort menu's last item reverses the order of the current method and closes the menu. */
    private fun toggleSortOrder() {
        sortButton().click()
        val toggle = device.wait(Until.findObject(By.res("main_sort_order")), 3000L)
        assertNotNull("Sort menu has no order item", toggle)
        toggle!!.click()
        assertTrue("Sort menu did not close", device.wait(Until.gone(By.res("main_sort_order")), 3000L))
    }

    private fun sortButtonSays(method: String, timeoutMs: Long): Boolean =
        waitUntil(timeoutMs) { device.findObject(By.res("main_sort"))?.contentDescription?.contains(method) == true }
}
