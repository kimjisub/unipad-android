package com.kimjisub.launchpad.folders

import java.text.Normalizer

/**
 * The rules for folder names, the same in every UniPad app (folder-cases.json in the tests). Length and
 * equality follow Unicode 15.1 ([UnicodeTables]), not the phone's Android version or language.
 */
object FolderNames {
	const val MAX_LENGTH = 40

	/** The names of the two built-in lists, in the languages the apps share. */
	private val RESERVED by lazy { listOf("전체", "미분류", "All packs", "Unfiled").map(::key) }

	enum class Problem { EMPTY, CONTROL, TOO_LONG, RESERVED }

	sealed interface Checked {
		/** [name] is what is stored: trimmed and in composed form. */
		data class Valid(val name: String) : Checked
		data class Invalid(val problem: Problem) : Checked
	}

	fun check(input: String): Checked {
		val name = stored(input)
		val problem = when {
			name.isEmpty() -> Problem.EMPTY
			name.any(::isControl) -> Problem.CONTROL
			Graphemes.count(name) > MAX_LENGTH -> Problem.TOO_LONG
			key(name) in RESERVED -> Problem.RESERVED
			else -> return Checked.Valid(name)
		}
		return Checked.Invalid(problem)
	}

	/** Two names are the same folder name when their keys are equal: case and composition do not matter. */
	fun key(name: String): String = nfc(CaseFolding.fold(stored(name)))

	fun same(a: String, b: String): Boolean = key(a) == key(b)

	/** [original] if it is free among [taken], otherwise with the first free " (2)", " (3)", its end cut to fit. */
	fun free(original: String, taken: Collection<String>): String {
		val keys = taken.mapTo(HashSet(), ::key)
		if (key(original) !in keys) return original
		var number = 2
		while (true) {
			val suffix = " ($number)"
			val name = Graphemes.take(original, MAX_LENGTH - suffix.length) + suffix
			if (key(name) !in keys) return name
			number++
		}
	}

	/** What the name field keeps of [input]: no line breaks or control characters, and no more than fits. */
	fun typed(input: String): String {
		val text = if (input.any(::isControl)) String(CharArray(input.length) { if (isControl(input[it])) ' ' else input[it] }) else input
		if (Graphemes.count(stored(text)) <= MAX_LENGTH) return text
		val lead = text.takeWhile(::isSpace)
		return lead + Graphemes.take(nfc(text.substring(lead.length)), MAX_LENGTH)
	}

	private fun stored(input: String) = nfc(input.trim(::isSpace))

	// Assigned characters keep their composition across Unicode versions, so the platform's data serves here.
	private fun nfc(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)

	private fun isControl(char: Char) = char.code < 0x20 || char.code in 0x7F..0x9F || char.code == 0x2028 || char.code == 0x2029

	/** Unicode's White_Space property. */
	private fun isSpace(char: Char) = when (char.code) {
		in 0x09..0x0D, 0x20, 0x85, 0xA0, 0x1680, in 0x2000..0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000 -> true
		else -> false
	}
}

/** Full Unicode case folding without a language: "ß" and "SS" fold alike, Turkish "İ" and "i" do not. */
internal object CaseFolding {
	private val folded: Map<Int, String> by lazy {
		UnicodeTables.CASE_FOLDING.split(' ').associate { pair ->
			val (from, to) = pair.split(':')
			from.toInt(16) to buildString { to.split(',').forEach { appendCodePoint(it.toInt(16)) } }
		}
	}

	fun fold(text: String): String = buildString(text.length) {
		var index = 0
		while (index < text.length) {
			val point = text.codePointAt(index)
			val to = folded[point]
			if (to != null) append(to) else appendCodePoint(point)
			index += Character.charCount(point)
		}
	}
}

/** Characters as people count them (extended grapheme clusters, UAX #29 of Unicode 15.1). */
internal object Graphemes {
	private enum class Kind {
		OTHER, CR, LF, CONTROL, EXTEND, CONJUNCT_EXTEND, LINKER, ZWJ, CONSONANT, REGIONAL_INDICATOR, PREPEND,
		SPACING_MARK, L, V, T, LV, LVT, PICTOGRAPHIC,
	}

	private class Table(val starts: IntArray, val ends: IntArray, val kinds: Array<Kind>)

	private val table: Table by lazy {
		val ranges = listOf(
			UnicodeTables.CONTROL to Kind.CONTROL,
			UnicodeTables.EXTEND to Kind.EXTEND,
			UnicodeTables.CONJUNCT_EXTEND to Kind.CONJUNCT_EXTEND,
			UnicodeTables.LINKER to Kind.LINKER,
			UnicodeTables.CONSONANT to Kind.CONSONANT,
			UnicodeTables.REGIONAL_INDICATOR to Kind.REGIONAL_INDICATOR,
			UnicodeTables.PREPEND to Kind.PREPEND,
			UnicodeTables.SPACING_MARK to Kind.SPACING_MARK,
			UnicodeTables.HANGUL_L to Kind.L,
			UnicodeTables.HANGUL_V to Kind.V,
			UnicodeTables.HANGUL_T to Kind.T,
			UnicodeTables.PICTOGRAPHIC to Kind.PICTOGRAPHIC,
		).flatMap { (text, kind) ->
			text.split(' ').map { range ->
				Triple(range.substringBefore('-').toInt(16), range.substringAfter('-').toInt(16), kind)
			}
		}.sortedBy { it.first }
		Table(
			IntArray(ranges.size) { ranges[it].first },
			IntArray(ranges.size) { ranges[it].second },
			Array(ranges.size) { ranges[it].third },
		)
	}

	private fun kind(point: Int): Kind = when (point) {
		0x0D -> Kind.CR
		0x0A -> Kind.LF
		0x200D -> Kind.ZWJ
		in 0xAC00..0xD7A3 -> if ((point - 0xAC00) % 28 == 0) Kind.LV else Kind.LVT
		else -> {
			val found = table.starts.binarySearch(point).let { if (it >= 0) it else -it - 2 }
			if (found >= 0 && point <= table.ends[found]) table.kinds[found] else Kind.OTHER
		}
	}

	private fun isExtend(kind: Kind) = kind == Kind.EXTEND || kind == Kind.CONJUNCT_EXTEND || kind == Kind.LINKER

	fun count(text: String): Int = ends(text).size

	fun take(text: String, count: Int): String {
		val ends = ends(text)
		return if (ends.size <= count) text else if (count <= 0) "" else text.substring(0, ends[count - 1])
	}

	/** Where each character of [text] ends. */
	fun ends(text: String): List<Int> {
		val ends = ArrayList<Int>()
		var previous: Kind? = null
		var regionalIndicators = 0
		// An emoji followed only by marks so far, and the same with a joiner just after it.
		var pictograph = false
		var joinedPictograph = false
		// An Indic consonant followed only by marks so far, and whether a virama was among them.
		var consonant = false
		var linked = false
		var index = 0
		while (index < text.length) {
			val point = text.codePointAt(index)
			val kind = kind(point)
			if (previous != null && breaks(previous, kind, regionalIndicators, joinedPictograph, consonant && linked)) ends += index
			regionalIndicators = if (kind == Kind.REGIONAL_INDICATOR) regionalIndicators + 1 else 0
			joinedPictograph = pictograph && kind == Kind.ZWJ
			pictograph = kind == Kind.PICTOGRAPHIC || pictograph && isExtend(kind)
			when (kind) {
				Kind.CONSONANT -> {
					consonant = true
					linked = false
				}
				Kind.LINKER -> linked = consonant
				Kind.CONJUNCT_EXTEND, Kind.ZWJ -> Unit
				else -> consonant = false
			}
			previous = kind
			index += Character.charCount(point)
		}
		if (text.isNotEmpty()) ends += text.length
		return ends
	}

	private fun breaks(before: Kind, after: Kind, regionalIndicators: Int, joinedPictograph: Boolean, conjunct: Boolean): Boolean = when {
		before == Kind.CR && after == Kind.LF -> false
		before == Kind.CR || before == Kind.LF || before == Kind.CONTROL -> true
		after == Kind.CR || after == Kind.LF || after == Kind.CONTROL -> true
		before == Kind.L && (after == Kind.L || after == Kind.V || after == Kind.LV || after == Kind.LVT) -> false
		(before == Kind.LV || before == Kind.V) && (after == Kind.V || after == Kind.T) -> false
		(before == Kind.LVT || before == Kind.T) && after == Kind.T -> false
		isExtend(after) || after == Kind.ZWJ || after == Kind.SPACING_MARK -> false
		before == Kind.PREPEND -> false
		conjunct && after == Kind.CONSONANT -> false
		joinedPictograph && after == Kind.PICTOGRAPHIC -> false
		before == Kind.REGIONAL_INDICATOR && after == Kind.REGIONAL_INDICATOR -> regionalIndicators % 2 == 0
		else -> true
	}
}
