@file:Suppress("EmptyMethod") // internal set generates empty setter bytecode - idiomatic Kotlin

package com.kimjisub.launchpad.unipack

import android.content.Context
import com.kimjisub.launchpad.R.string
import com.kimjisub.launchpad.manager.FileManager.byteToMB
import com.kimjisub.launchpad.tool.Log.err
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import com.kimjisub.launchpad.unipack.struct.Sound


abstract class UniPack {
	private val errors = mutableListOf<String>()
	private val recordedIssues = mutableListOf<PackIssue>()
	val issues: List<PackIssue> get() = synchronized(errors) { recordedIssues.toList() }
	/** Multiple diagnostics can refer to one input line; the menu counts that line only once. */
	val issueLineCount: Int get() = issues.distinctBy { Triple(it.file, it.fileName, it.lineNumber ?: it.line) }.size
	val errorDetail: String?
		get() = synchronized(errors) { if (errors.isEmpty()) null else errors.joinToString("\n") }
	var criticalError = false
		internal set

	abstract val id: String


	var title: String = ""
		internal set

	/** The name shown for the pack: its folder name when the info file gives no title. */
	val displayTitle: String
		get() = title.ifBlank { id }

	var producerName: String = ""
		internal set
	var buttonX = 0
		internal set
	var buttonY = 0
		internal set
	var chain = 0
		internal set
	var squareButton = true
		internal set
	var website: String? = null
		internal set

	var soundCount = 0
		internal set
	var ledTableCount = 0
		internal set

	var soundTable: Array<Array<Array<ArrayDeque<Sound>?>>>? = null
		internal set
	var ledAnimationTable: Array<Array<Array<ArrayDeque<LedAnimation>?>>>? = null
		internal set
	var autoPlayTable: AutoPlay? = null
		internal set

	open val keyLedExist: Boolean = false
	open val autoPlayExist: Boolean = false


	abstract fun lastModified(): Long

	/** The pack folder's own time when it was read; a pack replaced under the same name gets a new one. */
	var folderModified: Long = 0
		internal set

	var detailLoaded: Boolean = false
		internal set
	abstract fun loadInfo(): UniPack
	abstract fun loadDetail(): UniPack

	/**
	 * Load detail with progress callback.
	 * @param onPhase called with (phaseName, phaseIndex, totalPhases) before each phase starts.
	 */
	open fun loadDetailWithProgress(onPhase: (String, Int, Int) -> Unit): UniPack {
		return loadDetail()
	}

	/**
	 * Reads only [soundCount] and [ledTableCount], for a pack that is only shown. The tables it may leave
	 * behind are incomplete, so call [releaseDetail] after it.
	 */
	open fun loadCounts(): UniPack = loadDetail()

	/**
	 * Drops the sound, LED and autoplay tables [loadDetail] read, keeping [soundCount] and
	 * [ledTableCount]. For a pack that is only shown: a large pack's tables run to megabytes.
	 */
	fun releaseDetail() {
		soundTable = null
		ledAnimationTable = null
		autoPlayTable = null
		detailLoaded = false
	}

	// Validates the file structure to detect a valid unipack.
	abstract fun checkFile()


	// Returns true only when the pack's files are gone.
	abstract fun delete(): Boolean

	abstract fun getPathString(): String

	var loaded: Boolean = false
		private set
	fun load(): UniPack {
		if (!loaded)
			checkFile()
		loadInfo()
		loaded = true

		return this
	}

	// Circular Queue
	// Each cell is locked while used: the play screen rotates it on every press while an
	// autoPlay read-back may index it from a background thread.

	fun soundGet(c: Int, x: Int, y: Int): Sound? {
		return try {
			val sounds = soundTable?.get(c)?.get(x)?.get(y) ?: return null
			synchronized(sounds) { sounds[0] }
		} catch (e: IndexOutOfBoundsException) {
			err("soundGet ($c, $x, $y)")
			null
		}
	}

	/** The sound press [num] plays, by its own place in the pad's list: presses rotate the queue. */
	fun soundGet(c: Int, x: Int, y: Int, num: Int): Sound? {
		return try {
			val sounds = soundTable?.get(c)?.get(x)?.get(y) ?: return null
			synchronized(sounds) {
				if (sounds.isEmpty()) return null
				val targetNum = num % sounds.size
				sounds.firstOrNull { it.num == targetNum }
			}
		} catch (e: IndexOutOfBoundsException) {
			err("soundGet ($c, $x, $y)")
			null
		}
	}

	fun soundPush(c: Int, x: Int, y: Int) {
		try {
			val sounds = soundTable?.get(c)?.get(x)?.get(y) ?: return
			synchronized(sounds) {
				val item = sounds.removeFirst()
				sounds.addLast(item)
			}
		} catch (e: IndexOutOfBoundsException) {
			err("soundPush ($c, $x, $y)")
		}
	}

	fun soundPush(c: Int, x: Int, y: Int, num: Int) {
		try {
			val sounds = soundTable?.get(c)?.get(x)?.get(y) ?: return
			synchronized(sounds) {
				if (sounds.isEmpty()) return
				val targetNum = num % sounds.size
				// Bounded like iOS/web: a queue without the target num used to spin forever.
				if (sounds[0].num != targetNum)
					repeat(sounds.size) {
						val item = sounds.removeFirst()
						sounds.addLast(item)
						if (sounds[0].num == targetNum)
							return
					}
			}
		} catch (e: IndexOutOfBoundsException) {
			err("soundPush ($c, $x, $y, $num)")
		} catch (e: ArithmeticException) {
			err("ArithmeticException : soundPush ($c, $x, $y, $num)")
		}
	}


	fun ledGet(c: Int, x: Int, y: Int): LedAnimation? {
		return try {
			val leds = ledAnimationTable?.get(c)?.get(x)?.get(y) ?: return null
			leds[0]
		} catch (e: IndexOutOfBoundsException) {
			err("ledGet ($c, $x, $y)")
			null
		}
	}

	fun ledPush(c: Int, x: Int, y: Int) {
		try {
			val leds = ledAnimationTable?.get(c)?.get(x)?.get(y) ?: return
			val item = leds.removeFirst()
			leds.addLast(item)
		} catch (e: IndexOutOfBoundsException) {
			err("ledPush ($c, $x, $y)")
		}
	}

	fun ledPush(c: Int, x: Int, y: Int, num: Int) {
		try {
			val leds = ledAnimationTable?.get(c)?.get(x)?.get(y) ?: return
			if (leds.isEmpty()) return  // Crashlytics 313e518c: divide by zero on an empty cell
			val targetNum = num % leds.size
			if (leds[0].num != targetNum)
				repeat(leds.size) {
					val item = leds.removeFirst()
					leds.addLast(item)
					if (leds[0].num == targetNum) return
				}
		} catch (e: IndexOutOfBoundsException) {
			err("ledPush ($c, $x, $y, $num)")
		}
	}

	// etc


	fun addErr(content: String, issue: PackIssue? = null) {
		synchronized(errors) {
			errors.add(content)
			if (issue != null) recordedIssues.add(issue)
		}
	}

	/** Refresh the displayed input for a reread, while retaining every original diagnostic. */
	protected fun clearIssues(file: PackFile) {
		synchronized(errors) { recordedIssues.removeAll { it.file == file } }
	}

	fun infoToString(context: Context): String {
		val res = context.resources
		return "${res.getString(string.title)} : $title\n" +
				"${res.getString(string.producerName)} : $producerName\n" +
				"${res.getString(string.padSize)} : $buttonX x $buttonY\n" +
				"${res.getString(string.numChain)} : $chain\n" +
				"${res.getString(string.fileSize)} : ${byteToMB(getByteSize())} MB"
	}

	abstract fun getByteSize(): Long

	override fun equals(other: Any?): Boolean {
		if (other !is UniPack)
			return false
		return id == other.id
	}

	override fun hashCode(): Int = id.hashCode()

	override fun toString(): String {
		return "UniPack(id=$id)"
	}
}