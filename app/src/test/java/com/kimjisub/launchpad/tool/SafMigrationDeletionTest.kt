package com.kimjisub.launchpad.tool

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PackStaging
import com.kimjisub.launchpad.folders.PackEvidence
import com.kimjisub.launchpad.folders.PackFolderStore
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.unipack.UniPackFolder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import net.lingala.zip4j.ZipFile
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
class SafMigrationDeletionTest(private val route: String) {
    @get:Rule val tmp = TemporaryFolder()
    private val context = mockk<Context>()
    private val resolver = mockk<ContentResolver>()
    private lateinit var workspace: File
    private lateinit var source: File
    private lateinit var target: File
    private lateinit var cache: File

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        workspace = tmp.newFolder("workspace")
        source = File(workspace, "pack").apply { mkdir() }
        File(source, "info").writeText("title=Original")
        target = tmp.newFolder("target")
        cache = tmp.newFolder("cache")
        every { context.cacheDir } returns cache
        every { context.contentResolver } returns resolver
        // Keep real DocumentFile directory creation and transfer I/O; only Android URI/MIME
        // helpers and the resolver boundary need substitutes on the JVM.
        mockkStatic(Uri::class)
        every { Uri.fromFile(any()) } answers {
            val file = firstArg<File>()
            mockk<Uri> {
                every { path } returns file.path
                every { scheme } returns "file"
            }
        }
        mockkStatic(MimeTypeMap::class)
        val mimeTypes = mockk<MimeTypeMap>()
        every { mimeTypes.getMimeTypeFromExtension(any()) } returns null
        every { mimeTypes.getExtensionFromMimeType(any()) } returns null
        every { MimeTypeMap.getSingleton() } returns mimeTypes
        every { resolver.openOutputStream(any()) } answers { File(firstArg<Uri>().path!!).outputStream() }
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
        tmp.root.walkTopDown().forEach { it.setWritable(true) }
    }

    @Test fun restoringAnOriginalBackupZipPreservesCaseAndNormalizationVariants() = runBlocking {
        assumeTrue(route == "zip")
        val archive = File(tmp.root, "original.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            val entries = linkedMapOf(
                "info" to "title=Backup\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=1\n",
                "keySound" to "1 1 1 end.wav\n1 1 2 END.wav\n1 1 3 café.wav\n1 1 4 cafe\u0301.wav\n",
                "sounds/end.wav" to "lower", "sounds/END.wav" to "upper",
                "sounds/café.wav" to "composed", "sounds/cafe\u0301.wav" to "decomposed")
            for ((path, text) in entries) {
                zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry()
            }
        }
        every { resolver.openInputStream(any()) } answers { File(firstArg<Uri>().path!!).inputStream() }
        val result = SafMigrationHelper(context).transferSafZipToFile(
            listOf(DocumentFile.fromFile(archive)), target, false) { _, _, _ -> }
        assertEquals(1, result.transferred)
        assertEquals(0, result.failed)
        val pack = UniPackFolder(File(target, "original")).load().loadDetail()
        assertNull(pack.errorDetail)
        assertEquals(listOf("lower", "upper", "composed", "decomposed"), (0..3).map {
            pack.soundTable!![0][0][it]!!.first().file.readText()
        })
    }

    @Test fun restoringABackedUpFolderOfSeveralPacksBringsEveryFileBack() = runBlocking {
        assumeTrue(route == "zip")
        val archive = File(tmp.root, "collection.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            for (path in listOf("collection/One/info", "collection/Two/info")) {
                zip.putNextEntry(ZipEntry(path)); zip.write(path.toByteArray()); zip.closeEntry()
            }
        }
        every { resolver.openInputStream(any()) } answers { File(firstArg<Uri>().path!!).inputStream() }

        val result = SafMigrationHelper(context)
            .transferSafZipToFile(listOf(DocumentFile.fromFile(archive)), target, true) { _, _, _ -> }

        assertEquals(SafMigrationHelper.TransferResult(1, 1, 0, 0, emptyList<String>()), result)
        assertEquals(setOf("collection/One/info", "collection/Two/info"),
            target.walkTopDown().filter { it.isFile }.map { it.readText() }.toSet())
    }

    @Test fun restoringAZipBackupPausesBeforeEachFileAndKeepsTheBackupUntilThePackIsInPlace() = runBlocking {
        assumeTrue(route == "zip")
        val archive = File(tmp.root, "backup.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            for (path in listOf("info", "keySound", "sounds/a.wav")) {
                zip.putNextEntry(ZipEntry(path)); zip.write(path.toByteArray()); zip.closeEntry()
            }
        }
        every { resolver.openInputStream(any()) } answers { File(firstArg<Uri>().path!!).inputStream() }
        val pauses = mutableListOf<Pair<Boolean, Boolean>>()

        val result = SafMigrationHelper(context, awaitResume = { pauses += File(target, "backup").exists() to archive.exists() })
            .transferSafZipToFile(listOf(DocumentFile.fromFile(archive)), target, true) { _, _, _ -> }

        assertEquals(SafMigrationHelper.TransferResult(1, 1, 0, 0, emptyList<String>()), result)
        assertEquals(List(1 + 3) { false to true }, pauses)
        assertFalse(archive.exists())
        assertEquals("sounds/a.wav", File(target, "backup/sounds/a.wav").readText())
    }

    @Test fun movingAPackWithAnExistingLinkPreservesTheOtherPack() = runBlocking {
        val otherPack = tmp.newFolder("other-pack")
        val sound = File(otherPack, "sound.wav").apply { writeText("keep other pack") }
        Files.createSymbolicLink(File(source, "linked-pack").toPath(), otherPack.toPath())

        val result = transfer(deleteSource = true)

        assertEquals(SafMigrationHelper.TransferResult(1, 1, 0, 0, emptyList<String>()), result)
        assertTrue("other pack sound was deleted", sound.isFile)
        assertEquals("keep other pack", sound.readText())
        assertFalse("completed move must remove its source", source.exists())
        assertCopiedInfo()
    }

    @Test fun copyingKeepsTheSourceAndCompleteDestination() = runBlocking {
        val result = transfer(deleteSource = false)

        assertEquals(1, result.transferred)
        assertEquals(0, result.failed)
        assertEquals("title=Original", File(source, "info").readText())
        assertCopiedInfo()
    }

    @Test fun aNameCollisionSkipsTheMoveAndPreservesBothCopies() = runBlocking {
        val existing = if (route == "zip") File(target, "pack.zip").apply { writeText("existing backup") }
            else File(target, "pack").apply { mkdir(); File(this, "info").writeText("existing pack") }

        val result = transfer(deleteSource = true)

        assertEquals(SafMigrationHelper.TransferResult(1, 0, 1, 0, emptyList<String>()), result)
        assertEquals("title=Original", File(source, "info").readText())
        assertEquals(if (route == "zip") "existing backup" else "existing pack",
            (if (existing.isFile) existing else File(existing, "info")).readText())
    }

    @Test fun aCopyFailureKeepsTheSourceAndRemovesThePartialDestination() = runBlocking {
        if (route == "file") {
            Files.createSymbolicLink(File(source, "missing-sound").toPath(), File(tmp.root, "missing").toPath())
        } else {
            every { resolver.openOutputStream(any()) } throws IOException("write refused")
        }

        val result = transfer(deleteSource = true)

        assertEquals(0, result.transferred)
        assertEquals(1, result.failed)
        assertEquals("title=Original", File(source, "info").readText())
        assertEquals(emptyList<String>(), target.listFiles()!!.map { it.name })
    }

    @Test fun aFolderThatCannotBeReadFailsTheMoveAndKeepsTheSource() = runBlocking {
        val sounds = File(source, "sounds").apply { mkdir() }
        File(sounds, "s0.wav").writeText("sound")
        sounds.setReadable(false)
        try {
            assumeTrue("needs a file system that enforces permissions", sounds.listFiles() == null)

            val result = transfer(deleteSource = true)

            assertEquals(0, result.transferred)
            assertEquals(1, result.failed)
            assertTrue(result.errors.single(), result.errors.single().contains("sounds"))
        } finally {
            sounds.setReadable(true)
        }
        assertEquals("title=Original", File(source, "info").readText())
        assertEquals("sound", File(sounds, "s0.wav").readText())
        assertEquals(emptyList<String>(), target.list()!!.toList())
    }

    @Test fun aSubfolderTheBackupFolderCannotCreateFailsTheMoveAndKeepsTheSource() = runBlocking {
        assumeTrue(route == "folder")
        File(source, "sounds").apply { mkdir(); File(this, "s0.wav").writeText("sound") }
        val backupFolder = spyk(DocumentFile.fromFile(target)) {
            every { createDirectory(any()) } answers {
                callOriginal()?.let { entry -> spyk(entry) { every { createDirectory(any()) } returns null } }
            }
        }

        val result = SafMigrationHelper(context).transferFileToSaf(listOf(source), backupFolder, true) { _, _, _ -> }

        assertEquals(0, result.transferred)
        assertEquals(1, result.failed)
        assertTrue(result.errors.single(), result.errors.single().contains("sounds"))
        assertEquals("sound", File(source, "sounds/s0.wav").readText())
        assertEquals(emptyList<String>(), target.list()!!.toList())
    }

    @Test fun aKillWhileDeletingTheSourceLeavesNoHalfDeletedPackInTheList() = runBlocking {
        // A folder whose files cannot be deleted stands in for a kill part way through deletion.
        val sounds = File(source, "sounds").apply { mkdir() }
        File(sounds, "s0.wav").writeText("sound")
        makeReadOnly(sounds)

        val result = transfer(deleteSource = true)

        assertEquals(1, result.transferred)
        assertFalse("half-deleted source stays where packs are listed", source.exists())
        assertEquals(emptyList<File>(), WorkspaceManager.packFolders(workspace))
        val leftovers = PackStaging.setAsideLeftovers(workspace)
        assertTrue("the next start's cleanup does not find the remains",
            leftovers.any { leftover -> leftover.walkTopDown().any { it.name == "s0.wav" } })
        assertCopiedInfo()
    }

    @Test fun aMovedPackKeepsItsFolderAndACopyIsANewPack() = runBlocking {
        assumeTrue(route == "file")
        val store = PackFolderStore({ File(cache, "organization.json") }, { PackEvidence(it.path.hashCode().toLong(), 1) })
        store.sync(listOf(source.path))
        val folder = (store.create("Practice") as PackFolderStore.Outcome.Done).value
        fun installs() = (store.state.value as PackFolderStore.State.Ready).organization.installs
        store.move(installs(), folder.id)
        val before = installs().single()

        val copies = File(target, "copies").apply { mkdir() }
        SafMigrationHelper(context, packFolders = store).transferFileToFile(listOf(source), copies, false) { _, _, _ -> }
        assertEquals(listOf(folder.id, null), installs().map { it.folderId })

        SafMigrationHelper(context, packFolders = store).transferFileToFile(listOf(source), target, true) { _, _, _ -> }
        val moved = installs().single { it.path == File(target, source.name).path }
        assertEquals(before.id to folder.id, moved.id to moved.folderId)
        assertEquals("the old place is not kept", 2, installs().size)
    }

    @Test fun aPackMovedToABackupLeavesItsFolder() = runBlocking {
        assumeTrue(route != "file")
        val store = PackFolderStore({ File(cache, "organization.json") }, { PackEvidence(1, 1) })
        store.sync(listOf(source.path))
        val helper = SafMigrationHelper(context, packFolders = store)
        val backup = DocumentFile.fromFile(target)
        val result = if (route == "zip") helper.transferFileToSafZip(listOf(source), backup, true) { _, _, _ -> }
            else helper.transferFileToSaf(listOf(source), backup, true) { _, _, _ -> }
        assertEquals(1, result.transferred)
        assertEquals(emptyList<Any>(), (store.state.value as PackFolderStore.State.Ready).organization.installs)
    }

    @Test fun aSourceThatCannotBeSetAsideIsKeptWhole() = runBlocking {
        makeReadOnly(workspace)

        val result = transfer(deleteSource = true)

        assertEquals(0, result.transferred)
        assertEquals(1, result.failed)
        assertTrue(result.errors.single(), result.errors.single().contains("the original was kept"))
        assertEquals("title=Original", File(source, "info").readText())
        assertCopiedInfo()
    }

    @Test fun aBackupThatCannotBeRenamedIsRemovedAndTheSourceKept() = runBlocking {
        assumeTrue(route != "file")
        val result = transfer(deleteSource = true, renamedTo = { null })

        assertEquals(0, result.transferred)
        assertEquals(1, result.failed)
        assertEquals("title=Original", File(source, "info").readText())
        assertEquals(emptyList<String>(), target.list()!!.toList())
    }

    @Test fun aBackupThatTheProviderNamesDifferentlyKeepsTheSource() = runBlocking {
        assumeTrue(route != "file")
        val result = transfer(deleteSource = true, renamedTo = { it.replace("pack", "pack (1)") })

        assertEquals(0, result.transferred)
        assertEquals(1, result.failed)
        assertTrue(result.errors.single(), result.errors.single().contains("pack (1)"))
        assertEquals("title=Original", File(source, "info").readText())
        assertEquals(listOf(if (route == "zip") "pack (1).zip" else "pack (1)"), target.list()!!.toList())
    }

    @Test fun onlyPartialEntriesAreRemovedFromTheBackupFolder() = runBlocking {
        assumeTrue(route != "file")
        val leftovers = listOf(
            File(target, ".unipad-partial-0b6f1a52-3f4e-4c55-9d64-0d4b8a3c2e11").apply { mkdir(); File(this, "info").writeText("partial") },
            File(target, ".unipad-partial-7d2c9e40-5a1b-4f63-8e2d-1c9b0a4f6d22.zip").apply { writeText("partial archive") },
        )
        val kept = listOf(
            File(target, ".hidden-note").apply { writeText("someone's file") },
            File(target, "notes.txt").apply { writeText("someone's file") },
            File(target, "other-pack").apply { mkdir(); File(this, "info").writeText("other") },
            File(target, "unipad-partial-looking.zip").apply { writeText("not ours") },
        )

        val result = transfer(deleteSource = false)

        assertEquals(1, result.transferred)
        leftovers.forEach { assertFalse("${it.name} was left", it.exists()) }
        kept.forEach { assertTrue("${it.name} was removed", it.exists()) }
        assertCopiedInfo()
    }

    @Test fun aBackupBeingWrittenIsNotUnderThePackNameAndAnotherExportKeepsIt() = runBlocking {
        assumeTrue(route != "file")
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = AtomicInteger()
        every { resolver.openOutputStream(any()) } answers {
            if (writes.getAndIncrement() == 0) {
                writing.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            File(firstArg<Uri>().path!!).outputStream()
        }
        val first = async(Dispatchers.IO) { transfer(deleteSource = true) }
        try {
            assertTrue(writing.await(10, TimeUnit.SECONDS))
            val inProgress = target.list()!!.single()
            assertTrue("unfinished backup is listed as $inProgress", inProgress.startsWith(".unipad-partial-"))

            val second = File(workspace, "second").apply { mkdir(); File(this, "info").writeText("second") }
            val helper = SafMigrationHelper(context)
            val secondResult = if (route == "zip") helper.transferFileToSafZip(listOf(second), DocumentFile.fromFile(target), false) { _, _, _ -> }
                else helper.transferFileToSaf(listOf(second), DocumentFile.fromFile(target), false) { _, _, _ -> }
            assertEquals(1, secondResult.transferred)
            assertTrue("another export removed the running export's entry", File(target, inProgress).exists())
        } finally {
            release.countDown()
        }
        assertEquals(SafMigrationHelper.TransferResult(1, 1, 0, 0, emptyList<String>()), first.await())
        assertFalse(source.exists())
        assertCopiedInfo()
    }

    @Test fun startupCleanupRemovesOnlyTheArchivesKilledTransfersLeft() = runBlocking {
        assumeTrue(route == "zip")
        val leftovers = listOf(
            File(cache, "transfer-4815162342.zip").apply { writeText("left by an earlier version") },
            File(cache, ".unipad-staging/5e3b/transfer.zip").apply { parentFile!!.mkdirs(); writeText("left by a killed transfer") },
        )
        val kept = listOf(File(cache, "theme_import_1.zip"), File(cache, "transfer-notes.txt"), File(cache, "image.png"))
            .onEach { it.writeText("other") }

        cleanUp(setAside = { SafMigrationHelper.setAsideTempArchives(cache) })

        leftovers.forEach { assertFalse("${it.path} was left", it.exists()) }
        kept.forEach { assertTrue("${it.name} was removed", it.exists()) }
        assertEquals(kept.map { it.name }.sorted(), cache.list()!!.sorted())
    }

    @Test fun aTransferStartedDuringStartupCleanupKeepsItsArchive() = runBlocking {
        assumeTrue(route == "zip")
        File(cache, ".unipad-staging/5e3b/transfer.zip").apply { parentFile!!.mkdirs(); writeText("left by a killed transfer") }
        val settingAside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            PackStaging.startCleanup(scope, setAside = {
                settingAside.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                SafMigrationHelper.setAsideTempArchives(cache)
            }, deleteLeftovers = { it.forEach(FileManager::deleteDirectory) })
            assertTrue(settingAside.await(10, TimeUnit.SECONDS))
            val exporting = async(Dispatchers.IO) { transfer(deleteSource = false) }
            try {
                assertNull("the transfer wrote its archive before the cleanup set leftovers aside",
                    withTimeoutOrNull(1000) { exporting.await() })
            } finally {
                release.countDown()
            }
            assertEquals(1, exporting.await().transferred)
            scope.coroutineContext[Job]!!.children.toList().joinAll()
        } finally {
            release.countDown()
            scope.cancel()
        }
        assertCopiedInfo()
        assertEquals(emptyList<String>(), cache.list()!!.toList())
    }

    @Test fun everyPauseLeavesEachPackWholeAtExactlyOneEnd() = runBlocking {
        val packs = listOf(source, File(workspace, "pack2").apply { mkdir() }).onEach(::writeFourFiles)
        val pauses = mutableListOf<Map<String, String>>()

        val result = transfer(packs, deleteSource = true) { pauses += packs.associate { it.name to whereIs(it) } }

        assertEquals(SafMigrationHelper.TransferResult(2, 2, 0, 0, emptyList<String>()), result)
        // One pause before each pack and one before each of its four files.
        assertEquals(2 + 2 * 4, pauses.size)
        pauses.forEachIndexed { index, places ->
            places.forEach { (pack, place) -> assertTrue("pause $index found $pack $place", place in setOf("source", "target")) }
        }
        assertEquals("the first pack was not paused inside", 1 + 4, pauses.count { it["pack"] == "source" && it["pack2"] == "source" })
        packs.forEach { assertEquals("target", whereIs(it)) }
    }

    @Test fun aHeldTransferWaitsAndThenFinishesFromWhereItStopped() = runBlocking {
        val packs = listOf(source, File(workspace, "pack2").apply { mkdir() }).onEach(::writeFourFiles)
        val hold = ScreenHold()
        val held = CountDownLatch(1)
        val pauses = AtomicInteger()

        val running = async(Dispatchers.IO) {
            transfer(packs, deleteSource = true) {
                // The third pause comes between the first pack's first and second files.
                if (pauses.incrementAndGet() == 3) {
                    hold.hold()
                    held.countDown()
                }
                hold.awaitRelease()
            }
        }
        try {
            assertTrue(held.await(10, TimeUnit.SECONDS))
            assertNull("the transfer went on while held", withTimeoutOrNull(500) { running.await() })
            assertEquals(3, pauses.get())
            packs.forEach { assertEquals("source", whereIs(it)) }
        } finally {
            hold.release()
        }

        assertEquals(SafMigrationHelper.TransferResult(2, 2, 0, 0, emptyList<String>()), running.await())
        assertEquals(10, pauses.get())
        packs.forEach { assertEquals("target", whereIs(it)) }
        assertEquals(listOf("pack", "pack2"), packNamesIn(target))
        assertEquals(emptyList<String>(), filesIn(cache))
    }

    @Test fun aTransferCancelledWhileHeldKeepsTheSourceAndLeavesNoPartialPack() = runBlocking {
        val packs = listOf(source, File(workspace, "pack2").apply { mkdir() }).onEach(::writeFourFiles)
        val hold = ScreenHold()
        val held = CountDownLatch(1)
        val pauses = AtomicInteger()

        val running = async(Dispatchers.IO) {
            transfer(packs, deleteSource = true) {
                if (pauses.incrementAndGet() == 3) {
                    hold.hold()
                    held.countDown()
                }
                hold.awaitRelease()
            }
        }
        assertTrue(held.await(10, TimeUnit.SECONDS))
        running.cancel()
        hold.release()

        assertThrows(CancellationException::class.java) { runBlocking { running.await() } }
        assertEquals(3, pauses.get())
        packs.forEach { assertEquals("source", whereIs(it)) }
        assertEquals(emptyList<String>(), packNamesIn(target))
        assertEquals(emptyList<String>(), filesIn(cache))
        assertEquals(emptyList<String>(), filesIn(target))
    }

    private fun writeFourFiles(pack: File) {
        File(pack, "info").writeText("title=${pack.name}")
        File(pack, "keySound").writeText("1 1 1 a.wav")
        File(pack, "sounds").mkdir()
        File(pack, "sounds/a.wav").writeText("a")
        File(pack, "sounds/b.wav").writeText("b")
    }

    /** "source" or "target" where [pack] is whole and the other end has nothing under its name; "both" or "neither" otherwise. */
    private fun whereIs(pack: File): String {
        val atSource = File(pack, "sounds/b.wav").isFile
        val atTarget = pack.name in packNamesIn(target)
        return when {
            atSource && !atTarget -> "source"
            atTarget && !pack.exists() -> "target"
            atSource -> "both"
            else -> "neither"
        }
    }

    private fun filesIn(dir: File): List<String> = dir.walkTopDown().filter { it.isFile }.map { it.name }.toList()

    /** What the target lists as packs: entries other than staging folders and partial backups. */
    private fun packNamesIn(dir: File): List<String> =
        dir.list()!!.filter { !it.startsWith(".") }.map { it.removeSuffix(".zip") }.sorted()

    private fun makeReadOnly(dir: File) {
        dir.setWritable(false)
        assumeTrue("needs a file system that enforces permissions",
            runCatching { !File(dir, "probe").createNewFile() }.getOrDefault(true))
    }

    private suspend fun cleanUp(setAside: () -> List<File>) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            PackStaging.startCleanup(scope, setAside, deleteLeftovers = { it.forEach(FileManager::deleteDirectory) }).join()
            scope.coroutineContext[Job]!!.children.toList().joinAll()
        } finally {
            scope.cancel()
        }
    }

    /**
     * Runs the route's transfer. [renamedTo], for backup routes, stands in for the provider's rename:
     * the name it gives an entry instead of the requested one, or null for a refused rename.
     */
    private suspend fun transfer(deleteSource: Boolean, renamedTo: ((String) -> String?)? = null): SafMigrationHelper.TransferResult =
        transfer(listOf(source), deleteSource, renamedTo)

    private suspend fun transfer(
        packs: List<File>,
        deleteSource: Boolean,
        renamedTo: ((String) -> String?)? = null,
        awaitResume: () -> Unit = {},
    ): SafMigrationHelper.TransferResult {
        val helper = SafMigrationHelper(context, awaitResume)
        val backupFolder = DocumentFile.fromFile(target).let { if (renamedTo == null) it else renamingFolder(it, renamedTo) }
        return when (route) {
            "file" -> helper.transferFileToFile(packs, target, deleteSource) { _, _, _ -> }
            "folder" -> helper.transferFileToSaf(packs, backupFolder, deleteSource) { _, _, _ -> }
            else -> helper.transferFileToSafZip(packs, backupFolder, deleteSource) { _, _, _ -> }
        }
    }

    private fun renamingFolder(folder: DocumentFile, renamedTo: (String) -> String?): DocumentFile {
        fun renaming(entry: DocumentFile): DocumentFile {
            val file = File(entry.uri.path!!)
            var name: String? = null
            return spyk(entry) {
                every { renameTo(any()) } answers {
                    renamedTo(firstArg())?.let { if (file.renameTo(File(file.parentFile, it))) name = it }
                    name != null
                }
                every { this@spyk.name } answers { name ?: file.name }
            }
        }
        return spyk(folder) {
            every { createDirectory(any()) } answers { callOriginal()?.let(::renaming) }
            every { createFile(any(), any()) } answers { callOriginal()?.let(::renaming) }
        }
    }

    private fun assertCopiedInfo() {
        if (route == "zip") {
            ZipFile(File(target, "pack.zip")).use { zip ->
                assertEquals("title=Original", zip.getInputStream(zip.getFileHeader("pack/info")).bufferedReader().use { it.readText() })
            }
        } else {
            assertEquals("title=Original", File(target, "pack/info").readText())
        }
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun routes() = listOf(arrayOf("file"), arrayOf("folder"), arrayOf("zip"))
    }
}
