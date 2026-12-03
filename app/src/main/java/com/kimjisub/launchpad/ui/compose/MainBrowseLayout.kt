package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Below this width the information panel goes under the list instead of beside it. The width is
 * what is left beside the navigation bar: a 640x360 phone keeps 592dp, where the panel beside the
 * list shows twice the rows it leaves under it, while split windows (546dp on a fold, about 410dp
 * on a phone) are narrower.
 */
internal val MainStackedBelow = 560.dp

internal fun mainPanelUnderList(width: Dp) = width < MainStackedBelow

/**
 * The panel's share beside the list, against the list's 1. Up to text 1.3 times the normal size it
 * stays narrow so pack titles keep at least the width they had before the rail; larger text needs
 * the wider panel to show dates and sizes whole, and cuts titles early anyway.
 */
internal fun mainPanelWeight(fontScale: Float): Float = if (fontScale > 1.3f) 0.8f else 0.6f

/**
 * How tall the panel under the list is: two fifths of the window, but never so little that the
 * pack's title and the Play button no longer fit together, nor more than [MainStackedPanelMax] of it.
 */
internal fun mainStackedPanelHeight(height: Dp): Dp =
	maxOf(height * 0.4f, minOf(MainStackedPanelMin, height * MainStackedPanelMax))

private val MainStackedPanelMin = 200.dp
private const val MainStackedPanelMax = 0.55f

/**
 * The main screen with packs: the tool rail on the left, the pack list in the middle and the
 * information panel, with Play, on the right. A narrow window (split screen, a phone held upright)
 * puts the panel under the list; there, while the search keyboard is up, the panel steps aside so the
 * results keep the room left.
 *
 * [bottomInsets] keep the rail and the panel above the navigation bar. The list is told whether it
 * reaches the bottom of the window, where it takes the bottom inset in its own padding so its last
 * rows can scroll above it.
 */
@Composable
fun MainBrowseLayout(
	bottomInsets: WindowInsets,
	searchKeyboardOpen: Boolean,
	rail: @Composable (Modifier) -> Unit,
	panel: @Composable (Modifier) -> Unit,
	list: @Composable (modifier: Modifier, reachesBottom: Boolean) -> Unit,
	modifier: Modifier = Modifier,
) {
	BoxWithConstraints(modifier.fillMaxSize()) {
		val panelUnder = mainPanelUnderList(maxWidth)
		val stackedPanelHeight = mainStackedPanelHeight(maxHeight)
		Row(Modifier.fillMaxSize()) {
			rail(Modifier.windowInsetsPadding(bottomInsets))
			if (!panelUnder) {
				list(Modifier.weight(1f).fillMaxHeight(), true)
				panel(
					Modifier
						.weight(mainPanelWeight(LocalDensity.current.fontScale))
						.fillMaxHeight()
						.windowInsetsPadding(bottomInsets)
						.padding(start = 4.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
				)
			} else Column(Modifier.weight(1f).fillMaxHeight()) {
				val showPanel = !searchKeyboardOpen
				list(Modifier.weight(1f).fillMaxWidth(), !showPanel)
				if (showPanel) panel(
					Modifier
						.fillMaxWidth()
						.height(stackedPanelHeight)
						.windowInsetsPadding(bottomInsets)
						.padding(start = 4.dp, top = 4.dp, end = 12.dp, bottom = 12.dp),
				)
			}
		}
	}
}
