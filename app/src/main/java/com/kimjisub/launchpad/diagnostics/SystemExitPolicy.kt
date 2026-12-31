package com.kimjisub.launchpad.diagnostics

internal data class SystemExit(
	val reason: Int,
	val status: Int = 0,
	val description: String? = null,
	val importance: Int = 100,
	val timestamp: Long = 0,
	val pssKb: Long = 0,
	val rssKb: Long = 0,
	val pid: Int = 0,
	val processName: String? = null,
)

internal data class SystemExitBatch(val reports: List<SystemExit>, val checkpoint: Long)

/**
 * The screen the app left when it last went to the background; see [BackgroundScreenRecorder].
 * [processStartedAt] and [localBinders] are missing from a record an older version saved.
 */
internal data class BackgroundScreen(
	val screen: String, val packOpen: Boolean, val since: Long, val pid: Int,
	val processStartedAt: Long? = null, val localBinders: Int? = null,
)

/**
 * How far a pack transfer had got when the app left its screen; see [TransferProgressRecorder].
 * [done] counts the packs before the one shown in progress, so it is one short when the app left
 * just after a pack finished.
 */
internal data class TransferProgress(val done: Int, val total: Int, val since: Long, val pid: Int)

/** How many store downloads were running after the app left the screen; see [StoreDownloadRecorder]. */
internal data class StoreDownloads(val running: Int, val since: Long, val pid: Int)

/** The latest resumed screen and the start of its process, persisted independently of background state. */
internal data class ForegroundScreen(
	val screen: String, val packOpen: Boolean, val since: Long, val pid: Int, val processStartedAt: Long,
)

/**
 * How the system started a process, from its own start history (Android 15 and later). The values are
 * ApplicationStartInfo's reason, startup state and start component (the system names the component only
 * from Android 16), and when the system forked the process, in nanoseconds on its own clock since boot.
 */
internal data class ProcessStart(
	val processName: String?, val forkedAtNs: Long?, val reason: Int, val state: Int, val component: Int? = null,
)

/**
 * When a process of this app started, saved by the process itself: the system leaves a new process's pid out
 * of its start record, so only these times tell which record is whose. The system does not name the clock of
 * its start records, so the start is kept on both clocks since boot, each from the request to start the
 * process to the moment it began running app code. [boot] is the device's boot count (-1 when unreadable),
 * as a pid and the clocks since boot start again on every boot.
 */
internal data class ProcessStartMark(
	val pid: Int, val startedAt: Long, val boot: Int, val uptimeMs: LongRange, val elapsedMs: LongRange,
)

/** The device's boot count (-1 when unreadable) and when this boot began, on the exit records' clock. */
internal data class Boot(val count: Int, val startedAt: Long)

/** The start of an exited process and when it started, on the clock the system's exit records use. */
internal data class ExitStart(val start: ProcessStart, val startedAt: Long)

internal object SystemExitPolicy {
	// ApplicationExitInfo values, kept independent of Android for JVM tests.
	const val SIGNALED = 2
	const val LOW_MEMORY = 3
	const val CRASH_NATIVE = 5
	const val ANR = 6
	const val INITIALIZATION_FAILURE = 7
	const val EXCESSIVE_RESOURCE_USAGE = 9
	const val OTHER = 13
	const val FREEZER = 14
	private const val SIGKILL = 9
	private const val IMPORTANCE_VISIBLE = 200
	private const val IMPORTANCE_PERCEPTIBLE = 230
	private const val MAX_REPORTS = 5
	private const val MAX_DESCRIPTION = 1024
	private const val INTENT_START = "Intent {"
	// An intent prints its fields in a fixed order (act, cat, dat, typ, id, flg, pkg, cmp, ...). Its data, type and
	// identifier are free text that can name a file or a link the user opened, and may contain anything that looks
	// like a later field, so only the fields before the first free-text one are kept, and only while their
	// characters are limited to names. Android's regex engine rejects a bare brace or bracket, so they are escaped.
	private val sensitiveStart = Regex("""Intent \{|\bdat=""")
	private val nameField =
		Regex("""(act|pkg)=[A-Za-z0-9_.]+|cat=\[[A-Za-z0-9_.,]+\]|flg=0x[0-9a-fA-F]+|cmp=[A-Za-z0-9_.]+/[A-Za-z0-9_.${'$'}]+""")

	fun shouldReport(exit: SystemExit, lmkSupported: Boolean): Boolean = when (exit.reason) {
		LOW_MEMORY -> exit.importance <= IMPORTANCE_PERCEPTIBLE
		SIGNALED -> !lmkSupported && exit.status == SIGKILL &&
			exit.importance <= IMPORTANCE_PERCEPTIBLE
		OTHER -> exit.description?.contains("MemoryLimiter") == true
		ANR, CRASH_NATIVE, INITIALIZATION_FAILURE, EXCESSIVE_RESOURCE_USAGE, FREEZER -> true
		else -> false
	}

	/**
	 * The system's own words for the exit without intent data. For an ANR they name what the system waited
	 * for, after how it ended the process: "bg anr: Broadcast of Intent { ... }",
	 * "user request after error: Input dispatching timed out (...)".
	 */
	fun description(exit: SystemExit): String = redact(exit.description.orEmpty())

	private fun redact(text: String): String {
		val start = sensitiveStart.find(text)?.range?.first ?: return text.take(MAX_DESCRIPTION)
		val redacted = if (text.startsWith(INTENT_START, start)) {
			val fields = text.substring(start + INTENT_START.length).trimStart(' ').split(' ')
			val kept = fields.takeWhile { nameField.matches(it) }
			val shown = if (fields.drop(kept.size) == listOf("}")) kept else kept + "<redacted>"
			(listOf(INTENT_START) + shown + "}").joinToString(" ")
		} else {
			"dat=<redacted>"
		}
		return (text.substring(0, start) + redacted).take(MAX_DESCRIPTION)
	}

	/**
	 * Only the process that left the [record]ed screen can be described by it: a later process started
	 * without a screen, such as for an incoming message, has none. Neither can an app killed while on screen;
	 * a perceptible app is no longer on screen, so it keeps the screen it left.
	 */
	fun backgroundScreenAt(exit: SystemExit, record: BackgroundScreen?): BackgroundScreen? =
		record?.takeIf { leftBefore(exit, it.pid, it.since) }

	/** A transfer's progress describes the exit under the same rule as [backgroundScreenAt]. */
	fun transferAt(exit: SystemExit, record: TransferProgress?): TransferProgress? =
		record?.takeIf { leftBefore(exit, it.pid, it.since) }

	/** Store downloads describe the exit under the same rule as [backgroundScreenAt]. */
	fun storeDownloadsAt(exit: SystemExit, record: StoreDownloads?): StoreDownloads? =
		record?.takeIf { leftBefore(exit, it.pid, it.since) }

	private fun leftBefore(exit: SystemExit, pid: Int, since: Long) =
		exit.pid == pid && exit.importance > IMPORTANCE_VISIBLE && exit.timestamp >= since

	/** Missing or inconsistent context never supplies guessed screen names or elapsed times. */
	fun foregroundScreenAt(exit: SystemExit, record: ForegroundScreen?): ForegroundScreen? =
		record?.takeIf {
			it.pid > 0 && exit.pid == it.pid && exit.importance <= IMPORTANCE_VISIBLE &&
				it.processStartedAt > 0 && it.since >= it.processStartedAt && exit.timestamp >= it.since
		}

	/**
	 * The start of the process that exited. Its own mark must have its pid, come from the boot the exit
	 * happened in, and start between the exit before it and this exit (a reused pid's older mark does not),
	 * and exactly one start record of its process name must have been forked within the mark's times on
	 * either clock. None otherwise.
	 */
	fun startOf(
		exit: SystemExit, exits: List<SystemExit>, marks: List<ProcessStartMark>, starts: List<ProcessStart>,
		currentPid: Int, boot: Boot,
	): ExitStart? {
		if (exit.pid <= 0 || exit.pid == currentPid) return null
		val mark = marks.singleOrNull { it.pid == exit.pid } ?: return null
		if (!sameBoot(mark, exit, boot)) return null
		val previousExit = exits.filter { it.processName == exit.processName && it.timestamp < exit.timestamp }
			.maxOfOrNull { it.timestamp }
		if (mark.startedAt > exit.timestamp || (previousExit != null && mark.startedAt < previousExit - START_SLACK_MS)) return null
		val start = starts.singleOrNull { start ->
			start.processName == exit.processName && start.forkedAtNs?.let { forked ->
				val ms = forked / 1_000_000
				mark.uptimeMs.widened().contains(ms) || mark.elapsedMs.widened().contains(ms)
			} == true
		} ?: return null
		return ExitStart(start, mark.startedAt)
	}

	/**
	 * Whether the mark and the exit belong to one boot. A mark of this boot is; a mark of the boot before
	 * is when the exit happened before this boot began, as it happened after the mark's start. An older
	 * boot's mark, or a boot count that could not be read, cannot be placed.
	 */
	private fun sameBoot(mark: ProcessStartMark, exit: SystemExit, boot: Boot): Boolean = when {
		mark.boot < 0 || boot.count < 0 -> false
		mark.boot == boot.count -> true
		else -> mark.boot == boot.count - 1 && exit.timestamp < boot.startedAt
	}

	private fun LongRange.widened() = (first - START_SLACK_MS)..(last + START_SLACK_MS)

	// The system and the process read their clocks a moment apart, and an exit is recorded as its process dies.
	private const val START_SLACK_MS = 100L

	// ApplicationStartInfo values, named so a report can be read without the constants at hand.
	fun startReason(reason: Int): String = startReasons.getOrElse(reason) { "unknown_$reason" }

	fun startComponent(component: Int): String = when (component) {
		1 -> "activity"
		2 -> "broadcast"
		3 -> "content_provider"
		4 -> "service"
		5 -> "other"
		else -> "unknown_$component"
	}

	fun startState(state: Int): String = when (state) {
		0 -> "started"
		1 -> "error"
		2 -> "first_frame_drawn"
		else -> "unknown_$state"
	}

	private val startReasons = listOf(
		"alarm", "backup", "boot_complete", "broadcast", "content_provider", "job", "launcher",
		"launcher_recents", "other", "push", "service", "start_activity",
	)

	fun select(history: List<SystemExit>, lastProcessed: Long?, now: Long, lmkSupported: Boolean): SystemExitBatch {
		// Establish a baseline on upgrade rather than reporting old exits retroactively.
		if (lastProcessed == null) return SystemExitBatch(emptyList(), now)
		val newer = history.filter { it.timestamp > lastProcessed }
		// ANRs and native crashes each have their own allowance so that a run of them cannot crowd out other
		// exits, and vice versa.
		val reports = newer.filter { shouldReport(it, lmkSupported) }
			.groupBy { if (it.reason == ANR || it.reason == CRASH_NATIVE) it.reason else null }.values
			.flatMap { group -> group.sortedByDescending { it.timestamp }.take(MAX_REPORTS) }
		// Crashlytics keeps only the newest errors recorded in a session (eight by default). Native crashes go first so that
		// they are the ones dropped: Crashlytics has already reported each of them with its own native report.
		return SystemExitBatch(
			reports.sortedWith(compareBy<SystemExit> { it.reason != CRASH_NATIVE }.thenByDescending { it.timestamp }),
			newer.maxOfOrNull { it.timestamp } ?: lastProcessed,
		)
	}
}
