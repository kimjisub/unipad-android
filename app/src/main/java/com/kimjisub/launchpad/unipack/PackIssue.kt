package com.kimjisub.launchpad.unipack

/** A pack author's input, separate from the unchanged diagnostic kept in logs. */
data class PackIssue(
	val file: PackFile,
	val fileName: String = file.displayName,
	val lineNumber: Int? = null,
	val line: String = "",
	val reason: Reason = Reason.FORMAT,
) {
	enum class Reason { FORMAT, MISSING_SOUND, MISSING_FILE, MISSING_VALUE }
}

enum class PackFile(val displayName: String, val guidePath: String) {
	INFO("info", "info"), KEY_SOUND("keySound", "key-sound"),
	KEY_LED("keyLED", "key-led"), AUTO_PLAY("autoPlay", "auto-play"),
}
