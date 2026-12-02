package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Below this width the information panel goes above the list instead of beside it. */
internal val MainStackedBelow = 600.dp

internal fun mainPanelAboveList(width: Dp) = width < MainStackedBelow

/**
 * The main screen with packs: the tool rail on the left, then the information panel and the pack
 * list. A narrow window (split screen, a phone held upright) puts the panel above the list; there,
 * while the search keyboard is up, the panel steps aside so the results keep the room left.
 *
 * [bottomInsets] keep the rail and a side panel above the navigation bar; the list takes the bottom
 * inset in its own padding so its last rows can scroll above it.
 */
@Composable
fun MainBrowseLayout(
	bottomInsets: WindowInsets,
	searchKeyboardOpen: Boolean,
	rail: @Composable (Modifier) -> Unit,
	panel: @Composable (Modifier) -> Unit,
	list: @Composable (Modifier) -> Unit,
	modifier: Modifier = Modifier,
) {
	BoxWithConstraints(modifier.fillMaxSize()) {
		val panelAbove = mainPanelAboveList(maxWidth)
		Row(Modifier.fillMaxSize()) {
			rail(Modifier.windowInsetsPadding(bottomInsets))
			if (!panelAbove) {
				panel(
					Modifier
						.weight(0.8f)
						.fillMaxHeight()
						.windowInsetsPadding(bottomInsets)
						.padding(start = 4.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
				)
				list(Modifier.weight(1f).fillMaxHeight())
			} else Column(Modifier.weight(1f).fillMaxHeight()) {
				if (!searchKeyboardOpen) panel(
					Modifier
						.weight(2f)
						.fillMaxWidth()
						.padding(start = 4.dp, top = 12.dp, end = 12.dp, bottom = 4.dp),
				)
				list(Modifier.weight(3f).fillMaxWidth())
			}
		}
	}
}
