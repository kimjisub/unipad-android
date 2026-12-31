package com.kimjisub.launchpad.folders

import com.kimjisub.launchpad.folders.PackFolderStore.Outcome
import com.kimjisub.launchpad.folders.PackFolderStore.State
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.contentHashes
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.writePack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime

/** The folder record on real files: what is kept, what is refused, and what a failure leaves. */
class PackFolderStoreTest {

	private val root = Files.createTempDirectory("pack_folders").toFile()
	private val packs = File(root, "packs").apply { mkdirs() }
	private val card = File(root, "card").apply { mkdirs() }
	private val record = File(root, "app/organization.json")
	private var evidenceGiven = true

	/** The same numbers the app reads with stat(), so replacing files really changes them. */
	private val identity = PackIdentity { pack ->
		if (!evidenceGiven) null
		else PackEvidence(number(pack), time(pack), info = both(File(pack, "info")), sounds = both(File(pack, "keySound")))
	}

	private fun number(file: File) = Files.getAttribute(file.toPath(), "unix:ino") as Long
	// Finer than the app's seconds, so a test need not wait for the clock.
	private fun time(file: File) = (Files.getAttribute(file.toPath(), "unix:ctime") as FileTime).to(java.util.concurrent.TimeUnit.NANOSECONDS)
	private fun both(file: File) = if (file.exists()) "${number(file)}:${time(file)}" else null

	private lateinit var store: PackFolderStore

	@Before
	fun setUp() {
		store = restarted()
	}

	@After
	fun tearDown() {
		record.parentFile?.setWritable(true)
		root.deleteRecursively()
	}

	private fun restarted() = PackFolderStore({ record }, identity)

	private fun pack(name: String, workspace: File = packs) = File(workspace, name).apply { mkdirs() }.also { writePack(it, name) }
	private fun paths(vararg packs: File) = packs.map { it.path }

	private fun now(from: PackFolderStore = store) = (from.state.value as State.Ready).organization
	private fun install(pack: File, from: PackFolderStore = store) = now(from).installAt(pack.path)!!
	private fun folderOf(pack: File, from: PackFolderStore = store) = now(from).folder(install(pack, from).folderId)?.name

	private fun lost(from: PackFolderStore = store) = now(from).installs.count { it.lostFolder }

	private fun <T> done(outcome: Outcome<T>): T = (outcome as Outcome.Done).value
	private fun folder(name: String) = done(store.create(name))
	private fun put(folder: PackFolder?, vararg packs: File) = done(store.move(packs.map(::install), folder?.id))
	private fun remove(folder: PackFolder) = done(store.delete(folder, now().members(folder.id)))

	/** Leaves the same bytes and times in new files, as a copying tool does. */
	private fun replaceFromOutside(pack: File) {
		val copy = File(root, "copy")
		pack.copyRecursively(copy)
		pack.walkTopDown().forEach { File(copy, it.relativeTo(pack).path).setLastModified(it.lastModified()) }
		pack.deleteRecursively()
		assertTrue(copy.renameTo(pack))
	}

	private fun <T> withoutWriting(block: () -> T): T {
		val folder = record.parentFile!!
		assertTrue(folder.setWritable(false))
		assertFalse("these tests need a user who can be refused a write", File(folder, "probe").runCatching { createNewFile() }.getOrDefault(false))
		return try {
			block()
		} finally {
			folder.setWritable(true)
		}
	}

	// Keeping

	@Test
	fun packsThatWereAlreadyThereAreUnfiledAndUntouched() {
		val a = pack("a")
		val b = pack("b")
		val before = contentHashes(packs, includeDirectories = true)
		store.sync(paths(a, b))
		assertEquals(0, lost())
		assertNull(install(a).folderId)
		put(folder("Practice"), a, b)
		assertEquals(before, contentHashes(packs, includeDirectories = true))
	}

	@Test
	fun anEmptyFolderAndWhatIsInAnotherSurviveARestart() {
		val a = pack("a")
		store.sync(paths(a))
		val practice = folder("연습")
		folder("새 곡")
		put(practice, a)

		val next = restarted()
		next.sync(paths(a))
		assertEquals(0, lost(next))
		assertEquals(listOf("연습", "새 곡"), now(next).folders.map { it.name })
		assertEquals("연습", folderOf(a, next))
		assertEquals(install(a).id, install(a, next).id)
	}

	@Test
	fun oneMoveOfManyPacksIsOneRevision() {
		val all = (1..5).map { pack("p$it") }
		store.sync(all.map { it.path })
		val live = folder("Live")
		val before = now().revision
		assertEquals(5, put(live, *all.toTypedArray()).count)
		assertEquals(before + 1, now().revision)
		assertEquals(3, put(null, all[0], all[1], all[2]).count)
		assertEquals(2, now().members(live.id).size)
		assertEquals(5, packs.list()!!.size)
	}

	@Test
	fun onlyPacksThatWereElsewhereCountAsMoved() {
		val a = pack("a")
		val b = pack("b")
		store.sync(paths(a, b))
		val live = folder("Live")
		put(live, a)
		assertEquals(1, put(live, a, b).count)
		val revision = now().revision
		val again = put(live, a, b)
		assertEquals(0, again.count)
		assertNull(again.undo)
		assertEquals(revision, now().revision)
	}

	// Names

	@Test
	fun aTakenNameIsRefusedWithoutTouchingTheFolderThatHasIt() {
		val live = folder("Live")
		val other = folder("Other")
		assertSame(Outcome.NameTaken, store.create(" LIVE "))
		assertSame(Outcome.NameTaken, store.create("미분류"))
		assertSame(Outcome.NameTaken, store.rename(other, "live"))
		assertEquals(listOf(live, other), now().folders)
	}

	@Test
	fun aFolderCanChangeTheCaseOfItsOwnName() {
		val live = folder("Live")
		assertEquals("LIVE", done(store.rename(live, "LIVE")).name)
		assertEquals(live.id, now().folders.single().id)
	}

	// Which install

	@Test
	fun packsOfOneNameInTwoPlacesAreFiledApart() {
		val here = pack("same")
		val there = pack("same", card)
		store.sync(paths(here, there))
		put(folder("Practice"), here)
		assertEquals("Practice", folderOf(here))
		assertNull(folderOf(there))
	}

	@Test
	fun aPackInstalledAgainByTheAppDoesNotGetTheOldFolder() {
		val a = pack("a")
		store.sync(paths(a))
		put(folder("Practice"), a)
		val old = install(a).id
		a.deleteRecursively()
		store.removed(a)
		pack("a")
		store.installed(a)
		assertNull(folderOf(a))
		assertNotEquals(old, install(a).id)
		store.sync(paths(a))
		assertEquals("a pack the app installed is no surprise", 0, lost())
	}

	@Test
	fun aPackReplacedFromOutsideIsUnfiledAndMarkedUntilAnswered() {
		val a = pack("a")
		val b = pack("b")
		store.sync(paths(a, b))
		put(folder("Practice"), a, b)
		replaceFromOutside(a)

		val next = restarted()
		next.sync(paths(a, b))
		assertEquals(1, lost(next))
		assertNull(folderOf(a, next))
		assertEquals("Practice", folderOf(b, next))
		next.sync(paths(a, b))
		assertEquals(1, lost(next))
		assertTrue(File(a, "info").exists())

		val later = restarted()
		later.sync(paths(a, b))
		assertEquals("a restart is no answer", 1, lost(later))
		val before = record.readText()
		withoutWriting { assertSame(Outcome.WriteFailed, later.answered(listOf(install(a, later)))) }
		assertEquals(before, record.readText())
		done(later.answered(listOf(install(a, later))))
		assertEquals(0, lost(later))
		assertEquals(0, lost(restarted().apply { sync(paths(a, b)) }))
	}

	@Test
	fun aPackReplacedAgainBeforeTheAnswerIsStillMarked() {
		val a = pack("a")
		store.sync(paths(a))
		put(folder("Practice"), a)
		replaceFromOutside(a)
		store.sync(paths(a))
		val first = install(a).id
		replaceFromOutside(a)

		val next = restarted()
		next.sync(paths(a))
		assertNotEquals(first, install(a, next).id)
		assertEquals(1, lost(next))
	}

	@Test
	fun rewritingOneFileOfAPackKeepsItsFolder() {
		val a = pack("a")
		store.sync(paths(a))
		put(folder("Practice"), a)
		File(a, "autoPlay").writeText("o 1 1\n")
		val next = restarted()
		next.sync(paths(a))
		assertEquals(0, lost(next))
		assertEquals("Practice", folderOf(a, next))
	}

	@Test
	fun storageWithoutEvidenceKeepsFoldersOnlyUntilTheAppEnds() {
		evidenceGiven = false
		val a = pack("a")
		store.sync(paths(a))
		put(folder("Practice"), a)
		store.sync(paths(a))
		assertEquals(0, lost())
		assertEquals("Practice", folderOf(a))

		val next = restarted()
		next.sync(paths(a))
		assertEquals(1, lost(next))
		assertNull(folderOf(a, next))
		assertEquals("Practice", now(next).folders.single().name)
	}

	@Test
	fun aPackTheAppMovesKeepsItsIdAndFolder() {
		val a = pack("a")
		store.sync(paths(a))
		put(folder("Practice"), a)
		val id = install(a).id
		val install = store.installToMove(a)
		val moved = File(card, "a")
		a.copyRecursively(moved)
		a.deleteRecursively()
		store.relocated(install, moved)
		assertEquals(id, install(moved).id)
		assertEquals("Practice", folderOf(moved))
		assertNull(now().installAt(a.path))
		assertEquals(0, lost(restarted().apply { sync(paths(moved)) }))
	}

	@Test
	fun aPackOnACardThatIsOutKeepsItsFolderForWhenItIsBack() {
		val a = pack("a", card)
		store.sync(paths(a))
		put(folder("Practice"), a)
		val away = File(root, "away")
		assertTrue(card.renameTo(away))
		val next = restarted()
		next.sync(emptyList())
		assertTrue(away.renameTo(card))
		next.sync(paths(a))
		assertEquals(0, lost(next))
		assertEquals("Practice", folderOf(a, next))
	}

	// Deleting and taking back

	@Test
	fun deletingAFolderLeavesItsPacksUnfiledAndUndoBringsBothBack() {
		val a = pack("a")
		val b = pack("b")
		store.sync(paths(a, b))
		val practice = folder("Practice")
		put(practice, a, b)
		val undo = remove(practice)
		assertTrue(now().folders.isEmpty())
		assertNull(folderOf(a))
		assertTrue(a.isDirectory && b.isDirectory)

		val undone = done(store.undo(undo))
		assertEquals(2 to 0, undone.restored to undone.kept)
		assertEquals(practice, undone.folder)
		assertEquals(listOf("Practice", "Practice"), listOf(folderOf(a), folderOf(b)))
	}

	@Test
	fun undoLeavesWhatWasMovedOrDeletedSinceAndANewFolderOfTheName() {
		val a = pack("a")
		val b = pack("b")
		val c = pack("c")
		store.sync(paths(a, b, c))
		val practice = folder("연습")
		val live = folder("공연")
		put(practice, a, b, c)
		val undo = remove(practice)
		put(live, b)
		c.deleteRecursively()
		store.removed(c)
		val taken = folder("연습")

		val undone = done(store.undo(undo))
		assertEquals("연습 (2)", undone.folder!!.name)
		assertEquals(practice.id, undone.folder.id)
		assertEquals(1 to 1, undone.restored to undone.kept)
		assertEquals("연습 (2)", folderOf(a))
		assertEquals("공연", folderOf(b))
		assertNull(now().installAt(c.path))
		assertTrue(now().members(taken.id).isEmpty())
	}

	@Test
	fun anOldUndoDoesNotOverrideAPackMovedAwayAndBack() {
		val a = pack("a")
		store.sync(paths(a))
		val one = folder("One")
		val two = folder("Two")
		val undo = put(one, a).undo!!
		put(two, a)
		put(one, a)
		val undone = done(store.undo(undo))
		assertEquals(0 to 1, undone.restored to undone.kept)
		assertEquals("One", folderOf(a))
	}

	@Test
	fun undoOfAMoveMarksThePacksItPutsBackAsBeforeAndNoOthers() {
		val a = pack("a")
		val b = pack("b")
		val c = pack("c")
		store.sync(paths(a, b, c))
		put(folder("Practice"), a, b)
		replaceFromOutside(a)
		replaceFromOutside(b)
		store.sync(paths(a, b, c))
		assertEquals(2, lost())

		val undo = put(folder("One"), a, b, c).undo!!
		assertEquals(0, lost())
		put(folder("Two"), b)
		val undone = done(store.undo(undo))
		assertEquals(2 to 1, undone.restored to undone.kept)
		assertEquals(listOf(true, false, false), listOf(a, b, c).map { install(it).lostFolder })
		assertEquals("Two", folderOf(b))
		assertTrue("also after a restart", install(a, restarted().apply { sync(paths(a, b, c)) }).lostFolder)
	}

	@Test
	fun undoOfAMoveDoesNotAskAgainWhatWasAnsweredBeforeTheMove() {
		val a = pack("a")
		store.sync(paths(a))
		put(folder("Practice"), a)
		replaceFromOutside(a)
		store.sync(paths(a))
		// Chosen before the answer, moved after it.
		val chosen = install(a)
		done(store.answered(listOf(chosen)))
		val undo = done(store.move(listOf(chosen), folder("One").id)).undo!!
		assertEquals(1, done(store.undo(undo)).restored)
		assertEquals(0, lost())
	}

	@Test
	fun undoOfAMoveOutOfAFolderDeletedSinceLeavesThePackWhereItIs() {
		val a = pack("a")
		store.sync(paths(a))
		val one = folder("One")
		val two = folder("Two")
		put(one, a)
		val undo = put(two, a).undo!!
		remove(one)
		val undone = done(store.undo(undo))
		assertEquals(0 to 1, undone.restored to undone.kept)
		assertEquals("Two", folderOf(a))
	}

	@Test
	fun undoTwiceIsRefused() {
		val a = pack("a")
		store.sync(paths(a))
		val practice = folder("Practice")
		put(practice, a)
		val undo = remove(practice)
		done(store.undo(undo))
		val after = now()
		assertSame(Outcome.Changed, store.undo(undo))
		assertEquals(after, now())
	}

	// What was seen is no longer so

	@Test
	fun aChoiceMadeOnAnOlderListIsNotApplied() {
		val a = pack("a")
		val b = pack("b")
		store.sync(paths(a, b))
		val live = folder("Live")
		val practice = folder("Practice")
		val seen = listOf(install(a), install(b))
		put(practice, b)
		assertSame(Outcome.Changed, store.move(seen, live.id))
		assertNull("not even the pack that did not change", folderOf(a))
		assertEquals("Practice", folderOf(b))
	}

	@Test
	fun aFolderThatIsGoneIsNotMadeAgain() {
		val a = pack("a")
		store.sync(paths(a))
		val live = folder("Live")
		val seen = install(a)
		remove(live)
		assertSame(Outcome.Changed, store.move(listOf(seen), live.id))
		assertSame(Outcome.Changed, store.rename(live, "Other"))
		assertSame(Outcome.Changed, store.delete(live, emptyList()))
		assertTrue(now().folders.isEmpty())
	}

	@Test
	fun aPackReplacedOrDeletedAfterItWasChosenIsNotMoved() {
		val a = pack("a")
		store.sync(paths(a))
		val live = folder("Live")
		val seen = install(a)
		a.deleteRecursively()
		assertSame(Outcome.Changed, store.move(listOf(seen), live.id))
		pack("a")
		assertSame(Outcome.Changed, store.move(listOf(seen), live.id))
	}

	@Test
	fun aFolderThatGainedAPackIsNotDeletedOnTheOldCount() {
		val a = pack("a")
		store.sync(paths(a))
		val live = folder("Live")
		put(live, a)
		assertSame(Outcome.Changed, store.delete(live, emptyList()))
		assertEquals("Live", folderOf(a))
	}

	// Failures

	@Test
	fun aFailedWriteChangesNothingAndTheSameChoiceWorksLater() {
		val a = pack("a")
		val b = pack("b")
		store.sync(paths(a, b))
		val practice = folder("Practice")
		val live = folder("Live")
		put(practice, a, b)
		val before = now()
		val bytes = record.readText()
		val seen = listOf(install(a), install(b))
		withoutWriting {
			assertSame(Outcome.WriteFailed, store.move(seen, live.id))
			assertSame(Outcome.WriteFailed, store.create("New"))
			assertSame(Outcome.WriteFailed, store.rename(live, "New"))
			assertSame(Outcome.WriteFailed, store.delete(practice, before.members(practice.id)))
			assertEquals(before, now())
		}
		assertEquals(bytes, record.readText())
		assertEquals(2, done(store.move(seen, live.id)).count)
		assertEquals(listOf(record.name), record.parentFile!!.list()!!.toList())
	}

	@Test
	fun aPackInstalledWhileNothingCanBeWrittenIsListedAndRegisteredLater() {
		val old = pack("a")
		store.sync(paths(old))
		val practice = folder("Practice")
		put(practice, old)
		old.deleteRecursively()
		pack("a")
		val id = withoutWriting {
			store.installed(old)
			store.sync(paths(old))
			assertEquals(0, lost())
			assertNull(folderOf(old))
			install(old).id
		}
		assertTrue(old.isDirectory)
		// The next change takes the registration along.
		assertEquals(1, put(practice, old).count)
		assertEquals(id, install(old).id)
		assertEquals(0, lost(restarted().apply { sync(paths(old)) }))
	}

	@Test
	fun aRecordThatCannotBeReadIsNeitherEmptyNorOverwritten() {
		val a = pack("a")
		store.sync(paths(a))
		val practice = folder("Practice")
		put(practice, a)
		val seen = install(a)
		val good = record.readText()
		val broken = listOf(
			"",
			good.dropLast(good.length / 2),
			good.replace("\"format\":1", "\"format\":2"),
			good.replace("\"folders\":[", "\"later\":1,\"folders\":["),
			good.replace(Regex("\"folders\":\\[[^]]*]"), "\"folders\":[]"),
		)
		for (text in broken) {
			record.writeText(text)
			val next = restarted()
			next.sync(paths(a))
			assertSame(text, State.Unreadable, next.state.value)
			next.installed(a)
			next.removed(File(packs, "gone"))
			assertSame(Outcome.Unreadable, next.create("New"))
			assertSame(Outcome.Unreadable, next.move(listOf(seen), null))
			assertEquals(text, record.readText())
			assertTrue(a.isDirectory)
		}
		record.writeText(good)
		val next = restarted()
		next.sync(paths(a))
		assertEquals("Practice", folderOf(a, next))
	}

	@Test
	fun aRecordOutOfReachIsNotTakenForAFirstStart() {
		folder("Practice")
		val folder = record.parentFile!!
		assertTrue(folder.setExecutable(false))
		try {
			val next = restarted()
			next.sync(emptyList())
			assertSame(State.Unreadable, next.state.value)
		} finally {
			folder.setExecutable(true)
		}
	}

	@Test
	fun aHalfWrittenRecordOfAKilledAppIsIgnored() {
		folder("Practice")
		File(record.path + ".new").writeText("{\"format\":1,")
		val next = restarted()
		next.sync(emptyList())
		assertEquals("Practice", now(next).folders.single().name)
		assertTrue(next.create("Live") is Outcome.Done)
	}

	@Test
	fun changesFromTwoThreadsAreAllKept() {
		val threads = (0 until 4).map { t -> Thread { repeat(10) { store.create("$t-$it") } } }
		threads.forEach(Thread::start)
		threads.forEach(Thread::join)
		assertEquals(40, now().folders.size)
		assertEquals(40L, now().revision)
	}
}
