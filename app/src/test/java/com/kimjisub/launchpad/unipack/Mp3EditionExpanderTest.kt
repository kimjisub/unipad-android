package com.kimjisub.launchpad.unipack

import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import com.kimjisub.launchpad.audio.readPcm16Wave
import com.kimjisub.launchpad.manager.PackFileNames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class Mp3EditionExpanderTest {
	@get:Rule val dir = TemporaryFolder()

	/** Each MP3 "decodes" to a short sound derived from its name, so every output can be told apart. */
	private val decoded: MutableList<String> = Collections.synchronizedList(mutableListOf())
	private val fake: (File, () -> Boolean) -> DecodedAudio? = { file, _ ->
		decoded += file.name
		audioFor(file.name)
	}

	private fun audioFor(name: String): DecodedAudio {
		val seed = name.hashCode()
		val channels = if (name.startsWith("mono")) 1 else 2
		return DecodedAudio(ShortArray(300) { (seed + it * 7).toShort() }, 300 / channels, channels, 44_100)
	}

	private fun pack(files: Map<String, ByteArray>): File {
		val root = dir.newFolder("pack")
		files.forEach { (path, bytes) -> File(root, path).apply { parentFile!!.mkdirs() }.writeBytes(bytes) }
		return root
	}

	private val info = "title=t\nbuttonX=8\nbuttonY=8\nchain=2\n".toByteArray()

	@Test
	fun everyMp3BecomesAWaveFileAndKeySoundNamesItWithEverythingElseUnchanged() {
		val keySound = "\uFEFF1 1 1 a.mp3\r\n1 1 2 sub/b.mp3 2\n\n2 1 1 keep.wav 1 1\r1 2 1  a.mp3  \n1 2 2\tA.MP3\n"
		val root = pack(mapOf(
			"info" to info,
			"keySound" to keySound.toByteArray(),
			"sounds/a.mp3" to byteArrayOf(1),
			"sounds/sub/b.mp3" to byteArrayOf(2),
			"sounds/mono-unused.mp3" to byteArrayOf(3),
			"sounds/keep.wav" to byteArrayOf(4, 5),
			"autoPlay" to "o 1 1\n".toByteArray(),
		))

		val count = Mp3EditionExpander(decode = fake).expand(root, { false })

		assertEquals(3, count)
		assertEquals(setOf("a.mp3", "b.mp3", "mono-unused.mp3"), decoded.toSet())
		val expectedKeySound = "\uFEFF1 1 1 a.wav\r\n1 1 2 sub/b.wav 2\n\n2 1 1 keep.wav 1 1\r1 2 1  a.wav  \n1 2 2\tA.wav\n"
		assertEquals(expectedKeySound, File(root, "keySound").readText())
		assertEquals(listOf("a.wav", "keep.wav", "mono-unused.wav", "sub"), File(root, "sounds").list()!!.sorted())
		assertArrayEquals(byteArrayOf(4, 5), File(root, "sounds/keep.wav").readBytes())
		assertEquals("o 1 1\n", File(root, "autoPlay").readText())
		for ((path, name) in listOf("sounds/a.wav" to "a.mp3", "sounds/sub/b.wav" to "b.mp3", "sounds/mono-unused.wav" to "mono-unused.mp3")) {
			val expected = audioFor(name)
			val read = readPcm16Wave(File(root, path), { false })!!
			assertArrayEquals(expected.pcm, read.pcm)
			assertEquals(expected.channels, read.channels)
			assertEquals(expected.sampleRate, read.sampleRate)
		}
		assertFalse(File(root, "keySound.decoding").exists())

		// The pack reader finds every sound in the expanded pack.
		val pack = UniPackFolder(root).load().loadDetail()
		assertFalse(pack.errorDetail, pack.criticalError)
		assertEquals(5, pack.soundCount)
	}

	@Test
	fun packWithoutMp3IsLeftAsItIs() {
		val root = pack(mapOf("info" to info, "keySound" to "1 1 1 a.wav\n".toByteArray(), "sounds/a.wav" to byteArrayOf(1)))

		assertEquals(0, Mp3EditionExpander(decode = fake).expand(root, { false }))
		assertEquals("1 1 1 a.wav\n", File(root, "keySound").readText())
		assertTrue(decoded.isEmpty())
	}

	@Test
	fun soundTheDecoderCannotReadFailsTheWholePack() {
		val root = pack(mapOf("info" to info, "keySound" to "1 1 1 a.mp3\n".toByteArray(), "sounds/a.mp3" to byteArrayOf(1)))

		assertThrows(Mp3EditionExpander.Failure::class.java) {
			Mp3EditionExpander { _, _ -> null }.expand(root, { false })
		}
		assertThrows(Mp3EditionExpander.Failure::class.java) {
			Mp3EditionExpander { _, _ -> throw IllegalStateException("decoder broke") }.expand(root, { false })
		}
		// keySound is replaced only after every sound decoded.
		assertEquals("1 1 1 a.mp3\n", File(root, "keySound").readText())
	}

	@Test
	fun interruptionStopsBeforeTheNextFile() {
		val root = pack(mapOf("info" to info, "keySound" to "1 1 1 a.mp3\n".toByteArray(), "sounds/a.mp3" to byteArrayOf(1)))

		assertThrows(Mp3EditionExpander.Failure::class.java) { Mp3EditionExpander(decode = fake).expand(root, { true }) }
		assertTrue(decoded.isEmpty())
	}

	@Test
	fun existingWaveFileOfTheDecodedNameIsNeverOverwritten() {
		val root = pack(mapOf(
			"info" to info, "keySound" to "1 1 1 a.mp3\n1 1 2 A.wav\n".toByteArray(),
			"sounds/a.mp3" to byteArrayOf(1), "sounds/A.wav" to byteArrayOf(9),
		))

		assertThrows(Mp3EditionExpander.Failure::class.java) { Mp3EditionExpander(decode = fake).expand(root, { false }) }
		assertArrayEquals(byteArrayOf(9), File(root, "sounds/A.wav").readBytes())
		assertTrue(decoded.isEmpty())
	}

	@Test
	fun keySoundThatIsNotUtf8IsNotRewritten() {
		val root = pack(mapOf(
			"info" to info, "keySound" to byteArrayOf(0x31, 0x20, 0x31, 0x20, 0x31, 0x20, 0xB0.toByte(), 0xA1.toByte(), 0x2E, 0x6D, 0x70, 0x33),
			"sounds/x.mp3" to byteArrayOf(1),
		))

		assertThrows(Mp3EditionExpander.Failure::class.java) { Mp3EditionExpander(decode = fake).expand(root, { false }) }
		assertTrue(decoded.isEmpty())
	}

	@Test
	fun soundsFolderWithMappedNamesIsNotExpanded() {
		val root = pack(mapOf(
			"info" to info, "keySound" to "1 1 1 a.mp3\n".toByteArray(),
			"sounds/a.mp3" to byteArrayOf(1), "sounds/.unipad-entry-1.mp3" to byteArrayOf(2),
		))
		PackFileNames.write(File(root, "sounds"), mapOf(".unipad-entry-1.mp3" to "A.mp3"))

		assertThrows(Mp3EditionExpander.Failure::class.java) { Mp3EditionExpander(decode = fake).expand(root, { false }) }
		assertTrue(decoded.isEmpty())
	}

	private fun manySounds(count: Int): File = pack(mapOf("info" to info, "keySound" to
		(1..count).joinToString("") { "1 1 ${it % 8 + 1} s$it.mp3\n" }.toByteArray()) +
		(1..count).associate { "sounds/s$it.mp3" to byteArrayOf(it.toByte()) })

	@Test
	fun upToTheParallelismFilesAreDecodedAtOnceEachWrittenBeforeTheNext() {
		val root = manySounds(12)
		val running = AtomicInteger()
		val most = AtomicInteger()
		val allFourStarted = CountDownLatch(4)
		val expander = Mp3EditionExpander(parallelism = 4, decode = { file, _ ->
			most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
			allFourStarted.countDown()
			allFourStarted.await(5, TimeUnit.SECONDS)
			running.decrementAndGet()
			decoded += file.name
			audioFor(file.name)
		})

		assertEquals(12, expander.expand(root, { false }))

		assertEquals(4, most.get())
		assertEquals((1..12).map { "s$it.mp3" }.toSet(), decoded.toSet())
		assertEquals(12, File(root, "sounds").list()!!.count { it.endsWith(".wav") })
		assertEquals(0, File(root, "sounds").list()!!.count { it.endsWith(".mp3") })
	}

	@Test
	fun oneFailedFileStopsTheOtherWorkersAndFailsThePack() {
		val root = manySounds(40)
		val started = AtomicInteger()
		val failing = AtomicReference<String>()
		val expander = Mp3EditionExpander(parallelism = 3, decode = { file, interrupted ->
			if (started.incrementAndGet() == 2) {
				failing.set(file.name)
				null
			} else {
				// A long decode notices the failure through the interruption it polls.
				val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
				while (!interrupted() && System.nanoTime() < deadline) Thread.sleep(1)
				if (interrupted()) throw IllegalStateException("stopped") else audioFor(file.name)
			}
		})

		val failure = assertThrows(Mp3EditionExpander.Failure::class.java) { expander.expand(root, { false }) }

		assertEquals("Could not decode ${failing.get()}", failure.message)
		assertTrue("${started.get()} files started", started.get() <= 3)
		assertTrue("keySound is untouched", File(root, "keySound").readText().contains("s1.mp3"))
	}

	@Test
	fun bigCoresAreTheCoresFasterThanTheSlowestCluster() {
		val big = 2_314_000L
		val little = 1_690_000L
		assertEquals(4, Mp3EditionExpander.bigCores(List(4) { little } + List(4) { big }))
		assertEquals(4, Mp3EditionExpander.bigCores(List(4) { little } + List(3) { big } + listOf(3_000_000L)))
		assertEquals(2, Mp3EditionExpander.bigCores(List(6) { little } + List(2) { big }))
		assertEquals(8, Mp3EditionExpander.bigCores(List(8) { big }))
		assertEquals(8, Mp3EditionExpander.bigCores(List(7) { big } + listOf(null)))
		assertEquals(1, Mp3EditionExpander.bigCores(emptyList()))
	}
}
