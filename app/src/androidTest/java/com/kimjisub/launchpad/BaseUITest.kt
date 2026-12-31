package com.kimjisub.launchpad

import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.kimjisub.design.view.ChainView
import com.kimjisub.design.view.PadView
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.After
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Base class for UI Automator tests
 * Provides common setup and helper methods
 */
abstract class BaseUITest {

    protected lateinit var device: UiDevice
    protected lateinit var context: Context
    private var originalIdleTimeout: Long? = null
    private var anrDialogWatcher: AnrDialogWatcher? = null

    companion object {
        const val LAUNCH_TIMEOUT = 10000L
        const val PACKAGE_NAME = "com.kimjisub.launchpad.dev" // debug build
        const val MAIN_TIMEOUT = 20000L
        const val PLAY_TIMEOUT = 20000L
        const val ACTIVITY_START_TIMEOUT = 45000L
        const val FILE_PICKER_TIMEOUT = 15000L
        private const val SNACKBAR_TIMEOUT = 5000L
        private const val STALE_LIST_RETRIES = 5
        // Share of a list's height kept clear above an upward scroll's drag (see scrollUntilFound).
        private const val UP_SCROLL_TOP_MARGIN = 0.3f
        // The resource package differs between build types, so match the id alone.
        private val SNACKBAR_TEXT = Pattern.compile(".*:id/snackbar_text")
        private const val SCREENSHOT_DIR = TestCaptures.DIRECTORY
    }

    @Before
    fun setup() {
        // Initialize UiDevice instance
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        context = ApplicationProvider.getApplicationContext()
        // Animated pads need not become globally idle. Helpers still wait for each observed state.
        val configurator = Configurator.getInstance()
        originalIdleTimeout = configurator.waitForIdleTimeout
        configurator.waitForIdleTimeout = 500L
        anrDialogWatcher = AnrDialogWatcher()

        // Press Home button to start from a clean state
        device.pressHome()

        // Wait until the home screen appears
        val launcherPackage = device.launcherPackageName
        assertNotNull(launcherPackage)
        device.wait(
            androidx.test.uiautomator.Until.hasObject(By.pkg(launcherPackage).depth(0)),
            LAUNCH_TIMEOUT
        )

        TestUniPack.install(context)
    }

    @After
    fun restoreIdleTimeout() {
        anrDialogWatcher?.close()
        originalIdleTimeout?.let { Configurator.getInstance().waitForIdleTimeout = it }
    }

    /**
     * Launch the app
     */
    protected fun launchApp(launchIntent: Intent? = null) {
        val intent = (launchIntent ?: context.packageManager.getLaunchIntentForPackage(PACKAGE_NAME))?.apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        assertNotNull("Could not find launch intent for the app", intent)
        // Await the requested activity's completed onCreate, rather than global queue idleness.
        // Splash can move to Main before startActivitySync's idle callback gets its turn.
        // Retain that API's launch bound and each caller's screen assertions/timeouts.
        val created = CountDownLatch(1)
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.CREATED && activity.javaClass.name == intent!!.component!!.className) {
                created.countDown()
            }
        }
        withLifecycleCallback(callback) {
            context.startActivity(intent!!)
            if (!created.await(ACTIVITY_START_TIMEOUT, TimeUnit.MILLISECONDS)) {
                ActivityReadiness.capture(context, device, "missing-launch-${SystemClock.uptimeMillis()}")
                fail("Requested launch activity did not finish creation")
            }
        }
    }

    protected fun withLifecycleCallback(callback: ActivityLifecycleCallback, action: () -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) }
        try {
            action()
        } finally {
            android.os.Handler(android.os.Looper.getMainLooper()).post { monitor.removeLifecycleCallback(callback) }
        }
    }

    /**
     * Handle permission dialogs (multiple possible)
     */
    protected fun handlePermissionDialogs(maxAttempts: Int = 5) {
        repeat(maxAttempts) {
            if (!handlePermissionDialog()) {
                return // No more permission dialogs
            }
            Thread.sleep(1000) // Brief wait for the next dialog
        }
    }

    /**
     * Handle a single permission dialog
     * @return true if dialog was found and handled, false otherwise
     */
    protected fun handlePermissionDialog(vararg _keywords: String): Boolean {
        // Allow buttons are matched by id or by their exact label: a partial label match such as
        // "Allow" also hits "Don't allow" / "허용 안함" and would deny the permission.
        val allowSelectors = listOf(UiSelector().resourceIdMatches(".*:id/permission_allow.*")) +
            listOf(
                "허용", "Allow", "ALLOW",
                "앱 사용 중에만 허용", "While using the app", "WHILE USING THE APP",
                "이번만 허용", "Only this time", "ONLY THIS TIME"
            ).map { UiSelector().text(it) }

        for (selector in allowSelectors) {
            try {
                val allowButton = device.findObject(selector.clickable(true))
                if (allowButton.exists()) {
                    println("Permission dialog found: $selector")
                    allowButton.click()
                    Thread.sleep(500)
                    return true
                }
            } catch (e: Exception) {
                println("Error clicking permission button: ${e.message}")
            }
        }

        return false
    }

    /**
     * Helper function to find a UI element using polling
     * @param selector BySelector to search for
     * @param timeoutMs Maximum time to wait in milliseconds
     * @param pollingIntervalMs Interval between checks in milliseconds
     * @return true if element was found within timeout, false otherwise
     */
    protected fun waitForElementWithPolling(
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long = 5000L,
        pollingIntervalMs: Long = 500L
    ): Boolean {
        val startTime = System.currentTimeMillis()
        val endTime = startTime + timeoutMs

        while (System.currentTimeMillis() < endTime) {
            if (device.hasObject(selector)) {
                return true
            }
            Thread.sleep(pollingIntervalMs)
        }

        return false
    }

    /**
     * Poll to check if any of multiple UI elements exist
     * @param selectors List of BySelectors to search for
     * @param timeoutMs Maximum time to wait in milliseconds
     * @param pollingIntervalMs Interval between checks in milliseconds
     * @return true if any element was found within timeout, false otherwise
     */
    protected fun waitForAnyElementWithPolling(
        selectors: List<androidx.test.uiautomator.BySelector>,
        timeoutMs: Long = 5000L,
        pollingIntervalMs: Long = 500L
    ): Boolean {
        val startTime = System.currentTimeMillis()
        val endTime = startTime + timeoutMs

        while (System.currentTimeMillis() < endTime) {
            for (selector in selectors) {
                if (device.hasObject(selector)) {
                    return true
                }
            }
            Thread.sleep(pollingIntervalMs)
        }

        return false
    }

    /** A string in the app language, as the screens show it. */
    protected fun str(resId: Int): String = AppLanguage.localized(context).getString(resId)

    /** The enabled apps that resolve the given `cmd package query-activities` arguments. */
    protected fun handlersOf(query: String): List<String> =
        device.executeShellCommand("cmd package query-activities --brief $query")
            .lines()
            .mapNotNull { Regex("""^\s+([\w.]+)/\S+$""").find(it)?.groupValues?.get(1) }
            .distinct()

    /** Runs [block] with every app that resolves the given `cmd package query-activities` arguments disabled. */
    protected fun withoutHandlers(vararg queries: String, block: () -> Unit) {
        val packages = queries.flatMap(::handlersOf).distinct()
        try {
            packages.forEach { device.executeShellCommand("pm disable-user --user 0 $it") }
            block()
        } finally {
            packages.forEach { device.executeShellCommand("pm enable --user 0 $it") }
        }
    }

    protected fun openSettings() {
        val settingsButton = device.wait(Until.findObject(By.desc(str(R.string.setting))), 5000L)
        assertNotNull("Could not find the Settings button", settingsButton)
        settingsButton!!.click()
        assertTrue("The settings tab is not the chosen one", waitForTab("settings"))
        assertTrue(
            "Did not transition to the settings screen",
            device.wait(Until.hasObject(By.text(str(R.string.settings_storage))), 5000L)
        )
    }

    /**
     * Launch the app and wait until MainActivity has resumed and its window is shown.
     * Splash finishes itself before starting MainActivity, so the app briefly has no window: waiting for
     * a window straight after launch ends early on a busy device that is slow to start MainActivity.
     * Below Android 11 Splash first asks for storage access, which is granted while waiting unless
     * [answerStoragePermission] is false (a test that must see no permission dialog at all).
     */
    protected fun launchToMainActivity(answerStoragePermission: Boolean = true, launchIntent: Intent? = null) {
        val mainResumed = CountDownLatch(1)
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.RESUMED && activity is MainActivity) mainResumed.countDown()
        }
        withLifecycleCallback(callback) {
            launchApp(launchIntent)
            val deadline = SystemClock.uptimeMillis() + ACTIVITY_START_TIMEOUT
            while (!mainResumed.await(500, TimeUnit.MILLISECONDS)) {
                assertTrue("Main screen activity did not resume", SystemClock.uptimeMillis() < deadline)
                if (answerStoragePermission && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) handlePermissionDialog()
            }
        }
        ActivityReadiness.await(context, device, MAIN_TIMEOUT, MainActivity::class.java)
    }

    /**
     * Launch the app and wait until MainActivity's Compose screen is shown.
     * The main screen has no view ids since the Compose rewrite, so it is recognised by the
     * store / settings content descriptions and the guide chip text.
     */
    protected fun launchToMainScreen(launchIntent: Intent? = null) {
        launchToMainActivity(launchIntent = launchIntent)
        handlePermissionDialogs()
        assertTrue("Main screen did not appear", waitForMainScreen())
    }

    protected fun waitForMainScreen(timeoutMs: Long = MAIN_TIMEOUT): Boolean {
        ActivityReadiness.awaitMainLibraryRead(timeoutMs)
        return waitForAnyElementWithPolling(
            listOf(
                By.pkg(PACKAGE_NAME).desc(str(R.string.store)),
                By.pkg(PACKAGE_NAME).desc(str(R.string.setting)),
                By.pkg(PACKAGE_NAME).textContains(str(R.string.guide_download_new)),
            ),
            timeoutMs
        )
    }

    /**
     * Leave the system file picker without choosing a file and wait for Main. The picker reopens
     * in the last folder used on the device (for example Documents/Unipad after the backup tests),
     * and each Back first goes up one folder, so one Back is not enough. Back is pressed again only
     * while the picker is still in front: once UniPad is in front no further Back is sent, which
     * could otherwise leave Main.
     */
    protected fun closeFilePickerToMain(): Boolean {
        repeat(6) {
            if (device.currentPackageName == PACKAGE_NAME || waitForMainScreen(1500L)) return waitForMainScreen()
            device.pressBack()
        }
        return waitForMainScreen()
    }

    /** The main screen shows the tab [name] ("library", "store" or "settings") as the chosen one on its rail. */
    protected fun waitForTab(name: String, timeoutMs: Long = 5000L): Boolean =
        device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).res("main_tab_$name").selected(true)), timeoutMs)

    /**
     * The store is shown when its summary panel (store pack count, packs received) appears, or its
     * list on an upright cover screen, which leaves that panel out.
     */
    protected fun waitForStoreScreen(timeoutMs: Long = 10000L): Boolean =
        device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).res(Pattern.compile("store_(summary|list)"))), timeoutMs)

    /**
     * The exact tagged list row of [TestUniPack], scrolled into view. A title also appears in the
     * detail panel, so finding a clickable ancestor of title text was ambiguous.
     */
    protected fun findTestPackRow(): UiObject2 {
        val selector = By.res("main_pack_${TestUniPack.FOLDER_NAME}")
        var row = device.wait(Until.findObject(selector), 5000L)
        if (row == null) {
            scrollUntilFound(By.scrollable(true), Direction.DOWN, selector)
            row = device.findObject(selector)
        }
        assertNotNull("Test pack '${TestUniPack.TITLE}' is not in the list", row)
        return row!!
    }

    protected fun clickableAncestor(node: UiObject2): UiObject2 {
        val clickable = clickableAncestorOrNull(node)
        assertNotNull("No clickable ancestor for '${node.text}'", clickable)
        return clickable!!
    }

    private fun clickableAncestorOrNull(node: UiObject2): UiObject2? {
        var current: UiObject2? = node
        while (current != null && !current.isClickable) current = current.parent
        return current
    }

    /** Tap the test pack's row so its detail panel opens and its Play flag slides out. */
    protected fun selectTestPack(): UiObject2 {
        findTestPackRow() // Scroll the exact row into view before attempting to select it.
        val detail = By.res("main_detail_${TestUniPack.FOLDER_NAME}")
        if (!device.hasObject(detail)) {
            // The row toggles selection. After one delivered tap, wait for its result rather
            // than tapping again while Compose is still publishing the detail panel.
            assertTrue("Could not tap the test pack", clickFresh {
                device.findObject(By.res("main_pack_${TestUniPack.FOLDER_NAME}"))
            })
        }
        assertTrue("Pack panel did not open for the test pack", device.wait(Until.hasObject(detail), MAIN_TIMEOUT))
        assertTrue("Selected pack has no more-options control", device.wait(Until.hasObject(By.desc(str(R.string.cd_more))), 5000L))
        return findTestPackRow()
    }

    /** Select the test pack (unless already selected) and press its Play flag; returns once the play screen is ready. */
    protected fun openTestPackInPlay() {
        pressTestPackPlayFlag()
        assertTrue("Play screen did not open", waitForPlayScreen())
    }

    /** Select the test pack (unless already selected) and press its Play button without waiting for the play screen. */
    protected fun pressTestPackPlayFlag() {
        selectTestPack()
        val play = device.wait(Until.findObject(By.res("main_play")), 5000L)
        assertNotNull("The chosen row has no Play button", play)
        Thread.sleep(400) // Play fades in with the chosen pack's panel; tap once it settles
        device.findObject(By.res("main_play"))!!.click()
    }

    /** Open the chosen pack's more-options menu and choose Delete, which asks before deleting. */
    protected fun deleteSelectedPack() {
        assertTrue("No more-options button", clickFresh { device.findObject(By.desc(str(R.string.cd_more))) })
        assertTrue("No Delete in the more-options menu", clickFresh { device.findObject(By.text(str(R.string.cd_delete))) })
    }

    /** The play screen's menu button; with sounds that failed its description also gives their count. */
    protected fun menuDescription(): java.util.regex.Pattern =
        java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(str(R.string.menu)) + "(,.*)?")

    protected fun menuButton() = By.desc(menuDescription())

    /** PlayActivity is ready when its menu button is shown (after the loading overlay). */
    protected fun waitForPlayScreen(timeoutMs: Long = PLAY_TIMEOUT): Boolean =
        device.wait(Until.hasObject(By.pkg(PACKAGE_NAME).desc(menuDescription())), timeoutMs)

    /** Tap Menu until the option panel is open; Menu fades back in after the panel closes. */
    protected fun openPlayOptions() {
        val opened = waitUntil(5000L) {
            if (device.hasObject(By.res("play_options"))) {
                isPlayOptionsOpen() // Wait for slide-in, without toggling Menu during the animation.
            } else {
                clickFresh { device.findObject(menuButton()) }
                false
            }
        }
        assertTrueWithLabels("Play option panel did not open", opened)
    }

    protected fun closePlayOptions() {
        device.pressBack()
        assertTrue("Play option panel did not close", device.wait(Until.gone(By.res("play_options")), 5000L))
    }

    /** A switch row label in the play option panel; the panel scrolls, so search both ways. */
    protected fun playOption(labelRes: Int): UiObject2 =
        findPlayControl(labelRes, By.res("play_option_$labelRes").hasDescendant(By.checkable(true)))

    /** Play modes are segmented buttons, not switch rows. */
    protected fun playMode(labelRes: Int): UiObject2 = findPlayControl(labelRes, By.text(str(labelRes)))

    private fun findPlayControl(labelRes: Int, selector: androidx.test.uiautomator.BySelector): UiObject2 {
        device.wait(Until.findObject(selector), 1000L)?.let { return it }
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            // Switches and scrolling recompose the panel's nodes.
            scrollUntilFound(By.res("play_options"), direction, selector)?.let { return it }
        }
        val row = device.findObject(selector)
        assertNotNull("Play option '${str(labelRes)}' not found", row)
        return row!!
    }

    /**
     * Scroll the list [container] finds towards [direction] until [selector] appears, or null at its
     * end. A redraw can replace the list part-way, leaving the node held for the scroll stale; the
     * list is then found again and the scroll goes on from where it stopped.
     *
     * Scrolling up drags downwards from the list's top. A list that reaches the top of the screen,
     * as the play option panel does, would start that drag at the screen edge, where the system
     * pulls down its notification shade instead and hides the list. Start it lower.
     */
    protected fun scrollUntilFound(
        container: androidx.test.uiautomator.BySelector,
        direction: Direction,
        selector: androidx.test.uiautomator.BySelector,
    ): UiObject2? {
        repeat(STALE_LIST_RETRIES) {
            try {
                val list = device.findObject(container) ?: return null
                if (direction == Direction.UP) list.setGestureMarginsPercentage(0.1f, UP_SCROLL_TOP_MARGIN, 0.1f, 0.1f)
                return list.scrollUntil(direction, Until.findObject(selector))
            } catch (_: StaleObjectException) {
                device.findObject(selector)?.let { return it }
            }
        }
        return null
    }

    /**
     * Toggle a play option and return its new checked state.
     * A message bar (e.g. "Copied" after stopping a recording) covers the bottom rows of the panel
     * and takes the tap, so wait for it to leave first.
     */
    protected fun togglePlayOption(labelRes: Int): Boolean {
        device.wait(Until.gone(By.res(SNACKBAR_TEXT)), SNACKBAR_TIMEOUT)
        val before = isPlayOptionChecked(labelRes)
        assertTrue("Play option '${str(labelRes)}' could not be tapped", clickFresh { playOption(labelRes) })
        assertTrue(
            "Play option '${str(labelRes)}' did not toggle",
            waitUntil { isPlayOptionChecked(labelRes) != before }
        )
        return !before
    }

    protected fun isPlayOptionChecked(labelRes: Int): Boolean = isSwitchNextToChecked(playOption(labelRes))

    /**
     * Checked state of the switch in the same row as [label]. Compose exposes the label text and
     * the switch as separate nodes, so walk up from the label to the row that holds a switch.
     */
    protected fun isSwitchNextToChecked(label: UiObject2): Boolean {
        var node: UiObject2? = label
        while (node != null) {
            node.findObject(By.checkable(true))?.let { return it.isChecked }
            node = node.parent
        }
        return false
    }

    /** The tagged panel must be fully visible, rather than merely starting its slide-in. */
    protected fun isPlayOptionsOpen(): Boolean = try {
        val panel = device.findObject(By.res("play_options"))
        // The node exists while sliding in. Recomposition may also replace it during this query.
        panel != null && panel.visibleBounds.width() >= openPanelMinWidthPx()
    } catch (_: StaleObjectException) {
        false // The opening wait will refetch the current node; this is not a closing condition.
    }

    /**
     * The panel is 280dp wide. Where no system bar pads its end (a tablet's bar is at the bottom),
     * its visible bounds can end one pixel short of the screen edge (2559 of 2560 at 240dpi), so
     * allow 1dp under its width; only the very end of the slide-in comes that close.
     */
    private fun openPanelMinWidthPx(): Int {
        val density = context.resources.displayMetrics.density
        return ((280 - 1) * density).toInt()
    }

    /** The play screen is shown: its Menu button, or its option panel when that is open. */
    protected fun isOnPlayScreen(): Boolean =
        device.hasObject(By.pkg(PACKAGE_NAME).desc(menuDescription())) || isPlayOptionsOpen()

    /**
     * Leave the play screen with the option panel's Quit (Back only toggles the panel). Quit sits in
     * the panel's header, so a panel left scrolled down to a lower row must be scrolled back up.
     * Scroll the tagged panel itself, as the option lookups do: the panel's node is not always
     * reported as scrollable, and a search for any scrollable node then finds nothing.
     */
    protected fun quitPlayToMain() {
        if (!isPlayOptionsOpen()) openPlayOptions()
        val quit = By.desc(str(R.string.quit))
        val clicked = clickFresh {
            device.findObject(quit) ?: scrollUntilFound(By.res("play_options"), Direction.UP, quit)
        }
        assertTrue("Quit not found in the play option panel", clicked)
        assertTrue("Did not return to the main screen after quitting play", waitForMainScreen())
    }

    /** Actual native chain views on the resumed play activity, top to bottom. */
    protected fun chainButtons(): List<Rect> {
        var chains = emptyList<Rect>()
        assertTrue("Chain views did not lay out", waitUntil(5000L) {
            chains = nativeViewBounds(ChainView::class.java).sortedBy { it.top }
            chains.isNotEmpty()
        })
        return chains
    }

    /** Read the actual visible native layout, without accessibility idle waits on each pad tap. */
    private fun nativeViewBounds(type: Class<out View>): List<Rect> {
        val bounds = mutableListOf<Rect>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<PlayActivity>().singleOrNull() ?: return@runOnMainSync
            fun collect(view: View) {
                if (!view.isShown) return
                if (type.isInstance(view) && view.width > 0 && view.height > 0) {
                    val xy = IntArray(2).also(view::getLocationOnScreen)
                    bounds += Rect(xy[0], xy[1], xy[0] + view.width, xy[1] + view.height)
                }
                if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
            collect(activity.window.decorView)
        }
        return bounds
    }

    /**
     * assertTrue whose message lists the labels on screen. They are read only on failure: reading
     * them touches every node and, while the play screen animates, took longer than AutoPlay itself.
     */
    protected fun assertTrueWithLabels(message: String, condition: Boolean) {
        if (!condition) fail("$message; labels shown: ${visibleLabels()}")
    }

    /** Content descriptions and texts currently on screen, for failure messages. */
    protected fun visibleLabels(): List<String> =
        try {
            device.findObjects(By.pkg(PACKAGE_NAME)).mapNotNull { o ->
                listOfNotNull(o.contentDescription, o.text).firstOrNull { it.isNotEmpty() }
            }.distinct()
        } catch (e: StaleObjectException) {
            emptyList()
        }

    /** Screen area occupied by the actual 8x8 native pad grid. */
    protected fun padArea(): Rect {
        val pads = nativePadBounds()
        return Rect(pads.first()).apply { pads.drop(1).forEach { union(it) } }
    }

    protected fun nativePadBounds(): List<Rect> {
        var pads = emptyList<Rect>()
        assertTrue("The 8x8 test pad grid did not lay out", waitUntil(5000L) {
            pads = nativeViewBounds(PadView::class.java).sortedWith(compareBy<Rect> { it.top }.thenBy { it.left })
            pads.size == 64
        })
        return pads
    }

    /** Tap the exact native pad at row [x], column [y] of the 8x8 test pack, both 0-based. */
    protected fun tapPad(x: Int, y: Int) {
        require(x in 0..7 && y in 0..7)
        val pad = nativePadBounds()[x * 8 + y]
        device.click(pad.centerX(), pad.centerY())
    }

    protected fun tapChain(index: Int) {
        val chains = chainButtons()
        assertTrue("Chain button ${index + 1} not found (${chains.size} shown)", index < chains.size)
        device.click(chains[index].centerX(), chains[index].centerY())
    }

    /** Hardware volume keys show the system volume panel over the right edge (Menu button). */
    protected fun waitForVolumePanelGone() {
        device.wait(Until.gone(By.pkg("com.android.systemui").res("com.android.systemui", "volume_dialog")), 8000L)
    }

    /**
     * Click what [find] returns, looking it up again when the node went stale in between: the play
     * screen recomposes its buttons while LEDs and AutoPlay run. Returns false if never found.
     */
    protected fun clickFresh(timeoutMs: Long = 3000L, find: () -> UiObject2?): Boolean =
        waitUntil(timeoutMs) {
            try {
                find()?.click() != null
            } catch (e: StaleObjectException) {
                false
            }
        }

    /**
     * Run [block] with UI Automator's idle wait shortened to [idleTimeoutMs]. Every query first waits
     * for the screen to go idle (10 s by default); while AutoPlay runs with Feedback light on, the
     * play screen redraws on every pad and never goes idle, so each query would stall for 10 s.
     */
    protected fun <T> withShortIdleWait(idleTimeoutMs: Long = 500L, block: () -> T): T {
        val configurator = Configurator.getInstance()
        val previous = configurator.waitForIdleTimeout
        configurator.waitForIdleTimeout = idleTimeoutMs
        try {
            return block()
        } finally {
            configurator.waitForIdleTimeout = previous
        }
    }

    /**
     * Hold a finger on [point] while [block] runs, then lift it. UiObject2.longClick returns only after
     * lifting the finger and waiting for the screen to settle, so what a press shows only for a moment
     * can be gone before the first look; [block] looks while the press lasts.
     */
    protected fun <T> whilePressing(point: Point, block: () -> T): T {
        val x = point.x.toFloat()
        val y = point.y.toFloat()
        val downTime = SystemClock.uptimeMillis()
        injectTouch(MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0))
        try {
            return block()
        } finally {
            injectTouch(MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0))
        }
    }

    private fun injectTouch(event: MotionEvent) {
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            assertTrue(
                "Touch could not be injected",
                InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true)
            )
        } finally {
            event.recycle()
        }
    }

    protected fun waitUntil(timeoutMs: Long = 3000L, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(200)
        }
        return condition()
    }

    /** A failure keeps the screen and [displayState] of the node and every node under [panelTag]. */
    protected fun assertDisplayed(compose: ComposeTestRule, node: SemanticsNodeInteraction, panelTag: String) {
        try {
            node.assertIsDisplayed()
        } catch (e: AssertionError) {
            // Read the state before the screenshot: the shell capture takes about a second, long
            // enough for a passing change of layout to be over by the time it is read.
            val state = displayState(compose, node, panelTag)
            takeScreenshot("not_displayed_${System.currentTimeMillis()}")
            throw AssertionError("${e.message}\n$state", e)
        }
    }

    /**
     * Save a screenshot to /data/local/tmp/unipad_tests (pull with adb). Taken by the shell: the app
     * cannot write to shared storage on API 30+, which left the old /sdcard/Pictures path empty.
     */
    protected fun takeScreenshot(name: String) {
        val path = "$SCREENSHOT_DIR/${name}_API${Build.VERSION.SDK_INT}.png"
        try {
            device.executeShellCommand("mkdir -p $SCREENSHOT_DIR")
            device.executeShellCommand("screencap -p $path")
            println("Screenshot saved: $path")
        } catch (e: Exception) {
            println("Failed to save screenshot: ${e.message}")
        }
    }
}
