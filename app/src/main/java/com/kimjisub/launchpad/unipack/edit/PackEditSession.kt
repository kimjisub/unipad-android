package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.tool.AutoPlayFileReplacer
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.SoundFileIndex
import com.kimjisub.launchpad.unipack.UniPackFolder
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
	val grid: PackGrid,
	val original: PackDraft,
	val sounds: PackSounds,
	private val files: Files,
	/** Whether an earlier auto play is kept beside the current one. */
	val hasPreviousAutoPlay: Boolean,
	private val lights: LightFolder,
) {
	private class Opened(val file: File, val bytes: ByteArray)
	private class Files(val info: Opened, val keySound: Opened, val autoPlay: Opened?, val soundFolder: String)

	fun changed(draft: PackDraft): Boolean = infoChanged(draft) || keySoundChanged(draft) || autoPlayChanged(draft) || lights.changed(draft.lights)

	private fun infoChanged(draft: PackDraft) = !draft.info.text.sameContent(original.info.text)
	private fun keySoundChanged(draft: PackDraft) = !draft.keySound.text.sameContent(original.keySound.text)
	private fun autoPlayChanged(draft: PackDraft): Boolean {
		val new = draft.autoPlay ?: return false
		return original.autoPlay?.text?.sameContent(new.text) != true
	}

	/** The earlier auto play, to go back to in the draft; saving then keeps the current one as the earlier. */
	fun previousAutoPlay(): AutoPlayDocument? =
		files.autoPlay?.let { AutoPlayFileReplacer().readBackup(it.file) }?.let { AutoPlayDocument(PackText.read(it), grid) }

	/**
	 * Writes the files [draft] changes, all or none, and returns the pack opened again. Added sounds are
	 * copied in only when a pad uses them, and no sound file is ever removed.
	 */
	fun save(draft: PackDraft, transaction: PackFilesTransaction = PackFilesTransaction()): PackEditSession {
		if (!changed(draft)) return this
		try {
			PackFilesTransaction.recover(root)
			files.autoPlay?.let { AutoPlayFileReplacer().recover(it.file) }
			val plan = lights.plan(draft.lights)
			val changes = changes(draft) + plan?.changes().orEmpty()
			if (!root.canWrite()) throw PackSaveException(PackSaveException.Reason.READ_ONLY)
			// Space runs out, if it does, while the copies are made and before any file of the pack changes.
			transaction.run(root, changes) {
				verify(draft)
				plan?.verify()
			}
			return open(root, plan?.saved() ?: lights)
		} catch (e: PackSaveException) {
			throw e
		} catch (e: Exception) {
			throw PackSaveException(if (outOfSpace(e)) PackSaveException.Reason.NO_SPACE else PackSaveException.Reason.FAILED, e)
		}
	}

	private fun changes(draft: PackDraft): List<PackFilesTransaction.Change> = buildList {
		fun replace(opened: Opened, text: PackText) {
			if (!opened.file.isFile || !opened.file.readBytes().contentEquals(opened.bytes)) {
				throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
			}
			add(PackFilesTransaction.Change.of(opened.file.name, text.bytes()))
		}
		if (infoChanged(draft)) replace(files.info, draft.info.text)
		if (keySoundChanged(draft)) {
			replace(files.keySound, draft.keySound.text)
			val used = draft.keySound.all.mapTo(HashSet()) { it.name }
			val index = SoundFileIndex(UniPackFolder(root).load().let { (it as UniPackFolder).soundFolders })
			for ((name, source) in draft.newSounds) {
				if (name in used && index.find(name) == null) add(PackFilesTransaction.Change.copyOf("${files.soundFolder}/$name", source))
			}
		}
		val autoPlay = draft.autoPlay
		if (autoPlay != null && autoPlayChanged(draft)) {
			val old = files.autoPlay
			if (old == null) {
				if (File(root, AUTO_PLAY).exists()) throw PackSaveException(PackSaveException.Reason.CHANGED_OUTSIDE)
				add(PackFilesTransaction.Change.of(AUTO_PLAY, autoPlay.text.bytes()))
			} else {
				replace(old, autoPlay.text)
				// The one earlier auto play, under the name the play screen's restore looks for.
				add(PackFilesTransaction.Change.of(AutoPlayFileReplacer.backupName(old.file), old.bytes))
			}
		}
	}

	/** Reads the pack as the play screen would and compares it with what the draft says. */
	private fun verify(draft: PackDraft) {
		val pack = UniPackFolder(root).loadForPreview()
		check(!pack.criticalError) { "The saved pack cannot be opened" }
		check(PackGrid(pack.chain, pack.buttonX, pack.buttonY) == grid) { "The saved grid differs" }
		check(pack.title == draft.info[InfoField.TITLE] && pack.producerName == draft.info[InfoField.PRODUCER]) { "The saved info differs" }
		val reading = DraftReading(draft, sounds, grid)
		for (c in 0 until grid.chains) for (x in 0 until grid.rows) for (y in 0 until grid.columns) {
			val saved = pack.soundTable!![c][x][y].orEmpty()
			val wanted = reading.soundsOf(PadPlace(c, x, y)).filter { it.file != null }
			check(saved.size == wanted.size && saved.zip(wanted).all { (sound, draft) -> same(sound, draft) }) {
				"The saved sounds of ${c + 1} ${x + 1} ${y + 1} differ"
			}
		}
		check(pack.autoPlayTable?.elements.orEmpty().map(::describe) == reading.autoPlay?.elements.orEmpty().map(::describe)) { "The saved auto play differs" }
	}

	private fun same(saved: Sound, wanted: DraftSound): Boolean {
		val file = wanted.file!!
		// An added sound was copied in under the name keySound gives it.
		val sameFile = saved.file == file || (saved.file.name == wanted.mapped.name && saved.file.length() == file.length())
		return sameFile && saved.loop == wanted.mapped.loop && saved.wormhole == wanted.mapped.wormhole
	}

	companion object {
		private const val AUTO_PLAY = "autoPlay"

		/** Whether writing failed because the storage is full. */
		fun outOfSpace(e: Throwable): Boolean =
			generateSequence(e) { it.cause }.any { cause -> cause.message.orEmpty().let { "ENOSPC" in it || "No space left" in it } }

		/** Throws when the pack cannot be opened at all. */
		fun open(root: File): PackEditSession = open(root, null)

		/** [saved] are the lights just written, which later drafts still refer to. */
		private fun open(root: File, saved: LightFolder?): PackEditSession {
			val pack = UniPackFolder(root).load() as UniPackFolder
			if (pack.criticalError) throw IOException("The pack cannot be opened")
			val replacer = AutoPlayFileReplacer()
			val hasPrevious = pack.autoPlayFile?.let {
				replacer.recover(it)
				replacer.hasBackup(it)
			} ?: false
			fun read(file: File) = Opened(file, file.readBytes())
			val files = Files(
				info = read(pack.infoFile!!),
				keySound = read(pack.keySoundFile!!),
				autoPlay = pack.autoPlayFile?.let(::read),
				soundFolder = pack.soundFolders.firstOrNull()?.name ?: "sounds",
			)
			val grid = PackGrid(pack.chain, pack.buttonX, pack.buttonY)
			val lights = saved ?: LightFolder.open(root, pack.keyLedDir)
			val original = PackDraft(
				info = InfoDocument(PackText.read(files.info.bytes)),
				keySound = KeySoundDocument(PackText.read(files.keySound.bytes), grid),
				autoPlay = files.autoPlay?.let { AutoPlayDocument(PackText.read(it.bytes), grid) },
				lights = lights.original,
			)
			return PackEditSession(root, grid, original, PackSounds(SoundFileIndex(pack.soundFolders), pack.soundFolders), files, hasPrevious, lights)
		}

		private fun describe(element: AutoPlay.Element): List<Any> = when (element) {
			is AutoPlay.Element.On -> listOf("on", element.x, element.y, element.currChain, element.num)
			is AutoPlay.Element.Off -> listOf("off", element.x, element.y, element.currChain)
			is AutoPlay.Element.Chain -> listOf("chain", element.c, element.scheduled)
			is AutoPlay.Element.Delay -> listOf("wait", element.delay)
		}
	}
}
