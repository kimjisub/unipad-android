package com.kimjisub.launchpad

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Pattern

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
		assertCardSaysOnly(R.string.update_offer_title, R.string.update_download, R.string.update_later)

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
		assertCardSaysOnly(R.string.update_ready_title, R.string.update_install, R.string.update_later)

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
		device.findObject(By.res("main_detail_${TestUniPack.FOLDER_NAME}"))?.let { device.pressBack() }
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
		val apps = storeApps()
		val browsers = apps.filterNot { it == PLAY_STORE_PACKAGE }
		assertTrue("needs a browser", browsers.isNotEmpty())
		withStoreAppsDisabled(apps.filter { it == PLAY_STORE_PACKAGE }) {
			assertFalse("Play Store can still open the store page", PLAY_STORE_PACKAGE in storeApps())
			try {
				// Start cold so a previous visit cannot make the store handoff pass.
				browsers.forEach { device.executeShellCommand("am force-stop $it") }
				reachInstallFailure()
				assertEquals("the failure notice is not in front", PACKAGE_NAME, device.currentPackageName)
				assertFalse("a browser is already resumed", browserIsResumed(browsers))
				Log.i("StoreAppAvailability", "before store action: app in front, browsers not resumed")

				openStoreFromFailure()
				assertTrue(
					"the store page did not open in a browser",
					waitUntil(20000L) { browserIsResumed(browsers) },
				)
				Log.i("StoreAppAvailability", "after store action: browser resumed")
			} finally {
				// A browser still starting or drawing must not delay the next app launch.
				browsers.forEach { device.executeShellCommand("am force-stop $it") }
			}
		}
		launchToMainScreen()
	}

	@Test
	fun storeWithNeitherPlayNorBrowserSaysSoAndKeepsTheApp() {
		withStoreAppsDisabled(storeApps()) {
			val remaining = storeApps()
			assertTrue("a store or browser is still installed: $remaining", remaining.isEmpty())
			reachInstallFailure()

			openStoreFromFailure()
			assertTrue("no message that the store could not open", waitForText(R.string.update_store_open_failed))
			takeScreenshot("update_store_unavailable")
			click(R.string.update_close)
			assertTrue("the pack is still listed", device.wait(Until.hasObject(By.res("main_pack_${TestUniPack.FOLDER_NAME}")), 5000L))
		}
	}

	@Test
	fun storeAppStatesAreRestoredAfterAnAssertionFails() {
		val apps = storeApps()
		assertTrue("needs a handler to exercise restoration", apps.isNotEmpty())
		val expected = AssertionError("failure after disabling store handlers")
		val actual = runCatching {
			withStoreAppsDisabled(apps) {
				val remaining = storeApps()
				assertTrue("a store or browser is still installed: $remaining", remaining.isEmpty())
				throw expected
			}
		}.exceptionOrNull()
		assertSame("the original assertion was lost", expected, actual)
		assertTrue("restoration failed: ${actual?.suppressed?.toList()}", actual!!.suppressed.isEmpty())
	}

	@Test
	fun storeHandlerQueryRejectsErrorsInsteadOfReportingNoApps() {
		assertEquals(listOf("android", "org.example.browser"), parseInstalledApps(
			"package:org.example.browser\npackage:android\npackage:org.example.browser\n",
		))
		listOf("Error: cannot list packages\n", "package:org.example.browser\nError: incomplete list\n", "")
			.forEach { output ->
				val error = runCatching { parseInstalledApps(output) }.exceptionOrNull()
				assertTrue("package list error was accepted: $output", error is AssertionError)
				assertTrue("package list error output was lost", error!!.message!!.contains(output))
			}
		assertEquals(emptyList<String>(), parseStoreApps("No activities found\n"))
		assertEquals(listOf("org.example.browser"), parseStoreApps(
			"org.example.browser/.BrowserActivity\norg.example.browser/.OtherActivity\n",
		))
		listOf(
			"java.lang.IllegalArgumentException: Unknown option: --query-flags\n",
			"Error: could not access the package manager\n",
			"org.example.browser/.BrowserActivity\nError: incomplete query\n",
			"",
		).forEach { output ->
			val error = runCatching { parseStoreApps(output) }.exceptionOrNull()
			assertTrue("query error was accepted: $output", error is AssertionError)
			assertTrue("query error output was lost", error!!.message!!.contains(output))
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
	 * [openTestPackInPlay] retaps the row until the pack panel shows; after the consent step the
	 * list is slow to report idle and a retap deselects the pack again, so tap the row once, wait
	 * for the panel and press its Play button. Tapping the chosen row again deselects it; it does
	 * not open the play screen.
	 */
	private fun playTestPackWithOneTap() {
		val row = findTestPackRow()
		device.click(row.visibleBounds.centerX(), row.visibleBounds.centerY())
		assertTrue(
			"pack panel did not open",
			device.wait(Until.hasObject(By.res("main_detail_${TestUniPack.FOLDER_NAME}")), 10000L),
		)
		assertTrue("the chosen pack has no Play button", device.wait(Until.hasObject(By.res("main_play")), 5000L))
		Thread.sleep(400) // Play fades in with the chosen pack's panel; tap once it settles
		assertTrue("Play button not pressed", clickFresh(5000L) { device.findObject(By.res("main_play")) })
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
		assertTrue("failure notice did not appear", waitForText(R.string.update_failed_title))
		openNotice()
	}

	private fun openStoreFromFailure() {
		click(R.string.update_check_in_store)
		assertTrue("store notice did not appear", waitForText(R.string.update_store_ask))
		click(R.string.update_store_open)
	}

	/** Verify the handoff without waiting for the external browser's first frame or network. */
	private fun browserIsResumed(browsers: List<String>): Boolean =
		device.executeShellCommand("dumpsys activity activities")
			.lineSequence()
			.filter { it.contains("topResumedActivity=") || it.contains("mResumedActivity:") }
			.any { activity -> browsers.any { activity.contains(" $it/") } }

	/** Packages that can open the app's Play page: the Play Store app and any browser. */
	@Suppress("DEPRECATION") // The flags overload also supports API 24 through 28.
	private fun storeApps(includeDisabled: Boolean = false): List<String> {
		// Enumerate explicitly: domain preferences can hide browsers even with MATCH_ALL.
		val flags = PackageManager.MATCH_ALL or
			(if (includeDisabled) PackageManager.MATCH_DISABLED_COMPONENTS else 0)
		// The shell's package list also avoids package visibility filtering on API 30+.
		val apps = parseInstalledApps(device.executeShellCommand("pm list packages --user 0"))
		return apps.flatMap { app ->
			if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
				// The older shell cannot accept query flags; use the package API instead.
				context.packageManager.queryIntentActivities(
					Intent(Intent.ACTION_VIEW, Uri.parse(STORE_PAGE)).setPackage(app), flags,
				).map { it.activityInfo.packageName }
			} else {
				val command = "cmd package query-activities --components --user 0 --query-flags $flags " +
					"-a android.intent.action.VIEW -d $STORE_PAGE -p $app"
				parseStoreApps(device.executeShellCommand(command))
			}
		}.distinct().sorted()
	}

	private fun parseInstalledApps(output: String): List<String> {
		val lines = output.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
		val installed = Regex("package:[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)*")
		assertTrue("installed package query failed: $output", lines.isNotEmpty() && lines.all(installed::matches))
		return lines.map { it.removePrefix("package:") }.distinct().sorted()
	}

	private fun parseStoreApps(output: String): List<String> {
		val lines = output.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
		if (lines == listOf("No activities found")) return emptyList()
		val component = Regex("[a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+/[a-zA-Z0-9_.$]+")
		assertTrue("store handler query failed: $output", lines.isNotEmpty() && lines.all(component::matches))
		return lines.map { it.substringBefore('/') }.distinct().sorted()
	}

	/** Read the installed package, not the older copy in dumpsys's Hidden system packages section. */
	private fun appEnabledState(app: String): Int {
		val installed = device.executeShellCommand("dumpsys package $app")
			.substringAfter("\nPackages:\n").substringBefore("\nHidden system packages:")
		return Regex("(?m)^    User 0:.*\\benabled=(\\d+)\\b").find(installed)
			?.groupValues?.get(1)?.toInt() ?: throw AssertionError("cannot read enabled state for $app")
	}

	/** Only touch active handlers; retain default/enabled and every initially disabled state exactly. */
	private fun withStoreAppsDisabled(apps: List<String>, check: () -> Unit) {
		val activeBefore = storeApps()
		val before = storeApps(includeDisabled = true).associateWith(::appEnabledState)
		assertTrue("cannot disable an inactive handler", activeBefore.containsAll(apps))
		assertTrue("missing original handler states", before.keys.containsAll(apps))
		assertTrue("unexpected active handler state", apps.all {
			before[it] == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ||
				before[it] == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
		})
		Log.i("StoreAppAvailability", "before=$before active=$activeBefore disable=$apps")
		val attempted = mutableListOf<String>()
		var failure: Throwable? = null
		try {
			apps.forEach { app ->
				// Include an attempted command even when it fails after changing the package.
				attempted += app
				device.executeShellCommand("pm disable-user --user 0 $app")
				assertEquals("handler was not disabled: $app",
					PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, appEnabledState(app))
			}
			check()
		} catch (error: Throwable) {
			failure = error
			throw error
		} finally {
			val errors = mutableListOf<Throwable>()
			attempted.reversed().forEach { app ->
				runCatching {
					val command = if (before.getValue(app) == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
						"default-state" else "enable"
					device.executeShellCommand("pm $command --user 0 $app")
				}.exceptionOrNull()?.let(errors::add)
			}
			runCatching {
				val after = before.keys.associateWith(::appEnabledState)
				val activeAfter = storeApps()
				Log.i("StoreAppAvailability", "after=$after active=$activeAfter")
				assertEquals("handler enabled states were not restored", before, after)
				assertEquals("active handlers were not restored", activeBefore, activeAfter)
			}.exceptionOrNull()?.let(errors::add)
			if (errors.isNotEmpty()) {
				val restoration = AssertionError("store handler restoration failed")
				errors.forEach(restoration::addSuppressed)
				if (failure != null) failure.addSuppressed(restoration) else throw restoration
			}
		}
	}

	private fun acceptDownload() {
		assertTrue(waitForText(R.string.update_offer_title))
		click(R.string.update_download)
		assertTrue("Play consent did not open", waitUntil { onMain { play.isConfirmationDialogVisible } })
		onMain { play.userAcceptsUpdate() }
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

	/** The opened choices name the state in their title and leave the rest to the buttons. */
	private fun assertCardSaysOnly(title: Int, vararg buttons: Int) {
		if (!device.hasObject(By.res("app_update_card"))) openNotice()
		val card = device.wait(Until.findObject(By.res("app_update_card")), 5000L)
		assertNotNull("update choices did not appear", card)
		val texts = card.findObjects(By.text(Pattern.compile("(?s).+"))).map { it.text }.toSet()
		assertEquals((listOf(title) + buttons.toList()).map { str(it) }.toSet(), texts)
	}

	/**
	 * With large text the choices scroll inside the dialog. Right after going back, the first list on
	 * screen can be a panel that is closing; [scrollUntilFound] looks again when it goes away.
	 */
	private fun findText(res: Int): UiObject2? = findText(str(res))

	private fun findText(value: String): UiObject2? {
		val text = By.text(value)
		device.findObject(text)?.let { return it }
		device.findObject(By.desc(value))?.let { return it }
		return scrollUntilFound(By.scrollable(true), Direction.DOWN, text)
	}

	private fun <T> onMain(block: () -> T): T {
		var result: Result<T>? = null
		InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
		return result!!.getOrThrow()
	}

	private companion object {
		const val NEWER_BUILD = 10_000
		const val PLAY_STORE_PACKAGE = "com.android.vending"
		const val STORE_PAGE = "https://play.google.com/store/apps/details?id=com.kimjisub.launchpad"
	}
}
