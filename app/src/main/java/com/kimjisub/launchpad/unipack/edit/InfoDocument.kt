package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.tool.packWebsiteAddress
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.packIntOrNull
import com.kimjisub.launchpad.unipack.trimLine

/** The info values that can be edited. */
enum class InfoField(internal val key: String) { TITLE("title"), PRODUCER("producerName"), WEBSITE("website") }

/** The pack's info file. Only the values given to a `with` function change; every other line stays as it is. */
class InfoDocument internal constructor(internal val text: PackText) {

	/** The value the readers use: the last one written for the key, or empty. */
	operator fun get(field: InfoField): String = valueOf(field.key).orEmpty()

	/** The size the readers give the pack's tables; what they cannot read is 0. */
	val grid: PackGrid by lazy {
		fun number(key: String) = valueOf(key)?.let(::packIntOrNull) ?: 0
		PackGrid(number(CHAIN), number(ROWS), number(COLUMNS))
	}

	/** Whether the play screen keeps the pads square; otherwise they fill the window. */
	val squareButton: Boolean get() = valueOf(SQUARE)?.let { it == "true" } ?: true

	/** Writes only the sizes that differ. */
	fun withGrid(next: PackGrid): InfoDocument = listOf(ROWS to PackGrid::rows, COLUMNS to PackGrid::columns, CHAIN to PackGrid::chains)
		.filter { (_, size) -> size(grid) != size(next) }
		.fold(this) { info, (key, size) -> info.with(key, size(next).toString()) }

	fun withSquareButton(square: Boolean): InfoDocument = if (square == squareButton) this else with(SQUARE, square.toString())

	/** An empty value of a key that was never written adds nothing. */
	fun with(field: InfoField, value: String): InfoDocument = with(field.key, value)

	private fun with(key: String, value: String): InfoDocument {
		val clean = clean(value)
		val line = lineOf(key)
		if (line == null) {
			if (clean.isEmpty()) return this
			return InfoDocument(text.with(insertLines(text.lines, text.lines.size, listOf("$key=$clean"), text.newline)))
		}
		val changed = line.withText(line.text.replaceRange(valueRange(line.text, key)!!, clean))
		return InfoDocument(text.with(text.lines.map { if (it.id == line.id) changed else it }))
	}

	private fun valueOf(key: String): String? = lineOf(key)?.let { valueRange(it.text, key)?.let(it.text::substring) }

	private fun lineOf(key: String) = text.lines.lastOrNull { valueRange(it.text, key) != null }

	/** Where the value stands in a `key=value` line of [key], without the spaces around it. */
	private fun valueRange(line: String, key: String): IntRange? {
		val body = line.trimLine()
		val separator = body.indexOf('=')
		if (separator < 0 || body.substring(0, separator).trim() != key) return null
		val start = line.indexOf(body) + separator + 1
		val end = line.indexOf(body) + body.length
		val value = line.substring(start, end)
		val skipped = value.length - value.trimStart().length
		return start + skipped until end
	}

	companion object {
		private const val ROWS = "buttonX"
		private const val COLUMNS = "buttonY"
		private const val CHAIN = "chain"
		private const val SQUARE = "squareButton"

		/** One line without the ends the readers trim. */
		fun clean(value: String): String = value.replace(Regex("[\\r\\n]+"), " ").trimLine()

		/** Whether [value] can be saved: a website the app can open, or none. */
		fun websiteAccepted(value: String): Boolean = clean(value).let { it.isEmpty() || packWebsiteAddress(it) != null }
	}
}
