package com.kimjisub.launchpad

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.ViewGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.FontCappedActivity
import com.kimjisub.launchpad.activity.MAX_FONT_SCALE
import com.kimjisub.launchpad.activity.SettingsActivity
import com.kimjisub.launchpad.activity.cappedFontScale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * The app's screens follow the system font size up to [MAX_FONT_SCALE] and draw at that size above
 * it. Text is measured as laid out on the screen, in a dialog and in a popup opened from it, and for
 * views through the screen's display metrics, which carry Android 14's non-linear scaling.
 */
@RunWith(AndroidJUnit4::class)
class FontScaleCapTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app: Context = instrumentation.targetContext
    private lateinit var originalScale: String
    private lateinit var originalLanguage: String

    @Before fun saveSettings() {
        originalScale = device.executeShellCommand("settings get system font_scale").trim()
        originalLanguage = AppLanguage.get()
    }

    @After fun restoreSettings() {
        device.executeShellCommand(if (originalScale == "null") "settings delete system font_scale"
            else "settings put system font_scale $originalScale")
        AppLanguage.set(originalLanguage)
    }

    @Test fun capIsTheLargestAndroid13Step() {
        assertEquals(1.3f, MAX_FONT_SCALE, 0f)
    }

    /** A screen added later must not miss the cap. */
    @Test fun everyAppScreenAppliesTheCap() {
        val flags = PackageManager.GET_ACTIVITIES
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName, flags)
        }
        val ours = info.activities.orEmpty().map { it.name }.filter { it.startsWith("com.kimjisub.") }
        assertTrue("No app screens found: $ours", ours.size >= 10)
        val missing = ours.filterNot { FontCappedActivity::class.java.isAssignableFrom(Class.forName(it)) }
        assertEquals("Screens without the font size cap", emptyList<String>(), missing)
    }

    /** A fresh launch at each setting, as when the app is opened again after the setting changed. */
    @Test fun textStopsGrowingAtTheCapOnOpen() {
        val atCap = mutableMapOf<String, Float>()
        // The cap first, so the settings above it can be compared with what it drew.
        for (scale in listOf(MAX_FONT_SCALE, 0.85f, 1f, 1.15f, 1.29f, 1.5f, 1.8f, 2f)) {
            setSystemScale(scale)
            ActivityScenario.launch(SettingsActivity::class.java).use {
                val sizes = measure(awaitScreen(scale))
                println("font_scale=$scale app=${cappedFontScale(scale)} sizes=$sizes")
                if (scale == MAX_FONT_SCALE) atCap.putAll(sizes)
                checkSizes(scale, sizes, atCap)
            }
        }
    }

    /** The screens handle font size changes themselves, so a change while one is open must move the cap too. */
    @Test fun capFollowsChangesWhileTheScreenIsOpen() {
        setSystemScale(MAX_FONT_SCALE)
        val atCap = mutableMapOf<String, Float>()
        ActivityScenario.launch(SettingsActivity::class.java).use {
            var screen = awaitScreen(MAX_FONT_SCALE)
            atCap.putAll(measure(screen))
            var previous = MAX_FONT_SCALE
            for (scale in listOf(1f, 2f, 1.5f, 1.15f, 2f, 1f)) {
                setSystemScale(scale)
                // Time for a recreation that should not happen to show.
                SystemClock.sleep(SETTLE_MS)
                val next = awaitScreen(scale)
                val sizes = measure(next)
                println("running $previous -> $scale app=${onMain { next.resources.configuration.fontScale }} recreated=${next !== screen} sizes=$sizes")
                checkSizes(scale, sizes, atCap)
                // Only a change across the cap recreates the screen.
                if ((previous > MAX_FONT_SCALE) != (scale > MAX_FONT_SCALE)) {
                    assertNotSame("Screen kept for a change across the cap, $previous to $scale", screen, next)
                } else {
                    assertSame("Screen recreated for a change on one side of the cap, $previous to $scale", screen, next)
                }
                screen = next
                previous = scale
            }
        }
    }

    /** Rotation and the app's own language are other configuration changes the capped screen must keep. */
    @Test fun capSurvivesRotationAndAppLanguage() {
        setSystemScale(2f)
        ActivityScenario.launch(SettingsActivity::class.java).use {
            val screen = awaitScreen(2f)
            for (orientation in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)) {
                instrumentation.runOnMainSync { screen.requestedOrientation = orientation }
                instrumentation.waitForIdleSync()
                SystemClock.sleep(1000)
                val now = awaitScreen(2f)
                assertSame("Rotation recreated the screen", screen, now)
                val sizes = measure(now)
                println("orientation=$orientation sizes=$sizes")
            }
            val language = if (app.resources.configuration.locales[0].language == "ko") "en" else "ko"
            AppLanguage.set(language)
            val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
            while (true) {
                val config = onMain { resumed().resources.configuration }
                if (config.locales[0].language == language && abs(config.fontScale - MAX_FONT_SCALE) < 0.001f) break
                if (SystemClock.uptimeMillis() > deadline) fail("App language $language with the cap was not applied: $config")
                SystemClock.sleep(100)
            }
            println("language=$language api=${Build.VERSION.SDK_INT} sizes=${measure(onMain { resumed() })}")
        }
    }

    private fun setSystemScale(scale: Float) {
        device.executeShellCommand("settings put system font_scale $scale")
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (abs(app.resources.configuration.fontScale - scale) > 0.001f) {
            if (SystemClock.uptimeMillis() > deadline) fail("System font scale $scale did not reach the app process")
            SystemClock.sleep(50)
        }
    }

    /** The resumed screen once it draws with the capped value of [scale]. */
    private fun awaitScreen(scale: Float): Activity {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (true) {
            val screen = onMain { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull() }
            if (screen != null && abs(onMain { screen.resources.configuration.fontScale } - cappedFontScale(scale)) < 0.001f) {
                instrumentation.waitForIdleSync()
                return screen
            }
            if (SystemClock.uptimeMillis() > deadline) {
                fail("Screen font scale for $scale: ${screen?.let { onMain { it.resources.configuration.fontScale } }}, wanted ${cappedFontScale(scale)}")
            }
            SystemClock.sleep(100)
        }
    }

    private fun resumed(): Activity =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()

    /**
     * Font size in px and laid-out line height in px of [SIZES] on the screen, in a dialog and in a
     * popup over it, and the px a view's sp text gets from the screen's display metrics.
     */
    private fun measure(screen: Activity): Map<String, Float> {
        val sizes = ConcurrentHashMap<String, Float>()
        var probe: ComposeView? = null
        instrumentation.runOnMainSync {
            probe = ComposeView(screen).apply {
                setContent {
                    Column { Samples("screen", sizes) }
                    Dialog(onDismissRequest = {}) { Column { Samples("dialog", sizes) } }
                    Popup { Column { Samples("popup", sizes) } }
                }
            }
            screen.addContentView(probe, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            for (sp in SIZES) {
                sizes["view_$sp"] = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), screen.resources.displayMetrics)
            }
        }
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (sizes.size < SIZES.size * 7) {
            if (SystemClock.uptimeMillis() > deadline) fail("Text was not laid out in every window: ${sizes.keys}")
            SystemClock.sleep(50)
        }
        instrumentation.runOnMainSync { (probe!!.parent as ViewGroup).removeView(probe) }
        instrumentation.waitForIdleSync()
        return sizes.toSortedMap()
    }

    @Composable
    private fun Samples(window: String, sizes: MutableMap<String, Float>) {
        for (sp in SIZES) {
            Text("Aa가", fontSize = sp.sp, onTextLayout = { layout: TextLayoutResult ->
                // A dialog's first pass can lay text out before the window has a size; only a drawn line counts.
                if (layout.size.height > 0) {
                    sizes["${window}_font_$sp"] = with(layout.layoutInput.density) { layout.layoutInput.style.fontSize.toPx() }
                    sizes["${window}_line_$sp"] = layout.size.height.toFloat()
                }
            })
        }
    }

    /**
     * Within the cap the screen's text matches the system's own size for the setting; above it,
     * what the cap drew.
     */
    private fun checkSizes(scale: Float, sizes: Map<String, Float>, atCap: Map<String, Float>) {
        if (scale <= MAX_FONT_SCALE) {
            val system = Density(app)
            for (sp in SIZES) {
                val expected = with(system) { sp.sp.toPx() }
                for (key in listOf("screen_font_$sp", "dialog_font_$sp", "popup_font_$sp")) {
                    assertEquals("$key at $scale", expected, sizes.getValue(key), 0.01f)
                }
                // Below Android 14 views scale linearly while Compose brings its own non-linear table,
                // so a view is compared with the system's view size.
                val view = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), app.resources.displayMetrics)
                assertEquals("view_$sp at $scale", view, sizes.getValue("view_$sp"), 0.01f)
            }
        } else {
            for ((key, value) in atCap) assertEquals("$key at $scale", value, sizes.getValue(key), 0.01f)
        }
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private companion object {
        val SIZES = listOf(12, 16, 24)
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 1_000L
    }
}
