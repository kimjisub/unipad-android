package com.kimjisub.launchpad

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.MidiSelectActivity
import com.kimjisub.launchpad.ui.compose.moveScreenReaderFocusToFocused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.Timeout
import org.junit.runners.model.Statement

/**
 * [moveScreenReaderFocusToFocused] on a page whose title starts off screen, as on a panel sliding in. TalkBack is
 * on, since Compose gives no screen reader focus without one; the frames are stepped by hand, and the
 * focus is moved as TalkBack moves it, through the view's accessibility nodes.
 */
class ScreenReaderFocusTest {
    private val compose = createAndroidComposeRule<MidiSelectActivity>()
    private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val talkBack = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                ActivityReadiness.wakeForTest(device)
                ScreenReader.with(device) { base.evaluate() }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(Timeout.seconds(120)).around(talkBack).around(compose)

    private lateinit var view: View
    private val titleFocus = FocusRequester()
    private val otherFocus = FocusRequester()
    private var pageOpen by mutableStateOf(false)
    private var titleOnScreen by mutableStateOf(false)
    private var backdropShown by mutableStateOf(false)
    private var ended = false

    /** A page that opens with its title off screen, while the screen reader is on the button that opens it. */
    @Before fun openThePage() {
        compose.runOnUiThread {
            compose.activity.setContent {
                view = LocalView.current
                Box(Modifier.fillMaxSize()) {
                    if (backdropShown) Box(Modifier.fillMaxSize().semantics { contentDescription = BACKDROP })
                    Item(OPENER, Modifier.align(Alignment.TopStart))
                    if (pageOpen) {
                        Item(OTHER, Modifier.align(Alignment.BottomStart).focusRequester(otherFocus).focusable())
                        Item(TITLE, Modifier.align(Alignment.Center).offset(x = if (titleOnScreen) 0.dp else 5000.dp)
                            .focusRequester(titleFocus).focusable())
                        LaunchedEffect(Unit) {
                            titleFocus.requestFocus()
                            view.moveScreenReaderFocusToFocused()
                            ended = true
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        moveReaderTo(OPENER)
        change { pageOpen = true }
        assertFalse("The hand-over gave up on a title still off screen", ended)
        assertEquals(OPENER, readerIsOn())
    }

    @Test fun aTitleComingOnScreenLaterTakesTheFocusOnce() {
        change { titleOnScreen = true }
        assertEquals(TITLE, readerIsOn())
        assertTrue("The hand-over went on after the title took the focus", ended)
    }

    @Test fun aFocusTheReaderDroppedOnTheBackdropIsStillHandedOver() {
        change { backdropShown = true }
        moveReaderTo(BACKDROP)
        change { titleOnScreen = true }
        assertEquals(TITLE, readerIsOn())
    }

    @Test fun aFocusTheUserMovedElsewhereStaysThere() {
        moveReaderTo(OTHER)
        change { titleOnScreen = true }
        assertEquals(OTHER, readerIsOn())
        assertTrue("The hand-over still waits to take the focus", ended)
    }

    @Test fun aKeyboardFocusMovedElsewhereEndsTheHandOver() {
        change { otherFocus.requestFocus() }
        assertTrue("The hand-over goes on after the keyboard focus left the title", ended)
        change { titleOnScreen = true }
        assertEquals(OPENER, readerIsOn())
    }

    @Test fun closingThePageEndsTheHandOver() {
        change { pageOpen = false }
        change { titleOnScreen = true }
        assertEquals(OPENER, readerIsOn())
    }

    @Test fun aTitleThatNeverComesIsGivenUp() {
        compose.mainClock.advanceTimeBy(2500)
        assertTrue("The hand-over goes on without end", ended)
        change { titleOnScreen = true }
        assertEquals(OPENER, readerIsOn())
    }

    @Composable
    private fun Item(name: String, modifier: Modifier) =
        Box(modifier.size(80.dp).semantics { contentDescription = name })

    /** Applies [block] and lets the screen draw it, with a few frames for the hand-over to notice. */
    private fun change(block: () -> Unit) {
        compose.runOnUiThread(block)
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        compose.waitForIdle()
    }

    private fun moveReaderTo(name: String) {
        val id = compose.onNodeWithContentDescription(name).fetchSemanticsNode().id
        compose.runOnUiThread { view.accessibilityNodeProvider.performAction(id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
        assertEquals(name, readerIsOn())
    }

    private fun readerIsOn(): String? = compose.runOnUiThread<String?> {
        view.accessibilityNodeProvider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.contentDescription?.toString()
    }

    private companion object {
        const val OPENER = "opener"
        const val TITLE = "title"
        const val OTHER = "other"
        const val BACKDROP = "backdrop"
    }
}
