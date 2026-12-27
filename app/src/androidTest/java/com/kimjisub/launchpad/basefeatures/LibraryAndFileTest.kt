package com.kimjisub.launchpad.basefeatures

import android.content.res.Configuration
import android.content.res.Resources
import android.os.StrictMode
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import android.content.ContentValues
import android.provider.MediaStore
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.LegacyStorage
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.manager.WorkspaceManager
import java.io.File
import java.util.Locale
import java.util.regex.Pattern
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.db.AppDatabase
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryAndFileTest {
    private lateinit var screen: FeatureScreen
    @Before fun setUp() {
        screen = FeatureScreen()
        screen.assertDedicatedWorkspace()
        screen.cleanPacks()
    }
    @After fun tearDown() { screen.close() }

    @Test fun launcherEmptyLibrarySettingsThenPopulatedLibrary() {
        LegacyStorage.grant(screen.context)
        screen.assertEmptyLibrary()
        val launch = screen.context.packageManager.getLaunchIntentForPackage(screen.context.packageName)!!
        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        screen.context.startActivity(launch)
        screen.awaitActivity(MainActivity::class.java)
        screen.node(By.desc(screen.text(R.string.setting)))
        assertFalse(screen.device.hasObject(By.text(FeatureScreen.TITLE)))
        screen.node(By.text(screen.text(R.string.empty_file)))
        screen.capture("empty-library")
        screen.clickDescription(R.string.setting)
        screen.node(By.text(screen.text(R.string.settings_storage)))
        screen.device.pressBack()
        screen.node(By.desc(screen.text(R.string.setting)))
        screen.install()
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE))
        screen.capture("populated-library")
    }

    /** Navigation stays available until the first read decides whether the library is empty. */
    @Test fun emptyLibraryKeepsNavigationUntilItsFirstReadDecidesTheScreen() {
        LegacyStorage.grant(screen.context)
        screen.assertEmptyLibrary()
        val hold = CountDownLatch(1)
        MainActivity.firstReadHoldForTest = hold
        try {
            screen.launch(MainActivity::class.java)
            // Long enough for the screen to be drawn while the read waits.
            SystemClock.sleep(1500)
            screen.capture("empty-library-first-read")
            // The shared tab rail is already available; neither library content panel is ready yet.
            screen.node(By.desc(screen.text(R.string.setting)))
            assertFalse("The empty library panel showed before the library was read",
                screen.device.hasObject(By.res("main_left_panel")))
            assertFalse("The pack information panel showed before the library was read",
                screen.device.hasObject(By.res("main_info_panel")))
            assertFalse("The getting-started screen showed before the library was read",
                screen.device.hasObject(By.text(screen.text(R.string.empty_file))))
            hold.countDown()
            screen.node(By.text(screen.text(R.string.empty_file)))
            assertFalse("An empty library showed the pack screen's rail",
                screen.device.hasObject(By.desc(screen.text(R.string.transfer_search))))
        } finally {
            hold.countDown()
            MainActivity.firstReadHoldForTest = null
        }
    }

    @Test fun emptyLibraryPreconditionRejectsPacksInEveryWorkspace() {
        LegacyStorage.grant(screen.context)
        screen.assertEmptyLibrary()
        for (workspace in WorkspaceManager(screen.context).availableWorkspaces) {
            val pack = File(workspace.file, "empty-library-precondition-test")
            assertFalse("Precondition fixture already exists: $pack", pack.exists())
            assertTrue("Cannot create precondition fixture: $pack", pack.mkdir())
            val marker = File(pack, "info").apply { writeText("preserve this pack") }
            try {
                val failure = try {
                    screen.assertEmptyLibrary()
                    null
                } catch (error: AssertionError) {
                    error
                }
                assertNotNull("Empty-library precondition ignored $pack", failure)
                assertTrue("Diagnostic must name the remaining pack: $failure",
                    failure!!.message.orEmpty().contains(pack.absolutePath))
                assertEquals("Precondition must not delete existing packs", "preserve this pack", marker.readText())
            } finally {
                assertTrue("Cannot remove precondition fixture: $pack", pack.deleteRecursively())
            }
        }
        screen.assertEmptyLibrary()
    }

    @Test fun filePickerImportsZipShowsResultAndOpensImportedPack() {
        screen.install()
        val bytes = screen.zip()
        screen.cleanPacks()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "basefeatures-file.zip")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
        }
        val resolver = screen.context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        try {
            resolver.openOutputStream(uri)!!.use { it.write(bytes) }
            val violations = CopyOnWriteArrayList<String>()
            val listener = Executors.newSingleThreadExecutor()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            var previousPolicy: StrictMode.ThreadPolicy? = null
            instrumentation.runOnMainSync {
                previousPolicy = StrictMode.getThreadPolicy()
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads().detectDiskWrites()
                    .penaltyLog()
                    .penaltyListener(listener) { violation ->
                        if (violation.stackTrace.any {
                            it.className.startsWith("com.kimjisub.launchpad.activity.MainActivity") ||
                                it.className.startsWith("com.kimjisub.launchpad.ui.compose.ImportResultDialogKt") ||
                                it.className.startsWith("com.kimjisub.launchpad.tool.UniPackImporter")
                        }) violations += violation.toString()
                    }.build())
            }
            try {
                screen.launch(MainActivity::class.java)
                screen.clickText(R.string.empty_file)
                // The picker lists the Downloads root under the title its provider gives it, so the
                // title is read from that provider rather than written here. The provider can retain
                // its root title from before the system language changed.
                val downloads = downloadsRootTitles()
                val picker = "com.google.android.documentsui"
                // Always navigate to the known destination. A previous picker can remember Downloads,
                // while its replacement initially shows Recent; neither idle nor an old title proves it.
                // DocumentsUI can rotate as it opens, leaving touch coordinates transformed for
                // the previous rotation. Deliver this system control's click to its actual view.
                screen.accessibilityClick(By.pkg(picker).clazz("android.widget.ImageButton")
                    .hasAncestor(By.res(picker, "toolbar")), "DocumentsUI roots click")
                screen.node(By.res(picker, "roots_list"))
                println("DocumentsUI roots opened: rotation=${screen.device.displayRotation}")
                screen.capture("file-picker-roots")
                ActivityReadiness.captureState(screen.context, screen.device, "basefeatures-captures", "file-picker-roots")
                screen.click(By.text(downloads).hasAncestor(By.res(picker, "roots_list")))
                screen.node(By.text(downloads).hasAncestor(By.res(picker, "toolbar")))
                screen.capture("file-picker-downloads")
                ActivityReadiness.captureState(screen.context, screen.device, "basefeatures-captures", "file-picker-downloads")
                // Select explicitly: a delayed injected tap can become a long press and leave
                // DocumentsUI in selection mode without returning the document to the app.
                screen.node(By.text("basefeatures-file.zip")).longClick()
                screen.click(By.res(picker, "action_menu_select"))
                screen.node(By.text(screen.text(R.string.importComplete)))
                screen.node(By.text(FeatureScreen.TITLE))
                screen.node(By.desc("${screen.text(R.string.fileSize)} 0.01 MB"))
                screen.capture("file-import-result")
                screen.clickText(R.string.importPlayNow)
                screen.await("Imported pack did not load", screen::ready)
                assertEquals(FeatureScreen.TITLE, screen.onMain { screen.vm().unipack.title })
                assertEquals("basefeatures-file", screen.onMain { screen.vm().unipack.id })
                // Model readiness can precede the frame that removes the loading overlay.
                screen.capturePads("file-import-play", emptySet())
                listener.submit {}.get(10, java.util.concurrent.TimeUnit.SECONDS)
                assertEquals("Import accessed files on the main thread", emptyList<String>(), violations.toList())
            } finally {
                instrumentation.runOnMainSync { StrictMode.setThreadPolicy(previousPolicy!!) }
                listener.shutdownNow()
            }
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    /**
     * Match the provider's title in each configured language and its untranslated default. The
     * provider can keep a title from a language used earlier: a Galaxy Note10 set to Korean alone
     * showed "Downloads" beside Korean labels after an earlier run had added English.
     */
    private fun downloadsRootTitles(): Pattern {
        val testContext = screen.instrumentation.context
        val provider = requireNotNull(testContext.packageManager.resolveContentProvider(
            "com.android.providers.downloads.documents", 0)) { "Downloads provider is missing" }
        val context = testContext.createPackageContext(provider.packageName, 0)
        val title = context.resources.getIdentifier("root_downloads", "string", provider.packageName)
        check(title != 0) { "Downloads provider has no root title resource" }
        val configuration = Resources.getSystem().configuration
        val locales = configuration.locales
        val titles = ((0 until locales.size()).map { locales[it] } + Locale.ROOT).map { locale ->
            val localized = Configuration(configuration).apply { setLocale(locale) }
            context.createConfigurationContext(localized).getString(title)
        }.distinct()
        println("DocumentsUI Downloads titles: $titles")
        return Pattern.compile(titles.joinToString("|") { Pattern.quote(it) })
    }

    @Test fun deletePackRemovesFilesHistoryAndBookmarkReinstallStartsFresh() {
        screen.install()
        val repo = screen.repo
        repo.getOrCreate(FeatureScreen.PACK_ID)
        repo.recordOpen(FeatureScreen.PACK_ID)
        repo.toggleBookmark(FeatureScreen.PACK_ID)
        val other = FeatureScreen.STORE_ID
        repo.getOrCreate(other)
        repo.recordOpen(other)
        repo.toggleBookmark(other)
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE)).click()
        screen.clickDescription(R.string.cd_more)
        screen.clickText(R.string.cd_delete)
        screen.node(By.text(deleteTitle()))
        screen.clickText(R.string.delete)
        val dao = AppDatabase.getInstance(screen.context).unipackDAO()
        screen.await("Deleted pack still exists") { !screen.pack().exists() && !dao.exists(FeatureScreen.PACK_ID) }
        assertFalse(screen.device.hasObject(By.text(FeatureScreen.TITLE)))
        assertEquals(1L to true, history(other))
        screen.install()
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE))
        assertEquals(0L to false, history(FeatureScreen.PACK_ID))
        screen.capture("delete-reinstall")
    }
    @Test fun deleteConfirmationIgnoresRightAndMiddleClicksButNotLeftClicks() {
        screen.install()
        screen.launch(MainActivity::class.java)
        screen.node(By.text(FeatureScreen.TITLE)).click()
        screen.clickDescription(R.string.cd_more)
        screen.clickText(R.string.cd_delete)
        val question = By.text(deleteTitle())
        screen.node(question)
        val mouse = Mouse(screen)
        val accept = screen.node(By.text(screen.text(R.string.delete))).visibleCenter
        mouse.click(accept, MotionEvent.BUTTON_SECONDARY)
        mouse.click(accept, MotionEvent.BUTTON_TERTIARY)
        screen.device.waitForIdle()
        // Had either press confirmed, the dialog would be gone and its Cancel button with it.
        screen.node(question)
        screen.capture("delete-confirm-after-right-and-middle-click")
        mouse.click(screen.node(By.text(screen.text(R.string.cancel))).visibleCenter, MotionEvent.BUTTON_PRIMARY)
        screen.await("A left click did not close the dialog") { !screen.device.hasObject(question) }
        assertTrue("Right or middle click deleted the pack", screen.pack().exists())
    }
    private fun deleteTitle() = AppLanguage.localized(screen.context).getString(R.string.deletePackTitle, FeatureScreen.TITLE)
    private fun history(id: String): Pair<Long, Boolean>? =
        AppDatabase.getInstance(screen.context).openHelper.readableDatabase
            .query("SELECT openCount, bookmark FROM Unipack WHERE id=?", arrayOf(id)).use {
                if (it.moveToFirst()) it.getLong(0) to (it.getInt(1) == 1) else null
            }
}
