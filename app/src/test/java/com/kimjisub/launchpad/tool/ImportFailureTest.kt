package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packFiles
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packZip
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Recorder
import com.kimjisub.launchpad.unipack.UniPackFolder
import io.mockk.every
import io.mockk.mockkConstructor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** The one line a failed import shows is decided from what really failed while importing. */
class ImportFailureTest {
	private val env = PackInstallTestEnv()

	@Before
	fun setUp() = env.setUp()

	@After
	fun tearDown() = env.tearDown()

	private fun failureOf(
		zip: ByteArray,
		openInput: () -> InputStream? = { ByteArrayInputStream(zip) },
	): ImportFailure {
		val result = Recorder()
		env.finish(env.import(zip, result, openInput = openInput))
		val error = result.error
		assertNotNull("import did not fail", error)
		return ImportFailure.of(error!!)
	}

	@Test
	fun aFileThatIsNotAZipIsNotAZip() {
		assertEquals(ImportFailure.NOT_ZIP, failureOf("not a zip".toByteArray()))
	}

	@Test
	fun aCutOffZipIsNotAZip() {
		val zip = packZip("Pack")
		assertEquals(ImportFailure.NOT_ZIP, failureOf(zip.copyOf(zip.size / 2)))
	}

	@Test
	fun aZipWithoutInfoOrKeySoundIsNotAUniPack() {
		for (missing in listOf(setOf("info"), setOf("keySound"), setOf("info", "keySound"))) {
			val files = packFiles("Pack").filterKeys { it !in missing } + ("readme.txt" to "hello".toByteArray())
			assertEquals("$missing", ImportFailure.NOT_UNIPACK, failureOf(packZip("Pack", files = files)))
		}
	}

	@Test
	fun aFileThatCannotBeOpenedOrReadCannotBeOpened() {
		val failures: List<() -> InputStream?> = listOf(
			{ throw SecurityException("Permission Denial") },
			{ throw FileNotFoundException("gone") },
			{ throw IOException("provider closed") },
			{ object : InputStream() { override fun read(): Int = throw EOFException() } },
		)
		for (open in failures) {
			assertEquals(ImportFailure.CANNOT_OPEN, failureOf(packZip("Pack"), open))
		}
	}

	@Test
	fun aProviderThatGivesNoStreamCannotBeOpened() {
		assertEquals(ImportFailure.CANNOT_OPEN, failureOf(packZip("Pack")) { null })
	}

	@Test
	fun anArchiveHoldingSeveralPacksSaysSo() {
		val files = packFiles("First").mapKeys { "First/${it.key}" } + packFiles("Second").mapKeys { "Second/${it.key}" }
		assertEquals(ImportFailure.MULTIPLE_PACKS, failureOf(packZip("Pack", files = files)))
	}

	@Test
	fun aPackWithMalformedInfoIsAnOtherFailure() {
		val files = packFiles("Pack") + ("info" to "title=Pack\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=99\n".toByteArray())
		assertEquals(ImportFailure.OTHER, failureOf(packZip("Pack", files = files)))
	}

	@Test
	fun runningOutOfMemoryWhileValidatingIsAnOtherFailure() {
		mockkConstructor(UniPackFolder::class)
		every { anyConstructed<UniPackFolder>().load() } throws OutOfMemoryError("info is too large")
		assertEquals(ImportFailure.OTHER, failureOf(packZip("Pack")))
	}

	@Test
	fun failuresOutsideTheImportAreOtherFailures() {
		assertEquals(ImportFailure.OTHER, ImportFailure.of(IOException("No space left on device")))
		assertEquals(ImportFailure.OTHER, ImportFailure.of(IllegalStateException("unexpected")))
	}
}
