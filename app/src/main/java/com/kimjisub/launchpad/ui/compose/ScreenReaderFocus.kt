package com.kimjisub.launchpad.ui.compose

import android.graphics.Rect
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull

/** How long an element may take to come on screen; the menu panel slides in for 300 ms. */
private const val HAND_OVER_LIMIT_NANOS = 2_000_000_000L

/**
 * Moves a running screen reader's focus to the element that holds the keyboard focus in this Compose
 * view. Screen readers do not all follow the keyboard focus by themselves (Samsung's TalkBack keeps its
 * focus where it was), so a page that hands its title the focus also hands it the screen reader.
 *
 * An element still off screen, as on a panel sliding in, cannot take the screen reader's focus, nor can
 * any element while the screen reader is still starting, so this waits for both, for a limited time. It
 * leaves the focus alone when the user moves either focus elsewhere meanwhile; cancel it when the page
 * closes. Does nothing when accessibility is off or nothing holds the keyboard focus.
 */
suspend fun View.moveScreenReaderFocusToFocused() {
	val accessibility = context.getSystemService(AccessibilityManager::class.java) ?: return
	if (!accessibility.isEnabled) return
	val provider = accessibilityNodeProvider ?: return
	val owner = (this as? RootForTest)?.semanticsOwner ?: return
	val heldAtStart = provider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
	// The keyboard focus is in the semantics from the next frame on.
	val start = withFrameNanos { it }
	val target = owner.focusedNode()?.id ?: return
	do {
		// Other accessibility services run without touch exploration, and only it gives elements this focus.
		if (accessibility.isTouchExplorationEnabled) {
			if (owner.focusedNode()?.id != target) return
			// An element off screen has no node here.
			val node = provider.createAccessibilityNodeInfo(target)
			if (node != null) {
				val held = provider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
				if (held == null || held == heldAtStart || held.isBehind(node))
					provider.performAction(target, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
				return
			}
		}
	} while (withFrameNanos { it } - start < HAND_OVER_LIMIT_NANOS)
}

private fun SemanticsOwner.focusedNode(): SemanticsNode? =
	getAllSemanticsNodes(mergingEnabled = true).firstOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }

/**
 * Whether this lies all around [other], as the scrim does around a panel. When the element it was on goes,
 * a screen reader puts its focus there by itself; that is not a place the user chose.
 */
private fun AccessibilityNodeInfo.isBehind(other: AccessibilityNodeInfo): Boolean {
	val mine = Rect().also(::getBoundsInScreen)
	val others = Rect().also(other::getBoundsInScreen)
	return mine != others && mine.contains(others)
}
