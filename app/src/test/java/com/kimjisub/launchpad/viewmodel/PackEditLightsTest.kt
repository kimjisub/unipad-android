package com.kimjisub.launchpad.viewmodel

import com.kimjisub.launchpad.tool.SoundDurationReader
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.edit.LedCell
import com.kimjisub.launchpad.unipack.edit.LedColor
import com.kimjisub.launchpad.unipack.edit.LedDocument
import com.kimjisub.launchpad.unipack.edit.PackLight
import com.kimjisub.launchpad.unipack.edit.PackLights
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.unipack.runner.AudioEngineOwnership
import com.kimjisub.launchpad.unipack.runner.PackEditPlayer
import com.kimjisub.launchpad.unipack.runner.PackPreviewController
import com.kimjisub.launchpad.unipack.runner.PackPreviewTest
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Message
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Phase
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Question
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Tab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The lights tab: what its controls do to the draft, and that lights share undo, saving and leaving with the rest. */
@OptIn(ExperimentalCoroutinesApi::class)
class PackEditLightsTest {
	@get:Rule(order = 0)
	val tmp = TemporaryFolder()

	@get:Rule(order = 1)
	val models = MainViewModelRule()

	private class Platform : PackPreviewController.Platform {
		override fun autoStartAllowed() = true
		override fun requestFocus(onLoss: () -> Unit) = true
		override fun abandonFocus() {}
		override fun watchUnplug(onUnplug: () -> Unit) {}
		override fun unwatchUnplug() {}
	}

	private val engine = PackPreviewTest.PreviewEngine()
	private lateinit var root: File
	private val red = LedColor.PALETTE[5]
	private val blue = LedColor.PALETTE[45]

	private fun open(vararg files: Pair<String, String> = arrayOf("1 1 1 1 a" to "o 1 1 a 5\nd 10\nf 1 1\nd 20\n", "1 1 1 1 b" to "o 2 2 a 9\nd 30\n", "2 1 1 0" to "o 3 3 a 3\nd 5\n")): PackEditViewModel {
		root = tmp.newFolder()
		File(root, "info").writeText("title=Test\nproducerName=Tester\nbuttonX=4\nbuttonY=5\nchain=3\n")
		File(root, "keySound").writeText("1 1 1 a.wav\n")
		File(root, "sounds").mkdir()
		File(root, "sounds/a.wav").writeText("a")
		File(root, "keyLED").mkdir()
		for ((name, content) in files) File(root, "keyLED/$name").writeText(content)
		return models.track(PackEditViewModel(
			root, tmp.newFolder(), Platform(),
			newPlayer = { PackEditPlayer(engine, { task -> task.run() }, AudioEngineOwnership(), onUnplayable = it) },
			openDurationReader = { object : SoundDurationReader {
				override fun durationMs(file: File) = 1.0
				override fun close() {}
			} },
			io = Dispatchers.Unconfined,
		)).also {
			assertEquals(Phase.READY, it.phase)
			it.shown()
			it.chooseTab(Tab.LIGHT)
		}
	}

	private fun contents() = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }
	private fun message(vm: PackEditViewModel) = runBlocking { withTimeout(5_000) { vm.messages.first() } }

	@Test
	fun thePadsLightsAreListedAndAPadIsChosenWithoutASound() {
		val vm = open()
		assertEquals(listOf(30L, 30L), vm.lights.list.map { vm.lights.document(it)!!.lengthMs })
		assertEquals(vm.lights.list[0].id, vm.lights.chosenId)
		assertEquals(listOf(2, 0), listOf(PadPlace(0, 0, 0), PadPlace(0, 0, 1)).map(vm.lights::count))
		vm.padDown(1, 1, 0)
		vm.padUp(1, 1, 0)
		assertEquals(PadPlace(0, 1, 1), vm.pad)
		assertTrue(vm.lights.list.isEmpty())
		assertTrue(engine.plays.isEmpty())
		vm.padDown(0, 0, 0)
		vm.chooseChain(1)
		assertEquals(listOf(0), vm.lights.list.map { it.loop })
		assertNotNull(vm.lights.document(vm.lights.list.single()))
		assertFalse(vm.changed)
	}

	@Test
	fun aStrokePaintsAndUndoesAsOneAndTheSameColourTurnsOff() {
		val vm = open()
		val before = contents()
		vm.lights.open(vm.lights.list[0].id)
		vm.lights.chooseBrush(blue)
		vm.lights.paint(LedCell(2, 0))!!.run { over(LedCell(2, 1)); over(LedCell(2, 2)); over(LedCell(2, 1)) }
		vm.lights.paint(LedCell.round(8))
		assertEquals(setOf(LedCell(0, 0), LedCell(2, 0), LedCell(2, 1), LedCell(2, 2), LedCell.round(8)), vm.lights.picture!!.lit().keys)
		assertEquals(before, contents())
		vm.lights.paint(LedCell(2, 0))!!.over(LedCell(2, 1))
		assertEquals("The brush's own colour turns off, along the whole stroke", setOf(LedCell(0, 0), LedCell(2, 2), LedCell.round(8)), vm.lights.picture!!.lit().keys)
		repeat(3) { vm.undo() }
		assertFalse(vm.changed || vm.canUndo)
		assertEquals(mapOf(LedCell(0, 0) to red), vm.lights.picture!!.lit())
		assertEquals("Undo keeps the light open", vm.lights.list[0].id, vm.lights.openId)
		vm.redo()
		assertEquals(4, vm.lights.picture!!.lit().size)
		vm.lights.chooseBrush(null)
		vm.lights.paint(LedCell(0, 0))
		assertNull(vm.lights.picture!![LedCell(0, 0)])
	}

	@Test
	fun framesAreAddedTimedMovedAndRemoved() {
		val vm = open()
		vm.lights.open(vm.lights.list[0].id)
		vm.lights.duplicateFrame()
		assertEquals(1, vm.lights.frame)
		assertEquals(mapOf(LedCell(0, 0) to red), vm.lights.picture!!.lit())
		vm.lights.addFrame()
		assertEquals(2, vm.lights.frame)
		assertTrue(vm.lights.picture!!.lit().isEmpty())
		vm.lights.setLength(50)
		vm.lights.setLength(-10)
		assertEquals(0, vm.lights.reading!!.document.frames[2].lengthMs)
		vm.undo()
		assertEquals("Presses on one length undo as one", 10, vm.lights.reading!!.document.frames[2].lengthMs)
		vm.lights.setChain(2)
		assertEquals(2L, vm.lights.reading!!.document.frames[2].chain)
		vm.lights.chooseFrame(3)
		vm.lights.removeFrame()
		assertEquals("The last frame went, the one before is shown", 2, vm.lights.frame)
		repeat(4) { vm.undo() }
		assertFalse(vm.changed)
		assertTrue(vm.lights.frame in 0..1)
	}

	@Test
	fun lightsAreAddedRepeatedMovedCopiedAndRemovedAndSaved() {
		val vm = open()
		fun files() = File(root, "keyLED").listFiles()!!.map { it.readText() }.toSet()
		val before = files()
		val (a, b) = vm.lights.list
		vm.lights.move(0, 1)
		assertEquals(listOf(b.id, a.id), vm.lights.list.map { it.id })
		vm.lights.setLoop(a.id, 0)
		vm.lights.duplicate(b.id)
		assertEquals(vm.lights.list[1].id, vm.lights.chosenId)
		vm.lights.copy(a.id)
		vm.lights.remove(b.id)
		vm.padDown(3, 4, 0)
		vm.lights.paste()
		assertEquals(listOf(0), vm.lights.list.map { it.loop })
		vm.lights.add()
		assertEquals("A new light opens", vm.lights.list[1].id, vm.lights.openId)
		vm.lights.paint(LedCell(3, 4))
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertFalse(vm.changed)
		assertEquals("The saved light stays open", vm.lights.list[1].id, vm.lights.openId)
		val pack = UniPackFolder(root).load().loadDetail()
		assertEquals(listOf(1, 0), pack.ledAnimationTable!![0][0][0]!!.map { it.loop })
		assertEquals(listOf(0, 1), pack.ledAnimationTable!![0][3][4]!!.map { it.loop })
		assertEquals(red.argb, (pack.ledAnimationTable!![0][3][4]!![1].ledEvents[0] as LedAnimation.LedEvent.On).color)
		// Undo reaches back past the save, to what the save took away.
		while (vm.canUndo) vm.undo()
		assertTrue(vm.changed)
		vm.save()
		assertEquals(Message.SAVED, message(vm))
		assertEquals(before, files())
		assertEquals(listOf(5, 9), UniPackFolder(root).load().loadDetail().ledAnimationTable!![0][0][0]!!.map { (it.ledEvents[0] as LedAnimation.LedEvent.On).velocity })
	}

	@Test
	fun backGoesFromTheOpenLightToTheListAndThenAsks() {
		val vm = open()
		vm.lights.open(vm.lights.list[1].id)
		vm.lights.paint(LedCell(0, 0))
		assertFalse(vm.leave())
		assertNull(vm.lights.openId)
		assertNull(vm.question)
		assertFalse(vm.leave())
		assertEquals(Question.LEAVE, vm.question)
	}

	@Test
	fun undoingANewLightClosesIt() {
		val vm = open()
		vm.lights.add()
		assertNotNull(vm.lights.openId)
		vm.undo()
		assertNull(vm.lights.openId)
		assertEquals(2, vm.lights.list.size)
	}

	@Test
	fun aFileChangedOutsideIsReportedAndNotShown() {
		val vm = open()
		File(root, "keyLED/2 1 1 0").writeText("o 1 1 a 100\nd 9\n")
		vm.chooseChain(1)
		assertEquals(Message.CHANGED_OUTSIDE, message(vm))
		assertTrue(vm.lights.isUnreadable(vm.lights.list.single()))
		vm.lights.open(vm.lights.list.single().id)
		assertNull("Nothing can be painted over it", vm.lights.paint(LedCell(0, 0)).let { vm.lights.picture })
		assertFalse(vm.changed)
	}

	// Playing

	private fun TestScope.player(content: String, loop: Int): Pair<PackEditLights, PackLight> {
		val light = PackLight.new(LedDocument.read(content.toByteArray()), loop)
		var draft = PackLights().add(PadPlace(0, 0, 0), light)
		val lights = PackEditLights(object : PackEditLights.Host {
			override val lights get() = draft
			override val grid = PackGrid(1, 8, 8)
			override val pad = PadPlace(0, 0, 0)
			override val busy = false
			override fun edit(merge: Any?, change: (PackLights) -> PackLights) { draft = change(draft) }
			override fun unreadable(e: IOException) = throw e
		}, this, StandardTestDispatcher(testScheduler)) { currentTime }
		lights.padChanged()
		return lights to light
	}

	@Test
	fun aLightPlaysItsFramesInTimeAndAsOftenAsItRepeats() = runTest {
		val (lights, light) = player("o 1 1 a 5\nd 100\nf 1 1\no 2 2 a 5\nd 50\n", loop = 2)
		lights.play(light.id)
		fun lit() = lights.picture?.lit()?.keys.orEmpty()
		val seen = ArrayList<Pair<Long, Set<LedCell>>>()
		while (lights.playingId != null) {
			if (seen.lastOrNull()?.second != lit()) seen += testScheduler.currentTime to lit()
			testScheduler.advanceTimeBy(1)
			testScheduler.runCurrent()
		}
		val a = LedCell(0, 0)
		val b = LedCell(1, 1)
		// The second time begins with what the first left lit.
		assertEquals(listOf(0L to setOf(a), 100L to setOf(b), 150L to setOf(a, b), 250L to setOf(b)), seen)
		assertEquals(300L, testScheduler.currentTime)
		assertNull(lights.picture)
	}

	@Test
	fun anEndlessLightPlaysUntilItIsStoppedAndOneWithoutTimeEnds() = runTest {
		val (lights, light) = player("o 1 1 a 5\nd 10\n", loop = 0)
		lights.play(light.id)
		testScheduler.advanceTimeBy(10_000)
		assertEquals(light.id, lights.playingId)
		lights.stop()
		assertNull(lights.playingId)
		val (still, other) = player("o 1 1 a 5\n", loop = 0)
		still.play(other.id)
		testScheduler.advanceTimeBy(1_000)
		assertNull(still.playingId)
	}

	@Test
	fun anOpenLightPlaysFromItsFrameAndAPressOnlyStopsIt() = runTest {
		val (lights, light) = player("o 1 1 a 5\nd 100\nd 100\nd 100\n", loop = 1)
		lights.open(light.id)
		lights.chooseFrame(1)
		lights.play(light.id)
		testScheduler.advanceTimeBy(150)
		assertEquals(2, lights.frame)
		assertNull(lights.paint(LedCell(4, 4)))
		assertNull(lights.playingId)
		assertEquals("The frame it was stopped in stays", 2, lights.frame)
		assertNotNull(lights.paint(LedCell(4, 4)))
	}
}
