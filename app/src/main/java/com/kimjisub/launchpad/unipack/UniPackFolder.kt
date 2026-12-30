package com.kimjisub.launchpad.unipack

import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.packWebsiteAddress
import com.kimjisub.launchpad.manager.LaunchpadColor.ARGB
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.unipack.edit.PackFilesTransaction
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import com.kimjisub.launchpad.unipack.struct.Sound
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.io.StringReader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.text.Normalizer

/**
 * A reader that honours a BOM: UTF-16 (FE FF / FF FE) as iOS does, UTF-8 with the BOM skipped,
 * otherwise UTF-8 or, for text that is not valid UTF-8, CP949 ([LegacyText]). A UTF-16 info used to
 * decode to garbage and reject the pack here while it played on iOS.
 */
private fun bomAwareReader(input: InputStream): Reader {
	val buffered = BufferedInputStream(input)
	buffered.mark(3)
	val b = ByteArray(3)
	val n = buffered.read(b)
	val charset: Charset
	val skip: Int
	when {
		n >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> { charset = StandardCharsets.UTF_16BE; skip = 2 }
		n >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> { charset = StandardCharsets.UTF_16LE; skip = 2 }
		n >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> { charset = StandardCharsets.UTF_8; skip = 3 }
		else -> {
			buffered.reset()
			return StringReader(LegacyText.decode(buffered.use { it.readBytes() }))
		}
	}
	buffered.reset()
	var toSkip = skip.toLong()
	while (toSkip > 0) toSkip -= buffered.skip(toSkip)
	return InputStreamReader(buffered, charset)
}

/**
 * keyLed files in the order their LEDs queue on a pad: by name in NFC, lower-cased, compared by UTF-16
 * code units. A name stored decomposed (n + U+0303, or Hangul as separate jamo, as Android keeps it from
 * an archive or a download) queues where its composed spelling does, as on iOS and web. Files whose
 * keys are equal keep the listing order; sorting preserves each original name and stored file.
 */
internal fun inKeyLedOrder(files: List<PackFileNames.Entry>): List<PackFileNames.Entry> =
	files.sortedBy { Normalizer.normalize(it.name, Normalizer.Form.NFC).lowercase() }

class UniPackFolder(val rootFolder: File) : UniPack() {
	private companion object {
		val ROUND_TOKENS = setOf("*", "mc")
		val INFO_KEYS = setOf("title", "producerName", "buttonX", "buttonY", "chain")
		const val LOGO_TOKEN = "l"
		val AUTO_TOKENS = setOf("auto", "a")

		fun rgbColor(token: String): Int {
			if (token.length !in 1..6 || !token.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw NumberFormatException("Expected one to six ASCII hex digits")
			return token.toInt(16) + -0x1000000
		}

		/**
		 * `mc 1`..`mc 32` as a round LED index. Anything else is dropped without a warning, as the drivers
		 * dropped it before; index 32 would otherwise light the logo.
		 */
		fun roundLedIndex(token: String): Int? =
			zeroBased(token).takeIf { it in 0 until DriverRef.ROUND_BUTTON_COUNT }

		/**
		 * The colour tokens of a logo line, read as iOS reads them: `o l color`, `o l auto velocity`, and the
		 * forms with a placeholder where other lines have y, `o l _ color` and `o l _ color|auto velocity`.
		 */
		fun logoColorTokens(split: Array<String>): List<String> = when (split.size) {
			3 -> listOf(split[2])
			4 -> if (split[2] in AUTO_TOKENS) listOf(split[2], split[3]) else listOf(split[3])
			5 -> listOf(split[3], split[4])
			else -> emptyList()
		}
	}

	private var issueSource = PackIssue(PackFile.INFO)
	private val infoSources = mutableMapOf<String, PackIssue>()

	private fun report(message: String, reason: PackIssue.Reason = PackIssue.Reason.FORMAT) {
		addErr(message, issueSource.copy(reason = reason))
	}

	private fun reportInfo(message: String, key: String, reason: PackIssue.Reason = PackIssue.Reason.FORMAT) {
		addErr(message, infoSources[key]?.copy(reason = reason) ?: PackIssue(PackFile.INFO, line = key, reason = PackIssue.Reason.MISSING_VALUE))
	}

	internal var infoFile: File? = null
		private set
	private val soundsDirs = mutableListOf<File>()
	/** Every folder read as `sounds`; more than one only where names differ by case. */
	internal val soundFolders: List<File> get() = soundsDirs
	internal var keySoundFile: File? = null
		private set
	private val grid get() = PackGrid(chain, buttonX, buttonY)
	internal var keyLedDir: File? = null
		private set
	var autoPlayFile: File? = null
		private set
	override val id: String
		get() = rootFolder.name

	override val keyLedExist
		get() = keyLedDir != null
	override val autoPlayExist
		get() = autoPlayFile != null

	override fun lastModified(): Long {
		return FileManager.getInnerFileLastModified(rootFolder)
	}

	override fun loadInfo(): UniPack {
		if (!criticalError) {
			info()
		}

		return this
	}

	override fun loadDetail(): UniPack {
		return loadDetailWithProgress { _, _, _ -> }
	}

	override fun loadDetailWithProgress(onPhase: (String, Int, Int) -> Unit): UniPack {
		if (!criticalError) {
			if (!detailLoaded) {
				val totalPhases = 3
				onPhase("keySound", 0, totalPhases)
				keySound()
				onPhase("keyLed", 1, totalPhases)
				keyLed()
				onPhase("autoPlay", 2, totalPhases)
				autoPlay()
				detailLoaded = true
			}
		}

		return this
	}

	/**
	 * Counts the lights by their file names without reading the files. A light show can run to hundreds of
	 * thousands of lines, and on Android every regex match of a line holds native memory until the garbage
	 * collector gets to it: a few such packs chosen in a row on the pack list took over 3 GB.
	 */
	override fun loadCounts(): UniPack {
		if (!criticalError && !detailLoaded) {
			keySound()
			keyLed(countOnly = true)
		}
		return this
	}

	/**
	 * Reads what a preview needs, the sound table and auto play, without the lights. A pack read this
	 * way is the preview's own copy; the play screen reads its pack again in full.
	 */
	fun loadForPreview(): UniPackFolder {
		load()
		if (!criticalError) keySound()
		if (!criticalError) autoPlay()
		return this
	}

	override fun toString(): String {
		return "UniPackFolder(folderName=${rootFolder.name})"
	}

	override fun checkFile() {
		// A save of the pack editor the app was closed in the middle of; before anything here is read.
		PackFilesTransaction.recoverQuietly(rootFolder)
		folderModified = rootFolder.lastModified()
		soundsDirs.clear()
		PackFileNames.children(rootFolder).sortedByDescending { it.name }.sortedBy {
			// The conventional spelling wins when root control files differ only in case; an entry of
			// the wrong kind (a keyLED file beside a keyled folder) is no candidate at all.
			it.name in setOf("info", "keySound", "autoPlay", "keyLED")
		}.forEach { entry ->
			val it = entry.file
			when (entry.name.lowercase()) {
				"info" -> if (it.isFile) infoFile = it
				"sounds" -> if (it.isDirectory) soundsDirs.add(it)
				"keysound" -> if (it.isFile) keySoundFile = it
				"keyled" -> if (it.isDirectory) keyLedDir = it
				"autoplay" -> if (it.isFile) autoPlayFile = it
			}
		}

		if (infoFile == null) addErr("info doesn't exist", PackIssue(PackFile.INFO, reason = PackIssue.Reason.MISSING_FILE))
		if (keySoundFile == null) addErr("keySound doesn't exist", PackIssue(PackFile.KEY_SOUND, reason = PackIssue.Reason.MISSING_FILE))
		if (infoFile == null && keySoundFile == null) addErr("It does not seem to be UniPack.")

		if (infoFile == null || keySoundFile == null)
			criticalError = true
	}

	/** True when info or keySound is missing, so the folder is not a UniPack at all. */
	val coreFilesMissing: Boolean
		get() = infoFile == null || keySoundFile == null

	override fun delete(): Boolean {
		FileManager.deleteDirectory(rootFolder)
		return !rootFolder.exists()
	}

	override fun getPathString(): String {
		return rootFolder.path
	}

	private fun info() {
		clearIssues(PackFile.INFO)
		issueSource = PackIssue(PackFile.INFO)
		infoSources.clear()
		val file = infoFile ?: return
		val inputStream = try {
			FileInputStream(file)
		} catch (e: FileNotFoundException) {
			report("info : file was not found", PackIssue.Reason.MISSING_FILE)
			criticalError = true
			return
		}
		var buttonXValue: String? = null
		var buttonYValue: String? = null
		var chainValue: String? = null
		BufferedReader(bomAwareReader(inputStream)).use { reader ->
			var lineNumber = 0
			while (true) {
				val raw = reader.readLine() ?: break
				issueSource = issueSource.copy(lineNumber = ++lineNumber, line = raw)
				val s = raw.trimLine()
				// A line without "=" (often a wrapped title or description) is skipped without a
				// warning, as on iOS and the web (info.mdx).
				val separator = s.indexOf('=')
				if (separator < 0) continue
				val key = s.substring(0, separator).trim()
				if (key in INFO_KEYS) infoSources[key] = issueSource
				val value = s.substring(separator + 1).trim()
				when (key) {
					"title" -> title = value
					"producerName" -> producerName = value
					"buttonX" -> buttonXValue = value
					"buttonY" -> buttonYValue = value
					"chain" -> chainValue = value
					"squareButton" -> squareButton = value == "true"
					"website" -> website = value.takeIf { packWebsiteAddress(it) != null }
				}
			}
		}
		val gridX = gridSize("buttonX", buttonXValue)
		val gridY = gridSize("buttonY", buttonYValue)
		// Repeated keys use the last written value, including a last value that is not a number.
		val parsedChain = chainValue?.let(::packIntOrNull)
		chain = parsedChain ?: 0
		if (chainValue != null && parsedChain == null) reportInfo("info : chain is not a number", "chain")
		buttonX = gridX ?: 0
		buttonY = gridY ?: 0
		if (title.isEmpty()) reportInfo("info : title was missing", "title", PackIssue.Reason.MISSING_VALUE)
		if (producerName.isEmpty()) reportInfo("info : producerName was missing", "producerName", PackIssue.Reason.MISSING_VALUE)
		if (gridX == 0) reportInfo("info : buttonX was missing", "buttonX", PackIssue.Reason.MISSING_VALUE)
		if (gridY == 0) reportInfo("info : buttonY was missing", "buttonY", PackIssue.Reason.MISSING_VALUE)
		if (gridX == null || gridY == null) criticalError = true
		if (chainValue == null) reportInfo("info : chain was missing", "chain", PackIssue.Reason.MISSING_VALUE)
		if (chain !in 1..PackGrid.MAX_CHAINS) {
			reportInfo("info : chain out of range", "chain")
			criticalError = true
		}
		// Same bound as iOS: a negative value threw NegativeArraySizeException in the table
		// allocation and a huge one allocated chain * x * y cells.
		if (buttonX !in 0..PackGrid.MAX_SIDE || buttonY !in 0..PackGrid.MAX_SIDE) {
			reportInfo("info : buttonX/buttonY out of range", "buttonX")
			criticalError = true
		}
	}

	/**
	 * The last [value] given for [key]. An absent key or a value that is not an integer
	 * (`buttonX=abc`) refuses the pack (info.mdx) and gives null; it used to be read as 0 and opened
	 * a pack with no pads.
	 */
	private fun gridSize(key: String, value: String?): Int? {
		if (value == null) {
			reportInfo("info : $key was missing", key, PackIssue.Reason.MISSING_VALUE)
			return null
		}
		return packIntOrNull(value) ?: run {
			reportInfo("info : $key is not a number", key)
			null
		}
	}

	private fun keySound() {
		clearIssues(PackFile.KEY_SOUND)
		issueSource = PackIssue(PackFile.KEY_SOUND)
		val keySoundFile = keySoundFile ?: return
		val soundFiles = soundsDirs.takeIf { it.isNotEmpty() }?.let(::SoundFileIndex)
		val table = Array(chain) {
			Array(buttonX) {
				arrayOfNulls<ArrayDeque<Sound>>(buttonY)
			}
		}
		soundTable = table
		soundCount = 0
		val inputStream = try {
			FileInputStream(keySoundFile)
		} catch (e: FileNotFoundException) {
			report("keySound : file was not found", PackIssue.Reason.MISSING_FILE)
			criticalError = true
			return
		}
		BufferedReader(bomAwareReader(inputStream)).use { reader ->
			var lineNumber = 0
			while (true) {
				val raw = reader.readLine() ?: break
				issueSource = issueSource.copy(lineNumber = ++lineNumber, line = raw)
				val s = raw.trimLine()
				val line = when (val read = KeySoundLine.read(raw, grid)) {
					KeySoundLine.Skipped -> continue
					KeySoundLine.BadFormat -> {
						report("keySound : [$s] format is incorrect")
						continue
					}
					is KeySoundLine.Mapped -> read
				}
				if (line.wormholeMoved) report("keySound : [$s] wormhole is incorrect")
				if (line.place != null) {
					report("keySound : [$s] ${line.place} is incorrect")
					continue
				}
				try {
					if (soundFiles == null) {
						report("keySound : [$s] sounds directory not found", PackIssue.Reason.MISSING_SOUND)
						continue
					}
					val soundFile = soundFiles.find(line.name)
					if (soundFile == null) {
						report("keySound : [$s] sound was not found", PackIssue.Reason.MISSING_SOUND)
						continue
					}
					val sound = Sound(soundFile, line.loop, line.wormhole, originalName = soundFiles.originalName(soundFile))
					val row = table[line.chain][line.x]
					val sounds = row[line.y] ?: ArrayDeque<Sound>().also { row[line.y] = it }
					sound.num = sounds.size
					sounds.addLast(sound)
					soundCount++
				} catch (e: Exception) {
					Log.err("keySound parse error: [$s]", e)
					report("keySound : [$s] sound was not found", PackIssue.Reason.MISSING_SOUND)
				}
			}
		}
	}

	private fun keyLed(countOnly: Boolean = false) {
		clearIssues(PackFile.KEY_LED)
		issueSource = PackIssue(PackFile.KEY_LED)
		val keyLedDir = keyLedDir ?: return
		val table = Array(chain) {
			Array(buttonX) {
				arrayOfNulls<ArrayDeque<LedAnimation>?>(buttonY)
			}
		}
		ledAnimationTable = table
		ledTableCount = 0
		run {
			val fileList = inKeyLedOrder(PackFileNames.children(keyLedDir))
			for ((originalName, file) in fileList) {
				if (file.isFile) {
					val fileName: String = originalName.trim()
					issueSource = PackIssue(PackFile.KEY_LED, fileName = originalName, line = originalName)
					val split1 = fileName.trim().splitTokens().toTypedArray()
					var c: Int
					var x: Int
					var y: Int
					var loop = 1
					try {
						if (split1.size <= 2) continue
						c = zeroBased(split1[0])
						x = zeroBased(split1[1])
						y = zeroBased(split1[2])
						if (split1.size >= 4) loop = packInt(split1[3])
						if (c < 0 || c >= chain) {
							report("keyLed : [$fileName] chain is incorrect")
							continue
						} else if (x < 0 || x >= buttonX) {
							report("keyLed : [$fileName] x is incorrect")
							continue
						} else if (y < 0 || y >= buttonY) {
							report("keyLed : [$fileName] y is incorrect")
							continue
						} else if (loop < 0) {
							report("keyLed : [$fileName] loop is incorrect")
							continue
						}
					} catch (e: NumberFormatException) {
						report("keyLed : [$fileName] format is incorrect")
						continue
					} catch (e: IndexOutOfBoundsException) {
						report("keyLed : [$fileName] format is incorrect")
						continue
					}
					if (countOnly) {
						if (file.canRead()) ledTableCount++
						continue
					}
					val ledList = ArrayList<LedAnimation.LedEvent>()
					val inputStream = try {
						FileInputStream(file)
					} catch (e: FileNotFoundException) {
						report("keyLed : [$fileName] file was not found", PackIssue.Reason.MISSING_FILE)
						continue
					}
					BufferedReader(bomAwareReader(inputStream)).use { reader ->
						var lineNumber = 0
						loop@ while (true) {
							val raw = reader.readLine() ?: break
							issueSource = issueSource.copy(lineNumber = ++lineNumber, line = raw)
							val s = raw.trimLine()
							if (s.isEmpty()) continue@loop
							val split2 = s.trim().splitTokens().toTypedArray()
							var option: String
							var ledX = -1L
							var ledY = -1L
							var ledColor = -1
							var ledVelocity = 4
							var ledDelay = -1
							try {
								option = split2[0]
								when (option) {
									"on", "o" -> {
										val xToken = split2[1]
										val colorTokens: List<String>
										if (xToken in ROUND_TOKENS) {
											// Round/chain LED: o * {y} ... or o mc {y} ...
											if (split2.size !in 4..5) {
												report("keyLed : [$fileName].[$s] format is incorrect")
												continue@loop
											}
											ledX = -1
											ledY = (roundLedIndex(split2[2]) ?: continue@loop).toLong()
											colorTokens = split2.drop(3)
										} else if (xToken == LOGO_TOKEN) {
											ledX = -1
											ledY = DriverRef.LOGO_FUNCTION_KEY.toLong()
											colorTokens = logoColorTokens(split2)
										} else {
											ledX = storedZeroBased(xToken)
											ledY = storedZeroBased(split2[2])
											colorTokens = split2.drop(3)
										}
										when (colorTokens.size) {
											1 -> ledColor = rgbColor(colorTokens[0])
											2 -> {
												ledVelocity = packInt(colorTokens[1])
												ledColor = if (colorTokens[0] in AUTO_TOKENS) ARGB[ledVelocity].toInt()
												else rgbColor(colorTokens[0])
											}
											else -> {
												report("keyLed : [$fileName].[$s] format is incorrect")
												continue@loop
											}
										}
									}

									"off", "f" -> {
										val xToken = split2[1]
										if (xToken in ROUND_TOKENS) {
											ledX = -1
											ledY = (roundLedIndex(split2[2]) ?: continue@loop).toLong()
										} else if (xToken == LOGO_TOKEN) {
											ledX = -1
											ledY = DriverRef.LOGO_FUNCTION_KEY.toLong()
										} else {
											ledX = storedZeroBased(xToken)
											ledY = storedZeroBased(split2[2])
										}
									}

									"delay", "d" -> ledDelay = packInt(split2[1])
									"chain", "c" -> {
										val chainValue = storedZeroBased(split2[1])
										ledList.add(LedAnimation.LedEvent.Chain(chainValue))
										continue@loop
									}
									else -> {
										report("keyLed : [$fileName].[$s] format is incorrect")
										continue@loop
									}
								}
							} catch (e: NumberFormatException) {
								report("keyLed : [$fileName].[$s] format is incorrect")
								continue
							} catch (e: IndexOutOfBoundsException) {
								report("keyLed : [$fileName].[$s] format is incorrect")
								continue
							}
							when (option) {
								"on", "o" -> ledList.add(
									LedAnimation.LedEvent.On(
										ledX,
										ledY,
										ledColor,
										ledVelocity
									)
								)

								"off", "f" -> ledList.add(LedAnimation.LedEvent.Off(ledX, ledY))
								"delay", "d" -> ledList.add(LedAnimation.LedEvent.Delay(ledDelay))
							}
						}
					}
					if (table[c][x][y] == null)
						table[c][x][y] = ArrayDeque()
					table[c][x][y]?.addLast(
						LedAnimation(
							ledList,
							loop,
							table[c][x][y]?.size ?: 0
						)
					)
					ledTableCount++
				} else if (!file.isDirectory) {
					addErr("keyLed : ${file.name} is not file", PackIssue(PackFile.KEY_LED, fileName = originalName, line = originalName, reason = PackIssue.Reason.MISSING_FILE))
				}
			}
		}
	}

	fun reloadAutoPlay() {
		autoPlay()
	}

	private fun autoPlay() {
		clearIssues(PackFile.AUTO_PLAY)
		val autoPlayFile = autoPlayFile ?: return
		val autoPlay = AutoPlay(ArrayList())
		// Published only when reading stops, even partway through: reloadAutoPlay runs off the main
		// thread, and an autoplay runner started meanwhile must not iterate a list still being filled.
		try {
			readAutoPlay(autoPlayFile, autoPlay)
		} finally {
			autoPlayTable = autoPlay
		}
	}

	private fun readAutoPlay(autoPlayFile: File, autoPlay: AutoPlay) {
		issueSource = PackIssue(PackFile.AUTO_PLAY)
		val timeline = AutoPlayTimeline(autoPlay.elements, grid) { c, x, y, turn ->
			soundGet(c, x, y, turn)?.wormhole ?: Sound.NO_WORMHOLE
		}
		val inputStream = try {
			FileInputStream(autoPlayFile)
		} catch (e: FileNotFoundException) {
			report("autoPlay : file was not found", PackIssue.Reason.MISSING_FILE)
			return
		}
		BufferedReader(bomAwareReader(inputStream)).use { reader ->
			var lineNumber = 0
			while (true) {
				val raw = reader.readLine() ?: break
				issueSource = issueSource.copy(lineNumber = ++lineNumber, line = raw)
				val line = AutoPlayLine.read(raw, grid)
				if (line is AutoPlayLine.Bad) report("autoPlay : [${raw.trimLine()}] ${line.what} is incorrect")
				else timeline.add(line)
			}
		}
		timeline.finish()
	}

	override fun getByteSize(): Long {
		return getFolderSize(rootFolder)
	}

	private fun getFolderSize(file: File): Long {
		var totalMemory: Long = 0
		if (file.isFile) {
			return file.length()
		} else if (file.isDirectory) {
			val childFileList: Array<out File> = file.listFiles() ?: return 0
			for (childFile in childFileList) totalMemory += getFolderSize(childFile)
			return totalMemory
		} else return 0
	}

}
