package com.kimjisub.launchpad.unipack

import com.kimjisub.launchpad.audio.OboeAudioEngine
import com.kimjisub.launchpad.audio.OboeAudioEngine.DecodedAudio
import com.kimjisub.launchpad.audio.writePcm16Wave
import com.kimjisub.launchpad.manager.PackFileNames
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Turns an unpacked store pack received in its smaller MP3 edition back into the pack people
 * always got: every MP3 under `sounds` is decoded once and stored as a 16-bit PCM WAVE file of the
 * same name with a `.wav` extension, and the keySound lines that named it name that file instead.
 * Opening the pack then reads WAVE files directly, as with the original pack, instead of decoding
 * each MP3 every time it is opened, and an exported pack holds WAVE files again.
 *
 * Any doubt fails the whole folder rather than leaving part of it decoded: a sound the decoder
 * cannot read, a WAVE file already named like the decoded one, renamed (mapped) file names, a
 * keySound that is not UTF-8, or a rewritten line that would no longer find its sound. The caller
 * then discards the folder and receives the original pack.
 *
 * Up to [parallelism] files are decoded at once. Each worker decodes one file, writes it and only
 * then takes the next, so at most that many decoded files are held in memory. The first failure
 * stops the others before their next file and is the one reported.
 */
internal class Mp3EditionExpander(
	private val parallelism: Int = defaultParallelism(),
	// The decoder that plays packs, so its checks of the device's decoder are shared.
	private val decode: (File, () -> Boolean) -> DecodedAudio? = OboeAudioEngine::decodeOnly,
) {
	class Failure(message: String, cause: Throwable? = null) : IOException(message, cause)

	/**
	 * Decodes the MP3 files of the pack in [root]; returns how many it decoded. [interrupted] is polled
	 * between files and inside each decode. [onProgress] gets how many files are stored and how many
	 * there are, first with none stored; the workers call it, so counts can arrive out of order.
	 */
	fun expand(root: File, interrupted: () -> Boolean, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int {
		val children = PackFileNames.children(root)
		val soundsDirs = children.filter { it.name.equals("sounds", ignoreCase = true) && it.file.isDirectory }.map { it.file }
		val keySound = children.filter { it.name.equals("keySound", ignoreCase = true) && it.file.isFile }
			// The spelling the pack reader picks when several differ only in case.
			.sortedByDescending { it.name }.sortedBy { it.name != "keySound" }.firstOrNull()?.file
		if (soundsDirs.isEmpty()) return 0
		soundsDirs.forEach(::requireUnmappedNames)

		val mp3s = soundsDirs.flatMap { dir -> PackFileNames.files(dir).map { it.file } }
			.filter { it.isFile && it.name.endsWith(MP3, ignoreCase = true) }
		if (mp3s.isEmpty()) return 0
		val targets = mp3s.associateWith { File(it.parentFile, it.name.dropLast(MP3.length) + WAV) }
		for ((mp3, wav) in targets) {
			val taken = mp3.parentFile?.list().orEmpty().any { it.equals(wav.name, ignoreCase = true) }
			if (taken) throw Failure("A sound already has the decoded name: ${wav.name}")
		}
		if (targets.values.groupBy { it.parentFile to it.name.lowercase() }.any { it.value.size > 1 }) {
			throw Failure("Two sounds would get the same decoded name")
		}

		// Resolved before any file changes, the way the pack reader will resolve them.
		val rewritten = keySound?.let { rewriteKeySound(it, SoundFileIndex(soundsDirs), targets) }

		decodeAll(targets.entries.toList(), interrupted, onProgress)

		if (keySound != null && rewritten != null) {
			val (text, expected) = rewritten
			val temporary = File(keySound.parentFile, keySound.name + ".decoding")
			temporary.writeBytes(text)
			if (!temporary.renameTo(keySound)) {
				temporary.delete()
				throw Failure("Could not replace ${keySound.name}")
			}
			val index = SoundFileIndex(soundsDirs)
			for ((name, file) in expected) {
				if (index.find(name)?.canonicalFile != file.canonicalFile) throw Failure("keySound no longer finds $name")
			}
		}
		return targets.size
	}

	private fun decodeAll(targets: List<Map.Entry<File, File>>, interrupted: () -> Boolean, onProgress: (Int, Int) -> Unit) {
		onProgress(0, targets.size)
		val done = AtomicInteger()
		val next = AtomicInteger()
		val failure = AtomicReference<Throwable?>()
		val stop = { failure.get() != null || interrupted() }
		fun work() {
			while (true) {
				val index = next.getAndIncrement()
				if (index >= targets.size) return
				val (mp3, wav) = targets[index]
				try {
					if (stop()) throw Failure("Interrupted")
					val audio = try {
						decode(mp3, stop)
					} catch (e: Exception) {
						throw Failure("Could not decode ${mp3.name}", e)
					} ?: throw Failure("Could not decode ${mp3.name}")
					writePcm16Wave(wav, audio)
					if (!mp3.delete()) throw Failure("Could not remove ${mp3.name}")
					onProgress(done.incrementAndGet(), targets.size)
				} catch (e: Throwable) {
					// Out of memory too: the folder is discarded and the original received instead.
					if (!failure.compareAndSet(null, e) && e !== failure.get()) failure.get()?.addSuppressed(e)
					return
				}
			}
		}
		val workers = (1 until parallelism.coerceIn(1, targets.size)).map { thread(name = "edition-decode-$it") { work() } }
		work()
		workers.forEach(Thread::join)
		when (val e = failure.get()) {
			null -> Unit
			is IOException -> throw e
			is OutOfMemoryError -> throw e
			else -> throw Failure("Could not store the decoded sounds", e)
		}
	}

	/** A folder whose names were changed to fit storage keeps a mapping this does not update. */
	private fun requireUnmappedNames(dir: File) {
		if (PackFileNames.names(dir).isNotEmpty()) throw Failure("Mapped file names in ${dir.name}")
		dir.listFiles().orEmpty().filter { it.isDirectory }.forEach(::requireUnmappedNames)
	}

	/**
	 * The keySound with the fourth column of each line naming a decoded file changed from `.mp3` to
	 * `.wav`, every other byte as it was; with the new names and the file each must find.
	 */
	private fun rewriteKeySound(
		keySound: File,
		index: SoundFileIndex,
		targets: Map<File, File>,
	): Pair<ByteArray, List<Pair<String, File>>> {
		val bytes = keySound.readBytes()
		if (bytes.size >= 2 && (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ||
				bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte())) throw Failure("keySound is UTF-16")
		val text = try {
			Charsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(bytes)).toString()
		} catch (e: CharacterCodingException) {
			throw Failure("keySound is not UTF-8", e)
		}
		val byFile = targets.entries.associate { (mp3, wav) -> mp3.canonicalFile to wav }
		val expected = mutableListOf<Pair<String, File>>()
		val result = StringBuilder(text.length)
		var start = 0
		for (lineEnd in LINE_END.findAll(text) + sequenceOf(null)) {
			val end = lineEnd?.range?.first ?: text.length
			val line = text.substring(start, end)
			val token = TOKEN.findAll(line).drop(3).firstOrNull()
			val wav = token?.let { index.find(it.value) }?.let { byFile[it.canonicalFile] }
			if (token != null && wav != null) {
				if (!token.value.endsWith(MP3, ignoreCase = true)) throw Failure("Decoded sound named without .mp3: ${token.value}")
				val name = token.value.dropLast(MP3.length) + WAV
				expected += name to wav
				result.append(line, 0, token.range.first).append(name).append(line, token.range.last + 1, line.length)
			} else {
				result.append(line)
			}
			if (lineEnd != null) result.append(lineEnd.value)
			start = lineEnd?.range?.last?.plus(1) ?: text.length
		}
		return result.toString().toByteArray(Charsets.UTF_8) to expected
	}

	companion object {
		private const val MP3 = ".mp3"
		private const val WAV = ".wav"
		private const val MAX_PARALLEL = 4
		private val LINE_END = Regex("\r\n|\r|\n")

		// The columns as the pack reader splits them (see UniPackFolder), with a leading BOM not part of the first.
		private val TOKEN = Regex("[^\\s\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000\\uFEFF]+")

		/** min(4, big cores): decoding on the little cores of a big.LITTLE phone only slows the rest. */
		fun defaultParallelism(): Int = minOf(MAX_PARALLEL, bigCores(cpuMaxFrequencies()))

		/**
		 * Cores faster than the slowest cluster, or every core when all are alike or their
		 * frequencies cannot be read.
		 */
		internal fun bigCores(maxFrequencies: List<Long?>): Int {
			val known = maxFrequencies.filterNotNull()
			if (known.isEmpty() || known.size != maxFrequencies.size) return maxFrequencies.size.coerceAtLeast(1)
			val slowest = known.min()
			return known.count { it > slowest }.takeIf { it > 0 } ?: known.size
		}

		private fun cpuMaxFrequencies(): List<Long?> = (0 until Runtime.getRuntime().availableProcessors()).map { cpu ->
			try {
				File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
			} catch (_: Exception) {
				null
			}
		}
	}
}
