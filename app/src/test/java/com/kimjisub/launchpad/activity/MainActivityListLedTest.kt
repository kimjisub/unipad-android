package com.kimjisub.launchpad.activity

import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.lifecycle.lifecycleScope
import com.kimjisub.launchpad.adapter.UniPackItem
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.midi.MidiConnection
import com.kimjisub.launchpad.midi.controller.MidiController
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.runner.PackPreviewController
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.Runs
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Exercises the real refresh completion, navigation LED and play-opening paths with a held folder read. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainActivityListLedTest {
	private lateinit var activity: MainActivity
	private lateinit var driver: DriverRef
	private lateinit var workspace: WorkspaceManager
	private lateinit var mainController: MidiController
	private lateinit var folders: LibraryFoldersViewModel

	@Before
	fun setUp() {
		ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
			override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
			override fun postToMainThread(runnable: Runnable) = runnable.run()
			override fun isMainThread() = true
		})
		// The list's derived states read the activity they were made in, not the spy copied from it.
		val original = MainActivity()
		activity = spyk(original)
		workspace = mockk()
		every { workspace.migrateOldAppStorageFolder() } just Runs
		every { activity.ws } returns workspace
		every { activity.firstPlayGuide } returns mockk(relaxed = true)
		field("totalPanelVM").set(activity, mockk<MainTotalPanelViewModel>(relaxed = true))
		folders = mockk(relaxed = true)
		every { folders.browsing } returns true
		every { folders.shows(any()) } returns true
		listOf(original, activity).forEach { field("folders").set(it, folders) }
		mainController = method("getMidiController").invoke(activity) as MidiController
		driver = mockk(relaxed = true)
		mockkObject(MidiConnection)
		every { MidiConnection.driver } returns driver
		MidiConnection.controller = mainController
	}

	@After
	fun tearDown() {
		MidiConnection.controller = null
		unmockkObject(MidiConnection)
		Dispatchers.resetMain()
		ArchTaskExecutor.getInstance().setDelegate(null)
	}

	@Test
	fun refreshCompletingAfterPlayTakesController_doesNotSendListLeds() = runTest {
		Dispatchers.setMain(StandardTestDispatcher(testScheduler))
		val entered = CompletableDeferred<Unit>()
		val release = CompletableDeferred<Unit>()
		val pack = pack("one")
		coEvery { workspace.getUnipacks() } coAnswers {
			entered.complete(Unit)
			release.await()
			arrayListOf(pack)
		}
		try {
			refresh()
			entered.await()
			MidiConnection.removeController(mainController)
			MidiConnection.controller = mockk<MidiController>(relaxed = true)
		} finally {
			release.complete(Unit)
		}
		activity.lifecycleScope.coroutineContext[Job]!!.children.toList().joinAll()

		assertEquals(listOf(pack), method("getVisibleList").invoke(activity))
		verify(exactly = 0) { driver.sendFunctionKeyLed(any(), any()) }

		MidiConnection.controller = mainController
		method("showSelectLPUI").invoke(activity)
		verify { driver.sendFunctionKeyLed(0, 5); driver.sendFunctionKeyLed(1, 63); driver.sendFunctionKeyLed(2, 0) }
	}

	@Test
	fun refreshCompletingWhilePausedWithoutController_doesNotSendListLeds() = runTest {
		Dispatchers.setMain(StandardTestDispatcher(testScheduler))
		coEvery { workspace.getUnipacks() } coAnswers {
			MidiConnection.removeController(mainController)
			arrayListOf(pack("one"))
		}
		refresh()
		activity.lifecycleScope.coroutineContext[Job]!!.children.toList().joinAll()
		verify(exactly = 0) { driver.sendFunctionKeyLed(any(), any()) }
	}

	@Test
	fun refreshCompletingWhileActive_updatesListAndLeds() = runTest {
		Dispatchers.setMain(StandardTestDispatcher(testScheduler))
		val pack = pack("one")
		coEvery { workspace.getUnipacks() } returns arrayListOf(pack)
		refresh()
		activity.lifecycleScope.coroutineContext[Job]!!.children.toList().joinAll()
		assertEquals(listOf(pack), method("getVisibleList").invoke(activity))
		verify { driver.sendFunctionKeyLed(0, 5); driver.sendFunctionKeyLed(1, 63); driver.sendFunctionKeyLed(2, 0) }
	}

	@Test
	fun activeSearchAndNavigation_keepUpdatingResultLeds() {
		@Suppress("UNCHECKED_CAST")
		val list = field("unipackList").get(activity) as MutableList<UniPackItem>
		list.addAll(listOf(pack("one"), pack("two")))
		method("updateSearchQuery", String::class.java).invoke(activity, "one")
		verify { driver.sendFunctionKeyLed(0, 5); driver.sendFunctionKeyLed(1, 63); driver.sendFunctionKeyLed(2, 0) }

		method("next").invoke(activity)
		verify { driver.sendFunctionKeyLed(1, 5); driver.sendFunctionKeyLed(2, 61) }
		method("updateSearchQuery", String::class.java).invoke(activity, "")
		method("next").invoke(activity)
		verify { driver.sendFunctionKeyLed(0, 63) }
		method("prev").invoke(activity)
		assertEquals("one", (method("getSelectedItem").invoke(activity) as UniPackItem).unipack.title)
	}

	@Test
	fun theLaunchpadMovesOnlyThroughTheOpenFolder() {
		@Suppress("UNCHECKED_CAST")
		val list = field("unipackList").get(activity) as MutableList<UniPackItem>
		every { folders.shows("one") } returns false
		list.addAll(listOf(pack("one"), pack("two"), pack("three")))
		method("next").invoke(activity)
		assertEquals("two", (method("getSelectedItem").invoke(activity) as UniPackItem).unipack.title)

		// Among the folders themselves, or while packs are picked, there is nothing to choose or play.
		every { folders.browsing } returns false
		method("next").invoke(activity)
		assertEquals("two", (method("getSelectedItem").invoke(activity) as UniPackItem).unipack.title)
		method("showSelectLPUI").invoke(activity)
		verify { driver.sendFunctionKeyLed(0, 5); driver.sendFunctionKeyLed(1, 5); driver.sendFunctionKeyLed(2, 0) }
	}

	@Test
	fun aPackJustImportedIsChosenWithTheSearchThatHidItClosed() {
		@Suppress("UNCHECKED_CAST")
		val list = field("unipackList").get(activity) as MutableList<UniPackItem>
		list.addAll(listOf(pack("one"), pack("two")))
		method("setSearchOpen", Boolean::class.javaPrimitiveType!!).invoke(activity, true)
		method("updateSearchQuery", String::class.java).invoke(activity, "one")
		field("importedPath").set(activity, "two")
		method("showImported").invoke(activity)
		assertEquals("two", (method("getSelectedItem").invoke(activity) as UniPackItem?)?.unipack?.title)
		verify { folders.showImported("two", any()) }

		// The app chose it, so it is not heard; the next choice, by touch, is.
		val preview = mockk<PackPreviewController>(relaxed = true)
		field("preview").set(activity, preview)
		tellPreview(list[1])
		verify { preview.select("two", any(), byTouch = true, byApp = true) }
		tellPreview(list[0])
		verify { preview.select("one", any(), byTouch = true, byApp = false) }

		// Shown again while it is chosen: it stays chosen, and that is no choice the preview hears of.
		field("importedPath").set(activity, "two")
		method("showImported").invoke(activity)
		assertEquals("two", (method("getSelectedItem").invoke(activity) as UniPackItem?)?.unipack?.title)
		tellPreview(list[0])
		verify(exactly = 2) { preview.select("one", any(), byTouch = true, byApp = false) }
	}

	@Test
	fun refreshRequestedDuringARefresh_runsOnceMoreAfterIt() = runTest {
		Dispatchers.setMain(StandardTestDispatcher(testScheduler))
		val entered = CompletableDeferred<Unit>()
		val release = CompletableDeferred<Unit>()
		val before = pack("before")
		val imported = pack("imported")
		var reads = 0
		coEvery { workspace.getUnipacks() } coAnswers {
			if (++reads == 1) {
				entered.complete(Unit)
				release.await()
				arrayListOf(before)
			} else arrayListOf(before, imported)
		}
		refresh()
		entered.await()
		// An import finishing while the resume refresh still reads the folders.
		refresh()
		release.complete(Unit)
		joinRefreshes()

		coVerify(exactly = 2) { workspace.getUnipacks() }
		assertEquals(listOf(before, imported), method("getVisibleList").invoke(activity))
	}

	@Test
	fun playPressedTwiceBeforeTheListLeaves_opensThePlayScreenOnce() {
		val playScreen = mockk<ActivityResultLauncher<Intent>>(relaxed = true)
		field("playScreen").set(activity, playScreen)
		val item = pack("one")

		method("pressPlay", UniPackItem::class.java).invoke(activity, item)
		method("pressPlay", UniPackItem::class.java).invoke(activity, item)

		verify(exactly = 1) { playScreen.launch(any()) }
	}

	private fun tellPreview(item: UniPackItem) = method("tellPreview", UniPack::class.java).invoke(activity, item.unipack)

	private suspend fun joinRefreshes() {
		while (true) {
			val running = activity.lifecycleScope.coroutineContext[Job]!!.children.toList()
			if (running.isEmpty()) return
			running.joinAll()
		}
	}

	private fun pack(path: String): UniPackItem {
		val pack = mockk<UniPack>(relaxed = true)
		every { pack.getPathString() } returns path
		every { pack.title } returns path
		return UniPackItem(pack, mockk(relaxed = true))
	}

	/** The list refresh that moves the list back to its top, as on resume. */
	private fun refresh() = method("update", Boolean::class.javaPrimitiveType!!).invoke(activity, false)

	private fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
	private fun method(name: String, vararg parameters: Class<*>) =
		MainActivity::class.java.getDeclaredMethod(name, *parameters).apply { isAccessible = true }
}
