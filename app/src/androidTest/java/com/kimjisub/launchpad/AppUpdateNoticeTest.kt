package com.kimjisub.launchpad

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.manager.PlayAppUpdateSource
import com.kimjisub.launchpad.manager.PreferenceAppUpdateStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The pack list's new-version notice against Play's own fake update manager, through the real
 * Play adapter. The fake never shows Play's screens or restarts the app, so this does not replace
 * a real Play download and install with two uploaded builds.
 */
@RunWith(AndroidJUnit4::class)
class AppUpdateNoticeTest : BaseUITest() {
	private lateinit var play: FakeAppUpdateManager

	@Before
	fun installFakePlay() {
		PreferenceAppUpdateStore(context).apply {
			lastAutoCheckAt = null
			declinedAt = null
			installPostponedAt = null
			downloadRequested = false
		}
		onMain { play = FakeAppUpdateManager(context) }
		MainActivity.appUpdateSourceForTest = { launcher -> PlayAppUpdateSource(play, launcher) }
	}

	@After
	fun removeFakePlay() {
		MainActivity.appUpdateSourceForTest = null
	}

	@Test
	fun downloadAndInstallAreSeparateChoices() {
		onMain { play.setUpdateAvailable(NEWER_BUILD) }
		launchToMainScreen()
		assertTrue("new-version card did not appear", waitForText(R.string.update_offer_title))
		takeScreenshot("update_offer")

		click(R.string.update_download)
		assertTrue("Play consent did not open", waitUntil { onMain { play.isConfirmationDialogVisible } })
		onMain {
			play.userAcceptsUpdate()
			// The fake takes sizes only once its download has started.
			play.downloadStarts()
			play.setTotalBytesToDownload(1000)
			play.setBytesDownloaded(400)
		}
		assertTrue("download progress not shown", waitForText(R.string.update_downloading_title))
		takeScreenshot("update_downloading")
		openNotice()
		assertTrue("download percentage not shown", waitUntil(5000L) { findText("40%") != null })
		device.pressBack()
		assertTrue(device.wait(Until.gone(By.res("app_update_dialog")), 5000L))

		onMain { play.downloadCompletes() }
		assertTrue("ready card did not appear", waitForText(R.string.update_ready_title))
		takeScreenshot("update_ready")
		assertFalse("finished download installed on its own", onMain { play.isInstallSplashScreenVisible })

		click(R.string.update_install)
		assertTrue("install was not requested", waitUntil { onMain { play.isInstallSplashScreenVisible } })
	}

	@Test
	fun downloadFinishingDuringPlayWaitsForTheList() {
		onMain { play.setUpdateAvailable(NEWER_BUILD) }
		launchToMainScreen()
		acceptDownload()

		playTestPackWithOneTap()
		onMain {
			play.downloadStarts()
			play.setTotalBytesToDownload(1000)
			play.setBytesDownloaded(1000)
			play.downloadCompletes()
		}
		Thread.sleep(1500)
		assertTrue("play screen was left", isOnPlayScreen())
		assertFalse("ready notice shown over the play screen", device.hasObject(By.text(str(R.string.update_ready_title))))
		assertFalse(onMain { play.isInstallSplashScreenVisible })

		quitPlayToMain()
		device.findObject(testPackPlayButton())?.let { device.pressBack() }
		assertTrue("ready card did not appear back on the list", waitForText(R.string.update_ready_title))
		assertFalse(onMain { play.isInstallSplashScreenVisible })
	}

	@Test
	fun selectingAPackHidesTheCard() {
		onMain { play.setUpdateAvailable(NEWER_BUILD) }
		launchToMainScreen()
		assertTrue(waitForText(R.string.update_offer_title))

		selectTestPack()
		assertTrue(device.wait(Until.gone(By.text(str(R.string.update_offer_title))), 5000L))
		device.pressBack()
		assertTrue("card did not come back after deselecting", waitForText(R.string.update_offer_title))
	}

	@Test
	fun laterRestsAcrossRestartButTheLinkStillChecks() {
		onMain { play.setUpdateAvailable(NEWER_BUILD) }
		launchToMainScreen()
		assertTrue(waitForText(R.string.update_offer_title))
		click(R.string.update_later)
		assertTrue(device.wait(Until.gone(By.text(str(R.string.update_offer_title))), 5000L))
		assertTrue("check link missing", waitForText(R.string.update_check))
		takeScreenshot("update_link")

		launchToMainScreen()
		assertTrue(waitForText(R.string.update_check))
		Thread.sleep(1500)
		assertFalse("offered again within 7 days", device.hasObject(By.text(str(R.string.update_offer_title))))

		click(R.string.update_check)
		assertTrue("checking by hand did not show the card", waitForText(R.string.update_offer_title))
	}

	@Test
	fun checkingByHandWithNothingNewSaysSo() {
		onMain { play.setUpdateNotAvailable() }
		launchToMainScreen()
		click(R.string.update_check)
		assertTrue(waitForText(R.string.update_none))
		takeScreenshot("update_none")
		click(R.string.update_close)
		assertTrue(device.wait(Until.gone(By.text(str(R.string.update_none))), 5000L))
	}

	/** Library info stays reachable with a pack selected or a search open; its check must still answer. */
	@Test
	fun checkingFromLibraryInfoWorksWithAPackSelectedOrASearchOpen() {
		onMain { play.setUpdateNotAvailable() }
		launchToMainScreen()
		selectTestPack()
		checkFromLibraryInfo()
		assertFalse("the selection stayed under the update result", device.hasObject(testPackPlayButton()))
		click(R.string.update_close)
		assertTrue(device.wait(Until.gone(By.text(str(R.string.update_none))), 5000L))

		assertTrue("search field not found", clickFresh { device.findObject(By.res("main_search")) })
		assertTrue("search field did not take focus", device.wait(Until.hasObject(By.res("main_search").focused(true)), 5000L)
			|| device.wait(Until.hasObject(By.focused(true).clazz("android.widget.EditText")), 5000L))
		device.findObject(By.focused(true)).text = SEARCH_QUERY
		assertTrue("query not typed", device.wait(Until.hasObject(By.text(SEARCH_QUERY)), 5000L))
		// The keyboard covers the side panel's bottom; back hides it and keeps the search.
		device.pressBack()
		assertTrue("search closed with the keyboard", device.wait(Until.hasObject(By.text(SEARCH_QUERY)), 5000L))
		checkFromLibraryInfo()
		assertFalse("the search stayed open under the update result", device.hasObject(By.text(SEARCH_QUERY)))
		click(R.string.update_close)
	}

	@Test
	fun failedInstallKeepsTheAppAndOffersRetryAndStore() {
		reachInstallFailure()
		assertTrue("retry choice did not appear", waitUntil(5000L) { findText(R.string.update_retry) != null })
		assertNotNull(findText(R.string.update_check_in_store))
		takeScreenshot("update_failed")
		device.pressBack()
		assertTrue("the pack is still listed", device.wait(Until.hasObject(By.res("main_pack_${TestUniPack.FOLDER_NAME}")), 5000L))
	}

	@Test
	fun storeOpensInABrowserWithoutPlay() {
		assumeTrue("needs a device without the Play Store app", storeApps().none { it == PLAY_STORE_PACKAGE })
		val browsers = storeApps()
		assumeTrue("needs a browser", browsers.isNotEmpty())
		try {
			// Start cold so a previous visit cannot make the store handoff pass.
			browsers.forEach { device.executeShellCommand("am force-stop $it") }
			reachInstallFailure()
			assertFalse("a browser is already resumed", browserIsResumed(browsers))

			openStoreFromFailure()
			assertTrue(
				"the store page did not open in a browser",
				waitUntil(20000L) { browserIsResumed(browsers) },
			)
		} finally {
			// A browser still starting or drawing must not delay the next app launch.
			browsers.forEach { device.executeShellCommand("am force-stop $it") }
		}
		launchToMainScreen()
	}

	@Test
	fun storeWithNeitherPlayNorBrowserSaysSoAndKeepsTheApp() {
		val apps = storeApps()
		try {
			apps.forEach { device.executeShellCommand("pm disable-user --user 0 $it") }
			assertTrue("a store or browser is still installed", storeApps().isEmpty())
			reachInstallFailure()

			openStoreFromFailure()
			assertTrue("no message that the store could not open", waitForText(R.string.update_store_unavailable))
			takeScreenshot("update_store_unavailable")
			click(R.string.update_close)
			assertTrue("the pack is still listed", device.wait(Until.hasObject(By.res("main_pack_${TestUniPack.FOLDER_NAME}")), 5000L))
		} finally {
			apps.forEach { device.executeShellCommand("pm enable --user 0 $it") }
		}
	}

	@Test
	fun restsAreKeptOnDisk() {
		PreferenceAppUpdateStore(context).apply {
			declinedAt = 123L
			downloadRequested = true
		}
		PreferenceAppUpdateStore(context).apply {
			assertEquals(123L, declinedAt)
			assertTrue(downloadRequested)
			assertEquals(null, installPostponedAt)
		}
	}

	/**
	 * [openTestPackInPlay] retaps the row until it is selected; after the consent step the
	 * list is slow to report idle and a retap deselects the pack again, so tap once and wait.
	 */
	private fun playTestPackWithOneTap() {
		val row = findTestPackRow()
		device.click(row.visibleBounds.centerX(), row.visibleBounds.centerY())
		val play = device.wait(Until.findObject(testPackPlayButton()), 10000L)
		assertNotNull("selected row has no play button", play)
		play!!.click()
		assertTrue("Play screen did not open", waitForPlayScreen())
		assertPadTapKeepsPlayScreen()
		takeScreenshot("update_play_first_pad")
	}

	/**
	 * The play screen is still on screen for a while after the app starts leaving it, so reading it
	 * straight after the first pad tap passes either way. The tap is followed by input only a play
	 * screen in front can take, opening and closing its option panel, and PlayActivity must stay
	 * resumed from the tap until the panel has closed.
	 */
	private fun assertPadTapKeepsPlayScreen() {
		val play = onMain {
			ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
				.filterIsInstance<PlayActivity>().single()
		}
		val stagesAfterTap = CopyOnWriteArrayList<Stage>()
		withLifecycleCallback({ activity, stage -> if (activity === play) stagesAfterTap += stage }) {
			tapPad(0, 0)
			try {
				openPlayOptions()
				closePlayOptions()
			} catch (e: AssertionError) {
				if (stagesAfterTap.isEmpty()) throw e
				throw AssertionError("first pad touch left the play screen: $stagesAfterTap", e)
			}
		}
		assertEquals("first pad touch left the play screen", emptyList<Stage>(), stagesAfterTap.toList())
		assertFalse("first pad touch finished the play screen", onMain { play.isFinishing })
		assertTrue("first pad touch left the play screen", isOnPlayScreen())
	}

	private fun reachInstallFailure() {
		onMain { play.setUpdateAvailable(NEWER_BUILD) }
		launchToMainScreen()
		acceptDownload()
		onMain {
			play.downloadStarts()
			play.downloadCompletes()
		}
		assertTrue(waitForText(R.string.update_ready_title))
		click(R.string.update_install)
		assertTrue(waitUntil { onMain { play.isInstallSplashScreenVisible } })
		onMain { play.installFails() }
		assertTrue("failure notice did not appear", waitForText(R.string.update_failed))
		openNotice()
	}

	private fun openStoreFromFailure() {
		click(R.string.update_check_in_store)
		assertTrue("store notice did not appear", waitForText(R.string.update_store_notice))
		click(R.string.update_store_open)
	}

	/** Verify the handoff without waiting for the external browser's first frame or network. */
	private fun browserIsResumed(browsers: List<String>): Boolean =
		device.executeShellCommand("dumpsys activity activities")
			.lineSequence()
			.filter { it.contains("topResumedActivity=") || it.contains("mResumedActivity:") }
			.any { activity -> browsers.any { activity.contains(" $it/") } }

	/** Packages that can open the app's Play page: the Play Store app and any browser. */
	private fun storeApps(): List<String> =
		device.executeShellCommand("cmd package query-activities --brief -a android.intent.action.VIEW -d $STORE_PAGE")
			.lines()
			.map { it.trim().substringBefore('/') }
			.filter { it.contains('.') && !it.contains(' ') }
			.distinct()

	private fun acceptDownload() {
		assertTrue(waitForText(R.string.update_offer_title))
		click(R.string.update_download)
		assertTrue("Play consent did not open", waitUntil { onMain { play.isConfirmationDialogVisible } })
		onMain { play.userAcceptsUpdate() }
	}

	private fun checkFromLibraryInfo() {
		assertTrue("Library info not found", clickFresh(5000L) { device.findObject(By.text(str(R.string.main_library_info))) })
		// With a search open the side panel keeps its own check link, disabled; the dialog's is the enabled one.
		assertTrue("Library info's update check not found",
			clickFresh(5000L) { device.findObject(By.text(str(R.string.update_check)).enabled(true)) })
		assertTrue("checking from Library info did nothing", waitForText(R.string.update_none))
	}

	private fun waitForText(res: Int, timeoutMs: Long = 10000L): Boolean =
		waitUntil(timeoutMs) { findText(res) != null }

	private fun click(res: Int) {
		if (findText(res) == null && device.hasObject(By.res("app_update_notice"))) openNotice()
		assertTrue("'${str(res)}' not found", clickFresh(5000L) { findText(res) })
	}

	private fun openNotice() {
		assertTrue("compact notice not ready", clickFresh(5000L) {
			device.findObject(By.res("app_update_notice"))?.takeIf { it.isEnabled }
		})
		assertTrue("update dialog did not appear", device.wait(Until.hasObject(By.res("app_update_dialog")), 5000L))
	}

	/** With large text the choices scroll inside the dialog. */
	private fun findText(res: Int): UiObject2? = findText(str(res))

	private fun findText(value: String): UiObject2? {
		val text = By.text(value)
		device.findObject(text)?.let { return it }
		device.findObject(By.desc(value))?.let { return it }
		return device.findObject(By.scrollable(true))
			?.scrollUntil(Direction.DOWN, Until.findObject(text))
	}

	private fun <T> onMain(block: () -> T): T {
		var result: Result<T>? = null
		InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
		return result!!.getOrThrow()
	}

	private companion object {
		const val NEWER_BUILD = 10_000
		const val SEARCH_QUERY = "zzqx"
		const val PLAY_STORE_PACKAGE = "com.android.vending"
		const val STORE_PAGE = "https://play.google.com/store/apps/details?id=com.kimjisub.launchpad"
	}
}
