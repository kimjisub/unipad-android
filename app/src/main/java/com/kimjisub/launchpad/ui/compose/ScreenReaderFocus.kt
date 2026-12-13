package com.kimjisub.launchpad.ui.compose

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull

/**
 * Moves a running screen reader's focus to the element that holds the keyboard focus in this Compose
 * view. Screen readers do not all follow the keyboard focus by themselves (Samsung's TalkBack keeps its
 * focus where it was), so a page that hands its title the focus also hands it the screen reader.
 * Does nothing when no screen reader runs or nothing holds the focus.
 */
fun View.moveScreenReaderFocusToFocused() {
	val provider = accessibilityNodeProvider ?: return
	val owner = (this as? RootForTest)?.semanticsOwner ?: return
	val focused = owner.getAllSemanticsNodes(mergingEnabled = true)
		.firstOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true } ?: return
	provider.performAction(focused.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
}
