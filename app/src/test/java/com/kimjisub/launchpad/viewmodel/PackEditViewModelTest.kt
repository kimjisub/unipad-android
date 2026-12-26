package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.audio.AudioExclusion
import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.tool.SoundDurationReader
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.edit.InfoField
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.unipack.runner.AudioEngineOwnership
import com.kimjisub.launchpad.unipack.runner.PackEditPlayer
import com.kimjisub.launchpad.unipack.runner.PackPreviewController
import com.kimjisub.launchpad.unipack.runner.PackPreviewTest
import com.kimjisub.launchpad.unipack.struct.Sound
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Message
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Phase
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Question
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.SoundSource
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** What the editor's controls do to the draft, and that only Save reaches the pack. */
class PackEditViewModelTest {
	@get:Rule(order = 0)
	val tmp = TemporaryFolder()

	@get:Rule(order = 1)
	val models = MainViewModelRule()

	private class Platform : PackPreviewController.Platform {
		var granted = true
		var held = false
		var onLoss: (() -> Unit)? = null
		override fun autoStartAllowed() = true
		override fun requestFocus(onLoss: () -> Unit): Boolean {
			this.onLoss = onLoss
			held = granted
			return granted
		}
		override fun abandonFocus() { held = false }
		override fun watchUnplug(onUnplug: () -> Unit) {}
		override fun unwatchUnplug() {}
	}

	private val platform = Platform()
	private val engine = PackPreviewTest.PreviewEngine()
	private val lengths = mapOf("a.wav" to 400.0, "b.wav" to 250.0)
	private lateinit var root: File

	private fun open(autoPlay: String? = "t 1 1\nd 100\nt 1 2\nd 30\nt 1 1\n", chains: Int = 3): PackEditViewModel {
		root = tmp.newFolder()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=4\nbuttonY=5\nchain=$chains\n")
		File(root, "keySound").writeText("1 1 1 a.wav\n1 1 1 b.wav 0 2\n1 1 2 b.wav\n2 1 1 b.wav\n")
		File(root, "sounds").mkdir()
		listOf("a.wav", "b.wav", "with space.wav").forEach { File(root, "sounds/$it").writeText(it) }
		if (autoPlay != null) File(root, "autoPlay").writeText(autoPlay)
		return models.track(PackEditViewModel(
			root, tmp.newFolder(), platform,
			newPlayer = { PackEditPlayer(engine, { task -> task.run() }, AudioEngineOwnership(), onUnplayable = it) },
			openDurationReader = {
				object : SoundDurationReader {
					override fun durationMs(file: File) = lengths[file.name]
					override fun close() {}
				}
			},
			inspect = { file ->
				if (file.readText() == "broken") AudioInspection.Rejected(AudioExclusion.INVALID_FORMAT)
				else AudioInspection.Readable(AudioFileFacts(44_100, 2, 4_410))
			},
			io = Dispatchers.Unconfined,
		)).also {
			assertEquals(Phase.READY, it.phase)
			it.shown()
		}
	}

	private fun contents() = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }
	private fun message(vm: PackEditViewModel) = runBlocking { withTimeout(5_000) { vm.messages.first() } }
	private fun eventually(condition: () -> Boolean) {
		val end = System.nanoTime() + 5_000_000_000
		while (!condition()) {
			assertTrue("timed out: ${engine.events}", System.nanoTime() < end)
			Thread.sleep(2)
		}
	}
	private fun tap(vm: PackEditViewModel, x: Int, y: Int, at: Long = 0) {
		vm.padDown(x, y, at)
		vm.padUp(x, y, at)
	}
	private fun names(vm: PackEditViewModel, pad: PadPlace = vm.pad) = vm.sounds(pad).map { it.mapped.name }

	@Test
	fun opensOnTheFirstPadWithASoundAndChangesNothing() {
		val vm = open()
		val before = contents()
		assertEquals(PadPlace(0, 0, 0), vm.pad)
		assertEquals(listOf("a.wav", "b.wav"), names(vm))
		assertEquals(400L, vm.durations.values.first { it == 400L })
		assertFalse(vm.changed || vm.canUndo || vm.canRedo)
		assertTrue(vm.leave())
		assertEquals(before, contents())
	}

	@Test
	fun aFolderThatIsNoPackSaysSo() {
		val empty = tmp.newFolder()
		val vm = models.track(PackEditViewModel(empty, tmp.newFolder(), platform,
			newPlayer = { PackEditPlayer(engine, { task -> task.run() }, AudioEngineOwnership()) }, io = Dispatchers.Unconfined))
		assertEquals(Phase.FAILED, vm.phase)
		assertTrue(vm.leave())
	}

	@Test
	fun aPadIsChosenAndPlaysItsSoundsInTurn() {
		val vm = open()
		// Each is heard before the next: a pad pressed again before its sound is ready plays the later press only.
		for ((i, y) in listOf(1, 0, 0, 0).withIndex()) {
			tap(vm, 0, y)
			eventually { engine.plays.size == i + 1 }
			if (i == 0) assertEquals(PadPlace(0, 0, 1), vm.pad)
		}
		assertEquals(listOf("b.wav", "a.wav", "b.wav", "a.wav"), engine.plays)
		assertEquals(vm.sounds(vm.pad)[0].mapped.id, vm.soundId)
		vm.chooseChain(1)
		assertEquals(PadPlace(1, 0, 0), vm.pad)
		assertEquals(listOf("b.wav"), names(vm))
	}

	@Test
	fun soundsAreMovedRemovedAndSetAndEachStepIsUndone() {
		val vm = open()
		val original = contents()
		val (a, b) = vm.sounds(vm.pad).map { it.mapped.id }
		vm.moveSound(0, 1)
		assertEquals(listOf("b.wav", "a.wav"), names(vm))
		vm.setLoop(a, 3)
		vm.setWormhole(b, Sound.NO_WORMHOLE)
		vm.removeSound(b)
		assertEquals(listOf("a.wav"), names(vm))
		assertEquals(a, vm.soundId)
		assertEquals(3L, vm.sounds(vm.pad).single().mapped.loop)
		repeat(4) { assertTrue(vm.canUndo); vm.undo() }
		assertFalse(vm.changed || vm.canUndo)
		assertEquals(listOf("a.wav", "b.wav"), names(vm))
		repeat(4) { vm.redo() }
		assertEquals(listOf("a.wav"), names(vm))
		assertEquals("Nothing is written before a save", original, contents())
	}

	@Test
	fun addedSoundsWaitOutsideThePackUntilTheSave() {
		val vm = open()
		val before = contents()
		vm.chooseChain(2)
		vm.pickerOpened()
		vm.addSounds(listOf(
			SoundSource({ "my kick.wav" }) { "kick".byteInputStream() },
			SoundSource({ "broken.wav" }) { "broken".byteInputStream() },
			SoundSource({ "a.wav" }) { "another a".byteInputStream() },
		))
		assertEquals(Message.SOUND_UNREADABLE, message(vm))
		assertEquals(listOf("my_kick.wav", "a_2.wav"), names(vm))
		assertEquals("The last added sound is chosen", vm.sounds(vm.pad).last().mapped.id, vm.soundId)
		assertEquals(before, contents())
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertFalse(vm.changed)
		assertEquals("another a", File(root, "sounds/a_2.wav").readText())
		assertEquals("a.wav", File(root, "sounds/a.wav").readText())
		assertFalse(File(root, "sounds/broken.wav").exists())
		assertTrue(vm.packSounds.any { it.first == "my_kick.wav" })
		// Undo reaches back past the save.
		vm.undo()
		assertTrue(vm.changed)
		assertEquals(emptyList<String>(), names(vm))
	}

	@Test
	fun aPickerResultForAScreenThatIsGoneAddsNothing() {
		val vm = open()
		vm.addSounds(listOf(SoundSource({ "x.wav" }) { "x".byteInputStream() }))
		assertFalse(vm.changed)
	}

	@Test
	fun aPackSoundIsNamedDirectlyOrCopiedWhenItsNameHasSpaces() {
		val vm = open()
		vm.chooseChain(2)
		for ((name, file) in vm.packSounds) vm.addPackSound(name, file)
		assertEquals(listOf("a.wav", "b.wav", "with_space.wav"), names(vm))
		vm.save()
		assertEquals(3, UniPackFolder(root).load().loadDetail().soundTable!![2][0][0]!!.size)
	}

	@Test
	fun leavingWithChangesAsksAndDiscardingKeepsEveryByte() {
		val vm = open()
		val before = contents()
		vm.setInfo(InfoField.TITLE, "New")
		assertFalse(vm.leave())
		assertEquals(Question.LEAVE, vm.question)
		vm.dismissQuestion()
		assertEquals("New", vm.draft!!.info[InfoField.TITLE])
		assertEquals(before, contents())
	}

	@Test
	fun typingUndoesAsOneAndValuesThatCannotBeSavedAreHeldBack() {
		val vm = open()
		"abc".indices.forEach { vm.setInfo(InfoField.TITLE, "abc".substring(0, it + 1)) }
		vm.undo()
		assertFalse(vm.changed)
		vm.setInfo(InfoField.WEBSITE, "javascript:x")
		assertFalse(vm.infoAccepted(InfoField.WEBSITE))
		vm.save()
		assertEquals("The field in question is shown", Tab.INFO, vm.tab)
		assertTrue(vm.changed)
		vm.setInfo(InfoField.WEBSITE, "unipad.io")
		vm.setInfo(InfoField.TITLE, "")
		assertFalse(vm.infoAccepted(InfoField.TITLE))
		vm.setInfo(InfoField.TITLE, "T")
		vm.save()
		assertEquals("unipad.io", UniPackFolder(root).load().website)
	}

	@Test
	fun aFailedSaveKeepsTheDraft() {
		val vm = open()
		vm.setInfo(InfoField.TITLE, "New")
		File(root, "info").appendText("# elsewhere\n")
		vm.save()
		assertEquals(Message.CHANGED_OUTSIDE, message(vm))
		assertTrue(vm.changed && !vm.saving)
		assertEquals("New", vm.draft!!.info[InfoField.TITLE])
	}

	// Auto play

	@Test
	fun stepsAreChosenRetimedAndRemoved() {
		val vm = open()
		vm.chooseTab(Tab.AUTO_PLAY)
		assertEquals(listOf(100L, 30L, null), vm.steps.map { it.gapMs })
		assertEquals(mapOf((0 to 0) to 0, (0 to 1) to 1), vm.nearSteps())
		val second = vm.steps[1]
		vm.chooseStep(second.id)
		vm.setGap(second.id, 40)
		vm.setGap(second.id, 50)
		assertEquals(50L, vm.steps[1].gapMs)
		vm.undo()
		assertEquals("Presses on one wait undo as one", 30L, vm.steps[1].gapMs)
		vm.removeStep(second.id)
		assertEquals(listOf(130L, null), vm.steps.map { it.gapMs })
		assertEquals("The next step is chosen", vm.steps[1].id, vm.stepId)
	}

	@Test
	fun aFitShowsTheOldWaitsUntilItIsSavedOrTakenBack() {
		val vm = open()
		vm.chooseTab(Tab.AUTO_PLAY)
		val before = contents()
		vm.toggleFit()
		eventually { vm.draft?.fit != null }
		assertEquals(listOf(400L, 250L, null), vm.steps.map { it.gapMs })
		assertEquals(listOf(100L, 30L, null), vm.steps.map { vm.oldGap(it) })
		assertEquals(before, contents())
		vm.toggleFit()
		assertFalse(vm.changed)
		vm.toggleFit()
		eventually { vm.draft?.fit != null }
		vm.setGap(vm.steps[0].id, 777)
		vm.toggleFit()
		assertEquals("Waits set after the fit go back too", listOf(100L, 30L, null), vm.steps.map { it.gapMs })
		vm.toggleFit()
		eventually { vm.draft?.fit != null }
		vm.save()
		eventually { !vm.changed }
		assertNull(vm.oldGap(vm.steps[0]))
		assertTrue(vm.hasPreviousAutoPlay)
		vm.restorePreviousAutoPlay()
		assertEquals(listOf(100L, 30L, null), vm.steps.map { it.gapMs })
		assertTrue(vm.changed)
	}

	@Test
	fun recordingAsksBeforeReplacingAndWritesWhatWasPlayed() {
		val vm = open(autoPlay = "t 4 5\n")
		vm.chooseTab(Tab.AUTO_PLAY)
		vm.askToRecord()
		assertEquals(Question.REPLACE_AUTO_PLAY, vm.question)
		assertFalse(vm.recording)
		vm.startRecording()
		assertTrue(vm.recording && !vm.canUndo)
		tap(vm, 0, 1, at = 1000)
		vm.padDown(0, 0, 1200) // a.wav
		vm.padUp(0, 0, 1210)
		vm.padDown(0, 0, 1300) // b.wav repeats while held
		vm.padUp(0, 0, 1350)
		assertEquals(3, vm.recordedPresses)
		assertFalse("Back ends the recording first", vm.leave())
		assertFalse(vm.recording)
		assertEquals(listOf(200L, 100L, null), vm.steps.map { it.gapMs })
		assertEquals(vm.steps.first().id, vm.stepId)
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertEquals("c 1\nt 1 2\nd 200\nt 1 1\nd 100\no 1 1\nd 50\nf 1 1\n", File(root, "autoPlay").readText())
		assertEquals("t 4 5\n", File(root, "autoPlay_previous").readText())
	}

	@Test
	fun aPackWithoutAutoPlayRecordsAtOnceAndAnEmptyRecordingChangesNothing() {
		val vm = open(autoPlay = null)
		vm.chooseTab(Tab.AUTO_PLAY)
		vm.askToRecord()
		assertTrue(vm.recording)
		vm.stopRecording()
		assertFalse(vm.changed)
		vm.askToRecord()
		tap(vm, 0, 0, at = 5)
		vm.hidden()
		assertFalse("Leaving the screen ends the recording", vm.recording)
		assertEquals(1, vm.steps.size)
		vm.save()
		assertEquals("c 1\nt 1 1\n", File(root, "autoPlay").readText())
	}

	@Test
	fun playingFollowsTheStepsAndStops() {
		val vm = open(autoPlay = "t 1 1\nd 5\nc 2\nt 1 1\nd 60000\nt 1 2\n")
		vm.chooseTab(Tab.AUTO_PLAY)
		vm.playFromStep()
		eventually { vm.stepId == vm.steps[1].id }
		assertEquals(1, vm.chain)
		eventually { engine.plays.size == 2 }
		assertTrue(vm.playing)
		vm.stopPlaying()
		assertFalse(vm.playing)
	}

	@Test
	fun losingTheSoundToAnotherAppStopsPlayingAndADeniedRequestStaysSilent() {
		val vm = open(autoPlay = "t 1 1\nd 60000\nt 1 2\n")
		vm.chooseTab(Tab.AUTO_PLAY)
		vm.playFromStep()
		eventually { engine.plays.size == 1 }
		platform.onLoss!!()
		assertFalse(vm.playing || platform.held)
		platform.granted = false
		vm.playFromStep()
		assertFalse(vm.playing)
		tap(vm, 0, 0)
		assertEquals(1, engine.plays.size)
	}

	@Test
	fun aProviderThatFailsIsReportedAndLeavesNoSound() {
		val vm = open()
		vm.pickerOpened()
		vm.addSounds(listOf(SoundSource({ "x.wav" }) { throw IOException("gone") }))
		assertEquals(Message.SOUND_UNREADABLE, message(vm))
		vm.pickerOpened()
		vm.addSounds(listOf(SoundSource({ "x.wav" }) { throw IOException("write failed: ENOSPC (No space left on device)") }))
		assertEquals(Message.SOUND_NO_SPACE, message(vm))
		assertFalse(vm.changed)
	}
}
