package com.kimjisub.launchpad.basefeatures

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.MainActivity
import com.kimjisub.launchpad.db.AppDatabase
import com.kimjisub.launchpad.folders.PackFolderStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File
import java.security.MessageDigest

/**
 * Folders of the pack library on a real phone's storage: made, filled, renamed, deleted and taken back
 * through the screen, with the record really refused a write or broken, and the packs' files and saved
 * plays the same afterwards.
 */
@RunWith(AndroidJUnit4::class)
class PackFoldersTest {
    private lateinit var screen: FeatureScreen
    private val record by lazy { File(screen.context.filesDir, "pack-folders/organization.json") }
    private val packs by lazy { NAMES.map { File(screen.workspace, "folders-pack-$it") } }

    @Before fun setUp() {
        screen = FeatureScreen()
        removeFixtures()
        screen.assertDedicatedWorkspace()
        screen.install()
        packs.forEach { pack ->
            screen.pack().copyRecursively(pack, overwrite = true)
            File(pack, "info").apply { writeText(readText().replace(FeatureScreen.TITLE, pack.name)) }
        }
        screen.pack().deleteRecursively()
    }

    @After fun tearDown() {
        screen.close()
        removeFixtures()
    }

    private fun removeFixtures() {
        record.parentFile!!.apply { setWritable(true); deleteRecursively() }
        packs.forEach { it.deleteRecursively(); screen.repo.delete(it.name) }
    }

    @Test fun packsAreFiledRenamedAndTakenBackWithoutTouchingTheirFiles() {
        screen.repo.getOrCreate(packs[0].name)
        screen.repo.toggleBookmark(packs[0].name)
        screen.repo.recordOpen(packs[0].name)
        val before = files()
        openLibrary()

        tap("folders_back")
        assertEquals(listOf("3", "3"), listOf(countOf("folders_row_all"), countOf("folders_row_unfiled")))
        makeFolder("Practice")
        // A new folder opens empty and offers to fill itself.
        tap("folders_choose_packs")
        tap("main_pick_${packs[0].name}")
        tap("main_pick_${packs[1].name}")
        tap("folders_pick_move")
        tap("folders_dialog_confirm")
        screen.node(By.text(screen.plural(R.plurals.folders_moved, 2, "Practice")))
        assertEquals(listOf(packs[0], packs[1]).map { it.name }.toSet(), rows())

        // Searching stays inside the folder.
        screen.clickDescription(R.string.transfer_search)
        screen.node(By.focused(true)).text = "folders-pack"
        screen.await("Search left the folder: ${rows()}") { rows() == setOf(packs[0].name, packs[1].name) }
        screen.clickDescription(R.string.transfer_search)

        // Another folder cannot take the name; the typed one stays.
        tap("folders_back")
        tap("folders_create")
        type("PRACTICE")
        tap("folders_dialog_confirm")
        screen.node(By.text(screen.text(R.string.folders_name_taken)))
        assertEquals("PRACTICE", screen.node(By.res("folders_name_field")).text)
        tap("folders_dialog_other")

        screen.click(By.text("Practice"))
        tap("folders_menu")
        tap("folders_menu_rename")
        type("Evening")
        tap("folders_dialog_confirm")
        screen.node(By.res("folders_place").text("Evening"))

        tap("folders_menu")
        tap("folders_menu_delete")
        tap("folders_dialog_confirm")
        screen.node(By.res("folders_place").text(screen.text(R.string.folders_unfiled)))
        assertEquals(packs.map { it.name }.toSet(), rows())
        tap("folders_notice_action")
        screen.node(By.res("folders_place").text("Evening"))
        screen.node(By.text(screen.plural(R.plurals.folders_restored, 2)))
        assertEquals(setOf(packs[0].name, packs[1].name), rows())

        assertEquals("Filing packs changed their files", before, files())
        val saved = AppDatabase.getInstance(screen.context).openHelper.readableDatabase
            .query("SELECT bookmark, openCount FROM Unipack WHERE id = '${packs[0].name}'").use { it.moveToFirst(); it.getInt(0) to it.getInt(1) }
        assertEquals(1 to 1, saved)

        // The same record read by a new store, as after a restart.
        val again = PackFolderStore({ record }, com.kimjisub.launchpad.folders.StoragePackIdentity)
        assertEquals("The storage gave other numbers for the same packs", 0, again.sync(packs.map { it.path }))
        val organization = (again.state.value as PackFolderStore.State.Ready).organization
        assertEquals("Evening", organization.folder(organization.installAt(packs[0].path)!!.folderId)!!.name)
        play(packs[0])
    }

    @Test fun aRefusedWriteKeepsTheFoldersAndThePicks() {
        openLibrary()
        tap("folders_back")
        makeFolder("Practice")
        tap("folders_back")
        screen.click(By.res("folders_row_all"))
        tap("folders_select")
        tap("main_pick_${packs[0].name}")
        tap("folders_pick_move")
        screen.click(By.res("folders_destination").hasDescendant(By.text("Practice")))
        val before = record.readText()
        assertTrue(record.parentFile!!.setWritable(false))
        tap("folders_dialog_confirm")
        screen.node(By.text(screen.text(R.string.folders_write_failed)))
        assertEquals(before, record.readText())
        tap("folders_dialog_other")
        assertTrue("The destination was dropped", screen.node(By.res("folders_destination").hasDescendant(By.text("Practice"))).isChecked)
        assertTrue(record.parentFile!!.setWritable(true))
        tap("folders_dialog_confirm")
        screen.node(By.text(screen.plural(R.plurals.folders_moved, 1, "Practice")))
    }

    @Test fun aBrokenRecordLeavesAllPacksPlayableAndIsNotOverwritten() {
        record.parentFile!!.mkdirs()
        record.writeText("{\"format\":1,\"fold")
        openLibrary()
        assertEquals(packs.map { it.name }.toSet(), rows())
        assertFalse("Picking needs the record", screen.has(By.res("folders_select")))
        tap("folders_back")
        screen.node(By.text(screen.text(R.string.folders_read_failed)))
        assertFalse("An unreadable record looked like an empty list", screen.has(By.res("folders_row_unfiled")))
        tap("folders_dialog_confirm")
        screen.node(By.res("folders_place").text(screen.text(R.string.folders_all)))
        play(packs[1])
        assertEquals("{\"format\":1,\"fold", record.readText())
    }

    @Test fun aPackReplacedOutsideTheAppAsksForItsFolderAgain() {
        val store: PackFolderStore = GlobalContext.get().get()
        store.sync(packs.map { it.path })
        val folder = (store.create("Practice") as PackFolderStore.Outcome.Done).value
        fun organization() = (store.state.value as PackFolderStore.State.Ready).organization
        store.move(packs.map { organization().installAt(it.path)!! }, folder.id)
        // The storage counts changes in seconds.
        android.os.SystemClock.sleep(1100)
        val copy = File(screen.workspace, "folders-pack-copy")
        packs[0].copyRecursively(copy)
        packs[0].deleteRecursively()
        assertTrue(copy.renameTo(packs[0]))

        openLibrary()
        screen.node(By.text(screen.plural(R.plurals.folders_unverified, 1)))
        assertNull(organization().installAt(packs[0].path)!!.folderId)
        assertEquals(folder.id, organization().installAt(packs[1].path)!!.folderId)
        tap("folders_notice_action")
        screen.node(By.res("folders_place").text(screen.text(R.string.folders_unfiled)))
        assertEquals(setOf(packs[0].name), rows())
    }

    @Test fun takingADeletionBackLeavesWhatChangedMeanwhile() {
        val store: PackFolderStore = GlobalContext.get().get()
        openLibrary()
        tap("folders_back")
        makeFolder("연습")
        tap("folders_choose_packs")
        packs.forEach { tap("main_pick_${it.name}") }
        tap("folders_pick_move")
        tap("folders_dialog_confirm")
        screen.node(By.res("folders_notice"))
        tap("folders_menu")
        tap("folders_menu_delete")
        tap("folders_dialog_confirm")
        screen.node(By.text(screen.plural(R.plurals.folders_deleted, 3)))
        // As another window of the app would.
        val live = (store.create("공연") as PackFolderStore.Outcome.Done).value
        val organization = (store.state.value as PackFolderStore.State.Ready).organization
        store.move(listOf(organization.installAt(packs[2].path)!!), live.id)
        store.create("연습")
        tap("folders_notice_action")
        screen.node(By.res("folders_place").text("연습 (2)"))
        screen.node(By.text("${screen.plural(R.plurals.folders_restored, 2)} · ${screen.plural(R.plurals.folders_kept, 1)}"))
        assertEquals(setOf(packs[0].name, packs[1].name), rows())
        screen.capture("undo-name-taken")
        screen.click(By.res("folders_back"))
        screen.click(By.text("공연"))
        screen.node(By.res("main_pack_${packs[2].name}"))
        assertEquals(setOf(packs[2].name), rows())
    }

    private fun openLibrary() {
        screen.launch(MainActivity::class.java)
        screen.node(By.res("main_pack_${packs[0].name}"))
    }

    private fun tap(tag: String) = screen.click(By.res(tag))

    private fun type(text: String) {
        screen.node(By.res("folders_name_field")).text = text
    }

    private fun makeFolder(name: String) {
        tap("folders_create")
        type(name)
        tap("folders_dialog_confirm")
        screen.node(By.res("folders_place").text(name))
    }

    private fun FeatureScreen.plural(id: Int, count: Int, place: String): String =
        com.kimjisub.launchpad.AppLanguage.localized(context).resources.getQuantityString(id, count, count, text(R.string.folders_destination).replace("%1\$s", place))

    private fun countOf(tag: String): String = screen.node(By.res(tag)).children.map(UiObject2::getText).last { it != null }

    private fun rows(): Set<String> = screen.device.findObjects(By.res(java.util.regex.Pattern.compile("main_pack_.*")))
        .map { it.resourceName.removePrefix("main_pack_") }.toSet()

    private fun play(pack: File) {
        screen.click(By.res("main_pack_${pack.name}"))
        screen.node(By.res("main_play"))
        android.os.SystemClock.sleep(400) // Play fades in with the chosen pack's panel
        tap("main_play")
        screen.await("${pack.name} did not open", screen::ready)
    }

    /** Every file of the packs with its contents and time. */
    private fun files(): Map<String, String> = packs.flatMap { pack -> pack.walkTopDown().toList() }.associate { file ->
        val content = if (file.isFile) MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) } else "folder"
        file.path to "$content ${file.lastModified()}"
    }

    private companion object {
        val NAMES = listOf("a", "b", "c")
    }
}
