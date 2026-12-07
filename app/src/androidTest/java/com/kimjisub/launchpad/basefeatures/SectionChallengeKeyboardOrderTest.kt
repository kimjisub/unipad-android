package com.kimjisub.launchpad.basefeatures

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.IntRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.SettingsActivity
import com.kimjisub.launchpad.ui.compose.ChallengeForm
import com.kimjisub.launchpad.ui.compose.SectionChallengeOverlay
import com.kimjisub.launchpad.unipack.challenge.FoundSection
import com.kimjisub.launchpad.unipack.challenge.ListedSection
import com.kimjisub.launchpad.unipack.challenge.Section
import com.kimjisub.launchpad.unipack.challenge.SectionFingerprint
import com.kimjisub.launchpad.unipack.challenge.SectionTarget
import com.kimjisub.launchpad.viewmodel.SectionChallenge
import com.kimjisub.launchpad.viewmodel.SectionChallenge.Phase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The card that covers a small play area draws its main action last, at the end of the row. A
 * keyboard still reaches the actions main first: on the paused card Tab goes from the title to
 * Continue, Start over and Back to free play, then round to the title, and Enter on the first
 * continues the attempt.
 */
@RunWith(AndroidJUnit4::class)
class SectionChallengeKeyboardOrderTest {
	@get:Rule val compose = createAndroidComposeRule<SettingsActivity>()
	private val device get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private val target = SectionTarget(0, 0, 0)
	private val found = FoundSection(
		ListedSection(1, 0, 0, 1, 2, SectionFingerprint("l", "s")),
		Section(0, 0, 1, listOf(target, target.copy(num = 1))),
	)
	private val challenge = SectionChallenge(scope, object : SectionChallenge.Host {
		override suspend fun findSection() = found
		override suspend fun prepare(found: FoundSection) = SectionChallenge.Preparation.READY
		override fun outputToken() = 1
		override fun silence() = Unit
		override fun enter(found: FoundSection) = Unit
		override suspend fun leave() = true
		override fun left() = Unit
		override fun dropTouches() = Unit
		override fun play(target: SectionTarget) = true
		override fun release(x: Int, y: Int) = Unit
		override fun requestOutput() = true
		override fun closeScreen() = Unit
	})

	@After fun tearDown() = scope.cancel()

	private fun named(id: Int): SemanticsMatcher {
		val name = compose.activity.getString(id)
		return hasText(name) or hasContentDescription(name)
	}

	// The title merges into the card's backdrop, so it is found in the unmerged tree; a button keeps
	// its own merged node with its label.
	private fun assertFocused(matcher: SemanticsMatcher, step: String, unmerged: Boolean = false) {
		compose.waitForIdle()
		compose.onNode(isFocused(), useUnmergedTree = unmerged).assert(matcher, { step })
	}

	private fun press(keyCode: Int, meta: Int = 0) {
		assertTrue("key $keyCode injection failed", device.pressKeyCode(keyCode, meta))
		compose.waitForIdle()
	}

	@Test fun tabMeetsThePausedCardsActionsMainFirst() {
		compose.runOnUiThread {
			compose.activity.setContent {
				SectionChallengeOverlay(
					challenge, "Pack", rows = 8, columns = 8,
					pads = IntRect(0, 0, 640, 640), free = IntRect(640, 0, 760, 640),
					form = ChallengeForm.NARROW, modifier = Modifier.fillMaxSize(),
				)
			}
			challenge.packOpened(); challenge.open(); challenge.prepare()
		}
		compose.waitUntil(5_000) { challenge.phase == Phase.READY }
		compose.runOnUiThread { challenge.start(); challenge.pause() }
		compose.waitUntil(5_000) { challenge.phase == Phase.PAUSED }

		val title = hasTestTag("challenge_title")
		assertFocused(title, "a new card takes focus with its title", unmerged = true)
		press(KeyEvent.KEYCODE_TAB)
		assertFocused(named(R.string.challenge_continue), "Tab from the title")
		press(KeyEvent.KEYCODE_TAB)
		assertFocused(named(R.string.challenge_start_over), "second Tab")
		press(KeyEvent.KEYCODE_TAB)
		assertFocused(named(R.string.challenge_back_to_free_play), "third Tab")
		press(KeyEvent.KEYCODE_TAB)
		assertFocused(title, "Tab after the last action", unmerged = true)
		press(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON)
		assertFocused(named(R.string.challenge_back_to_free_play), "Shift+Tab from the title")
		press(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON)
		assertFocused(named(R.string.challenge_start_over), "second Shift+Tab")
		press(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON)
		assertFocused(named(R.string.challenge_continue), "third Shift+Tab")

		press(KeyEvent.KEYCODE_ENTER)
		compose.waitUntil(5_000) { challenge.phase != Phase.PAUSED }
		assertEquals("Enter on the first action continues", Phase.RUNNING, challenge.phase)
	}
}
