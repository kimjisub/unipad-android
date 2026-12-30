package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.tool.AutoPlayFileReplacer
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.packIntOrNull
import com.kimjisub.launchpad.unipack.splitTokens
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.Sound
import java.io.File
import java.io.IOException

/** Why a draft was not saved. The pack is as it was before, and the draft is kept. */
class PackSaveException(val reason: Reason, cause: Throwable? = null) : IOException(reason.name, cause) {
	enum class Reason {
		/** The pack's folder cannot be written. */
		READ_ONLY,
		NO_SPACE,

		/** A file to be replaced is no longer the one that was opened. */
		CHANGED_OUTSIDE,

		/** Writing failed, or the pack read back differed from the draft. */
		FAILED,
	}
}

/**
 * A pack opened for editing: its files as they were read, and the draft they start as. Everything here
 * reads or writes files, so it is called off the main thread; the values it holds are plain memory.
 */
class PackEditSession private constructor(
	private val root: File,
	val original: PackDraft,
	private val files: Files,
	/** Where sounds a save takes out of the pack are kept, so an undo can put them back; null keeps none. */
	private val aside: File?,
	/** Whether an earlier auto play is kept beside the current one. */
	val hasPreviousAutoPlay: Boolean,
	/** The pads the pack's light files are for, whatever its size. */
	val lights: List<PadPlace>,
) {
	private class Opened(val file: File, val bytes: ByteArray)

	/** [sounds] has the length and time of each sound file by its place, to see a change made elsewhere. */
	private class Files(val info: Opened, val keySound: Opened, val autoPlay: Opened?, val sounds: Map<String, Pair<Long, Long>>)

	val grid: PackGrid get() = original.grid
	val sounds: PackSounds get() = original.sounds

	fun changed(draft: PackDraft): Boolean = infoChanged(draft) || keySoundChanged(draft) || autoPlayChanged(draft) || soundFilesChanged(draft)

	private fun infoChanged(draft: PackDraft) = !draft.info.text.sameContent(original.info.text)
	private fun keySoundChanged(draft: PackDraft) = !draft.keySound.text.sameContent(original.keySound.text)
	private fun autoPlayChanged(draft: PackDraft): Boolean {
		val old = original.autoPlay
		val new = draft.autoPlay
		return if (old == null || new == null) old !== new else !old.text.sameContent(new.text)
	}
	private fun soundFilesChanged(draft: PackDraft) =
		draft.sounds !== original.sounds && draft.storedSounds().mapValues { it.value.content } != original.storedSounds().mapValues { it.value.content }

	/** The earlier auto play read for [grid], to go back to in the draft; saving then keeps the current one as the earlier. */
	fun previousAutoPlay(grid: PackGrid = this.grid): AutoPlayDocument? =
		AutoPlayFileReplacer().readBackup(autoPlayPlace(root, files.autoPlay?.file))?.let { AutoPlayDocument(PackText.read(it), grid) }

	/**
	 * Writes the files [draft] changes, all or none, and returns the pack opened again. Added sounds are
	 * copied in only when a pad uses them.
	 */
	fun save(draft: PackDraft, transaction: PackFilesTransaction = PackFilesTransaction()): PackEditSession {
		if (!changed(draft)) return this
		try {
			PackFilesTransaction.recover(root)
			files.autoPlay?.let { AutoPlayFileReplacer().recover(it.file) }
			val changes = changes(draft)
			if (!root.canWrite()) throw PackSaveException(PackSaveException.Reason.READ_ONLY)
			// Space runs out, if it does, while the copies are made and before any file of the pack changes.
			val leaving = keepLeavingSounds(draft)
			// Taken now: a renamed sound is no longer where it was once its new file is to be compared.
			val lengths = draft.storedSounds().mapValues { it.value.file.length() }
			transaction.run(root, changes) { verify(draft, lengths) }
			for ((content, copy) in leaving) content.file = copy
			return open(root, aside, draft.storedSounds().mapValues { it.value.content })
		} catch (e: PackSaveException) {
			throw e
		} catch (e: Exception) {
			throw PackSaveException(if (outOfSpace(e)) PackSaveException.Reason.NO_SPACE else PackSaveException.Reason.FAILED, e)
		}
	}

	/** Copies of the sounds whose file in the pack goes or gets other bytes. */
	private fun keepLeavingSounds(draft: PackDraft): Map<SoundContent, File> {
		val aside = aside ?: return emptyMap()
		val stored = draft.storedSounds()
		return original.sounds.all.filter { it.file == File(root, it.path) && stored[it.path]?.content !== it.content }.associate { sound ->
			aside.mkdirs()
			sound.content to File.createTempFile("kept", null, aside).also { sound.file.copyTo(it, overwrite = true) }
		}
	}

	private fun changes(draft: PackDraft): List<PackFilesTransaction.Change> = buildList {
		fun replace(opened: Opened, text: PackText?) {
			if (!opened.file.isFile || !opened.file.readBytes().contentEquals(opened.bytes)) {
				throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
			}
			add(if (text == null) PackFilesTransaction.Change.delete(opened.file.name) else PackFilesTransaction.Change.of(opened.file.name, text.bytes()))
		}
		if (infoChanged(draft)) replace(files.info, draft.info.text)
		if (keySoundChanged(draft)) replace(files.keySound, draft.keySound.text)
		if (soundFilesChanged(draft)) addAll(soundChanges(draft))
		if (autoPlayChanged(draft)) {
			val old = files.autoPlay
			if (old == null) {
				if (File(root, AUTO_PLAY).exists()) throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
				add(PackFilesTransaction.Change.of(AUTO_PLAY, draft.autoPlay!!.text.bytes()))
			} else {
				replace(old, draft.autoPlay?.text)
				// The one earlier auto play, under the name the play screen's restore looks for.
				add(PackFilesTransaction.Change.of(AutoPlayFileReplacer.backupName(old.file), old.bytes))
			}
		}
	}

	private fun soundChanges(draft: PackDraft): List<PackFilesTransaction.Change> {
		val old = original.storedSounds()
		val new = draft.storedSounds()
		fun checkUnchanged(path: String) {
			if (stamp(File(root, path)) != files.sounds[path]) throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
		}
		val deleted = (old.keys - new.keys).map { path ->
			checkUnchanged(path)
			PackFilesTransaction.Change.delete(path)
		}
		val written = new.filter { (path, sound) -> old[path]?.content !== sound.content }.map { (path, sound) ->
			if (path in old) checkUnchanged(path)
			else {
				val folder = path.substringBeforeLast('/')
				val name = PackFileNames.folded(path.substringAfterLast('/'))
				val there = File(root, folder).list().orEmpty().filter { PackFileNames.folded(it) == name }
				if (there.any { "$folder/$it" !in old }) throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
			}
			PackFilesTransaction.Change.copyOf(path, sound.file)
		}
		return deleted + written
	}

	/** Reads the pack as the play screen would and compares it with what the draft says. [lengths] are those of its sounds, by place. */
	private fun verify(draft: PackDraft, lengths: Map<String, Long>) {
		val pack = UniPackFolder(root).loadForPreview()
		val grid = draft.grid
		check(!pack.criticalError) { "The saved pack cannot be opened" }
		check(PackGrid(pack.chain, pack.buttonX, pack.buttonY) == grid) { "The saved grid differs" }
		check(pack.squareButton == draft.info.squareButton) { "The saved pad shape differs" }
		check(pack.title == draft.info[InfoField.TITLE] && pack.producerName == draft.info[InfoField.PRODUCER]) { "The saved info differs" }
		for ((path, length) in lengths) check(File(root, path).let { it.isFile && it.length() == length }) { "The saved sound $path differs" }
		for (path in original.storedSounds().keys - lengths.keys) {
			check(File(root, path).let { it.parentFile?.list()?.contains(it.name) != true }) { "The removed sound $path is still there" }
		}
		val reading = DraftReading(draft)
		for (c in 0 until grid.chains) for (x in 0 until grid.rows) for (y in 0 until grid.columns) {
			val saved = pack.soundTable!![c][x][y].orEmpty()
			val wanted = reading.soundsOf(PadPlace(c, x, y)).filter { it.sound != null }
			check(saved.size == wanted.size && saved.zip(wanted).all { (sound, draft) -> same(sound, draft) }) {
				"The saved sounds of ${c + 1} ${x + 1} ${y + 1} differ"
			}
		}
		check(pack.autoPlayTable?.elements.orEmpty().map(::describe) == reading.autoPlay?.elements.orEmpty().map(::describe)) { "The saved auto play differs" }
	}

	private fun same(saved: Sound, wanted: DraftSound): Boolean =
		saved.file == File(root, wanted.sound!!.path) && saved.loop == wanted.mapped.loop && saved.wormhole == wanted.mapped.wormhole

	companion object {
		private const val AUTO_PLAY = "autoPlay"

		/** Whether writing failed because the storage is full. */
		fun outOfSpace(e: Throwable): Boolean =
			generateSequence(e) { it.cause }.any { cause -> cause.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } }

		/** Throws when the pack cannot be opened at all. [aside] is where sounds are kept that a save removes. */
		fun open(root: File, aside: File? = null): PackEditSession = open(root, aside, emptyMap())

		private fun open(root: File, aside: File?, known: Map<String, SoundContent>): PackEditSession {
			val pack = UniPackFolder(root).load() as UniPackFolder
			if (pack.criticalError) throw IOException("The pack cannot be opened")
			fun read(file: File) = Opened(file, file.readBytes())
			val sounds = PackSounds.read(root, pack.soundFolders, known)
			val hasPrevious = AutoPlayFileReplacer().hasBackup(autoPlayPlace(root, pack.autoPlayFile))
			val files = Files(
				info = read(pack.infoFile!!),
				keySound = read(pack.keySoundFile!!),
				autoPlay = pack.autoPlayFile?.let(::read),
				sounds = sounds.all.associate { it.path to stamp(File(root, it.path)) },
			)
			val info = InfoDocument(PackText.read(files.info.bytes))
			val grid = info.grid
			check(grid == PackGrid(pack.chain, pack.buttonX, pack.buttonY)) { "The pack's size is read differently" }
			val original = PackDraft(
				info = info,
				keySound = KeySoundDocument(PackText.read(files.keySound.bytes), grid),
				autoPlay = files.autoPlay?.let { AutoPlayDocument(PackText.read(it.bytes), grid) },
				sounds = sounds,
			)
			return PackEditSession(root, original, files, aside, hasPrevious, pack.keyLedDir?.let(::lightPads).orEmpty())
		}

		/** The auto play file, or where one would be: the earlier version is kept beside it also once it was deleted. */
		private fun autoPlayPlace(root: File, file: File?): File = file ?: File(root, AUTO_PLAY)

		private fun stamp(file: File): Pair<Long, Long> = file.length() to file.lastModified()

		private fun lightPads(folder: File): List<PadPlace> = PackFileNames.children(folder).filter { it.file.isFile }.mapNotNull { (name) ->
			val tokens = name.trim().splitTokens().take(3).mapNotNull(::packIntOrNull)
			if (tokens.size == 3) PadPlace(tokens[0] - 1, tokens[1] - 1, tokens[2] - 1) else null
		}

		private fun describe(element: AutoPlay.Element): List<Any> = when (element) {
			is AutoPlay.Element.On -> listOf("on", element.x, element.y, element.currChain, element.num)
			is AutoPlay.Element.Off -> listOf("off", element.x, element.y, element.currChain)
			is AutoPlay.Element.Chain -> listOf("chain", element.c, element.scheduled)
			is AutoPlay.Element.Delay -> listOf("wait", element.delay)
		}
	}
}
