package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.tool.packWebsiteAddress
import com.kimjisub.launchpad.unipack.trimLine

/** The info values that can be edited. */
enum class InfoField(internal val key: String) { TITLE("title"), PRODUCER("producerName"), WEBSITE("website") }

/** The pack's info file. Only the values of [InfoField] change; every other line stays as it is. */
class InfoDocument internal constructor(internal val text: PackText) {

	/** The value the readers use: the last one written for the key, or empty. */
	operator fun get(field: InfoField): String = lineOf(field)?.let { valueRange(it.text, field)?.let(it.text::substring) }.orEmpty()

	/** An empty value of a key that was never written adds nothing. */
	fun with(field: InfoField, value: String): InfoDocument {
		val clean = clean(value)
		val line = lineOf(field)
		if (line == null) {
			if (clean.isEmpty()) return this
			return InfoDocument(text.with(insertLines(text.lines, text.lines.size, listOf("${field.key}=$clean"), text.newline)))
		}
		val changed = line.withText(line.text.replaceRange(valueRange(line.text, field)!!, clean))
		return InfoDocument(text.with(text.lines.map { if (it.id == line.id) changed else it }))
	}

	private fun lineOf(field: InfoField) = text.lines.lastOrNull { valueRange(it.text, field) != null }

	/** Where the value stands in a `key=value` line of [field], without the spaces around it. */
	private fun valueRange(line: String, field: InfoField): IntRange? {
		val body = line.trimLine()
		val separator = body.indexOf('=')
		if (separator < 0 || body.substring(0, separator).trim() != field.key) return null
		val start = line.indexOf(body) + separator + 1
		val end = line.indexOf(body) + body.length
		val value = line.substring(start, end)
		val skipped = value.length - value.trimStart().length
		return start + skipped until end
	}

	companion object {
		/** One line without the ends the readers trim. */
		fun clean(value: String): String = value.replace(Regex("[\\r\\n]+"), " ").trimLine()

		/** Whether [value] can be saved: a website the app can open, or none. */
		fun websiteAccepted(value: String): Boolean = clean(value).let { it.isEmpty() || packWebsiteAddress(it) != null }
	}
}
