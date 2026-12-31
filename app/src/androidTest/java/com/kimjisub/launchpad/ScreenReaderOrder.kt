package com.kimjisub.launchpad

import android.app.UiAutomation
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.platform.app.InstrumentationRegistry

/**
 * The items a screen reader steps through when the person swipes forward, and what it says for each,
 * read from the accessibility tree of the active window.
 *
 * Follows TalkBack's rules: an item is a visible node that can be acted on or that Compose marks as
 * screen-reader focusable, or a node with something to say that no such item already speaks for.
 * Its name is its content description, else its text, else what its unfocusable descendants say,
 * each followed by its state. The order is the tree order, rearranged by each node's traversal-before
 * link, which Compose sets to the next item in reading order.
 *
 * State and screen-reader focusability are read through [AccessibilityNodeInfoCompat], as TalkBack
 * does: before Android 11 and 9 they travel in the node's extras rather than in their own fields.
 */
object ScreenReaderOrder {
    /**
     * [tag] is the node's Compose test tag or view id, if it has one. [labelOutOfView] is true for an item
     * with no [name] whose label exists but is not on screen: a list scrolled to a sliver of the item.
     */
    data class Stop(val name: String, val actionable: Boolean, val tag: String?, val bounds: Rect, val labelOutOfView: Boolean) {
        override fun toString() = "\"$name\"${if (actionable) " (action)" else ""} ${tag ?: ""} $bounds"
    }

    /**
     * Compose links its items in reading order only while a screen reader runs, so a screen whose
     * reading order differs from its layout order must be read with one enabled, through an
     * [automation] connection that does not suppress it.
     */
    fun read(timeoutMs: Long = 5000L, automation: UiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation): List<Stop> {
        val nodes = items(activeRoot(timeoutMs, automation))
        return ordered(nodes).map { node ->
            val name = spokenName(node)
            Stop(name, isActionable(node), node.viewIdResourceName, Rect().also(node::getBoundsInScreen),
                labelOutOfView = name.isBlank() && hasLabelOutOfView(node))
        }
    }

    fun activeRoot(
        timeoutMs: Long = 5000L,
        automation: UiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation,
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            automation.rootInActiveWindow?.let { return it }
            check(SystemClock.uptimeMillis() < deadline) { "No active window to read" }
            SystemClock.sleep(100)
        }
    }

    private fun items(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo, speakingAncestor: Boolean) {
            // The automation connection serves nodes from its cache, which only the app's change events
            // clear. Compose sends none while no accessibility service is enabled, as in these tests or
            // while an automation connection without FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES holds
            // TalkBack off, so the update notice was read with its earlier text after it had changed.
            node.refresh()
            if (!node.isVisibleToUser) return
            val item = if (isFocusable(node)) true else !speakingAncestor && hasOwnSpeech(node)
            if (item) found += node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { visit(it, speakingAncestor || isFocusable(node)) }
            }
        }
        visit(root, speakingAncestor = false)
        return found
    }

    /**
     * Each traversal-before chain starts where the tree order first reaches it. A link to a node that is
     * not an item (a container with nothing to say, or an item scrolled out of view) is followed on to
     * the next item, as TalkBack passes through such nodes instead of ending the chain there.
     */
    private fun ordered(nodes: List<AccessibilityNodeInfo>): List<AccessibilityNodeInfo> {
        fun nextItem(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val passed = mutableSetOf<AccessibilityNodeInfo>()
            var target = node.traversalBefore
            while (target != null && passed.add(target)) {
                nodes.find { it == target }?.let { return it }
                target = target.traversalBefore
            }
            return null
        }
        val next = nodes.associateWith(::nextItem)
        val linked = next.values.filterNotNull().toSet()
        val result = mutableListOf<AccessibilityNodeInfo>()
        for (head in nodes.filter { it !in linked }) {
            var current: AccessibilityNodeInfo? = head
            while (current != null && current !in result) {
                result += current
                current = next[current]
            }
        }
        nodes.filter { it !in result }.forEach { result += it }
        return result
    }

    private fun isActionable(node: AccessibilityNodeInfo) =
        node.isClickable || node.isLongClickable || node.isFocusable ||
            node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK || it.id == AccessibilityNodeInfo.ACTION_LONG_CLICK }

    private fun isFocusable(node: AccessibilityNodeInfo) =
        isActionable(node) || AccessibilityNodeInfoCompat.wrap(node).isScreenReaderFocusable

    private fun hasOwnSpeech(node: AccessibilityNodeInfo) = ownName(node) != null || state(node) != null

    internal fun spokenName(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<CharSequence>()
        ownName(node)?.let { parts += it } ?: collectDescendantSpeech(node, parts)
        state(node)?.let { parts += it }
        return parts.joinToString(", ")
    }

    private fun collectDescendantSpeech(node: AccessibilityNodeInfo, into: MutableList<CharSequence>) {
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            child.refresh()
            if (!child.isVisibleToUser || isFocusable(child)) continue
            ownName(child)?.let { into += it } ?: collectDescendantSpeech(child, into)
            state(child)?.let { into += it }
        }
    }

    private fun hasLabelOutOfView(node: AccessibilityNodeInfo): Boolean = (0 until node.childCount).any { i ->
        val child = node.getChild(i)
        child != null && !isFocusable(child) && (!child.isVisibleToUser && ownName(child) != null || hasLabelOutOfView(child))
    }

    private fun ownName(node: AccessibilityNodeInfo): CharSequence? =
        node.contentDescription?.takeIf { it.isNotBlank() } ?: node.text?.takeIf { it.isNotBlank() }

    private fun state(node: AccessibilityNodeInfo): CharSequence? =
        AccessibilityNodeInfoCompat.wrap(node).stateDescription?.takeIf { it.isNotBlank() }
}
