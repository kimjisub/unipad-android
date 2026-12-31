package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import com.kimjisub.launchpad.folders.PackEvidence
import com.kimjisub.launchpad.folders.PackFolder
import com.kimjisub.launchpad.folders.PackFolderStore
import com.kimjisub.launchpad.folders.PackFolderStore.Outcome
import com.kimjisub.launchpad.folders.PackFolderStore.State
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packFiles
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packZip
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.writePack
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Recorder
import com.kimjisub.launchpad.unipack.Mp3EditionExpander
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Where a pack received as its smaller edition stands in the library's folders, on a real folder record. */
class UniPackSmallerEditionFolderTest {
	private val env = PackInstallTestEnv()
	private val decodedSound = DecodedAudio(ShortArray(200) { it.toShort() }, 100, 2, 44_100)
	private val editionZip = packZip("Edition", files = packFiles("Edition") - "sounds/a.wav" - "keySound" + mapOf(
		"keySound" to "1 1 1 a.mp3\n".toByteArray(),
		"sounds/a.mp3" to byteArrayOf(1, 2, 3),
	))
	private val folders = PackFolderStore({ File(env.root, "app/organization.json") }, { pack ->
		PackEvidence(Files.getAttribute(pack.toPath(), "unix:ino") as Long, changed = 0, info = Files.getAttribute(File(pack, "info").toPath(), "unix:ino").toString())
	})
	private val placed: MutableList<File> = Collections.synchronizedList(mutableListOf())
	private val pack = File(env.workspace, PackInstallTestEnv.PACK_NAME)
	private lateinit var practice: PackFolder

	/** The pack's name was filed before, and that pack was then removed outside the app. */
	@Before
	fun setUp() {
		env.setUp()
		writePack(pack, "Earlier")
		folders.sync(listOf(pack.path))
		practice = done(folders.create("Practice"))
		done(folders.move(listOf(install()!!), practice.id))
		pack.deleteRecursively()
	}

	@After
	fun tearDown() = env.tearDown()

	private fun <T> done(outcome: Outcome<T>): T = (outcome as Outcome.Done).value
	private fun organization() = (folders.state.value as State.Ready).organization
	private fun install() = organization().installAt(pack.path)

	private fun download(
		result: Recorder,
		expand: (File, () -> Boolean, (Int, Int) -> Unit) -> Unit = { folder, interrupted, progress ->
			Mp3EditionExpander { _, _ -> decodedSound }.expand(folder, interrupted, progress)
		},
	): CoroutineScope {
		env.gate(EDITION).open(editionZip)
		env.gate(ORIGINAL).open(packZip("Original"))
		return env.download(ORIGINAL, result, smallerEdition = { EDITION }, expandEdition = expand,
			onPlaced = { placed += it; folders.installed(it) })
	}

	@Test
	fun anEditionStartsUnfiledAndStaysWhereItIsPut() {
		val earlier = install()!!
		val result = Recorder()

		env.finish(download(result))

		assertNull(result.error)
		assertEquals(pack, result.installedFolder)
		assertEquals("1 1 1 a.wav\n", File(pack, "keySound").readText())
		assertEquals(listOf(pack), placed)
		val installed = install()!!
		assertNotEquals("a new pack, not the one filed before", earlier.id, installed.id)
		assertNull(installed.folderId)
		assertFalse("a new pack has lost no folder", installed.lostFolder)

		done(folders.move(listOf(installed), practice.id))
		folders.sync(listOf(pack.path))
		assertEquals(practice.id, install()!!.folderId)
		assertEquals(installed.id, install()!!.id)
		assertEquals(listOf(PackInstallTestEnv.PACK_NAME), env.workspaceContents())
	}

	@Test
	fun onlyTheOriginalIsRecordedWhenTheEditionCannotBeDecoded() {
		val result = Recorder()

		env.finish(download(result) { folder, _, _ ->
			File(folder, "sounds/half.wav").writeBytes(ByteArray(10))
			throw IOException("ENOSPC (No space left on device)")
		})

		assertNull(result.error)
		assertEquals(listOf(pack), placed)
		assertEquals(listOf(pack.path), organization().installs.map { it.path })
		assertNull(install()!!.folderId)
		assertEquals(listOf(PackInstallTestEnv.PACK_NAME), env.workspaceContents())
	}

	@Test
	fun anInterruptedDecodeChangesNoFolder() {
		val before = organization()
		val result = Recorder()
		lateinit var scope: CoroutineScope
		val assigned = CountDownLatch(1)
		scope = download(result) { folder, interrupted, progress ->
			assertTrue(assigned.await(10, TimeUnit.SECONDS))
			scope.cancel()
			Mp3EditionExpander { _, _ -> decodedSound }.expand(folder, interrupted, progress)
		}
		assigned.countDown()

		env.finish(scope)

		assertNull(result.installedFolder)
		assertEquals(emptyList<File>(), placed)
		assertEquals(before, organization())
		assertEquals(emptyList<String>(), env.workspaceContents())
	}

	private companion object {
		const val EDITION = "https://test.invalid/variants/mp3-192k/pack.zip"
		const val ORIGINAL = "https://test.invalid/store/pack.zip"
	}
}
