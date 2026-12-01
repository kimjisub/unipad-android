package com.kimjisub.launchpad.ui.compose

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Sizes of the main screen that follow the window width and the system text size. */
data class MainLayout(
	val sidebarWidth: Dp,
	/** No side panel: its actions move to a bar under the list. */
	val onePanel: Boolean,
	/** The sort button says only "Sort" rather than the current order. */
	val compactSort: Boolean,
	val titleMaxLines: Int,
	val playWidth: Dp,
	val gap: Dp,
) {
	companion object {
		/** Below this width the side panel narrows and the sort button shows only its name. */
		val SmallWidth = 720.dp
		/** The list's least width, per 1.0 of text size, before the side panel gives way to a bottom bar. */
		val ListMinWidth = 400.dp
		const val LARGE_TEXT_SCALE = 1.5f

		fun of(width: Dp, fontScale: Float): MainLayout {
			val small = width < SmallWidth
			val sidebarWidth = if (small) 164.dp else 208.dp
			val onePanel = width - sidebarWidth * fontScale < ListMinWidth * fontScale
			val largeText = fontScale >= LARGE_TEXT_SCALE
			return MainLayout(
				sidebarWidth = sidebarWidth,
				onePanel = onePanel,
				compactSort = small || onePanel || largeText,
				titleMaxLines = if (small || onePanel || fontScale > 1f) 2 else 1,
				playWidth = if (largeText) 104.dp else 78.dp,
				gap = if (small) 12.dp else 16.dp,
			)
		}
	}
}
