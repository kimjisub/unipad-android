package com.kimjisub.launchpad.basefeatures

import androidx.compose.runtime.MutableState
import androidx.test.uiautomator.By
import com.kimjisub.launchpad.AppLanguage
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ActivityReadiness
import com.kimjisub.launchpad.activity.PlayActivity
import org.junit.Assert.*
import org.junit.Test

/** Injects the memory-result state; it deliberately does not exhaust shared phone memory. */
class ThemeFailurePresentationTest {
	@Test fun memoryResultEnglish() = memory("en")
	@Test fun memoryResultKorean() = memory("ko")

	private fun memory(language: String) {
		val screen = FeatureScreen()
		ActivityReadiness.wakeForTest(screen.device)
		val original = AppLanguage.get()
		try {
			screen.assertDedicatedWorkspace()
			AppLanguage.set(language)
			screen.cleanPacks(); screen.install()
			screen.launch(PlayActivity::class.java) { putExtra("path", screen.pack().path) }
			screen.await("Pack not ready") { screen.onMain { screen.vm().uiLoaded } }
			screen.onMain {
				val activity = screen.resumed()
				fun set(name: String, value: Any?) {
					@Suppress("UNCHECKED_CAST")
					val state = PlayActivity::class.java.getDeclaredField(name + "\$delegate")
						.apply { isAccessible = true }.get(activity) as MutableState<Any?>
					state.value = value
				}
				// A theme that ran out of memory leaves neither pads nor a loading indicator behind the dialog.
				set("startReady", false)
				set("theme", null)
				screen.vm().unipackLoading = false
				set("showRestartDialog", true)
			}
			screen.node(By.text(if (language == "ko") "메모리가 부족해요" else "Not enough memory"))
			screen.capture("theme-memory-$language")
			screen.node(By.text(if (language == "ko") "메모리가 부족해요" else "Not enough memory"))
			screen.node(By.text(if (language == "ko") "앱 다시 시작" else "Restart app"))
			// Close is the dialog's secondary filled action, not a blue text button.
			screen.node(By.res("theme_memory_close"))
			screen.clickText(R.string.close)
		} finally { screen.close(); AppLanguage.set(original) }
	}
}
