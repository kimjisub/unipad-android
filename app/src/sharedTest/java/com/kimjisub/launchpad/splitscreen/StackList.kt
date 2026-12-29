package com.kimjisub.launchpad.splitscreen

/**
 * The stack holding [task] in the output of `am stack list`. Each stack's header line comes before
 * its task lines; Android 9–11 head it `Stack id=`, Android 12 `RootTask id=`.
 */
internal fun stackOfTask(list: String, task: Int): Int {
	var stack: Int? = null
	list.lineSequence().map { it.trim() }.forEach { line ->
		STACK_HEADER.find(line)?.let { stack = it.groupValues[1].toInt() }
		if (line.startsWith("taskId=$task:")) return checkNotNull(stack) { "Task $task is listed before any stack:\n$list" }
	}
	throw AssertionError("Task $task is in no stack:\n$list")
}

/** Every stack id in the output of `am stack list`. */
internal fun stackIds(list: String): Set<Int> =
	list.lineSequence().mapNotNull { STACK_HEADER.find(it.trim())?.groupValues?.get(1)?.toInt() }.toSet()

/**
 * The stack header and task lines of `am stack list`, trimmed and in order, so each task follows
 * the stack that holds it; the other lines (configurations, activities) are left out.
 */
internal fun stackAndTaskLines(list: String): List<String> =
	list.lineSequence().map { it.trim() }.filter { STACK_HEADER.containsMatchIn(it) || it.startsWith("taskId=") }.toList()

private val STACK_HEADER = Regex("""^(?:Stack|RootTask) id=(\d+)""")
