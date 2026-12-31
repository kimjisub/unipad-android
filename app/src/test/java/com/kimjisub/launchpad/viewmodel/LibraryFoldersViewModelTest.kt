package com.kimjisub.launchpad.viewmodel

import androidx.lifecycle.viewModelScope
import com.kimjisub.launchpad.folders.PackEvidence
import com.kimjisub.launchpad.folders.PackFolder
import com.kimjisub.launchpad.folders.PackFolderStore
import com.kimjisub.launchpad.folders.PackIdentity
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Destination
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Dialog
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Notice
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** What the library screen shows and keeps while folders are made, filled, deleted and fail. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryFoldersViewModelTest {

	private val root = Files.createTempDirectory("library_folders").toFile()
	private val record = File(root, "app/organization.json")
	private val identity = PackIdentity { PackEvidence(Files.getAttribute(it.toPath(), "unix:ino") as Long, 1) }
	private val store = PackFolderStore({ record }, identity)
	private val paths = listOf("Pulse Study", "Night Session", "Warm Up", "Quiet Pattern").map { File(root, "packs/$it").apply { mkdirs() }.path }
	private val pulse = paths[0]
	private val night = paths[1]
	private val warm = paths[2]

	@After
	fun tearDown() {
		record.parentFile?.setWritable(true)
		root.deleteRecursively()
	}

	private fun screen(body: suspend TestScope.(LibraryFoldersViewModel) -> Unit) = runTest {
		val dispatcher = UnconfinedTestDispatcher(testScheduler)
		Dispatchers.setMain(dispatcher)
		val vm = LibraryFoldersViewModel(store, dispatcher)
		try {
			vm.read()
			body(vm)
		} finally {
			vm.viewModelScope.cancel()
			Dispatchers.resetMain()
		}
	}

	private fun LibraryFoldersViewModel.read(list: List<String> = paths) {
		register(list)
		onLibraryRead(list)
	}

	private fun LibraryFoldersViewModel.make(name: String): PackFolder {
		askNewFolder()
		type(name)
		confirmName()
		return organization!!.folders.first { it.name == name }
	}

	private fun LibraryFoldersViewModel.move(to: PackFolder?, vararg packs: String) {
		startPicking()
		packs.forEach(::togglePick)
		movePicked()
		choose(Destination(to?.id))
		confirmMove()
	}

	private fun LibraryFoldersViewModel.listed() = paths.filter(::shows)

	/** Another pack in the place of each of [packs], as a file manager leaves it. */
	private fun replace(vararg packs: String) = packs.forEach { path ->
		val other = File(root, "new").apply { mkdirs() }
		File(path).delete()
		assertTrue(other.renameTo(File(path)))
	}

	/** The library as the app shows it when it is started again. */
	private fun TestScope.restarted() =
		LibraryFoldersViewModel(PackFolderStore({ record }, identity), UnconfinedTestDispatcher(testScheduler)).apply { read() }

	private fun writable(yes: Boolean) = assertTrue(record.parentFile!!.setWritable(yes))

	@Test
	fun startsWithAllPacksAndLeavesTheAppOnBack() = screen { vm ->
		assertEquals(Place.All, vm.place)
		assertEquals(paths, vm.listed())
		assertFalse(vm.canGoBack)
		assertNull(vm.notice)

		vm.open(Place.Overview)
		assertFalse(vm.browsing)
		assertFalse(vm.canGoBack)
		vm.open(Place.All)
		assertTrue(vm.canGoBack)
		vm.back()
		assertEquals(Place.Overview, vm.place)
	}

	@Test
	fun aNewFolderOpensEmptyAndCanBeFilledFromAllPacks() = screen { vm ->
		vm.open(Place.Overview)
		val folder = vm.make("새 곡")
		assertEquals(Place.Folder(folder.id), vm.place)
		assertEquals(0, vm.count(folder.id))

		vm.startPickingInto(folder)
		assertEquals(paths, vm.listed())
		vm.togglePick(pulse)
		vm.togglePick(night)
		vm.movePicked()
		assertEquals("the folder it was started from is offered", Destination(folder.id), (vm.dialog as Dialog.Move).to)
		vm.confirmMove()
		assertEquals(Place.Folder(folder.id), vm.place)
		assertEquals(listOf(pulse, night), vm.listed())
		assertEquals(4, vm.countAll)
		assertEquals(2, vm.count(null))
	}

	@Test
	fun cancellingAPickForAFolderReturnsToIt() = screen { vm ->
		val folder = vm.make("Live")
		vm.startPickingInto(folder)
		vm.togglePick(pulse)
		vm.back()
		assertNull(vm.picking)
		assertEquals(Place.Folder(folder.id), vm.place)
		assertNull(vm.folderOf(pulse))
	}

	@Test
	fun aTakenNameKeepsWhatWasTypedUntilItIsChanged() = screen { vm ->
		vm.make("공연")
		vm.askNewFolder()
		vm.type("  공연")
		vm.confirmName()
		val open = vm.dialog as Dialog.Name
		assertTrue(open.taken)
		assertEquals("  공연", open.text)
		vm.type("  공연")
		assertTrue("the same text is still taken", (vm.dialog as Dialog.Name).taken)
		vm.type("공연 2")
		assertFalse((vm.dialog as Dialog.Name).taken)
		vm.confirmName()
		assertNull(vm.dialog)
		assertEquals(2, vm.organization!!.folders.size)
	}

	@Test
	fun anEmptyNameIsNotSent() = screen { vm ->
		vm.askNewFolder()
		vm.type("   ")
		vm.confirmName()
		assertTrue(vm.dialog is Dialog.Name)
		assertTrue(vm.organization!!.folders.isEmpty())
	}

	@Test
	fun undoIsOfferedForTenSeconds() = screen { vm ->
		val live = vm.make("Live")
		vm.move(live, pulse)
		assertEquals(1, (vm.notice as Notice.Moved).count)
		assertEquals("Live", (vm.notice as Notice.Moved).folder)
		advanceTimeBy(9_999)
		assertNotNull(vm.notice)
		advanceTimeBy(2)
		assertNull(vm.notice)
		vm.undo()
		assertEquals(live, vm.folderOf(pulse))
	}

	@Test
	fun undoDoesNotWaitForSomeoneWhoLeft() = screen { vm ->
		val live = vm.make("Live")
		vm.move(live, pulse)
		vm.leave()
		assertNull(vm.notice)
		vm.move(live, night)
		vm.open(Place.All)
		assertNull(vm.notice)
	}

	@Test
	fun lookingAtAnotherMoveDoesNotTakeTheUndoAway() = screen { vm ->
		val practice = vm.make("연습")
		vm.move(practice, pulse)
		vm.askDelete(practice)
		vm.confirmDelete()
		vm.askMove(pulse, "Pulse Study")
		vm.askNewFolder()
		vm.type("연습")
		vm.confirmName()
		vm.closeDialog()
		vm.startPicking()
		vm.stopPicking()
		vm.undo()
		assertEquals("연습 (2)", vm.currentFolder!!.name)
		assertEquals(listOf(pulse), vm.listed())
	}

	@Test
	fun deletingAFolderShowsItsPacksUnfiledAndUndoOpensItAgain() = screen { vm ->
		val practice = vm.make("연습")
		val live = vm.make("공연")
		vm.move(practice, pulse, night, warm)
		vm.open(Place.Folder(practice.id))
		vm.showFolderMenu()
		vm.askDelete(practice)
		assertEquals(3, (vm.dialog as Dialog.Delete).count)
		vm.confirmDelete()
		assertEquals(Place.Unfiled, vm.place)
		assertEquals(paths, vm.listed())
		assertEquals(3, (vm.notice as Notice.Deleted).count)

		// Another window files one pack elsewhere and takes the name.
		store.move(listOf(vm.organization!!.installAt(warm)!!), live.id)
		store.create("연습")
		vm.undo()
		assertEquals(Place.Folder(practice.id), vm.place)
		assertEquals("연습 (2)", vm.currentFolder!!.name)
		assertEquals(listOf(pulse, night), vm.listed())
		val restored = vm.notice as Notice.Restored
		assertEquals(2 to 1, restored.restored to restored.kept)
		assertEquals(live, vm.folderOf(warm))
	}

	@Test
	fun aFailedMoveKeepsThePicksAndTheDestinationForAnotherTry() = screen { vm ->
		val practice = vm.make("Practice")
		val live = vm.make("Live")
		vm.move(practice, pulse, night)
		vm.open(Place.Folder(practice.id))
		vm.startPicking()
		vm.togglePick(pulse)
		vm.togglePick(night)
		vm.movePicked()
		vm.choose(Destination(live.id))
		writable(false)
		vm.confirmMove()
		assertTrue(vm.dialog is Dialog.WriteFailed)
		vm.retry()
		assertTrue(vm.dialog is Dialog.WriteFailed)
		assertEquals(listOf(pulse, night), vm.listed())
		assertEquals(setOf(pulse, night), vm.picking!!.packs.keys)

		vm.closeDialog()
		assertEquals(Destination(live.id), (vm.dialog as Dialog.Move).to)
		vm.confirmMove()
		writable(true)
		vm.retry()
		assertNull(vm.dialog)
		assertNull(vm.picking)
		assertEquals(2, vm.count(live.id))
	}

	@Test
	fun aFailedNewFolderKeepsTheTypedName() = screen { vm ->
		vm.make("Live")
		vm.askNewFolder()
		vm.type("Weekend practice")
		writable(false)
		vm.confirmName()
		vm.closeDialog()
		assertEquals("Weekend practice", (vm.dialog as Dialog.Name).text)
		assertEquals(1, vm.organization!!.folders.size)
		writable(true)
		vm.confirmName()
		assertEquals(2, vm.organization!!.folders.size)
	}

	@Test
	fun aRetryAfterTheListChangedAsksToChooseAgain() = screen { vm ->
		val live = vm.make("Live")
		var stale = 0
		vm.onStale = { stale++ }
		vm.open(Place.All)
		vm.startPicking()
		vm.togglePick(pulse)
		vm.movePicked()
		vm.choose(Destination(live.id))
		writable(false)
		vm.confirmMove()
		writable(true)
		// Meanwhile another window deletes the folder.
		store.delete(live, emptyList())
		vm.retry()
		assertTrue(vm.dialog is Dialog.ListChanged)
		assertTrue(vm.organization!!.folders.isEmpty())
		vm.pickAgain()
		assertEquals(1, stale)
		assertNull(vm.dialog)
		assertTrue(vm.picking!!.packs.isEmpty())
		assertNull(vm.folderOf(pulse))
	}

	@Test
	fun closingAChangedListLetsTheSameMoveWork() = screen { vm ->
		val live = vm.make("Live")
		vm.onStale = { vm.read() }
		vm.open(Place.All)
		replace(pulse, night)
		vm.move(live, pulse)
		assertTrue(vm.dialog is Dialog.ListChanged)
		vm.closeDialog()
		assertNull(vm.dialog)
		vm.move(live, pulse)
		assertNull(vm.dialog)
		assertEquals(live, vm.folderOf(pulse))

		vm.askMove(night, "Night Session")
		vm.choose(Destination(live.id))
		vm.confirmMove()
		assertEquals("read once for every pack", live, vm.folderOf(night))
	}

	@Test
	fun aFolderMadeWhileMovingBecomesTheDestination() = screen { vm ->
		vm.askMove(pulse, "Pulse Study")
		vm.askNewFolder()
		vm.closeDialog()
		assertTrue("cancelling returns to the move", vm.dialog is Dialog.Move)
		vm.askNewFolder()
		vm.type("Live")
		vm.confirmName()
		vm.confirmMove()
		assertEquals("Live", vm.folderOf(pulse)!!.name)
		assertEquals(Place.All, vm.place)
	}

	@Test
	fun anUnreadableRecordIsNeitherNoFoldersNorZeroPacks() = screen { vm ->
		val live = vm.make("Live")
		vm.move(live, pulse)
		vm.open(Place.All)
		val good = record.readText()
		record.writeText("{")
		vm.read()
		assertTrue(vm.unreadable)
		assertNull("All packs goes on without a word", vm.dialog)
		assertEquals(paths, vm.listed())
		assertNull(vm.organization)

		vm.open(Place.Overview)
		assertSame(Dialog.Unreadable, vm.dialog)
		vm.readAgain()
		assertSame(Dialog.Unreadable, vm.dialog)
		vm.closeDialog()
		assertEquals(Place.All, vm.place)
		assertNull(vm.dialog)
		vm.startPicking()
		assertNull(vm.picking)
		assertEquals("{", record.readText())

		vm.open(Place.Unfiled)
		record.writeText(good)
		vm.readAgain()
		assertNull(vm.dialog)
		assertFalse(vm.unreadable)
		assertEquals(live, vm.folderOf(pulse))
	}

	@Test
	fun aRecordLostWhileMovingSaysSoAndKeepsThePicksForWhenItIsBack() = screen { vm ->
		vm.make("Live")
		vm.open(Place.All)
		vm.startPicking(pulse)
		vm.movePicked()
		val good = record.readText()
		record.writeText("{")
		vm.read()
		assertSame("a move without folders to choose from", Dialog.Unreadable, vm.dialog)
		record.writeText(good)
		vm.readAgain()
		assertNull(vm.dialog)
		assertEquals(setOf(pulse), vm.picking!!.packs.keys)
	}

	@Test
	fun packsThatLostTheirFolderAreReportedUntilAnswered() = screen { vm ->
		val live = vm.make("Live")
		vm.move(live, pulse, night)
		vm.open(Place.All)
		replace(pulse, night)
		vm.read()
		assertEquals(2, (vm.notice as Notice.Unverified).count)
		advanceTimeBy(60_000)
		assertNotNull(vm.notice)
		vm.open(Place.Unfiled)
		assertEquals(paths, vm.listed())
		assertNull(vm.notice)
	}

	@Test
	fun askingForFoldersAgainWaitsForAScreenThatShowsIt() = screen { vm ->
		vm.move(vm.make("Live"), pulse)
		replace(pulse)
		// The screen is closed between reading the packs and showing them.
		vm.register(paths)
		val next = restarted()
		assertEquals(1, (next.notice as Notice.Unverified).count)
		next.viewModelScope.cancel()

		val later = restarted()
		assertEquals("nobody has answered yet", 1, (later.notice as Notice.Unverified).count)
		later.open(Place.Unfiled)
		assertNull(later.notice)
		later.read()
		assertNull(later.notice)
		later.viewModelScope.cancel()

		val answered = restarted()
		assertNull(answered.notice)
		answered.viewModelScope.cancel()
	}

	@Test
	fun askingForFoldersAgainComesBackAfterTheNoticeThatCoveredIt() = screen { vm ->
		val live = vm.make("Live")
		vm.move(live, pulse, night)
		vm.open(Place.Folder(live.id))
		replace(pulse, night)
		vm.read()
		// Opens Unfiled by itself, which is no answer to the question.
		vm.showImported(warm, "Warm Up")
		assertEquals("Warm Up", (vm.notice as Notice.Imported).title)
		advanceTimeBy(LibraryFoldersViewModel.NOTICE_MS + 1)
		assertEquals(2, (vm.notice as Notice.Unverified).count)

		vm.move(live, pulse)
		assertEquals(1, (vm.notice as Notice.Moved).count)
		advanceTimeBy(LibraryFoldersViewModel.NOTICE_MS + 1)
		assertEquals("only the pack still without its folder", 1, (vm.notice as Notice.Unverified).count)
		vm.move(live, night)
		advanceTimeBy(LibraryFoldersViewModel.NOTICE_MS + 1)
		assertNull(vm.notice)
	}

	@Test
	fun anImportedPackIsShownWhereItIs() = screen { vm ->
		val live = vm.make("Live")
		vm.open(Place.Folder(live.id))
		vm.showImported(pulse, "Pulse Study")
		assertEquals(Place.Unfiled, vm.place)
		assertEquals("Pulse Study", (vm.notice as Notice.Imported).title)

		vm.open(Place.All)
		vm.showImported(pulse, "Pulse Study")
		assertEquals("All packs has it already", Place.All, vm.place)
	}

	@Test
	fun theOpenFolderIsLeftWhenAnotherWindowDeletesIt() = screen { vm ->
		val live = vm.make("Live")
		vm.open(Place.Folder(live.id))
		store.delete(live, emptyList())
		assertEquals(Place.Overview, vm.place)
	}

	@Test
	fun theOpenListIsFoundAgain() = screen { vm ->
		val live = vm.make("Live")
		for (place in listOf(Place.All, Place.Overview, Place.Unfiled, Place.Folder(live.id))) {
			vm.open(place)
			val next = LibraryFoldersViewModel(PackFolderStore({ record }, identity), UnconfinedTestDispatcher(testScheduler))
			next.restore(vm.saved())
			next.read()
			assertEquals(place, next.place)
			next.viewModelScope.cancel()
		}
	}
}
