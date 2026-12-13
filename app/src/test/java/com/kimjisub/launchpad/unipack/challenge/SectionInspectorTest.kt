package com.kimjisub.launchpad.unipack.challenge

import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.challenge.SectionInspector.Refusal
import com.kimjisub.launchpad.unipack.challenge.SectionInspector.Result
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SectionInspectorTest {
	@get:Rule val tmp = TemporaryFolder()

	private fun pack(
		autoPlay: String,
		keySound: String = (1..8).joinToString("") { "1 1 $it s$it.wav\n" } + "2 1 1 s1.wav\n",
		keyLed: Map<String, String> = emptyMap(),
		squareButton: Boolean = true,
		folder: File = tmp.newFolder(),
	): UniPack {
		File(folder, "info").writeText("title=Section\nproducerName=Test\nbuttonX=8\nbuttonY=8\nchain=2\nsquareButton=$squareButton\n")
		File(folder, "sounds").mkdirs()
		for (i in 1..8) File(folder, "sounds/s$i.wav").let { if (!it.exists()) it.writeText("sound $i") }
		File(folder, "keySound").writeText(keySound)
		if (keyLed.isNotEmpty()) File(folder, "keyLed").mkdirs()
		for ((name, text) in keyLed) File(folder, "keyLed/$name").writeText(text)
		File(folder, "autoPlay").writeText(autoPlay)
		return UniPackFolder(folder).load().loadDetail()
	}

	/** Inspects from the first to the last press of the pack's auto play. */
	private fun inspectAll(pack: UniPack): Result {
		val presses = pack.autoPlayTable!!.elements.indices.filter { pack.autoPlayTable!!.elements[it] is AutoPlay.Element.On }
		return SectionInspector.inspect(pack, presses.first(), presses.last())
	}

	private fun assertRefused(reason: Refusal, pack: UniPack) = assertEquals(reason, (inspectAll(pack) as Result.Refused).reason)

	@Test fun singlePressesOnOneChainAreASection() {
		val section = (inspectAll(pack("t 1 1\nd 100\no 1 2\nd 300\nf 1 2\nt 1 1\n")) as Result.Accepted).section
		assertEquals(0, section.chain)
		assertEquals(listOf(SectionTarget(0, 0, 0), SectionTarget(0, 1, 0), SectionTarget(0, 0, 1)), section.targets)
	}

	@Test fun twoPadsWithinAGroupAreRefused() {
		assertRefused(Refusal.CHORD, pack("t 1 1\nt 1 2\n"))
		assertRefused(Refusal.CHORD, pack("t 1 1\nd 49\nt 1 2\n"))
		assertNotNull((inspectAll(pack("t 1 1\nd 25\nd 25\nt 1 2\n")) as Result.Accepted).section)
	}

	@Test fun chainChangeInsideIsRefused() = assertRefused(Refusal.CHAIN_CHANGE, pack("t 1 1\nd 100\nc 2\nt 1 1\n"))

	@Test fun soundThatMovesChainIsRefused() =
		assertRefused(Refusal.SOUND_CHAIN_MOVE, pack("t 1 1\nd 60\nt 1 2\n", keySound = "1 1 1 s1.wav 1 2\n1 1 2 s2.wav\n"))

	@Test fun repeatingSoundIsRefused() {
		assertRefused(Refusal.REPEATING_SOUND, pack("t 1 1\n", keySound = "1 1 1 s1.wav 0\n"))
		assertRefused(Refusal.REPEATING_SOUND, pack("t 1 1\n", keySound = "1 1 1 s1.wav 3\n"))
	}

	@Test fun pressWithoutSoundIsRefused() = assertRefused(Refusal.NO_SOUND, pack("t 1 1\nd 100\nt 2 2\n"))

	@Test fun negativeWaitIsRefused() = assertRefused(Refusal.NEGATIVE_WAIT, pack("t 1 1\nd 100\nd -20\nt 1 2\n"))

	@Test fun lightsThatMoveChainOrRepeatWhileHeldAreRefused() {
		assertRefused(Refusal.LIGHT_CHAIN_MOVE, pack("t 1 1\n", keyLed = mapOf("1 1 1 1" to "o 1 1 a 5\nc 2\n")))
		assertRefused(Refusal.HELD_LIGHT, pack("t 1 1\n", keyLed = mapOf("1 1 1 0" to "o 1 1 a 5\nd 100\nf 1 1\n")))
		assertNotNull((inspectAll(pack("t 1 1\n", keyLed = mapOf("1 1 1 1" to "o 1 1 a 5\nd 100\nf 1 1\n"))) as Result.Accepted).section)
	}

	@Test fun loopHeldFromBeforeIsRefusedUntilReleased() {
		val sounds = "1 1 1 s1.wav 0\n1 1 2 s2.wav\n"
		fun second(autoPlay: String): Result {
			val pack = pack(autoPlay, sounds)
			val at = pack.autoPlayTable!!.elements.indexOfLast { it is AutoPlay.Element.On }
			return SectionInspector.inspect(pack, at, at)
		}
		assertEquals(Refusal.EARLIER_LOOP, (second("o 1 1\nd 100\nt 1 2\n") as Result.Refused).reason)
		assertNotNull((second("o 1 1\nd 100\nf 1 1\nt 1 2\n") as Result.Accepted).section)
	}

	@Test fun positionsThatAreNotPressesAreRefused() {
		val pack = pack("d 5\nt 1 1\n")
		for ((start, end) in listOf(0 to 1, -1 to 1, 1 to 0, 1 to 99, 99 to 99))
			assertEquals(Refusal.OUT_OF_RANGE, (SectionInspector.inspect(pack, start, end) as Result.Refused).reason)
	}

	private fun listing(pack: UniPack): ListedSection {
		val section = (inspectAll(pack) as Result.Accepted).section
		return ListedSection(1, section.chain, section.start, section.end, section.targets.size,
			SectionFingerprint(SectionFingerprint.layout(pack, section), SectionFingerprint.sounds(pack, section)))
	}

	@Test fun onlyTheListedContentIsOffered() {
		val folder = tmp.newFolder()
		val song = "t 1 1\nd 100\nt 1 2\nd 100\nt 1 3\n"
		val listed = listing(pack(song, folder = folder))
		val catalog = SectionCatalog(listOf(listed))
		assertEquals(listed, catalog.find(pack(song))?.listing)
		assertNull("another wait", catalog.find(pack("t 1 1\nd 101\nt 1 2\nd 100\nt 1 3\n")))
		assertNull("another pad", catalog.find(pack("t 1 1\nd 100\nt 1 4\nd 100\nt 1 3\n")))
		assertNull("other sound mapped", catalog.find(pack(song, keySound = "1 1 1 s1.wav\n1 1 2 s4.wav\n1 1 3 s3.wav\n")))
		assertNull("other lights", catalog.find(pack(song, keyLed = mapOf("1 1 1 1" to "o 1 1 a 5\n"))))
		assertNull("not square", catalog.find(pack(song, squareButton = false)))
		assertNull("nothing listed", SectionCatalog(emptyList()).find(pack(song)))

		val other = pack(song, folder = folder)
		File(folder, "sounds/s2.wav").writeText("SOUND 2")
		assertNotEquals(listed.fingerprint.sounds, SectionFingerprint.sounds(other, SectionCatalog.matchLayout(other, listed)!!.section))
		assertNull("same size, other bytes", catalog.find(other))
		File(folder, "sounds/s2.wav").delete()
		assertNull("file gone", catalog.find(other))
	}

	/** Free play rotates a pad's sounds; what the section plays must not depend on that. */
	@Test fun earlierPressesDoNotChangeTheSection() {
		val pack = pack("t 1 1\nd 100\nt 1 1\n", keySound = "1 1 1 s1.wav\n1 1 1 s2.wav\n")
		val listed = listing(pack)
		pack.soundPush(0, 0, 0)
		assertEquals(listed, listing(pack))
	}

	@Test fun listedSectionsAreDistinct() {
		val prints = ListedSections.all.map { it.fingerprint }
		assertEquals(prints.size, prints.toSet().size)
		for (listed in ListedSections.all) assertEquals(64 to 64, listed.fingerprint.layout.length to listed.fingerprint.sounds.length)
	}
}
