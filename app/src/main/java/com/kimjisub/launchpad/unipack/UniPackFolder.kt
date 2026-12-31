package com.kimjisub.launchpad.unipack

import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PackFileNames
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.packWebsiteAddress
import com.kimjisub.launchpad.manager.LaunchpadColor.ARGB
import com.kimjisub.launchpad.midi.driver.DriverRef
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
 * Tokeniser shared by the text tables. `\s` in Java regex is ASCII-only, so a line separated by a
 * no-break space (U+00A0) or an ideographic space (U+3000, Korean IME) was one token and dropped,
 * while iOS and web split it. The class lists the Unicode space separators explicitly.
 */
private val TOKEN_SPLIT = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000]+")

/** trim() plus the UTF-8 BOM, which Windows Notepad puts before the first key. */
private fun String.trimLine(): String = trim { it.isWhitespace() || it == '\uFEFF' }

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
		const val MAX_GRID_SIZE = 64
		val ROUND_TOKENS = setOf("*", "mc")
		val INFO_KEYS = setOf("title", "producerName", "buttonX", "buttonY", "chain")
		const val LOGO_TOKEN = "l"
		const val WORMHOLE_DELAY_MS = 100L
		val AUTO_TOKENS = setOf("auto", "a")
		val INTEGER_TOKEN = Regex("[+-]?[0-9]+")
		val RGB_TOKEN = Regex("[0-9a-fA-F]{1,6}")

		fun packInt(token: String): Int {
			if (!INTEGER_TOKEN.matches(token)) throw NumberFormatException("Expected ASCII decimal digits")
			return token.toInt()
		}

		fun packIntOrNull(token: String): Int? = try {
			packInt(token)
		} catch (_: NumberFormatException) {
			null
		}

		fun rgbColor(token: String): Int {
			if (!RGB_TOKEN.matches(token)) throw NumberFormatException("Expected one to six ASCII hex digits")
			return token.toInt(16) + -0x1000000
		}

		/** Input tokens are 32-bit; their 0-based stored value may be one smaller. */
		fun storedZeroBased(token: String): Long = packInt(token).toLong() - 1L

		/** An index used only for validation before a bounded table access. */
		fun zeroBased(token: String): Int = storedZeroBased(token)
			.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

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

	private var infoFile: File? = null
	private val soundsDirs = mutableListOf<File>()
	private var keySoundFile: File? = null
	private var keyLedDir: File? = null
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
		if (chain !in 1..24) {
			reportInfo("info : chain out of range", "chain")
			criticalError = true
		}
		// Same bound as iOS: a negative value threw NegativeArraySizeException in the table
		// allocation and a huge one allocated chain * x * y cells.
		if (buttonX !in 0..MAX_GRID_SIZE || buttonY !in 0..MAX_GRID_SIZE) {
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
				if (s.isEmpty()) continue
				val split = s.trim().split(TOKEN_SPLIT).toTypedArray()
				var c: Int
				var x: Int
				var y: Int
				var soundURL: String
				var loop = 0L
				var wormhole = Sound.NO_WORMHOLE
				try {
					if (split.size <= 2) continue
					c = zeroBased(split[0])
					x = zeroBased(split[1])
					y = zeroBased(split[2])
					soundURL = split[3]
					if (split.size >= 5) loop = storedZeroBased(split[4])
					if (split.size >= 6) {
						loop = storedZeroBased(split[4])
						wormhole = zeroBased(split[5])
					}
				} catch (e: NumberFormatException) {
					report("keySound : [$s] format is incorrect")
					continue
				} catch (e: IndexOutOfBoundsException) {
					report("keySound : [$s] format is incorrect")
					continue
				}
				// A chain the pack lacks moves to the nearest chain it has, as on iOS and the web. Kept raw,
				// it became autoPlay's current chain and practice mode lit a button past the round button table.
				if (wormhole != Sound.NO_WORMHOLE && wormhole !in 0 until chain) {
					report("keySound : [$s] wormhole is incorrect")
					wormhole = wormhole.coerceIn(0, chain - 1)
				}
				if (c < 0 || c >= chain)
					report("keySound : [$s] chain is incorrect")
				else if (x < 0 || x >= buttonX)
					report("keySound : [$s] x is incorrect")
				else if (y < 0 || y >= buttonY) report(
					"keySound : [$s] y is incorrect"
				) else {
					try {
						if (soundFiles == null) {
							report("keySound : [$s] sounds directory not found", PackIssue.Reason.MISSING_SOUND)
							continue
						}
						val soundFile = soundFiles.find(soundURL)
						if (soundFile == null) {
							report("keySound : [$s] sound was not found", PackIssue.Reason.MISSING_SOUND)
							continue
						}
						val sound = Sound(soundFile, loop, wormhole, originalName = soundFiles.originalName(soundFile))
						if (table[c][x][y] == null)
							table[c][x][y] = ArrayDeque()
						sound.num = table[c][x][y]?.size ?: 0
						table[c][x][y]?.addLast(sound)
						soundCount++
					} catch (e: Exception) {
						Log.err("keySound parse error: [$s]", e)
						report("keySound : [$s] sound was not found", PackIssue.Reason.MISSING_SOUND)
						continue
					}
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
					val split1 = fileName.trim().split(TOKEN_SPLIT).toTypedArray()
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
							val split2 = s.trim().split(TOKEN_SPLIT).toTypedArray()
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
		val map = Array(buttonX) { IntArray(buttonY) }
		var currChain = 0

		// A sound's wormhole moves the chain WORMHOLE_DELAY_MS of song time after its press, as a hand
		// press does. Presses before that keep the current chain and continue its queues, silent where
		// that chain maps nothing. A wait is split where a switch falls inside it, so the song keeps its
		// length. Song time follows the runner: an event comes at the sum of the waits above it, but
		// never before the event above it (a negative wait only shortens the waits after it).
		var delaySum = 0L
		var songTime = 0L
		val pendingSwitches = ArrayDeque<Pair<Long, Int>>()

		fun applyChain(c: Int, scheduled: Boolean) {
			autoPlay.elements.add(AutoPlay.Element.Chain(c, scheduled))
			currChain = c
			map.forEach { row -> row.fill(0) }
		}

		fun wait(delay: Int) {
			val end = delaySum + delay
			// Every pending switch is due after songTime, so a split part is never empty.
			while (delay > 0 && pendingSwitches.isNotEmpty() && pendingSwitches.first().first <= end) {
				val (due, c) = pendingSwitches.removeFirst()
				autoPlay.elements.add(AutoPlay.Element.Delay((due - delaySum).toInt()))
				delaySum = due
				applyChain(c, scheduled = true)
			}
			if (end != delaySum || delay == 0) autoPlay.elements.add(AutoPlay.Element.Delay((end - delaySum).toInt()))
			delaySum = end
			songTime = maxOf(songTime, delaySum)
		}

		// `touch` is `on` + `off` in one line: it releases the pad on the chain it pressed, and its
		// sound's wormhole is scheduled as for `on`.
		fun press(x: Int, y: Int, release: Boolean) {
			autoPlay.elements.add(AutoPlay.Element.On(x, y, currChain, map[x][y]))
			if (release) autoPlay.elements.add(AutoPlay.Element.Off(x, y, currChain))
			val sound = soundGet(currChain, x, y, map[x][y])
			map[x][y]++
			if (sound != null && sound.wormhole != Sound.NO_WORMHOLE)
				pendingSwitches.addLast(songTime + WORMHOLE_DELAY_MS to sound.wormhole)
		}

		val inputStream = try {
			FileInputStream(autoPlayFile)
		} catch (e: FileNotFoundException) {
			report("autoPlay : file was not found", PackIssue.Reason.MISSING_FILE)
			return
		}
		BufferedReader(bomAwareReader(inputStream)).use { reader ->
			var lineNumber = 0
			loop@ while (true) {
				val raw = reader.readLine() ?: break
				issueSource = issueSource.copy(lineNumber = ++lineNumber, line = raw)
				val s = raw.trimLine()
				if (s.isEmpty()) continue@loop
				val split = s.trim().split(TOKEN_SPLIT).toTypedArray()
				var option: String
				var x = -1
				var y = -1
				var chain = -1
				var delay = -1
				try {
					option = split[0]
					when (option) {
						"on", "o" -> {
							x = zeroBased(split[1])
							y = zeroBased(split[2])
							if (x < 0 || x >= buttonX) {
								report("autoPlay : [$s] x is incorrect")
								continue@loop
							}
							if (y < 0 || y >= buttonY) {
								report("autoPlay : [$s] y is incorrect")
								continue@loop
							}
						}

						"off", "f" -> {
							x = zeroBased(split[1])
							y = zeroBased(split[2])
							if (x < 0 || x >= buttonX) {
								report("autoPlay : [$s] x is incorrect")
								continue@loop
							} else if (y < 0 || y >= buttonY) {
								report("autoPlay : [$s] y is incorrect")
								continue@loop
							}
						}

						"touch", "t" -> {
							x = zeroBased(split[1])
							y = zeroBased(split[2])
							if (x < 0 || x >= buttonX) {
								report("autoPlay : [$s] x is incorrect")
								continue@loop
							} else if (y < 0 || y >= buttonY) {
								report("autoPlay : [$s] y is incorrect")
								continue@loop
							}
						}

						"chain", "c" -> {
							chain = zeroBased(split[1])
							if (chain < 0 || chain >= this.chain) {
								report("autoPlay : [$s] chain is incorrect")
								continue@loop
							}
						}

						"delay", "d" -> delay = packInt(split[1])
						else -> {
							report("autoPlay : [$s] format is incorrect")
							continue@loop
						}
					}
				} catch (e: NumberFormatException) {
					report("autoPlay : [$s] format is incorrect")
					continue
				} catch (e: IndexOutOfBoundsException) {
					report("autoPlay : [$s] format is incorrect")
					continue
				}
				when (option) {
					"on", "o" -> press(x, y, release = false)

					"off", "f" -> autoPlay.elements.add(
						AutoPlay.Element.Off(
							x,
							y,
							currChain
						)
					)

					"touch", "t" -> press(x, y, release = true)

					"chain", "c" -> {
						pendingSwitches.clear()
						applyChain(chain, scheduled = false)
					}

					"delay", "d" -> wait(delay)
				}
			}
		}
		// Switches still pending at the normal end of the file apply at the final song time.
		while (pendingSwitches.isNotEmpty()) applyChain(pendingSwitches.removeFirst().second, scheduled = true)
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
