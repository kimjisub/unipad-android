package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * Auto mapping rewrites a pack's autoPlay in place. The pack must end with either its old autoPlay
 * or the whole new one: never without it, never half written, and never changed after the play
 * screen that started it is gone.
 */
class UniPackAutoMapperTest {

	@get:Rule
	val tmp = TemporaryFolder()

	private val original = "c 1\nd 50\nt 1 1\nd 100\nf 1 1\nd 100\nt 1 2\nd 300\nt 1 3\nd 777\nt 1 4\nd 90\nt 1 1\n"

	/** a.wav plays 400 ms and b.wav 250 ms; 1 3 has no sound and c.wav on 1 4 cannot be read. */
	private val lengths = mapOf("a.wav" to 400, "b.wav" to 250)

	private class FakeReader(private val lengths: Map<String, Int>) : SoundDurationReader {
		var closed = false
		override fun durationMs(file: File) = lengths[file.name]?.toDouble()
		override fun close() {
			closed = true
		}
	}

	private lateinit var root: File
	private lateinit var pack: UniPackFolder

	private fun createPack() {
		root = tmp.newFolder()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=1\n")
		File(root, "keySound").writeText("1 1 1 a.wav\n1 1 2 b.wav\n1 1 4 c.wav\n")
		File(root, "sounds").mkdir()
		listOf("a.wav", "b.wav", "c.wav").forEach { File(root, "sounds/$it").writeText("") }
		File(root, "autoPlay").writeText(original)
		pack = UniPackFolder(root).load().loadDetail() as UniPackFolder
	}

	private fun mapper(
		reader: FakeReader = FakeReader(lengths),
		replacer: AutoPlayFileReplacer = AutoPlayFileReplacer(),
	) = UniPackAutoMapper(pack, { reader }, replacer)

	private val noProgress = object : UniPackAutoMapper.Listener {
		override fun onGetWorkSize(size: Int) {}
		override fun onProgress(progress: Int) {}
	}

	private fun autoPlay() = File(root, "autoPlay").readText()
	private fun files() = root.list()!!.sorted()
	private fun backups() = files().filter { it.startsWith("autoPlay_") }

	@Test
	fun writesEachWaitAsTheLengthOfTheSoundBeforeIt_andKeepsTheOldFile() {
		createPack()
		val reader = FakeReader(lengths)

		runBlocking { mapper(reader).run(noProgress) }

		assertEquals("c 1\nd 1000\nt 1 1\nd 400\nt 1 2\nd 250\nt 1 3\nd 777\nt 1 4\nd 90\nt 1 1\n", autoPlay())
		assertEquals(listOf("autoPlay", "info", "keySound", "sounds"), files() - backups().toSet())
		assertEquals(original, File(root, backups().single()).readText())
		assertTrue("the sound player was not released", reader.closed)
	}

	/** A press whose sound is missing or unreadable stays, and the pack's own wait after it is kept. */
	@Test
	fun aSoundThatCannotBeRead_keepsThePressAndThePacksWait() {
		createPack()

		runBlocking { mapper().run(noProgress) }

		assertTrue(autoPlay(), autoPlay().contains("t 1 3\nd 777\nt 1 4\nd 90\n"))
	}

	@Test
	fun theLoadedAutoPlayIsNotChangedByTheMapping() {
		createPack()
		val delaysBefore = pack.autoPlayTable!!.elements.filterIsInstance<AutoPlay.Element.Delay>().map { it.delay }

		runBlocking { mapper().run(noProgress) }

		assertEquals(delaysBefore, pack.autoPlayTable!!.elements.filterIsInstance<AutoPlay.Element.Delay>().map { it.delay })
	}

	/** Long autoplays press the same sounds over and over; each file costs one media read. */
	@Test
	fun eachSoundFileIsMeasuredOnce_evenWhenItsLengthCannotBeRead() {
		createPack()
		File(root, "autoPlay").writeText("t 1 1\nd 50\nt 1 4\nd 60\n".repeat(3) + "t 1 2\nd 70\nt 1 1\nd 80\n")
		pack.reloadAutoPlay()
		val reads = mutableListOf<String>()
		val counting = object : SoundDurationReader {
			override fun durationMs(file: File) = lengths[file.name]?.toDouble().also { reads.add(file.name) }
			override fun close() {}
		}
		val waits = mutableListOf<String>()

		runBlocking {
			UniPackAutoMapper(pack, { counting }).run(noProgress, awaitScreenVisible = { waits.add("wait") })
		}

		assertEquals(listOf("a.wav", "c.wav", "b.wav"), reads)
		assertEquals("Only a new read waits for the screen", 3, waits.size)
		assertEquals("d 1000\n" + "t 1 1\nd 400\nt 1 4\nd 60\n".repeat(3) + "t 1 2\nd 250\nt 1 1\n", autoPlay())
	}

	@Test
	fun aFailedWrite_isReportedAndLeavesThePackAsItWas() {
		createPack()
		val failing = AutoPlayFileReplacer(write = { _, _ -> throw IOException("No space left on device") })

		val thrown = assertThrows(IOException::class.java) { runBlocking { mapper(replacer = failing).run(noProgress) } }

		assertEquals("No space left on device", thrown.message)
		assertEquals(original, autoPlay())
		assertEquals(listOf("autoPlay", "info", "keySound", "sounds"), files())
	}

	/** The app stopping while the new content is being written must leave the old autoPlay whole. */
	@Test
	fun stoppingWhileTheNewFileIsWritten_leavesTheOldAutoPlayWhole() {
		createPack()
		var autoPlayWhileWriting: String? = null
		var filesWhileWriting: List<String>? = null
		val stopsMidWrite = AutoPlayFileReplacer(write = { file, content ->
			file.writeText(content.take(content.length / 2))
			// What a process killed at this moment would leave behind.
			autoPlayWhileWriting = autoPlay()
			filesWhileWriting = files()
			throw IOException("stopped")
		})

		assertThrows(IOException::class.java) { runBlocking { mapper(replacer = stopsMidWrite).run(noProgress) } }

		assertEquals(original, autoPlayWhileWriting)
		assertFalse("no backup was needed yet: $filesWhileWriting", filesWhileWriting!!.any { it.startsWith("autoPlay_") })
		assertEquals(listOf("autoPlay", "info", "keySound", "sounds"), files())
	}

	/** The play screen is left while the last press is being measured: nothing may be written. */
	@Test
	fun cancelledBeforeWriting_leavesThePackAsItWas() {
		createPack()

		val job = runBlocking {
			launch {
				mapper().run(object : UniPackAutoMapper.Listener {
					var size = 0
					override fun onGetWorkSize(size: Int) {
						this.size = size
					}

					override fun onProgress(progress: Int) {
						if (progress == size - 1) cancel()
					}
				})
			}.also { it.join() }
		}

		assertTrue(job.isCancelled)

		assertEquals(original, autoPlay())
		assertEquals(listOf("autoPlay", "info", "keySound", "sounds"), files())
	}
	@Test
	fun aChainAfterAWait_movesAtTheReplacementTimeBeforeTheNextPress() {
		createPack()
		File(root, "autoPlay").writeText("on 1 1\nd 50\nc 1\non 1 2\nd 99\n")
		pack.reloadAutoPlay()

		runBlocking { mapper().run(noProgress) }

		assertEquals("d 1000\nt 1 1\nd 400\nc 1\nt 1 2\n", autoPlay())
	}

	private fun createChainPack(input: String) {
		createPack()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=3\n")
		File(root, "keySound").writeText("1 1 1 a.wav\n1 1 4 c.wav\n2 1 2 b.wav\n3 1 2 b.wav\n")
		File(root, "autoPlay").writeText(input)
		pack = UniPackFolder(root).load().loadDetail() as UniPackFolder
	}

	private fun savedPressTimes(): List<Int> {
		val reopened = UniPackFolder(root).load().loadDetail() as UniPackFolder
		var time = 0
		return reopened.autoPlayTable!!.elements.mapNotNull {
			when (it) {
				is AutoPlay.Element.Delay -> { time += it.delay; null }
				is AutoPlay.Element.On -> time
				else -> null
			}
		}
	}

	@Test
	fun waitsOnBothSidesOfAChainUseThePreviousSoundLengthOnlyOnce() {
		createChainPack("on 1 1\nd 50\nc 2\nd 50\non 1 2\n")

		runBlocking { mapper().run(noProgress) }

		assertEquals("d 1000\nt 1 1\nd 400\nc 2\nt 1 2\n", autoPlay())
		assertEquals(listOf(1000, 1400), savedPressTimes())
	}

	@Test
	fun multipleChainsKeepTheirOrderAndEachPressStartsANewWaitReplacement() {
		createChainPack("on 1 1\nd 20\nc 2\nd 30\nc 1\nc 3\nd 50\non 1 2\nd 40\nc 2\nd 60\non 1 2\n")

		runBlocking { mapper().run(noProgress) }

		assertEquals("d 1000\nt 1 1\nd 400\nc 2\nc 1\nc 3\nt 1 2\nd 250\nc 2\nt 1 2\n", autoPlay())
		assertEquals(listOf(1000, 1400, 1650), savedPressTimes())
	}

	@Test
	fun unknownSoundLengthsKeepTheOriginalWaitsAroundEveryChain() {
		// Both a missing sound and an unreadable file must preserve the original timeline.
		for (pad in listOf(3, 4)) {
			createChainPack("on 1 $pad\nd 20\nc 2\nd 30\nc 1\nc 3\nd 50\non 1 2\n")

			runBlocking { mapper().run(noProgress) }

			assertEquals("d 1000\nt 1 $pad\nd 20\nc 2\nd 30\nc 1\nc 3\nd 50\nt 1 2\n", autoPlay())
			assertEquals(listOf(1000, 1100), savedPressTimes())
		}
	}

	@Test
	fun aZeroLengthSoundKeepsPressesSimultaneousAcrossChains() {
		createChainPack("on 1 1\nd 50\nc 2\nd 50\non 1 2\n")

		runBlocking { mapper(FakeReader(mapOf("a.wav" to 0))).run(noProgress) }

		assertEquals("d 1000\nt 1 1\nd 0\nc 2\nt 1 2\n", autoPlay())
		assertEquals(listOf(1000, 1000), savedPressTimes())
	}

	@Test
	fun simultaneousPressesStayTogetherAndTheLastSoundReplacesTheWait() {
		createPack()
		File(root, "autoPlay").writeText("d 20\non 1 1\non 1 2\nd 50\non 1 4\nd 99\n")
		pack.reloadAutoPlay()

		runBlocking { mapper().run(noProgress) }

		assertEquals("d 1000\nt 1 1\nt 1 2\nd 250\nt 1 4\n", autoPlay())
	}

	@Test
	fun fractionalMillisecondsRoundHalfUpInTheMapper() {
		createPack()
		File(root, "autoPlay").writeText("on 1 1\nd 50\non 1 2\nd 50\non 1 4\n")
		pack.reloadAutoPlay()
		val reader = java.lang.reflect.Proxy.newProxyInstance(
			SoundDurationReader::class.java.classLoader, arrayOf(SoundDurationReader::class.java),
		) { _, method, args ->
			if (method.name == "durationMs") {
				if ((args!![0] as File).name == "a.wav") 400.4 else 400.5
			} else null
		} as SoundDurationReader

		runBlocking { UniPackAutoMapper(pack, { reader }).run(noProgress) }

		assertEquals("d 1000\nt 1 1\nd 400\nt 1 2\nd 401\nt 1 4\n", autoPlay())
	}

	@Test
	fun savedTouchesKeepChainAndSoundOrderAndReleaseAtTheSameTime() {
		createPack()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=2\n")
		File(root, "keySound").writeText("1 1 1 a.wav\n1 2 1 b.wav\n2 1 1 b.wav\n")
		File(root, "autoPlay").writeText("on 1 1\nd 50\nc 2\non 1 1\nd 50\non 1 1\n")
		pack = UniPackFolder(root).load().loadDetail() as UniPackFolder
		val reader = FakeReader(mapOf("a.wav" to 300, "b.wav" to 500))

		runBlocking { mapper(reader).run(noProgress) }
		val reopened = UniPackFolder(root).load().loadDetail() as UniPackFolder
		var time = 0
		val events = reopened.autoPlayTable!!.elements.mapNotNull {
			when (it) {
				is AutoPlay.Element.Delay -> { time += it.delay; null }
				is AutoPlay.Element.Chain -> "chain $time ${it.c}"
				is AutoPlay.Element.On -> "on $time ${it.currChain} ${it.x} ${it.y} ${it.num}"
				is AutoPlay.Element.Off -> "off $time ${it.currChain} ${it.x} ${it.y}"
			}
		}
		assertEquals(listOf(
			"on 1000 0 0 0 0", "off 1000 0 0 0", "chain 1300 1",
			"on 1300 1 0 0 0", "off 1300 1 0 0", "on 1800 1 0 0 1", "off 1800 1 0 0",
		), events)
	}

	@Test
	fun aSoundsChainChangeIsNotWrittenTwice() {
		createPack()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=2\n")
		File(root, "keySound").writeText("1 1 1 a.wav 1 2\n2 1 1 b.wav\n")
		File(root, "autoPlay").writeText("on 1 1\nd 50\non 1 1\n")
		pack = UniPackFolder(root).load().loadDetail() as UniPackFolder
		val originalChains = pack.autoPlayTable!!.elements.filterIsInstance<AutoPlay.Element.Chain>().map { it.c }

		runBlocking { mapper().run(noProgress) }
		pack.reloadAutoPlay()

		assertEquals(originalChains, pack.autoPlayTable!!.elements.filterIsInstance<AutoPlay.Element.Chain>().map { it.c })
	}

	/**
	 * A wormhole moves the chain 100 ms of song time after its press, also in the written file. A press
	 * parsed before the move must stay before it when the file is read again, and one parsed after it
	 * must stay after it, with no chain line added that would reset the queues.
	 */
	@Test
	fun pressesKeepTheirSideOfASoundsChainMove() {
		createPack()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=8\nbuttonY=8\nchain=2\n")
		File(root, "keySound").writeText("1 1 1 a.wav 1 2\n1 1 2 c.wav\n1 1 2 b.wav\n2 1 2 c.wav\n2 1 3 a.wav\n")
		File(root, "autoPlay").writeText("on 1 2\nd 5\non 1 1\nd 1\non 1 2\nd 300\non 1 2\nd 20\non 1 3\n")
		pack = UniPackFolder(root).load().loadDetail() as UniPackFolder
		fun presses(p: UniPackFolder) = p.autoPlayTable!!.elements.filterIsInstance<AutoPlay.Element.On>()
			.map { "${it.currChain} ${it.x} ${it.y} ${p.soundGet(it.currChain, it.x, it.y, it.num)?.file?.name}" }
		val parsed = presses(pack)

		runBlocking { mapper(FakeReader(mapOf("a.wav" to 300, "b.wav" to 40, "c.wav" to 500))).run(noProgress) }

		assertEquals("d 1000\nt 1 2\nd 500\nt 1 1\nd 1\nt 1 2\nd 99\nt 1 2\nd 500\nt 1 3\n", autoPlay())
		val reopened = UniPackFolder(root).load().loadDetail() as UniPackFolder
		assertEquals(listOf("0 0 1 c.wav", "0 0 0 a.wav", "0 0 1 b.wav", "1 0 1 c.wav", "1 0 2 a.wav"), parsed)
		assertEquals(parsed, presses(reopened))
	}

	/**
	 * Every press on a pad rotates its queue of sounds. The n-th press in the autoPlay still means the
	 * pad's n-th sound in keySound order, so a pack played before mapping is written like an untouched one.
	 */
	@Test
	fun aPadPressedBeforeMappingIsWrittenLikeAnUntouchedPack() {
		for (presses in 0..4) {
			createPack()
			File(root, "keySound").writeText("1 1 1 a.wav\n1 1 1 b.wav\n1 1 1 c.wav\n")
			File(root, "autoPlay").writeText("t 1 1\nd 100\n".repeat(4) + "t 1 1\n")
			pack = UniPackFolder(root).load().loadDetail() as UniPackFolder
			repeat(presses) { pack.soundPush(0, 0, 0) }
			val nextSound = pack.soundGet(0, 0, 0)

			runBlocking { mapper(FakeReader(lengths + ("c.wav" to 70))).run(noProgress) }

			assertEquals(
				"after $presses presses",
				"d 1000\nt 1 1\nd 400\nt 1 1\nd 250\nt 1 1\nd 70\nt 1 1\nd 400\nt 1 1\n",
				autoPlay(),
			)
			assertEquals("mapping must not change which sound plays next", nextSound, pack.soundGet(0, 0, 0))
		}
	}

}
