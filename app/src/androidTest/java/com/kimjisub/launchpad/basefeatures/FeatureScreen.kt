package com.kimjisub.launchpad.basefeatures

import android.app.Activity
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Condition
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.kimjisub.design.view.PadView
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.DisplaySettings
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.SystemWindowState
import com.kimjisub.launchpad.TestCaptures
import com.kimjisub.launchpad.TestUniPack
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import org.junit.Assert.*
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Separate from the legacy UI helpers: selectors use the installed target's package/resources. */
class FeatureScreen {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = instrumentation.targetContext
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val workspace = File(context.getExternalFilesDir(null), "UniPack")
    val repo: UnipackRepository = GlobalContext.get().get()
    private val scenarios = mutableListOf<ActivityScenario<out Activity>>()
    /** The rotation lock this test began with, put back when it closes ([close]). */
    private val lockedRotationAtStart = DisplaySettings.readLockedRotation(device)

    /** The string as the app's screens show it: below Android 13 [context] keeps the device language. */
    fun text(id: Int) = AppLanguage.localized(context).getString(id)
    /** The plural string for [count], formatted with it, in the language of [text]. */
    fun plural(id: Int, count: Int) = AppLanguage.localized(context).resources.getQuantityString(id, count, count)
    /** Animated play controls never become idle; readiness is checked by the caller's condition. */
    private fun <T> withResponsiveInput(block: () -> T): T {
        val configurator = Configurator.getInstance()
        val previous = configurator.waitForIdleTimeout
        configurator.waitForIdleTimeout = minOf(previous, 500L)
        return try { block() } finally { configurator.waitForIdleTimeout = previous }
    }
    /**
     * The UiAutomation connection with the flags UiDevice uses. Asking for other flags reconnects it, and a
     * connection without FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES switches TalkBack off while a screen reader
     * test has it on (`ScreenReader.with` sets that flag in the Configurator).
     */
    fun automation(): UiAutomation = instrumentation.getUiAutomation(Configurator.getInstance().uiAutomationFlags)
    /** A window/locale transition can leave UiAutomation's previous tree cached; API 33 has no cache to clear. */
    private fun clearNodeCache() {
        if (android.os.Build.VERSION.SDK_INT >= 34) automation().clearCache()
    }
    private fun freshNode(selector: BySelector): UiObject2? = withResponsiveInput {
        clearNodeCache()
        device.findObject(selector)
    }
    /**
     * Clickable controls of the resumed screen, read once accessibility places that screen's window where
     * it is. A rotation the activity handles itself changes no view, so nodes read around it can still
     * carry the previous rotation's screen coordinates.
     */
    fun freshControls(): List<UiObject2> {
        var controls = emptyList<UiObject2>()
        var seen = emptyList<Rect>()
        var frames = emptyList<Rect>()
        var window = Rect()
        await({ "Visible window regions $frames must lie inside view $window; accessibility roots $seen must match it" }) {
            withResponsiveInput {
                window = onMain { bounds(resumed().window.decorView) }
                clearNodeCache()
                val windows = automation().windows
                val appWindows = windows.filter { it.root?.packageName == context.packageName }
                frames = appWindows.map { Rect().also(it::getBoundsInScreen) }
                seen = appWindows.mapNotNull { it.root }.filter { it.refresh() }.map { root ->
                    // API 33 has no UiAutomation.clearCache(), but a node can refresh itself
                    // from the view. Keep the native window and view geometry checks as well.
                    Rect().also(root::getBoundsInScreen)
                }
                // AccessibilityWindowInfo reports the visible region, which a tablet taskbar may clip.
                // The refreshed root still has to match the entire view, including its bar insets.
                // Android 13 rounds that region outwards by a pixel when the display size is overridden
                // to a scale that leaves fractions (window [181,0][3200,2560] gave [180,0][3200,2439]
                // under a taskbar from 2440), so there it may pass the view by one pixel per side.
                val region = Rect(window).apply { if (android.os.Build.VERSION.SDK_INT == 33) inset(-1, -1) }
                (frames.any { !it.isEmpty && region.contains(it) } && window in seen).also {
                    if (it) controls = device.findObjects(By.pkg(context.packageName).clickable(true))
                }
            }
        }
        return controls
    }
    /**
     * [freshControls], read once every control lies on a clickable element the app itself laid out
     * there. After a 180-degree rotation the window keeps its frame, so [freshControls] can pass
     * while accessibility still maps the new layout through the previous rotation and reports every
     * control mirrored across the screen (seen on API 37: the main screen's top bar read along its
     * bottom edge). The app's own layout is read from its views and Compose semantics.
     *
     * The mirroring starts with the system's rotation animation, not with the rotation: on an
     * Android 18 emulator the animation started about 75 ms after the rotation and mirrored every
     * control for about a second, so a read before it passed and the next one was mirrored. With
     * [heldMs] the controls must stay where the app laid them out that long, which outlasts the
     * start of the animation and so waits for its end.
     */
    fun controlsWhereLaidOut(heldMs: Long = 0L): List<UiObject2> {
        var controls = emptyList<UiObject2>()
        var stray = emptyList<Rect>()
        var laidOut = emptyList<Rect>()
        var mismatches = 0
        var firstStray = emptyList<Rect>()
        var since: Long? = null
        await({
            if (stray.isEmpty()) "Controls did not stay for $heldMs ms where the app laid them out: $laidOut"
            else "Controls $stray lie on none of the clickable elements the app laid out: $laidOut"
        }) {
            controls = freshControls()
            laidOut = onMain { clickablesLaidOut(resumed().window.decorView) }
            stray = try {
                controls.map { it.visibleBounds }.filterNot { b -> laidOut.any { it.contains(b.centerX(), b.centerY()) } }
            } catch (_: StaleObjectException) {
                // The screen changed while it was read; read it again.
                since = null
                return@await false
            }
            if (stray.isNotEmpty()) {
                if (mismatches++ == 0) firstStray = stray
                since = null
                return@await false
            }
            val now = SystemClock.elapsedRealtime()
            now - (since ?: now.also { since = it }) >= heldMs
        }
        if (mismatches > 0) {
            println("controls_where_laid_out waited out $mismatches reads with controls off the app's layout; " +
                "first read $firstStray, laid out $laidOut")
        }
        return controls
    }
    /** Screen bounds of the clickable views and Compose elements under [decor], as the app laid them out. */
    private fun clickablesLaidOut(decor: View): List<Rect> {
        val window = bounds(decor)
        return views(decor).flatMap { view ->
            val own = if (view.isClickable && view.isShown) listOf(bounds(view)) else emptyList()
            val composed = (view as? ViewRootForTest)?.let { root ->
                clickableSemantics(root.semanticsOwner.unmergedRootSemanticsNode).map {
                    val inWindow = it.boundsInWindow
                    Rect(inWindow.left.toInt(), inWindow.top.toInt(), inWindow.right.toInt(), inWindow.bottom.toInt())
                        .apply { offset(window.left, window.top) }
                }
            }.orEmpty()
            own + composed
        }
    }
    private fun clickableSemantics(node: SemanticsNode): List<SemanticsNode> =
        (if (node.config.contains(SemanticsActions.OnClick)) listOf(node) else emptyList()) +
            node.children.flatMap(::clickableSemantics)
    // A main screen made again (font size, language) shows its library only once Compose applies the read.
    fun node(selector: BySelector): UiObject2 = device.wait(
        Condition<UiDevice, UiObject2?> {
            freshNode(selector) ?: run { ActivityReadiness.awaitMainLibraryRead(250, onlyIfResumed = true); null }
        }, 10000
    )
        ?: run { capture("missing-node-${SystemClock.uptimeMillis()}"); throw AssertionError("Missing $selector") }
    /** Locale changes recreate Settings; reacquire its scroll container for every gesture. */
    fun scrollTo(selector: BySelector, direction: Direction): UiObject2 {
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < deadline) {
            freshNode(selector)?.let { return it }
            try {
                freshNode(By.pkg(context.packageName).scrollable(true))?.scroll(direction, 0.8f)
            } catch (_: StaleObjectException) {
                // The screen was replaced during this gesture; the next iteration finds it again.
            }
            SystemClock.sleep(25)
        }
        // The last scroll can end past the deadline; what it brought into view still counts.
        freshNode(selector)?.let { return it }
        capture("missing-scroll-node-${SystemClock.uptimeMillis()}")
        throw AssertionError("Missing $selector after scrolling $direction")
    }
    /**
     * Reacquire only if the window replaced the node before input was injected. Returns once the touch
     * is injected, not once the app has handled it: a check of what the click changed waits for it.
     */
    fun click(selector: BySelector) = withResponsiveInput {
        val deadline = SystemClock.elapsedRealtime() + 10000
        do {
            try {
                freshNode(selector)?.let { it.click(); return@withResponsiveInput }
            } catch (_: StaleObjectException) {
                // No click was injected; retry against the current window, inside the same budget.
            }
            SystemClock.sleep(25)
        } while (SystemClock.elapsedRealtime() < deadline)
        capture("missing-click-node-${SystemClock.uptimeMillis()}")
        throw AssertionError("Could not click $selector")
    }
    /** A panel can expose its controls before its transition places them at their final coordinates. */
    fun clickWhenStationary(selector: BySelector) = withResponsiveInput {
        val deadline = SystemClock.elapsedRealtime() + 10000
        var previous: Rect? = null
        var stationarySince = 0L
        do {
            try {
                val button = freshNode(selector)
                val current = button?.visibleBounds
                val now = SystemClock.elapsedRealtime()
                if (button == null || !button.isEnabled || current == null || current.isEmpty) {
                    previous = null
                } else if (current != previous) {
                    previous = Rect(current)
                    stationarySince = now
                } else if (now - stationarySince >= 250) {
                    println("stationary_click $selector bounds=$current stable_ms=${now - stationarySince}")
                    button.click()
                    return@withResponsiveInput
                }
            } catch (_: StaleObjectException) {
                // A replaced node must establish its position again before a touch is injected.
                previous = null
            }
            SystemClock.sleep(25)
        } while (SystemClock.elapsedRealtime() < deadline)
        capture("moving-click-node-${SystemClock.uptimeMillis()}")
        throw AssertionError("Could not click stationary $selector (last bounds $previous)")
    }
    /** Reacquire stale nodes only before ACTION_CLICK; after acceptance no node is read again. */
    fun accessibilityClick(selector: BySelector, label: String) = withResponsiveInput {
        try {
            AccessibilityClick().perform(label) {
                // Rotation reads wait for idle; do this before acquiring the node.
                val rotation = device.displayRotation
                val node = freshNode(selector)?.accessibilityNodeInfo ?: return@perform null
                val buttonBounds = Rect().also(node::getBoundsInScreen)
                val window = node.window
                val windowBounds = Rect().also { window?.getBoundsInScreen(it) }
                // Snapshot diagnostics before the action can replace this window.
                val details = "rotation=$rotation window=${window?.id} " +
                    "focused=${window?.isFocused} bounds=$windowBounds button=$buttonBounds"
                val accepted = AccessibilityClick.action(node)
                println("$label target: $details")
                accepted
            }
        } catch (failure: Throwable) {
            val name = "accessibility-click-failed-${SystemClock.uptimeMillis()}"
            // A screenshot failure must not hide the original exception or prevent state capture.
            runCatching { capture(name) }.onFailure(failure::addSuppressed)
            runCatching { ActivityReadiness.captureState(context, device, CAPTURES, name) }
                .onFailure(failure::addSuppressed)
            throw failure
        }
    }
    /** Back first goes up a folder; leave only while the system document picker is still in front. */
    fun dismissDocumentPicker(maxBackPresses: Int = 6, disappearanceTimeoutMs: Long = 1000) {
        val picker = By.pkg(Pattern.compile(".*documentsui"))
        repeat(maxBackPresses) { pressed ->
            if (!has(picker)) return
            device.pressBack()
            if (device.wait(Until.gone(picker), disappearanceTimeoutMs)) {
                println("Document picker closed after ${pressed + 1} Back presses")
                return
            }
        }
        assertFalse("Document picker stayed open after $maxBackPresses Back presses", has(picker))
    }
    /** Whether [selector] is on screen now; unlike [UiDevice.hasObject] it waits at most 0.5 s for idle and reads a fresh tree. */
    fun has(selector: BySelector): Boolean = freshNode(selector) != null
    /**
     * The words the play indicator draws, read from a fresh tree; empty while it is not drawn. Its red
     * mark is a drawn "!" that screen readers do not read, so it is not among them.
     */
    fun indicatorWords(): List<String> = runCatching {
        freshNode(By.res("play_indicator"))?.findObjects(By.text(Pattern.compile("(?s).+")))?.mapNotNull { it.text }
    }.getOrNull().orEmpty()
    /**
     * For [ms], the play indicator draws no sentence: a percentage at most, so a line drawn a moment
     * after the state changed is still caught.
     */
    fun assertIndicatorDrawsNoSentence(ms: Long = 1000) {
        val deadline = SystemClock.elapsedRealtime() + ms
        do {
            val words = indicatorWords()
            if (!words.all { it.matches(Regex("\\d+%")) }) {
                capture("indicator-sentence-${SystemClock.uptimeMillis()}")
                fail("The play indicator draws more than a percentage: $words")
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
    }
    /**
     * Opening an app from a tablet's launcher can show the launcher's first-use taskbar tip (Pixel
     * launcher: "Slow-swipe up to show the Taskbar") over it. The tip holds input focus until it is
     * dismissed, so the app's window cannot become ready behind it. Back goes to the focused tip and
     * closes it without reaching the app. Phones have no taskbar and are not waited on.
     */
    fun closeTaskbarTip(launcher: String) {
        if (context.resources.configuration.smallestScreenWidthDp < 600) return
        val tip = By.res(launcher, "taskbar_edu_title")
        val deadline = SystemClock.elapsedRealtime() + 3000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (freshNode(tip) != null) {
                capture("launcher-taskbar-tip-${SystemClock.uptimeMillis()}")
                // Back with the tip already gone would close the app instead.
                if (freshNode(tip) == null) return
                device.pressBack()
                await("The launcher's taskbar tip did not close on Back") { freshNode(tip) == null }
                return
            }
            SystemClock.sleep(50)
        }
    }
    fun clickText(id: Int) = click(By.text(text(id)))
    /**
     * Chooses a category in Settings. The category list is the leftmost scrolling part of Settings, and
     * in a short window (a phone on its side) its last categories are below its edge: the category is
     * scrolled into view first, down and then up, as a user would, and only then tapped.
     */
    fun clickSettingsCategory(id: Int) {
        val category = By.text(text(id))
        for (direction in listOf(Direction.DOWN, Direction.UP)) {
            var canScroll = true
            var gestures = 0
            while (canScroll && gestures++ < 10 && freshNode(category) == null) {
                canScroll = try {
                    val list = withResponsiveInput {
                        clearNodeCache()
                        device.findObjects(By.pkg(context.packageName).scrollable(true)).minByOrNull { it.visibleBounds.left }
                    } ?: break
                    list.scroll(direction, 0.8f)
                } catch (_: StaleObjectException) {
                    // The screen was replaced during this gesture; look at the new one again.
                    true
                }
            }
            if (freshNode(category) != null) break
        }
        // Fails, with a capture of the screen, when the category is in neither direction.
        click(category)
    }
    /**
     * On the skin screen, selecting the applied skin [applied] must not offer Apply. Tapping the skin
     * already selected changes nothing on screen, so the tap is proven handled by first selecting
     * [other], whose Apply must appear, and then waiting for the applied skin to take that Apply away.
     */
    fun assertAppliedSkinOffersNoApply(applied: String, other: String, message: String) {
        val apply = By.text(text(R.string.apply))
        node(By.text(other)).click()
        await("Skin $other did not offer Apply") { has(apply) }
        node(By.text(applied)).click()
        await(message) { !has(apply) }
    }
    /** Menu keeps its name while appending the current problem count for screen readers. */
    private fun descriptionSelector(id: Int): BySelector = if (id == R.string.menu)
        By.desc(Pattern.compile(Pattern.quote(text(id)) + "(,.*)?")) else By.desc(text(id))
    fun clickDescription(id: Int) = click(descriptionSelector(id))
    /**
     * The download button of the store pack panel. While the panel cross-fades in from the store
     * summary, the summary's downloaded-pack count is still on screen, and in Korean its description
     * is "다운로드 " too; a tap at its place lands on an empty part of the pack panel. The button's
     * description is on a node inside the one tagged `store_action`, at the same bounds.
     */
    fun storeDownloadButton(): BySelector = By.desc(text(R.string.download)).hasAncestor(By.res("store_action"))
    fun awaitActivity(type: Class<out Activity>, language: String? = null) {
        ActivityReadiness.await(context, device, 10000, type, language)
    }

    fun await(message: String, check: () -> Boolean) = await({ message }, check)
    /** [message] is built only on failure, after the last check, so it can report the final state. */
    fun await(message: () -> String, check: () -> Boolean) {
        if (!within(10000, check)) {
            capture("missing-ready-${SystemClock.uptimeMillis()}")
            throw AssertionError(message())
        }
    }
    /** Whether [check] passes within [ms], checked once more at the end. */
    fun within(ms: Long, check: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < deadline) {
            if (check()) return true
            SystemClock.sleep(25)
        }
        return check()
    }
    /** Actual IME window position, independent of whether the app received its keyboard insets. */
    fun keyboardTopOnScreen(): Int = automation().windows
        .firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        ?.let { window -> Rect().also(window::getBoundsInScreen).top }
        ?: device.displayHeight

    /**
     * Returns the same keyboard boundary observed stable for 500 ms, rather than sampling again,
     * after closing Gboard's font size notice ([KeyboardNotice]) the way a user would: a layout
     * check made while it shows judges the app against a keyboard users see only once.
     */
    fun awaitKeyboardTopOnScreen(): Int {
        val top = awaitStableKeyboardTop()
        if (!closeFontSizeNotice()) return top
        await("The keyboard notice did not close") { keyboardTopOnScreen() > top }
        return awaitStableKeyboardTop().also { println("keyboard_notice_closed top_with_notice=$top top=$it") }
    }

    /** Returns whether Gboard's font size notice was found and pressed closed. */
    private fun closeFontSizeNotice(): Boolean {
        val keyboard = automation().windows
            .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.root ?: return false
        return when (val notice = KeyboardNotice.of(KeyboardElement.of(keyboard))) {
            KeyboardNotice.None -> false
            is KeyboardNotice.Other -> {
                println("keyboard_notice_left_open labels=${notice.labels}")
                false
            }
            is KeyboardNotice.FontSizeUnclosable -> throw AssertionError(
                "Gboard's font size notice has no single close button beside its message: ${notice.labels}"
            )
            is KeyboardNotice.FontSize -> {
                device.click(notice.close.bounds.centerX(), notice.close.bounds.centerY())
                true
            }
        }
    }

    private fun awaitStableKeyboardTop(): Int {
        var top = device.displayHeight
        var changed = SystemClock.elapsedRealtime()
        await({
            val inputMethod = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            }.getOrElse { "unavailable(${it.javaClass.simpleName})" }
            val windowDetails = runCatching {
                val windows = automation().windows
                    .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                "imeWindowPresent=${windows.isNotEmpty()} " +
                    "imeWindowVisible=${windows.any { it.root?.isVisibleToUser == true }}"
            }.getOrElse {
                "imeWindowPresent=unavailable(${it.javaClass.simpleName}) " +
                    "imeWindowVisible=unavailable(${it.javaClass.simpleName})"
            }
            "Search keyboard did not finish opening: defaultInputMethod=$inputMethod $windowDetails"
        }) {
            val current = keyboardTopOnScreen()
            val now = SystemClock.elapsedRealtime()
            if (current != top) { top = current; changed = now }
            top < device.displayHeight && now - changed >= 500
        }
        return top
    }

    fun <T> onMain(block: () -> T): T {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return block()
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }
    fun resumed(): Activity = onMain {
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
    }
    fun vm(): PlayActivityViewModel = onMain { ViewModelProvider(resumed() as PlayActivity)[PlayActivityViewModel::class.java] }

    fun <T : Activity> launch(type: Class<T>, configure: Intent.() -> Unit = {}): ActivityScenario<T> {
        val scenario = ActivityScenario.launch<T>(Intent(context, type).apply(configure))
        scenarios += scenario
        awaitActivity(type)
        if (type == MainActivity::class.java) ActivityReadiness.awaitMainLibraryRead(10000)
        return scenario
    }
    fun openPlay(folder: File = pack()): ActivityScenario<PlayActivity> {
        val scenario = launch(PlayActivity::class.java) { putExtra("path", folder.path) }
        await("Pack/audio loading did not finish") { onMain { !vm().unipackLoading && !vm().soundLoadingActive && vm().uiLoaded } }
        node(descriptionSelector(R.string.menu))
        return scenario
    }
    /** Package visibility can hide Home from the target app and make UiDevice resolve Settings instead. */
    private fun launcherPackage(): String {
        val launcher = device.executeShellCommand(
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
        ).lineSequence().map(String::trim).lastOrNull { it.contains('/') }?.substringBefore('/')
        assertNotNull("Default launcher missing", launcher)
        return launcher!!
    }
    /**
     * Presses Home and waits for the launcher and [left]: what leaving must have done to the app.
     * pressHome() waits only 1 second for an accessibility event, even when Home succeeds, so use
     * key injection and check the resulting state under the usual deadline.
     */
    fun goHome(left: () -> Boolean) {
        val launcher = launcherPackage()
        assertTrue("Home key injection failed", device.pressKeyCode(android.view.KeyEvent.KEYCODE_HOME))
        await("Home did not show the launcher and leave the app") { device.currentPackageName == launcher && left() }
    }
    /** Selects the task's recent-apps card and checks whether its activity should survive or be rebuilt. */
    fun bringToFront(activity: Activity, expectSameInstance: Boolean = true) {
        if (!expectSameInstance) assertTrue("The previous activity must be destroyed before returning", onMain { activity.isDestroyed })
        val launcher = launcherPackage()
        val label = context.packageManager.getApplicationLabel(activity.applicationInfo).toString()
        // Instrumented tasks can be described by their application/activity classes instead.
        val componentLabel = "${activity.application.javaClass.name} ${activity.javaClass.name}"
        val cardLabel = Pattern.compile(listOf(label, componentLabel).joinToString("|") { Pattern.quote(it) })
        assertTrue("Recent apps key injection failed", device.pressKeyCode(android.view.KeyEvent.KEYCODE_APP_SWITCH))
        val identity = By.pkg(launcher).desc(cardLabel)
        // Newer launchers label the snapshot inside the clickable task card.
        val card = if (recentAppsNode(launcher, identity) { it.isClickable }) identity.clickable(true)
        else By.pkg(launcher).clickable(true).hasDescendant(identity)
        capture("recent-apps-before-return-${SystemClock.uptimeMillis()}")
        click(card)
        awaitActivity(activity.javaClass)
        if (expectSameInstance) assertSame("Recent apps must return to the same activity", activity, resumed())
        else assertNotSame("Recent apps must rebuild the destroyed activity", activity, resumed())
    }
    /**
     * [selector] in recent apps. Some openings of recent apps show a launcher tip (Pixel launcher:
     * "Select text and images to copy, share, and more"). While it is open the launcher exposes only
     * the tip to accessibility, so no card can be found, and a tap anywhere passes through to whatever
     * lies under it. The tip closes by itself about 10 s later; the usual wait starts again from then.
     * [read] runs on the node as found: recent apps may still be animating and rebuild its views, so a
     * node gone stale before [read] finishes is looked up again within the same wait.
     */
    private fun <T> recentAppsNode(launcher: String, selector: BySelector, read: (UiObject2) -> T): T {
        val tip = By.pkg(launcher).hasChild(By.res(launcher, "arrow"))
        var tipShownAt = 0L
        var deadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < deadline) {
            try {
                freshNode(selector)?.let { return read(it) }
            } catch (_: StaleObjectException) {
                // Replaced between lookup and read; the next iteration finds the current node.
            }
            if (freshNode(tip) != null) {
                val now = SystemClock.elapsedRealtime()
                if (tipShownAt == 0L) {
                    tipShownAt = now
                    capture("recent-apps-launcher-tip-${SystemClock.uptimeMillis()}")
                    println("Recent apps opened under a launcher tip; waiting for it to close")
                }
                if (now - tipShownAt < LAUNCHER_TIP_MS) deadline = now + 10000
            }
            SystemClock.sleep(25)
        }
        capture("missing-node-${SystemClock.uptimeMillis()}")
        throw AssertionError("Missing $selector" + if (tipShownAt != 0L) " after a launcher tip covered recent apps" else "")
    }
    fun padBounds(): List<Rect> = onMain {
        views(resumed().window.decorView).filterIsInstance<PadView>().map(::bounds)
    }
    /**
     * One pad as the display shows it: whether its LED layer holds a light (press feedback, a keyLED
     * or a guide), the colour the pad view itself draws at its centre, and the screen pixel there.
     */
    class PadOnScreen(val index: Int, val center: Point, val lit: Boolean, val drawn: Int, val shown: Int) {
        val onScreen: Boolean get() = channels(drawn).zip(channels(shown)).all { (a, b) -> kotlin.math.abs(a - b) <= PIXEL_TOLERANCE }
        override fun toString() =
            "pad ${index + 1} at ${center.x},${center.y}: view ${if (lit) "lit" else "dark"} ${rgb(drawn)}, screen ${rgb(shown)}"
        private fun channels(color: Int) = listOf(Color.red(color), Color.green(color), Color.blue(color))
        private fun rgb(color: Int) = channels(color).joinToString(",")
    }

    /** Every pad of the resumed screen, in [padBounds] order, compared with [shot] taken after reading the views. */
    fun padsOnScreen(shot: () -> Bitmap?): Pair<Bitmap, List<PadOnScreen>>? {
        val views = onMain {
            views(resumed().window.decorView).filterIsInstance<PadView>().map { pad ->
                val bounds = bounds(pad)
                val led = pad.findViewById<View>(com.kimjisub.design.R.id.led).background
                val lit = led != null && (led as? ColorDrawable)?.let { Color.alpha(it.color) != 0 } != false
                val drawing = Bitmap.createBitmap(pad.width, pad.height, Bitmap.Config.ARGB_8888)
                val drawn = try {
                    pad.draw(Canvas(drawing))
                    drawing.getPixel(pad.width / 2, pad.height / 2)
                } finally {
                    drawing.recycle()
                }
                Triple(Point(bounds.centerX(), bounds.centerY()), lit, drawn)
            }
        }
        val frame = shot() ?: return null
        return frame to views.mapIndexed { index, (center, lit, drawn) ->
            PadOnScreen(index, center, lit, drawn, frame.getPixel(center.x, center.y))
        }
    }

    /**
     * Waits for one screenshot in which exactly the pads in [lit] (indices of [padBounds]) hold a
     * light and every pad shows the colour its own view draws, then saves that screenshot as [name].
     * A press sets the light state and the pad view at once, but the display shows it only once the
     * next frame is drawn: a screenshot taken on the light state alone can still show the pad dark.
     */
    fun capturePads(name: String, lit: Set<Int>) {
        var frame: Bitmap? = null
        var pads = emptyList<PadOnScreen>()
        var screenshots = 0
        val started = SystemClock.elapsedRealtime()
        try {
            await({ "Screen did not show exactly pads $lit lit for $name; differing: ${pads.filter { it.lit != (it.index in lit) || !it.onScreen }}" }) {
                frame?.recycle()
                frame = null
                val read = padsOnScreen { automation().takeScreenshot() } ?: return@await false
                screenshots++
                frame = read.first
                pads = read.second
                pads.isNotEmpty() && pads.all { it.lit == (it.index in lit) && it.onScreen }
            }
            println("Pads on screen $name after $screenshots screenshots, ${SystemClock.elapsedRealtime() - started} ms: " +
                "lit ${pads.filter { it.index in lit }}")
            val shot = checkNotNull(frame)
            assertTrue("Screenshot was not saved", TestCaptures.save(device, "$CAPTURES/$name.png") { file ->
                file.outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            })
        } finally {
            frame?.recycle()
        }
    }

    fun views(view: View): List<View> = buildList {
        if (view.visibility == View.VISIBLE) {
            add(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) addAll(views(view.getChildAt(i)))
        }
    }
    fun bounds(view: View): Rect {
        val origin = IntArray(2).also(view::getLocationOnScreen)
        return Rect(origin[0], origin[1], origin[0] + view.width, origin[1] + view.height)
    }
    fun ready(): Boolean = onMain {
        val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull()
        activity is PlayActivity && vm().uiLoaded && !vm().soundLoadingActive && !vm().unipackLoading
    }
    fun openLibraryPack() {
        fun row(): UiObject2 = device.findObjects(By.text(TITLE)).firstNotNullOfOrNull { title ->
            var current: UiObject2? = title
            while (current != null && !current.isClickable) current = current.parent
            current
        } ?: throw AssertionError("No clickable pack row")
        row().click()
        node(By.desc(text(R.string.cd_more)))
        SystemClock.sleep(400) // Play fades in with the chosen pack's panel
        click(By.res("main_play"))
        await("Library pack did not open", ::ready)
    }
    fun tapPad(index: Int) {
        val bounds = padBounds()[index]
        assertTrue(device.click(bounds.centerX(), bounds.centerY()))
    }
    fun options() {
        clickDescription(R.string.menu)
        node(By.text(text(R.string.autoPlay)))
    }
    /** Picks a play option, then waits for the panel to go: while it closes it still takes touches meant for the pads. */
    fun chooseOption(id: Int) {
        options()
        clickText(id)
        await("Options remained on screen") { !has(By.text(text(id))) }
    }
    /**
     * Waits until the screen shows more than black. After a navigation overlay change and a rotation,
     * System UI on an Android 12 One UI phone took up to 35 seconds to lay out its navigation bar
     * again. Until it did, every screenshot was black and a tap on the app was lost, while the app's
     * own window already read as laid out, focused and holding its new insets. Checks of what the
     * screen shows wait this out before reading or pressing anything.
     */
    fun awaitScreenDrawn(name: String) {
        val started = SystemClock.elapsedRealtime()
        var screenshots = 0
        val drawn = within(SCREEN_DRAWN_WAIT_MS) {
            screenshots++
            val shot = automation().takeScreenshot() ?: return@within false
            try {
                !isBlack(shot)
            } finally {
                shot.recycle()
            }
        }
        val waited = SystemClock.elapsedRealtime() - started
        if (!drawn) {
            capture("missing-drawn-$name-${SystemClock.uptimeMillis()}")
            throw AssertionError("Screen stayed black for ${waited}ms before $name" + SystemWindowState.describeNotResponding(device))
        }
        if (screenshots > 1) println("screen_drawn $name after $screenshots screenshots, $waited ms")
    }

    fun capture(name: String) {
        val folder = CAPTURES
        assertTrue("Screenshot was not saved", TestCaptures.screenshot(device, "$folder/$name.png"))
        if (name.startsWith("missing-")) {
            TestCaptures.save(device, "$folder/$name-windows.txt") {
                it.writeText(device.executeShellCommand("dumpsys window windows"))
                true
            }
            ActivityReadiness.captureState(context, device, folder, name)
        }
    }
    fun pack() = File(workspace, PACK_ID)
    fun install(): File {
        val source = TestUniPack.install(context)
        val target = pack()
        target.deleteRecursively()
        assertTrue(source.renameTo(target))
        File(target, "info").writeText(File(target, "info").readText().replace(TestUniPack.TITLE, TITLE))
        File(target, "sounds/silence2.wav").writeBytes(File(target, "sounds/silence.wav").readBytes())
        File(target, "keySound").writeText(File(target, "keySound").readLines().joinToString("\n") {
            if (it.startsWith("2 ")) it.replace("silence.wav", "silence2.wav") else it
        } + "\n")
        File(target, "keyLED/1 1 1 1").writeText("o 1 1 a 5\nd 1500\nf 1 1\n")
        return target
    }
    fun zip(): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            pack().walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach {
                zip.putNextEntry(ZipEntry(it.relativeTo(pack()).invariantSeparatorsPath))
                zip.write(it.readBytes())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
    fun assertDedicatedWorkspace() {
        val unknown = workspace.listFiles().orEmpty().filter { it.isDirectory && it.name !in IDS }
        assertTrue("Use a dedicated test installation; existing packs: ${unknown.map { it.name }}", unknown.isEmpty())
    }
    fun assertEmptyLibrary() {
        val packs = WorkspaceManager(context).availableWorkspaces.flatMap {
            assertNotNull("Cannot inspect workspace for empty-library test: ${it.file}", it.file.listFiles())
            WorkspaceManager.packFolders(it.file)
        }
        assertTrue("Empty-library test requires no packs; existing packs: ${packs.map { it.absolutePath }}", packs.isEmpty())
    }
    fun cleanPacks() {
        for (id in IDS) {
            File(workspace, id).deleteRecursively()
            repo.delete(id)
        }
    }
    fun close() {
        scenarios.asReversed().forEach { it.close() }
        scenarios.clear()
        onMain {
            for (stage in Stage.values()) {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).toList()
                    .filter { it.packageName == context.packageName }.forEach { it.finish() }
            }
        }
        instrumentation.waitForIdleSync()
        // The next test's process saves the rotation the display shows when it starts (see there).
        // A failed restore still fails the test, but must not leave this test's packs for the next one.
        try {
            DisplaySettings.restoreLockedRotation(device, context, lockedRotationAtStart)
        } finally {
            cleanPacks()
        }
    }
    companion object {
        const val PACK_ID = "basefeatures-pack"
        private const val SCREEN_DRAWN_WAIT_MS = 60000L
        private const val BLACK_CHANNEL_MAX = 8
        private const val BLACK_SAMPLE_STEP = 16

        /** Whether every sampled pixel of [shot] is black. */
        internal fun isBlack(shot: Bitmap): Boolean {
            val row = IntArray(shot.width)
            for (y in 0 until shot.height step BLACK_SAMPLE_STEP) {
                shot.getPixels(row, 0, shot.width, 0, y, shot.width, 1)
                for (x in row.indices step BLACK_SAMPLE_STEP) {
                    val pixel = row[x]
                    if (maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) > BLACK_CHANNEL_MAX) return false
                }
            }
            return true
        }
        private const val CAPTURES = "basefeatures-captures"
        // Allows rounding of a colour channel in the screenshot; the default theme's pressed and dark pads differ by 16 or more.
        private const val PIXEL_TOLERANCE = 3
        // The launcher tip over recent apps closes by itself after 10 s; this leaves room for its fade.
        private const val LAUNCHER_TIP_MS = 15000L
        const val TITLE = "Base Features Synthetic Pack"
        const val STORE_ID = "basefeatures-store"
        // Earlier versions of this suite installed a pack here; a device they stopped on still has it.
        private const val OLD_SHARE_ID = "Base Features Synthetic Pack #basefeatures-share"
        val IDS = setOf(PACK_ID, STORE_ID, OLD_SHARE_ID, TestUniPack.FOLDER_NAME, "basefeatures-file")
    }
}
