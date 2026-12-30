@file:Suppress("EmptyMethod") // private set on mutableStateOf generates empty setter bytecode

package com.kimjisub.launchpad.viewmodel

import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kimjisub.launchpad.audio.AudioFileInspector
import com.kimjisub.launchpad.audio.AudioInspection
import com.kimjisub.launchpad.audio.AudioSafety
import com.kimjisub.launchpad.audio.PreviewPlatform
import com.kimjisub.launchpad.tool.AudioTrackDurationReader
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.SoundDurationReader
import com.kimjisub.launchpad.tool.UniPackAutoMapper
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.edit.AutoPlayRecorder
import com.kimjisub.launchpad.unipack.edit.AutoPlayRow
import com.kimjisub.launchpad.unipack.edit.AutoPlayStep
import com.kimjisub.launchpad.unipack.edit.DraftReading
import com.kimjisub.launchpad.unipack.edit.DraftSound
import com.kimjisub.launchpad.unipack.edit.EditHistory
import com.kimjisub.launchpad.unipack.edit.InfoDocument
import com.kimjisub.launchpad.unipack.edit.InfoField
import com.kimjisub.launchpad.unipack.edit.PackDraft
import com.kimjisub.launchpad.unipack.edit.PackEditSession
import com.kimjisub.launchpad.unipack.edit.PackLights
import com.kimjisub.launchpad.unipack.edit.PackSaveException
import com.kimjisub.launchpad.unipack.edit.PackSound
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.unipack.edit.contains
import com.kimjisub.launchpad.unipack.edit.fitAutoPlay
import com.kimjisub.launchpad.unipack.edit.withSound
import com.kimjisub.launchpad.unipack.runner.EditPads
import com.kimjisub.launchpad.unipack.runner.PackEditPlayback
import com.kimjisub.launchpad.unipack.runner.PackEditPlayer
import com.kimjisub.launchpad.unipack.runner.PackPreviewController
import com.kimjisub.launchpad.unipack.struct.Sound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * The pack editor's state. It outlives the screen when the window turns or changes size, and holds the
 * draft: the pack folder is read when the editor opens and written only by [save].
 */
class PackEditViewModel(
	private val root: File,
	/** Where added sounds wait until they are saved, a folder for each editor; what an earlier one left is cleared. */
	private val stagingRoot: File,
	private val platform: PackPreviewController.Platform,
	newPlayer: (onUnplayable: (File) -> Unit) -> PackEditPlayer = { PackEditPlayer(onUnplayable = it) },
	private val openDurationReader: () -> SoundDurationReader = ::AudioTrackDurationReader,
	private val inspect: (File) -> AudioInspection = AudioFileInspector::inspect,
	private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
	enum class Phase { LOADING, FAILED, READY }
	enum class Tab { SOUND, LIGHT, AUTO_PLAY, INFO }
	enum class Message { SAVED, READ_ONLY, NO_SPACE, CHANGED_OUTSIDE, SAVE_FAILED, SOUND_UNREADABLE, SOUND_NO_SPACE }
	enum class Question { LEAVE, REPLACE_AUTO_PLAY }

	/** A sound to add: its name where it comes from, and its bytes. Both are read off the main thread. */
	class SoundSource(name: () -> String, val open: () -> InputStream?) {
		val name: String by lazy(name)
	}

	var phase by mutableStateOf(Phase.LOADING)
		private set
	var tab by mutableStateOf(Tab.SOUND)
		private set

	/** The chain the grid shows, 0-based. */
	var chain by mutableIntStateOf(0)
		private set
	private var place by mutableStateOf(0 to 0)

	/** The pad whose sounds the panel shows. */
	val pad: PadPlace get() = PadPlace(chain, place.first, place.second)
	var soundId by mutableStateOf<Int?>(null)
		private set
	var stepId by mutableStateOf<Int?>(null)
		internal set

	/** Changes of the pack's size, its sound files, whole pads and single steps. */
	val structure = PackStructureEdits(this)

	private val staging = File(stagingRoot, System.nanoTime().toString())
	private var session by mutableStateOf<PackEditSession?>(null)
	private var history: EditHistory<PackDraft>? = null
	private var current by mutableStateOf<Current?>(null)

	/** The draft with what it means, replaced together so the screen never mixes two of them. */
	private class Current(val draft: PackDraft, val reading: DraftReading, val changed: Boolean, val canUndo: Boolean, val canRedo: Boolean)

	val grid: PackGrid get() = draft?.grid ?: PackGrid(0, 0, 0)
	val draft: PackDraft? get() = current?.draft
	internal val reading: DraftReading? get() = current?.reading
	internal val lightPads: List<PadPlace> get() = draft?.lights?.pads.orEmpty()
	val changed: Boolean get() = current?.changed == true
	val canUndo: Boolean get() = current?.canUndo == true && !busy
	val canRedo: Boolean get() = current?.canRedo == true && !busy
	val steps: List<AutoPlayStep> get() = current?.reading?.autoPlay?.steps.orEmpty()
	val autoPlayRows: List<AutoPlayRow> get() = current?.reading?.autoPlay?.rows.orEmpty()
	val hasPreviousAutoPlay: Boolean get() = session?.hasPreviousAutoPlay == true

	/** The sounds the pack has or will have once saved. */
	val packSounds: List<PackSound> get() = draft?.run { sounds.files.filter { !it.added || it in uses } }.orEmpty()

	/** Lengths of sounds in milliseconds; null once one could not be read. */
	val durations = mutableStateMapOf<File, Long?>()

	/** Sounds that turned out not to play. */
	val unplayable = mutableStateMapOf<File, Unit>()

	var playing by mutableStateOf(false)
		private set
	var recording by mutableStateOf(false)
		private set
	var recordedPresses by mutableIntStateOf(0)
		private set

	/** How far fitting the auto play has come, 0 to 1; null while none runs. */
	var fitting by mutableStateOf<Float?>(null)
		private set
	var saving by mutableStateOf(false)
		private set
	var question by mutableStateOf<Question?>(null)
		private set

	/** Something runs that the draft must hold still for. */
	val busy: Boolean get() = saving || recording || fitting != null

	val lights = PackEditLights(object : PackEditLights.Host {
		override val lights get() = current?.draft?.lights
		override val grid get() = this@PackEditViewModel.grid
		override val pad get() = this@PackEditViewModel.pad
		override val busy get() = this@PackEditViewModel.busy
		override fun edit(merge: Any?, change: (PackLights) -> PackLights) = this@PackEditViewModel.edit(merge) { it.copy(lights = change(it.lights)) }
		override fun unreadable(e: IOException) {
			if ((e as? PackSaveException)?.reason == PackSaveException.Reason.CHANGED_OUTSIDE) messageChannel.trySend(Message.CHANGED_OUTSIDE)
		}
	}, viewModelScope, io)

	private val messageChannel = Channel<Message>(Channel.BUFFERED)
	val messages: Flow<Message> = messageChannel.receiveAsFlow()

	private val player = newPlayer { file -> viewModelScope.launch { unplayable[file] = Unit } }
	private val pads = EditPads(player)
	private val turns = HashMap<PadPlace, Int>()
	private val chainMoves = ArrayList<Job>()
	private var holdingFocus = false
	private var visible = false
	private var playback: PackEditPlayback? = null
	private var playJob: Job? = null
	private var fitJob: Job? = null
	private var recorder: AutoPlayRecorder? = null
	private val heldInRecording = HashSet<Pair<Int, Int>>()
	private val stagedFiles = AtomicInteger()

	// Set when the system picker is opened, so a result meant for a screen that is gone adds nothing.
	private var pickingFor: PadPlace? = null

	init {
		viewModelScope.launch {
			try {
				val opened = withContext(io) {
					stagingRoot.listFiles().orEmpty().filter { it != staging }.forEach { it.deleteRecursively() }
					PackEditSession.open(root, staging)
				}
				session = opened
				history = EditHistory(opened.original)
				refresh()
				firstPad()?.let { place = it.x to it.y }
				soundId = sounds(pad).firstOrNull()?.mapped?.id
				stepId = steps.firstOrNull()?.id
				readDurations()
				phase = Phase.READY
				prepareSounds()
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				Log.err("The pack could not be opened for editing", e)
				phase = Phase.FAILED
			}
		}
	}

	/** The first pad of the first chain that has a sound. */
	private fun firstPad(): PadPlace? = (0 until grid.rows).firstNotNullOfOrNull { x ->
		(0 until grid.columns).map { PadPlace(0, x, it) }.firstOrNull { sounds(it).isNotEmpty() }
	}

	fun sounds(pad: PadPlace): List<DraftSound> = current?.reading?.soundsOf(pad).orEmpty()

	/** The wait a step had before the auto play was fitted, while that is not saved. */
	fun oldGap(step: AutoPlayStep): Long? = draft?.fit?.oldGaps?.get(step.id)?.takeIf { it != step.gapMs }

	// Editing

	internal fun edit(merge: Any? = null, change: (PackDraft) -> PackDraft) {
		val history = history ?: return
		if (busy) return
		stopPlaying()
		history.edit(change(history.current), merge)
		refresh()
		// A stroke of the light brush is many edits, and none of them changes what can be heard.
		if (tab != Tab.LIGHT) prepareSounds()
	}

	fun undo() = step { it.undo() }

	fun redo() = step { it.redo() }

	private fun step(move: (EditHistory<PackDraft>) -> Boolean) {
		val history = history ?: return
		if (busy) return
		stopPlaying()
		if (!move(history)) return
		if (tab == Tab.SOUND) structure.stopPlacing()
		refresh()
		prepareSounds()
	}

	/** Reads the current draft again and keeps the choices on something that still exists. */
	private fun refresh() {
		val session = session ?: return
		val history = history ?: return
		val stepIndex = steps.indexOfFirst { it.id == stepId }
		val soundIndex = sounds(pad).indexOfFirst { it.mapped.id == soundId }
		val draft = history.current
		current = Current(draft, DraftReading(draft), session.changed(draft), history.canUndo, history.canRedo)
		if (chain >= grid.chains) chain = maxOf(0, grid.chains - 1)
		place = place.first.coerceIn(0, maxOf(0, grid.rows - 1)) to place.second.coerceIn(0, maxOf(0, grid.columns - 1))
		if (steps.none { it.id == stepId }) stepId = (steps.getOrNull(stepIndex) ?: steps.lastOrNull().takeIf { stepIndex >= 0 } ?: steps.firstOrNull())?.id
		val sounds = sounds(pad)
		if (sounds.none { it.mapped.id == soundId }) soundId = (sounds.getOrNull(soundIndex) ?: sounds.lastOrNull())?.mapped?.id
		readDurations()
		if (tab == Tab.LIGHT) lights.draftChanged()
	}

	fun setInfo(field: InfoField, value: String) = edit(merge = field) { it.copy(info = it.info.with(field, value)) }

	/** Whether the values the person changed can be saved. Values the pack came with are left alone. */
	fun infoAccepted(field: InfoField): Boolean {
		val value = draft?.info?.get(field) ?: return true
		if (value == session?.original?.info?.get(field)) return true
		return if (field == InfoField.WEBSITE) InfoDocument.websiteAccepted(value) else value.isNotEmpty()
	}

	fun moveSound(from: Int, to: Int) = edit { it.copy(keySound = it.keySound.move(pad, from, to)) }

	fun removeSound(id: Int) = edit { it.copy(keySound = it.keySound.remove(id)) }

	fun setLoop(id: Int, loop: Long) = edit { it.copy(keySound = it.keySound.withLoop(id, loop)) }

	/** [chain] is 0-based, or [Sound.NO_WORMHOLE]. */
	fun setWormhole(id: Int, chain: Int) = edit { it.copy(keySound = it.keySound.withWormhole(id, chain)) }

	fun setGap(id: Int, ms: Long) = structure.setGap(id, ms.coerceIn(0, MAX_GAP_MS))

	fun removeStep(id: Int) = structure.removeStep(id)

	// Adding sounds

	fun pickerOpened() {
		pickingFor = pad
	}

	/** Copies [sources] out of reach of their owners and gives them to the pad the picker was opened for. */
	fun addSounds(sources: List<SoundSource>) {
		val target = pickingFor ?: return
		pickingFor = null
		if (sources.isEmpty()) return
		stage(sources) { staged ->
			val sounds = draft?.sounds
			if (sounds == null || target !in grid) return@stage
			val names = LinkedHashMap<String, File>()
			for ((display, file) in staged) names[sounds.newName(display, names.keys)] = file
			addSounds(target) { it.copy(keySound = it.keySound.add(target, names.keys.toList()), sounds = it.sounds.plus(names)) }
		}
	}

	/** Adds a sound the pack already has; one keySound cannot name gets a name it can. */
	fun addPackSound(sound: PackSound) = addSounds(pad) { draft ->
		val named = draft.sounds.named(sound)
		draft.withSound(sound, named).let { it.copy(keySound = it.keySound.add(pad, listOf(named.name))) }
	}

	/** Copies [sources] out of reach of their owners and gives those that play to [use], each with its name. */
	internal fun stage(sources: List<SoundSource>, use: (List<Pair<String, File>>) -> Unit) {
		viewModelScope.launch {
			val staged = ArrayList<Pair<String, File>>()
			for (source in sources) {
				val file = File(staging, stagedFiles.incrementAndGet().toString())
				// A document provider may take its time over the bytes and over the name.
				val (failure, display) = withContext(io) { copy(source, file) to source.name }
				if (failure != null) {
					messageChannel.trySend(failure)
					continue
				}
				staged += display to file
			}
			while (busy) delay(BUSY_POLL_MS)
			if (staged.isNotEmpty()) use(staged)
		}
	}

	private fun copy(source: SoundSource, file: File): Message? {
		try {
			staging.mkdirs()
			val input = source.open() ?: return Message.SOUND_UNREADABLE
			input.use { from -> file.outputStream().use { from.copyTo(it) } }
			val facts = (inspect(file) as? AudioInspection.Readable)?.facts
			if (facts != null && AudioSafety.cost(facts).exclusion == null) return null
		} catch (e: IOException) {
			Log.err("A sound could not be copied", e)
			if (PackEditSession.outOfSpace(e)) {
				file.delete()
				return Message.SOUND_NO_SPACE
			}
		} catch (e: SecurityException) {
			Log.err("A sound could not be opened", e)
		}
		file.delete()
		return Message.SOUND_UNREADABLE
	}

	private fun addSounds(target: PadPlace, add: (PackDraft) -> PackDraft) {
		edit(change = add)
		if (target == pad) soundId = sounds(target).lastOrNull()?.mapped?.id
	}

	// Choosing

	fun chooseTab(next: Tab) {
		if (recording || tab == next) return
		structure.stopPlacing()
		stopPlaying()
		fitJob?.cancel()
		tab = next
		lights.padChanged()
		if (next == Tab.AUTO_PLAY) steps.firstOrNull { it.id == stepId }?.let { showChain(it.pad.chain) }
		prepareSounds()
	}

	/** The person chose a chain; in a recording that is part of the song. */
	fun chooseChain(next: Int) {
		if (next !in 0 until grid.chains) return
		cancelChainMoves()
		recorder?.chain(now(), next)
		if (playing) stopPlaying()
		structure.chainPressed(next)
		showChain(next)
		prepareSounds()
	}

	private fun showChain(next: Int) {
		// A pad's sounds start over on a chain change, as they do while playing.
		turns.clear()
		if (chain == next) return
		chain = next
		soundId = sounds(pad).firstOrNull()?.mapped?.id
		if (tab == Tab.LIGHT) lights.padChanged()
	}

	fun chooseSound(id: Int) {
		soundId = id
	}

	fun chooseStep(id: Int) {
		val step = steps.firstOrNull { it.id == id } ?: return
		if (playing) stopPlaying()
		stepId = id
		showChain(step.pad.chain)
		prepareSounds()
	}

	/** The pads of the chosen step and the few after it on the shown chain, by place, with their index. */
	fun nearSteps(): Map<Pair<Int, Int>, Int> {
		val steps = steps
		val at = steps.indexOfFirst { it.id == stepId }
		if (at < 0) return emptyMap()
		return (minOf(at + NEAR_STEPS, steps.lastIndex) downTo at)
			.filter { steps[it].pad.chain == chain }
			.associateBy { steps[it].pad.x to steps[it].pad.y }
	}

	// Pads

	/** A pad went down on the screen, [atMs] on the clock of [now]. */
	@MainThread
	fun padDown(x: Int, y: Int, atMs: Long = now()) {
		if (phase != Phase.READY || saving) return
		if (playing) stopPlaying()
		if (tab == Tab.LIGHT) return choosePad(x, y)
		val pressed = PadPlace(chain, x, y)
		val placed = structure.padPressed(pressed)
		when (tab) {
			Tab.SOUND -> if (place != x to y) {
				place = x to y
				turns.clear()
				soundId = sounds(pressed).firstOrNull()?.mapped?.id
				readDurations()
			}
			Tab.AUTO_PLAY -> if (!recording && !placed) nearSteps()[x to y]?.let { stepId = steps[it].id }
			Tab.LIGHT, Tab.INFO -> {}
		}
		val turn = turns[pressed] ?: 0
		turns[pressed] = turn + 1
		val sound = current?.reading?.soundAt(pressed, turn)
		if (recording) {
			val held = sound?.mapped?.loop == Sound.NO_WORMHOLE.toLong()
			recorder?.press(atMs, pressed, held)
			if (held) heldInRecording += x to y
			recordedPresses = recorder?.presses ?: 0
			if (sound != null && sound.mapped.wormhole != Sound.NO_WORMHOLE) moveChainLater(sound.mapped.wormhole)
		}
		if (sound == null) return
		if (tab == Tab.SOUND) soundId = sound.mapped.id
		sound.file?.let { if (takeFocus()) pads.press(pressed, it, sound.mapped.loop) }
	}

	/** Chooses a pad without a sound, for its lights. */
	private fun choosePad(x: Int, y: Int) {
		if (place == x to y) return lights.stop()
		place = x to y
		turns.clear()
		soundId = sounds(pad).firstOrNull()?.mapped?.id
		lights.padChanged()
	}

	@MainThread
	fun padUp(x: Int, y: Int, atMs: Long = now()) {
		if (heldInRecording.remove(x to y)) recorder?.release(atMs, x, y)
		pads.release(x, y)
	}

	/** Plays one sound of the list from its beginning; one that repeats for ever plays once. */
	fun listen(sound: DraftSound) = sound.file?.let(::listen)

	fun listen(file: File) {
		stopPlaying()
		if (takeFocus()) player.press(LISTEN_KEY, file, 0)
	}

	private fun moveChainLater(next: Int) {
		chainMoves += viewModelScope.launch {
			delay(WORMHOLE_DELAY_MS)
			showChain(next)
			prepareSounds()
		}
	}

	private fun cancelChainMoves() {
		chainMoves.forEach { it.cancel() }
		chainMoves.clear()
	}

	// Auto play

	fun playFromStep() {
		structure.stopPlacing()
		val reading = current?.reading ?: return
		val autoPlay = reading.autoPlay ?: return
		val from = autoPlay.steps.indexOfFirst { it.id == stepId }
		if (busy || playing || from < 0 || !takeFocus()) return
		player.stopAll()
		playing = true
		val playback = PackEditPlayback(reading, autoPlay, player).also { this.playback = it }
		playJob = viewModelScope.launch {
			withContext(Dispatchers.Default) {
				playback.play(from) { index ->
					viewModelScope.launch { if (this@PackEditViewModel.playback === playback) follow(autoPlay.steps[index]) }
				}
			}
			this@PackEditViewModel.playback = null
			playing = false
			prepareSounds()
		}
	}

	private fun follow(step: AutoPlayStep) {
		stepId = step.id
		showChain(step.pad.chain)
	}

	fun stopPlaying() {
		if (!playing) return
		playing = false
		playback?.stop()
		playback = null
		playJob?.cancel()
		playJob = null
		player.stopAll()
	}

	/** Fits the waits to the sounds in the draft, or takes a fitting that is not saved back. */
	fun toggleFit() {
		fitJob?.let {
			it.cancel()
			return
		}
		val session = session ?: return
		val draft = draft ?: return
		val document = draft.autoPlay ?: return
		val reading = current?.reading ?: return
		if (busy || steps.isEmpty()) return
		val old = draft.fit
		if (old != null) {
			edit { it.copy(autoPlay = if (document === old.after) old.before else document.withGaps(old.oldGaps), fit = null) }
			return
		}
		stopPlaying()
		fitting = 0f
		fitJob = viewModelScope.launch {
			val fit = try {
				var total = 1
				fitAutoPlay(document, reading, openDurationReader, object : UniPackAutoMapper.Listener {
					override fun onGetWorkSize(size: Int) { total = maxOf(1, size) }
					override fun onProgress(progress: Int) { fitting = progress.toFloat() / total }
				}, awaitScreenVisible = { while (!visible) delay(VISIBLE_POLL_MS) })
			} finally {
				fitting = null
				fitJob = null
			}
			if (this@PackEditViewModel.session === session) edit { it.copy(autoPlay = fit.after, fit = fit) }
		}
	}

	fun askToRecord() {
		if (busy || phase != Phase.READY) return
		stopPlaying()
		if (steps.isEmpty()) startRecording() else question = Question.REPLACE_AUTO_PLAY
	}

	fun startRecording() {
		question = null
		val reading = current?.reading ?: return
		if (busy) return
		structure.stopPlacing()
		turns.clear()
		heldInRecording.clear()
		recordedPresses = 0
		recorder = AutoPlayRecorder(grid) { pad, turn -> reading.soundAt(pad, turn)?.mapped?.wormhole ?: Sound.NO_WORMHOLE }
		recording = true
		prepareSounds()
	}

	/** Ends the recording and puts it in the draft; one without a press changes nothing. */
	fun stopRecording() {
		val recorder = recorder ?: return
		heldInRecording.forEach { (x, y) -> recorder.release(now(), x, y) }
		heldInRecording.clear()
		cancelChainMoves()
		this.recorder = null
		recording = false
		player.stopAll()
		val recorded = recorder.finish() ?: return
		edit { it.copy(autoPlay = recorded, fit = null) }
		steps.firstOrNull()?.let { chooseStep(it.id) }
	}

	/** Puts the auto play kept from before the last change into the draft. */
	fun restorePreviousAutoPlay() {
		val session = session ?: return
		if (busy) return
		stopPlaying()
		viewModelScope.launch {
			val previous = try {
				withContext(io) { session.previousAutoPlay(grid) }
			} catch (e: IOException) {
				Log.err("The previous auto play could not be read", e)
				null
			} ?: return@launch
			edit { it.copy(autoPlay = previous, fit = null) }
		}
	}

	// Saving and leaving

	fun save() {
		if (!changed || busy) return
		if (!InfoField.entries.all(::infoAccepted)) {
			chooseTab(Tab.INFO)
			return
		}
		val session = session ?: return
		val draft = draft ?: return
		structure.stopPlacing()
		stopPlaying()
		lights.stop()
		saving = true
		viewModelScope.launch {
			val message = try {
				this@PackEditViewModel.session = withContext(io) { session.save(draft) }
				history?.amend(draft.copy(fit = null))
				Message.SAVED
			} catch (e: PackSaveException) {
				Log.err("The pack was not saved", e)
				when (e.reason) {
					PackSaveException.Reason.READ_ONLY -> Message.READ_ONLY
					PackSaveException.Reason.NO_SPACE -> Message.NO_SPACE
					PackSaveException.Reason.CHANGED_OUTSIDE -> Message.CHANGED_OUTSIDE
					PackSaveException.Reason.FAILED -> Message.SAVE_FAILED
				}
			} finally {
				saving = false
			}
			refresh()
			messageChannel.trySend(message)
		}
	}

	/** Back was pressed: true when the screen may close now. Otherwise it asks, or ends what is running or open first. */
	fun leave(): Boolean {
		if (saving) return false
		if (recording) {
			stopRecording()
			return false
		}
		if (structure.stopPlacing()) return false
		if (lights.openId != null) {
			lights.close()
			return false
		}
		if (!changed) return true
		stopPlaying()
		question = Question.LEAVE
		return false
	}

	fun dismissQuestion() {
		question = null
	}

	// Screen and sound output

	fun shown() {
		visible = true
		player.resume()
	}

	fun hidden() {
		visible = false
		// Pads held as the screen goes will never be let go on it.
		if (recording) stopRecording()
		stopPlaying()
		lights.stop()
		player.pause()
		dropFocus()
	}

	private fun takeFocus(): Boolean {
		if (holdingFocus) return true
		if (!platform.requestFocus(onLoss = ::silence)) return false
		platform.watchUnplug(::silence)
		holdingFocus = true
		return true
	}

	private fun dropFocus() {
		if (!holdingFocus) return
		holdingFocus = false
		platform.unwatchUnplug()
		platform.abandonFocus()
	}

	/** Another app took the sound, or the headphones came off. */
	private fun silence() {
		if (recording) stopRecording()
		stopPlaying()
		player.stopAll()
		dropFocus()
	}

	/** Has the sounds ready that can be pressed next: the chosen pad's, its chain's, then the others'. */
	private fun prepareSounds() {
		if (playing) return
		val chains = listOf(chain) + (0 until grid.chains).filter { it != chain }
		val files = LinkedHashSet<File>()
		sounds(pad).mapNotNullTo(files) { it.file }
		for (c in chains) for (x in 0 until grid.rows) for (y in 0 until grid.columns) {
			sounds(PadPlace(c, x, y)).mapNotNullTo(files) { it.file }
		}
		player.prepare(files.toList())
	}

	private fun readDurations() {
		val files = sounds(pad).mapNotNull { it.file }.filter { it !in durations }.distinct()
		if (files.isEmpty()) return
		viewModelScope.launch {
			for (file in files) {
				val ms = withContext(io) { openDurationReader().use { it.durationMs(file) } }
				durations[file] = ms?.toLong()
			}
		}
	}

	override fun onCleared() {
		player.release()
		dropFocus()
		// Off the main thread, and after the scope that could still be copying into it has ended.
		Thread { staging.deleteRecursively() }.start()
	}

	class Factory(private val context: Context, private val root: File) : ViewModelProvider.Factory {
		@Suppress("UNCHECKED_CAST")
		override fun <T : ViewModel> create(modelClass: Class<T>): T =
			PackEditViewModel(root, File(context.noBackupFilesDir, "pack-edit"), PreviewPlatform(context)) as T
	}

	companion object {
		const val MAX_GAP_MS = 600_000L

		/** How many steps after the chosen one are shown on the grid. */
		const val NEAR_STEPS = 4
		private const val WORMHOLE_DELAY_MS = 100L
		private const val VISIBLE_POLL_MS = 200L
		private const val BUSY_POLL_MS = 50L
		private const val LISTEN_KEY = -1

		/** The clock of touch events (`SystemClock.uptimeMillis`), in which recordings are timed. */
		fun now(): Long = android.os.SystemClock.uptimeMillis()
	}
}
