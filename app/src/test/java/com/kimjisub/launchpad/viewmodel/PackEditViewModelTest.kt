package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.audio.AudioExclusion
import com.kimjisub.launchpad.audio.AudioFileFacts
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.tool.SoundDurationReader
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.edit.ChainMove
import com.kimjisub.launchpad.unipack.edit.InfoField
import com.kimjisub.launchpad.unipack.edit.OutsideGrid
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
		assertTrue(vm.packSounds.any { it.name == "my_kick.wav" })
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
	fun aPackSoundIsNamedDirectlyOrRenamedWhenItsNameHasSpaces() {
		val vm = open()
		vm.chooseChain(2)
		for (sound in vm.packSounds) vm.addPackSound(sound)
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

	// The pack's size

	private fun PackEditViewModel.size(chains: Int = grid.chains, rows: Int = grid.rows, columns: Int = grid.columns) = structure.setGrid(PackGrid(chains, rows, columns))

	@Test
	fun aSizeThatLeavesSomethingOutAsksWithNumbersAndIsUndone() {
		val vm = open(autoPlay = "t 1 1\nd 100\nc 2\nt 1 1\n")
		vm.chooseTab(Tab.INFO)
		vm.size(rows = 5)
		assertNull(vm.structure.confirm)
		assertEquals(PackGrid(3, 5, 5), vm.grid)
		vm.chooseChain(2)
		vm.size(chains = 1, columns = 1)
		assertEquals(PackGrid(3, 5, 5), vm.grid)
		assertEquals(OutsideGrid(sounds = 2, presses = 1, lights = 0), (vm.structure.confirm as EditConfirm.Shrink).outside)
		vm.structure.dismiss()
		assertEquals(PackGrid(3, 5, 5), vm.grid)
		vm.size(chains = 1, columns = 1)
		vm.structure.confirmed()
		assertEquals(PackGrid(1, 5, 1), vm.grid)
		assertEquals("The screen shows a chain that is there", 0, vm.chain)
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		vm.undo()
		assertEquals("Presses on the size undo as one", PackGrid(3, 4, 5), vm.grid)
		assertEquals(listOf(0, 1), vm.steps.map { it.pad.chain })
		vm.redo()
		assertEquals(PackGrid(1, 5, 1), vm.grid)
		for (bad in listOf(PackGrid(0, 1, 1), PackGrid(25, 1, 1), PackGrid(1, 0, 1), PackGrid(1, 1, 65))) vm.structure.setGrid(bad)
		assertEquals(PackGrid(1, 5, 1), vm.grid)
	}

	@Test
	fun thePadShapeChangesAndUndoes() {
		val vm = open()
		vm.structure.setSquare(true)
		assertFalse(vm.changed)
		vm.structure.setSquare(false)
		assertFalse(vm.draft!!.info.squareButton)
		vm.undo()
		assertFalse(vm.changed)
	}

	// Whole pads

	@Test
	fun aPadIsCopiedToTheNextOnePressedAlsoOnAnotherChain() {
		val vm = open()
		val copy = Placing.CopyPad(vm.pad)
		vm.structure.toggle(copy)
		vm.chooseChain(2)
		assertEquals("A chain is only shown", copy, vm.structure.placing)
		tap(vm, 3, 3)
		assertNull(vm.structure.placing)
		assertEquals(PadPlace(2, 3, 3), vm.pad)
		assertEquals(listOf("a.wav", "b.wav"), names(vm))
		assertEquals(listOf("a.wav", "b.wav"), names(vm, PadPlace(0, 0, 0)))
		vm.structure.toggle(Placing.MovePad(vm.pad))
		tap(vm, 0, 0)
		assertEquals(emptyList<String>(), names(vm, PadPlace(2, 3, 3)))
		vm.structure.clearPad()
		assertEquals(emptyList<String>(), names(vm))
		repeat(3) { vm.undo() }
		assertFalse(vm.changed)
	}

	@Test
	fun aChainIsCopiedToTheNextOnePressed() {
		val vm = open()
		vm.structure.toggle(Placing.CopyChain(0))
		vm.chooseChain(1)
		assertEquals(1, vm.chain)
		assertEquals(names(vm, PadPlace(0, 0, 0)), names(vm, PadPlace(1, 0, 0)))
		assertEquals(listOf("b.wav"), names(vm, PadPlace(1, 0, 1)))
	}

	@Test
	fun whatWaitsForAPadEndsWithBackAnotherTabOrTheSameButton() {
		val vm = open()
		val copy = Placing.CopyPad(vm.pad)
		vm.structure.toggle(copy)
		assertFalse("Back ends it first", vm.leave())
		assertNull(vm.structure.placing)
		assertTrue(vm.leave())
		vm.structure.toggle(copy)
		vm.structure.toggle(copy)
		assertNull(vm.structure.placing)
		vm.structure.toggle(copy)
		vm.chooseTab(Tab.AUTO_PLAY)
		assertNull(vm.structure.placing)
	}

	// Sound files

	private fun PackEditViewModel.packSound(name: String) = packSounds.first { it.name == name }

	@Test
	fun aSoundOfThePackIsRenamedReplacedAndRemoved() {
		val vm = open()
		val edits = vm.structure
		val before = contents()
		edits.choosePackSound(vm.packSound("b.wav"))
		assertFalse(edits.nameFree(edits.packSound!!, "A"))
		edits.renameSound(edits.packSound!!, "snare")
		assertEquals("snare.wav", edits.packSound!!.name)
		assertEquals(listOf("a.wav", "snare.wav"), names(vm))
		edits.replacementPickerOpened()
		edits.replaceSound(SoundSource({ "x.wav" }) { "broken".byteInputStream() })
		assertEquals(Message.SOUND_UNREADABLE, message(vm))
		edits.replacementPickerOpened()
		edits.replaceSound(SoundSource({ "x.wav" }) { "new b".byteInputStream() })
		assertEquals("new b", edits.packSound!!.file.readText())
		assertEquals(before, contents())
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertEquals("new b", File(root, "sounds/snare.wav").readText())
		edits.askToRemoveSound(edits.packSound!!)
		assertEquals(3, (edits.confirm as EditConfirm.RemoveSound).pads)
		edits.confirmed()
		assertNull(edits.packSound)
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertFalse(File(root, "sounds/snare.wav").exists())
		repeat(3) { vm.undo() }
		assertFalse(vm.canUndo)
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertEquals("Undone past two saves, with the sound's old bytes", before, contents())
	}

	@Test
	fun unusedSoundsAreCountedAndRemovedTogether() {
		val vm = open()
		assertEquals(1, vm.structure.unusedSounds)
		vm.structure.askToRemoveUnused()
		assertEquals(EditConfirm.RemoveUnused(1), vm.structure.confirm)
		vm.structure.confirmed()
		assertEquals(listOf("a.wav", "b.wav"), vm.packSounds.map { it.name })
		vm.structure.askToRemoveUnused()
		assertNull(vm.structure.confirm)
	}

	@Test
	fun aPadsSoundGivesWayToAnotherOfThePack() {
		val vm = open()
		val id = vm.sounds(vm.pad)[1].mapped.id
		vm.chooseSound(id)
		vm.structure.usePackSound(vm.packSound("with space.wav"))
		assertEquals(listOf("a.wav", "with_space.wav"), names(vm))
		assertEquals("Repeat and chain stay", -1L to 1, vm.sounds(vm.pad)[1].mapped.let { it.loop to it.wormhole })
	}

	// Single steps

	@Test
	fun anAutoPlayIsMadeByPressingPads() {
		val vm = open(autoPlay = null)
		vm.chooseTab(Tab.AUTO_PLAY)
		vm.structure.toggle(Placing.StepAfter)
		tap(vm, 0, 1)
		vm.chooseChain(1)
		tap(vm, 0, 0)
		tap(vm, 0, 0)
		assertEquals(listOf(PadPlace(0, 0, 1), PadPlace(1, 0, 0), PadPlace(1, 0, 0)), vm.steps.map { it.pad })
		assertEquals(vm.steps.last().id, vm.stepId)
		vm.structure.toggle(Placing.StepAfter)
		tap(vm, 3, 3)
		assertEquals(3, vm.steps.size)
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertEquals("t 1 2\nd 200\nc 2\nt 1 1\nd 200\nt 1 1\n", File(root, "autoPlay").readText())
	}

	@Test
	fun aStepsPadHoldAndPlaceInTheOrderChange() {
		val vm = open()
		vm.chooseTab(Tab.AUTO_PLAY)
		val second = vm.steps[1].id
		vm.chooseStep(second)
		vm.structure.toggle(Placing.StepPad)
		vm.chooseChain(1)
		tap(vm, 0, 0)
		assertNull("The other steps would play other sounds: it asks", vm.structure.placing)
		assertEquals(1, (vm.structure.confirm as EditConfirm.OtherSounds).count)
		assertEquals(PadPlace(0, 0, 1), vm.steps[1].pad)
		vm.structure.confirmed()
		assertEquals(listOf(PadPlace(0, 0, 0), PadPlace(1, 0, 0), PadPlace(0, 0, 0)), vm.steps.map { it.pad })
		vm.undo()
		vm.structure.setHold(second, 20)
		assertEquals(20L, vm.steps[1].holdMs)
		vm.structure.setHold(second, null)
		assertFalse(vm.steps[1].held)
		vm.structure.moveStep(second, later = false)
		assertEquals(listOf(second, vm.steps[1].id), vm.steps.take(2).map { it.id })
		vm.structure.moveStep(second, later = false)
		assertEquals("The first one cannot come earlier", second, vm.steps[0].id)
		vm.structure.setLead(500)
		vm.structure.addChainMove(vm.steps[1].id, 2)
		assertEquals(listOf(0, 2, 2), vm.steps.map { it.pad.chain })
		val move = vm.autoPlayRows.filterIsInstance<ChainMove>().single()
		vm.structure.setChainMove(move.id, 1)
		vm.structure.removeChainMove(move.id)
		assertEquals("d 500\nt 1 2\nd 100\nt 1 1\nd 30\nt 1 1\n", vm.draft!!.autoPlay!!.text.content())
	}

	@Test
	fun theWholeAutoPlayIsRemovedAfterAsking() {
		val vm = open()
		vm.chooseTab(Tab.AUTO_PLAY)
		vm.structure.askToClear()
		vm.structure.confirmed()
		assertTrue(vm.steps.isEmpty())
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertFalse(File(root, "autoPlay").exists())
		assertTrue(vm.hasPreviousAutoPlay)
		vm.undo()
		assertEquals(3, vm.steps.size)
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertTrue(File(root, "autoPlay").exists())
	}
}
