package com.kimjisub.launchpad.unipack.edit

/**
 * Undo and redo over whole states; the states share what did not change, so keeping them is cheap.
 * Edits given the same [merge][edit] key one after another (typing in one field) undo as one.
 */
class EditHistory<T : Any>(initial: T, private val limit: Int = 200) {
	private val undone = ArrayDeque<T>()
	private val done = ArrayDeque<T>()
	private var mergeKey: Any? = null

	var current: T = initial
		private set

	val canUndo: Boolean get() = done.isNotEmpty()
	val canRedo: Boolean get() = undone.isNotEmpty()

	fun edit(next: T, merge: Any? = null) {
		if (next === current) return
		if (merge == null || merge != mergeKey) {
			done.addLast(current)
			if (done.size > limit) done.removeFirst()
		}
		mergeKey = merge
		undone.clear()
		current = next
	}

	fun undo(): Boolean = step(done, undone)

	fun redo(): Boolean = step(undone, done)

	/** Changes the current state without a step of its own. */
	fun amend(next: T) {
		current = next
		mergeKey = null
	}

	private fun step(from: ArrayDeque<T>, to: ArrayDeque<T>): Boolean {
		val next = from.removeLastOrNull() ?: return false
		to.addLast(current)
		current = next
		mergeKey = null
		return true
	}
}
