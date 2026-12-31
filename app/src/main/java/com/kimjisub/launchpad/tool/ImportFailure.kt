package com.kimjisub.launchpad.tool

import com.kimjisub.launchpad.analytics.UsageErrorType
import com.kimjisub.launchpad.manager.PackArchive

/** Why importing a picked pack file failed, as far as the person who picked it can act on it. */
enum class ImportFailure {
	/** The file could not be unpacked: a damaged archive or not a zip at all. */
	NOT_ZIP,

	/** The archive unpacked but lacks info or keySound, so it is not a UniPack. */
	NOT_UNIPACK,

	/** The picked file could not be opened or read. */
	CANNOT_OPEN,

	/** The archive holds more than one pack side by side, so there is no single pack to import. */
	MULTIPLE_PACKS,

	/** Anything else, such as a full disk or a pack whose info is malformed. */
	OTHER,
	;

	companion object {
		fun of(error: Throwable): ImportFailure = when {
			error is UniPackImporter.PickedFileUnreadableException -> CANNOT_OPEN
			generateSequence(error) { it.cause }.any { it is PackArchive.MultiplePacksException } -> MULTIPLE_PACKS
			error is UniPackImporter.UniPackCriticalErrorException -> if (error.notAPack) NOT_UNIPACK else OTHER
			UsageErrorType.classify(error) == UsageErrorType.CORRUPT_ARCHIVE -> NOT_ZIP
			else -> OTHER
		}
	}
}
