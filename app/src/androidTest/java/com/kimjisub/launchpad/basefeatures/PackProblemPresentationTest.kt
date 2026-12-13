package com.kimjisub.launchpad.basefeatures

import androidx.test.uiautomator.By
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.activity.PlayActivity
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** These same inputs also capture the previous screen before asserting the approved behaviour. */
class PackProblemPresentationTest {
    @Test fun unreadLedFileNameIsListedOnce() = withScreen("en") { screen ->
        val name = "broken animation name"
        File(screen.pack(), "keyLED/$name").writeText("on 1 1 a 5\n")
        screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
        screen.await("Pack not ready") { screen.onMain { screen.vm().uiLoaded } }
        screen.click(By.res("play_indicator_problem"))
        screen.click(By.res("menu_pack_issues"))
        val list = screen.node(By.res("menu_pack_issue_list"))
        screen.capture("pack-unread-led-file-name-en")
        assertEquals("An invalid file name must appear once", 1, list.findObjects(By.text(name)).size)
    }
	@Test fun unreadLinesEnglish() = unread("en")
	@Test fun unreadLinesKorean() = unread("ko")
	@Test fun unopenablePackEnglish() = cannotOpen("en")
	@Test fun unopenablePackKorean() = cannotOpen("ko")
	@Test fun startFailureActionsEnglish() = startFailures("en")
	@Test fun startFailureActionsKorean() = startFailures("ko")
	@Test fun brokenThemeReturnsToDefaultWithoutANotice() = withScreen("en") { screen ->
		val preferences = com.kimjisub.launchpad.manager.PreferenceManager(screen.context)
		val original = preferences.selectedTheme
		try {
			preferences.selectedTheme = "zip://missing-theme"
			screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
			screen.await("Default theme did not load") { screen.onMain { screen.vm().uiLoaded } }
			assertEquals(screen.context.packageName, preferences.selectedTheme)
			assertFalse(screen.has(By.textContains("zip://missing-theme")))
			screen.capture("pack-theme-reset-en")
		} finally { preferences.selectedTheme = original }
	}

	/** Injected failure states check presentation and retry, without exhausting the device's memory. */
	private fun startFailures(language: String) = withScreen(language) { screen ->
		val scenario = screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
		screen.await("Pack not ready") { screen.onMain { screen.vm().uiLoaded } }
		for ((kind, title) in listOf("memory" to R.string.pack_problem_memory, "start" to R.string.pack_problem_start, "audio" to R.string.pack_problem_audio)) {
			screen.onMain {
				PlayActivity::class.java.getDeclaredMethod("showStartFailure", Int::class.javaPrimitiveType!!)
					.apply { isAccessible = true }.invoke(screen.resumed(), title)
			}
			screen.node(By.text(screen.text(title)))
			screen.capture("pack-start-$kind-$language")
			if (kind == "memory") { scenario.recreate(); screen.node(By.text(screen.text(title))) }
			val before = screen.onMain { screen.vm() }
			screen.click(By.res("pack_problem_primary"))
			screen.await("Open again did not reload the pack") { runCatching { screen.onMain { screen.vm() !== before && screen.vm().uiLoaded } }.getOrDefault(false) }
			assertFalse(screen.onMain { screen.resumed().isFinishing })
		}
	}


	private fun withScreen(language: String, block: (FeatureScreen) -> Unit) {
		val original = AppLanguage.get()
		val screen = FeatureScreen()
		ActivityReadiness.wakeForTest(screen.device)
		try {
			screen.assertDedicatedWorkspace()
			AppLanguage.set(language)
			screen.cleanPacks()
			screen.install()
			block(screen)
		} finally { screen.close(); AppLanguage.set(original) }
	}

	private fun unread(language: String) = withScreen(language) { screen ->
		File(screen.pack(), "keySound").writeText("1 1 1 silence.wav\n  bad 1 1 silence.wav  \n1 1 2 missing.wav\n")
		screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
		screen.await("Pack not read") { runCatching { screen.onMain { screen.vm().unipack.errorDetail != null && !screen.vm().unipackLoading } }.getOrDefault(false) }
		screen.node(By.res("play_indicator_problem"))
		screen.capture("pack-unread-$language")
		assertFalse("A partial pack must start without a warning dialog", screen.has(By.text(screen.text(R.string.warning))))
		val line = if (language == "ko") "읽지 못한 줄 2" else "2 lines not read"
		screen.click(By.res("play_indicator_problem"))
		screen.node(By.text(line))
		screen.capture("pack-unread-menu-$language")
		screen.click(By.res("menu_pack_issues"))
		screen.node(By.res("menu_pack_issue_list"))
		screen.node(By.descContains("bad 1 1 silence.wav"))
		screen.node(By.descContains(if (language == "ko") "2번 줄" else "Line 2"))
		val guide = screen.node(By.res("pack_issue_guide"))
		val density = screen.context.resources.displayMetrics.density
		assertTrue("Guide target must be at least 48dp", guide.visibleBounds.height() / density >= 48f)
		println("Guide target ($language): ${guide.visibleBounds.width() / density} × ${guide.visibleBounds.height() / density} dp")
		screen.capture("pack-unread-details-$language")
		assertFalse(screen.has(By.textContains("format is incorrect")))
		screen.clickDescription(R.string.menu_back)
		screen.node(By.res("menu_pack_issues"))
	}

	private fun cannotOpen(language: String) = withScreen(language) { screen ->
		File(screen.pack(), "keySound").delete()
		screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
		screen.await("Pack not read") { runCatching { screen.onMain { screen.vm().unipack.criticalError && !screen.vm().unipackLoading } }.getOrDefault(false) }
		screen.node(By.text(if (language == "ko") "이 팩을 열 수 없어요" else "Can't open this pack"))
		screen.capture("pack-unopenable-$language")
		screen.node(By.text(if (language == "ko") "이 팩을 열 수 없어요" else "Can't open this pack"))
		assertFalse(screen.has(By.textContains("doesn't exist")))
		screen.click(By.res("pack_problem_secondary"))
		// A rejected pack does not read info, so its displayed name remains the folder name.
		screen.node(By.text(screen.text(R.string.deletePackTitle).format(FeatureScreen.PACK_ID)))
		screen.capture("pack-delete-confirm-$language")
		assertTrue(screen.pack().exists())
		screen.clickText(R.string.cancel)
		assertTrue(screen.pack().exists())
		screen.click(By.res("pack_problem_secondary"))
		val activity = screen.onMain { screen.resumed() }
		screen.clickText(R.string.delete)
		screen.await("Pack was not deleted after confirmation") { !screen.pack().exists() && screen.onMain { activity.isFinishing } }
	}
}
