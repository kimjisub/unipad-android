package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.unipack.LegacyText
import com.kimjisub.launchpad.unipack.TOKEN_SPLIT
import com.kimjisub.launchpad.unipack.trimLine
import java.util.concurrent.atomic.AtomicInteger

/**
 * One line of a pack's text file exactly as written, with its own line ending. [id] stays with the line
 * through edits, so a selection or an old value can point at it while lines come and go around it.
 */
internal class PackTextLine(val id: Int, val text: String, val end: String) {
	fun withText(text: String) = PackTextLine(id, text, end)

	companion object {
		private val ids = AtomicInteger()
		fun new(text: String, end: String) = PackTextLine(ids.incrementAndGet(), text, end)
	}
}

/**
 * A text file read into lines without losing anything. Whatever encoding it was read from, it is
 * written as UTF-8; a UTF-8 byte order mark is kept.
 */
internal class PackText(private val utf8Mark: Boolean, val lines: List<PackTextLine>) {
	/** The ending new lines get: the one the file uses first. */
	val newline: String get() = lines.firstOrNull { it.end.isNotEmpty() }?.end ?: "\n"

	fun bytes(): ByteArray = ((if (utf8Mark) "\uFEFF" else "") + content()).toByteArray(Charsets.UTF_8)

	fun content(): String = buildString { for (line in lines) append(line.text).append(line.end) }

	fun with(lines: List<PackTextLine>) = PackText(utf8Mark, lines)

	fun sameContent(other: PackText): Boolean = lines === other.lines ||
		(utf8Mark == other.utf8Mark && content() == other.content())

	companion object {
		fun of(content: String, utf8Mark: Boolean = false) = PackText(utf8Mark, split(content))

		/** Decodes as [com.kimjisub.launchpad.unipack.UniPackFolder] does: a byte order mark, then UTF-8, then CP949. */
		fun read(bytes: ByteArray): PackText {
			fun startsWith(vararg mark: Int) = bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it].toByte() }
			return when {
				startsWith(0xFE, 0xFF) -> of(String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE))
				startsWith(0xFF, 0xFE) -> of(String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE))
				startsWith(0xEF, 0xBB, 0xBF) -> of(String(bytes, 3, bytes.size - 3, Charsets.UTF_8), utf8Mark = true)
				else -> of(LegacyText.decode(bytes))
			}
		}

		/** Splits where [java.io.BufferedReader.readLine] does: at `\n`, `\r` and `\r\n`. */
		private fun split(content: String): List<PackTextLine> {
			val lines = ArrayList<PackTextLine>()
			var start = 0
			var i = 0
			while (i < content.length) {
				val c = content[i]
				if (c != '\n' && c != '\r') {
					i++
					continue
				}
				val end = if (c == '\r' && content.getOrNull(i + 1) == '\n') "\r\n" else c.toString()
				lines.add(PackTextLine.new(content.substring(start, i), end))
				i += end.length
				start = i
			}
			if (start < content.length) lines.add(PackTextLine.new(content.substring(start), ""))
			return lines
		}
	}
}

/** Where each token of a line stands, by the readers' own rules, so one can be changed and the rest kept. */
private fun tokenRanges(line: String): List<IntRange> {
	val body = line.trimLine()
	if (body.isEmpty()) return emptyList()
	val offset = line.indexOf(body)
	val ranges = ArrayList<IntRange>()
	var start = 0
	for (gap in TOKEN_SPLIT.findAll(body)) {
		ranges.add(offset + start until offset + gap.range.first)
		start = gap.range.last + 1
	}
	ranges.add(offset + start until offset + body.length)
	return ranges
}

/** [line] with token [index] replaced by [value]; tokens missing before it are added from [defaults]. */
internal fun withToken(line: String, index: Int, value: String, defaults: Map<Int, String> = emptyMap()): String {
	val ranges = tokenRanges(line)
	ranges.getOrNull(index)?.let { return line.replaceRange(it, value) }
	val end = ranges.last().last + 1
	val added = (ranges.size..index).joinToString("") { " " + if (it == index) value else defaults.getValue(it) }
	return line.substring(0, end) + added + line.substring(end)
}

/** Lines inserted at [index], each on a line of its own even where the file ends without a line ending. */
internal fun insertLines(lines: List<PackTextLine>, index: Int, texts: List<String>, newline: String): List<PackTextLine> {
	val result = ArrayList<PackTextLine>(lines.size + texts.size)
	result.addAll(lines.subList(0, index))
	val last = result.lastOrNull()
	val atOpenEnd = last != null && last.end.isEmpty()
	if (atOpenEnd) result[result.lastIndex] = PackTextLine(last.id, last.text, newline)
	texts.forEachIndexed { i, text ->
		// The file keeps ending the way it did.
		result.add(PackTextLine.new(text, if (atOpenEnd && i == texts.lastIndex) "" else newline))
	}
	result.addAll(lines.subList(index, lines.size))
	return result
}
