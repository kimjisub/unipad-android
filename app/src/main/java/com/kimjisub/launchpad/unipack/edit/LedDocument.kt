package com.kimjisub.launchpad.unipack.edit

import com.kimjisub.launchpad.manager.LaunchpadColor.ARGB
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.unipack.LedLine
import com.kimjisub.launchpad.unipack.PackGrid
import com.kimjisub.launchpad.unipack.struct.LedAnimation.LedEvent
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Something that can light: a pad by its 0-based row and column, a round button, or the logo. */
data class LedCell(val x: Int, val y: Int) {
	/** The round button's 0-based number, clockwise from the left end of the top row; null for a pad or the logo. */
	val round: Int? get() = y.takeIf { x == LedLine.ROUND_X && it < DriverRef.ROUND_BUTTON_COUNT }
	val isLogo: Boolean get() = this == LOGO

	internal fun isOf(event: LedEvent): Boolean = when (event) {
		is LedEvent.On -> event.x == x.toLong() && event.y == y.toLong()
		is LedEvent.Off -> event.x == x.toLong() && event.y == y.toLong()
		else -> false
	}

	/** As a line names it. */
	internal val text: String
		get() = when {
			isLogo -> "l"
			round != null -> "mc ${y + 1}"
			else -> "${x + 1} ${y + 1}"
		}

	companion object {
		val LOGO = LedCell(LedLine.ROUND_X, DriverRef.LOGO_FUNCTION_KEY)
		fun round(number: Int) = LedCell(LedLine.ROUND_X, number)
	}
}

/** A lit colour: [argb] on the screen, and [velocity], the palette number a Launchpad shows. */
data class LedColor(val argb: Int, val velocity: Int) {
	internal val text: String
		get() = if (isPalette) "a $velocity" else "%06X".format(Locale.ROOT, argb and 0xFFFFFF) + " $velocity"

	/** Whether this is the Launchpad palette's own colour of that number. */
	val isPalette: Boolean get() = ARGB.getOrNull(velocity)?.toInt() == argb

	companion object {
		/** The palette's colours; number 0 is dark. */
		val PALETTE: List<LedColor> = ARGB.mapIndexed { velocity, argb -> LedColor(argb.toInt(), velocity) }

		/** Any colour, with the palette's nearest for a Launchpad that shows only those. */
		fun of(rgb: Int): LedColor {
			fun part(color: Int, shift: Int) = (color shr shift) and 0xFF
			val nearest = if (rgb and 0xFFFFFF == 0) 0 else PALETTE.drop(1).filter { part(it.argb, 24) == 0xFF }.minBy { known ->
				listOf(16, 8, 0).sumOf { shift -> (part(known.argb, shift) - part(rgb, shift)).let { it * it } }
			}.velocity
			return LedColor(rgb or (0xFF shl 24), nearest)
		}

		/** What [event] leaves lit; null for dark, which `a 0` is too. */
		internal fun of(event: LedEvent): LedColor? =
			(event as? LedEvent.On)?.takeIf { it.color ushr 24 != 0 }?.let { LedColor(it.color, it.velocity) }
	}
}

internal class LedEntry(val line: PackTextLine, val event: LedEvent?) {
	companion object {
		fun read(line: PackTextLine) = LedEntry(line, (LedLine.read(line.text) as? LedLine.Event)?.event)
		fun new(text: String) = read(PackTextLine.new(text, ""))
	}
}

/**
 * What shows at one moment: the lines up to and with the wait that ends it. [lengthMs] is that wait,
 * null for a last moment the file ends in. [id] stays while the frame is edited.
 */
class LedFrame internal constructor(val id: Int, internal val entries: List<LedEntry>) {
	val lengthMs: Int? get() = (entries.lastOrNull()?.event as? LedEvent.Delay)?.delay

	/** The chain the light moves to here, 0-based. */
	val chain: Long? get() = entries.lastOrNull { it.event is LedEvent.Chain }?.let { (it.event as LedEvent.Chain).chain }

	/** Whether anything but the wait happens. */
	internal val hasEvents: Boolean get() = entries.any { it.event != null && it.event !is LedEvent.Delay }

	internal fun with(entries: List<LedEntry>) = LedFrame(id, entries)

	/** The place in front of the wait, or the end. */
	internal val end: Int get() = if (lengthMs == null) entries.size else entries.lastIndex

	internal fun last(cell: LedCell): LedEvent? = entries.lastOrNull { it.event != null && cell.isOf(it.event) }?.event

	companion object {
		private val ids = AtomicInteger()
		internal fun new(entries: List<LedEntry>) = LedFrame(ids.incrementAndGet(), entries)
	}
}

/**
 * One keyLED file as a row of frames. An edit writes only the lines it is about: the other frames keep
 * theirs, read or not. A light stays on until a line turns it off, so what is painted in a frame shows
 * in the later ones too, up to the next line for that place. [original] is the file as it was read.
 */
class LedDocument private constructor(private val base: PackText, private val all: List<LedFrame>, private val first: LedDocument?) {
	val original: LedDocument get() = first ?: this

	/** The frames to show: what follows the last wait is one only if something happens in it. */
	val frames: List<LedFrame> = if (all.size > 1 && !all.last().hasEvents) all.subList(0, all.lastIndex) else all

	val lengthMs: Long get() = all.sumOf { maxOf(0, it.lengthMs ?: 0).toLong() }

	internal fun bytes(): ByteArray = base.with(lines()).bytes()

	private fun lines(): List<PackTextLine> = all.flatMap { frame -> frame.entries.map { it.line } }

	fun sameContent(other: LedDocument): Boolean = all === other.all || base.with(lines()).sameContent(other.base.with(other.lines()))

	/** Lights [cell] in [color], or turns it off with null. [repeats]: the light starts over when it ends. */
	fun paint(index: Int, cell: LedCell, color: LedColor?, repeats: Boolean = false): LedDocument {
		val frame = frames[index]
		val at = frame.entries.indexOfLast { it.event != null && cell.isOf(it.event) }
		val before = before(index, cell)
		val now = if (at >= 0) LedColor.of(frame.entries[at].event!!) else before.color
		if (now == color) return this
		// The cell's lines give way to one, or to none where the frame before shows the same already.
		val others = frame.entries.filterNot { it.event != null && cell.isOf(it.event) }
		val without = replace(index, frame.with(others))
		val needed = color != before.color ||
			// Starting over, the light still shows what it ended with.
			color == null && repeats && !before.written && without.before(without.all.size, cell).color != null ||
			// A last frame without a wait is one only as long as something is in it.
			without.frames.size < frames.size
		if (!needed) return without
		val place = if (at >= 0) frame.entries.subList(0, at).count { it.event == null || !cell.isOf(it.event) } else frame.with(others).end
		return replace(index, frame.with(others.toMutableList().apply { add(place, entry(cell, color)) }))
	}

	private class Before(val color: LedColor?, val written: Boolean)

	/** What [cell] shows as frame [index] begins. */
	private fun before(index: Int, cell: LedCell): Before {
		for (i in index - 1 downTo 0) all[i].last(cell)?.let { return Before(LedColor.of(it), true) }
		return Before(null, false)
	}

	fun withLength(index: Int, ms: Int): LedDocument {
		val frame = frames[index]
		if (frame.lengthMs == ms) return this
		if (frame.lengthMs == null) return with(all.dropLast(1) + frame.with(frame.entries + LedEntry.new("d $ms")) + LedFrame.new(emptyList()))
		val wait = frame.entries.last().line
		return replace(index, frame.with(frame.entries.dropLast(1) + LedEntry.read(wait.withText(withToken(wait.text, 1, ms.toString())))))
	}

	/** [chain] is 0-based, or null for no move in this frame. */
	fun withChain(index: Int, chain: Int?): LedDocument {
		val frame = frames[index]
		if (frame.chain == chain?.toLong()) return this
		val at = frame.entries.indexOfLast { it.event is LedEvent.Chain }
		val others = frame.with(frame.entries.filter { it.event !is LedEvent.Chain })
		if (chain == null) return replace(index, others)
		val place = if (at >= 0) frame.entries.subList(0, at).count { it.event !is LedEvent.Chain } else others.end
		return replace(index, others.with(others.entries.toMutableList().apply { add(place, LedEntry.new("c ${chain + 1}")) }))
	}

	/** A dark frame after frame [index]; the frame after it looks as before. */
	fun addFrame(index: Int, grid: PackGrid): LedDocument {
		val lit = LedReading(this, grid).pictures[index].lit()
		val timed = timed(index)
		val length = timed.frames[index].lengthMs
		val next = all.getOrNull(index + 1)?.takeIf { index < frames.lastIndex }
		val added = LedFrame.new(lit.keys.map { entry(it, null) } + LedEntry.new("d $length"))
		val list = timed.all.toMutableList()
		if (next != null) list[index + 1] = next.with(lit.filterKeys { next.last(it) == null }.map { (cell, color) -> entry(cell, color) } + next.entries)
		list.add(index + 1, added)
		return with(list)
	}

	/** Frame [index] once more after itself; a chain move in it is not made twice. */
	fun duplicateFrame(index: Int): LedDocument {
		val timed = timed(index)
		val list = timed.all.toMutableList()
		list.add(index + 1, LedFrame.new(listOf(LedEntry.new("d ${timed.frames[index].lengthMs}"))))
		return with(list)
	}

	/** This with frame [index] given a wait if it is a last one without, so another can follow. */
	private fun timed(index: Int) = if (frames[index].lengthMs == null) withLength(index, DEFAULT_LENGTH_MS) else this

	/** Takes frame [index] and its time out; the others look as before, and lines that are not read stay. */
	fun removeFrame(index: Int): LedDocument {
		if (frames.size <= 1) return this
		val frame = frames[index]
		val unread = frame.entries.filter { it.event == null }
		val list = all.toMutableList()
		if (index == all.lastIndex) list[index] = LedFrame.new(unread) else {
			val next = all[index + 1]
			val carried = if (index == frames.lastIndex) emptyList() else frame.entries
				.filterIndexed { i, entry ->
					val cell = entry.event?.let(::cellOf)
					cell != null && frame.entries.subList(i + 1, frame.entries.size).none { it.event != null && cell.isOf(it.event) } &&
						next.last(cell) == null && LedColor.of(entry.event) != before(index, cell).color
				}
			list[index + 1] = next.with(unread + carried + next.entries)
			list.removeAt(index)
		}
		return with(list)
	}

	private fun cellOf(event: LedEvent): LedCell? {
		val (x, y) = when (event) {
			is LedEvent.On -> event.x to event.y
			is LedEvent.Off -> event.x to event.y
			else -> return null
		}
		return if (x in Int.MIN_VALUE..Int.MAX_VALUE && y in Int.MIN_VALUE..Int.MAX_VALUE) LedCell(x.toInt(), y.toInt()) else null
	}

	private fun entry(cell: LedCell, color: LedColor?) = LedEntry.new(when {
		color == null -> "f ${cell.text}"
		// `o l color number` would be read as another colour: a logo line has a filler where others have y.
		cell.isLogo && !color.isPalette -> "o ${cell.text} _ ${color.text}"
		else -> "o ${cell.text} ${color.text}"
	})

	private fun replace(index: Int, frame: LedFrame) = with(all.toMutableList().apply { this[index] = frame })

	/** Every line on a line of its own, the file ending with a line ending only if it did before. */
	private fun with(frames: List<LedFrame>): LedDocument {
		val openEnd = base.lines.lastOrNull()?.end?.isEmpty() == true
		val lastFrame = frames.indexOfLast { it.entries.isNotEmpty() }
		val ended = frames.mapIndexed { i, frame ->
			val lastEntry = if (i == lastFrame) frame.entries.lastIndex else -1
			fun end(j: Int, now: String) = if (j == lastEntry && openEnd) "" else now.ifEmpty { base.newline }
			if (frame.entries.indices.all { frame.entries[it].line.end == end(it, frame.entries[it].line.end) }) frame
			else frame.with(frame.entries.mapIndexed { j, entry ->
				LedEntry(PackTextLine(entry.line.id, entry.line.text, end(j, entry.line.end)), entry.event)
			})
		}
		return LedDocument(base, ended, original)
	}

	companion object {
		const val DEFAULT_LENGTH_MS = 100

		/** A new light: one dark frame. */
		fun blank(): LedDocument = of(PackText.of("d $DEFAULT_LENGTH_MS\n"))

		internal fun read(bytes: ByteArray): LedDocument = of(PackText.read(bytes))

		internal fun of(text: PackText): LedDocument {
			val frames = ArrayList<LedFrame>()
			var entries = ArrayList<LedEntry>()
			for (line in text.lines) {
				val entry = LedEntry.read(line)
				entries.add(entry)
				if (entry.event is LedEvent.Delay) {
					frames.add(LedFrame.new(entries))
					entries = ArrayList()
				}
			}
			frames.add(LedFrame.new(entries))
			return LedDocument(text, frames, null)
		}
	}
}

/** Everything lit at one moment, places the pack lacks left out. */
class LedPicture internal constructor(private val grid: PackGrid, private val colors: Array<LedColor?>) {
	operator fun get(cell: LedCell): LedColor? = place(grid, cell.x.toLong(), cell.y.toLong())?.let(colors::get)

	fun lit(): Map<LedCell, LedColor> = colors.indices.mapNotNull { i -> colors[i]?.let { cell(i) to it } }.toMap()

	private fun cell(i: Int): LedCell {
		val pads = grid.rows * grid.columns
		return if (i < pads) LedCell(i / grid.columns, i % grid.columns) else LedCell.round(i - pads)
	}

	/** This after what happens in [frame]. */
	internal fun after(frame: LedFrame): LedPicture {
		var next: Array<LedColor?>? = null
		for (entry in frame.entries) {
			val event = entry.event ?: continue
			val place = when (event) {
				is LedEvent.On -> place(grid, event.x, event.y)
				is LedEvent.Off -> place(grid, event.x, event.y)
				else -> null
			} ?: continue
			val color = LedColor.of(event)
			if ((next ?: colors)[place] != color) next = (next ?: colors.copyOf()).also { it[place] = color }
		}
		return next?.let { LedPicture(grid, it) } ?: this
	}

	companion object {
		private const val ROUNDS = DriverRef.LOGO_FUNCTION_KEY + 1

		fun dark(grid: PackGrid) = LedPicture(grid, arrayOfNulls(grid.rows * grid.columns + ROUNDS))

		private fun place(grid: PackGrid, x: Long, y: Long): Int? = when {
			x == LedLine.ROUND_X.toLong() -> if (y in 0 until ROUNDS) grid.rows * grid.columns + y.toInt() else null
			x in 0 until grid.rows && y in 0 until grid.columns -> (x * grid.columns + y).toInt()
			else -> null
		}
	}
}

/** What a light shows, frame by frame as [LedDocument.frames]. */
class LedReading(val document: LedDocument, private val grid: PackGrid) {
	val pictures: List<LedPicture> by lazy { play(LedPicture.dark(grid)) }

	/** The same from the second time on, when the light starts over what its end left lit. */
	val again: List<LedPicture> by lazy { play(pictures.last()) }

	/** The picture that says most about the light in a small space. */
	val fullest: LedPicture by lazy { pictures.maxBy { it.lit().size } }

	private fun play(from: LedPicture): List<LedPicture> {
		var picture = from
		return document.frames.map { frame -> picture.after(frame).also { picture = it } }
	}
}
