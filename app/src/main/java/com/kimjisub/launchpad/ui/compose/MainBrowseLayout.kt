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
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Below this width the information panel goes under the list instead of beside it. The width is
 * what is left beside the navigation bar: a 640x360 phone keeps 592dp, where the panel beside the
 * list shows twice the rows it leaves under it, while split windows (546dp on a fold, about 410dp
 * on a phone) are narrower.
 */
internal val MainStackedBelow = 560.dp

internal fun mainPanelUnderList(width: Dp) = width < MainStackedBelow

/**
 * The panel's share beside the list, against the list's 1: narrow enough that pack titles keep at
 * least the width they had before the rail. Text is drawn at most 1.3 times its normal size.
 */
internal const val MainPanelWeight = 0.6f

/**
 * How tall the panel under the list is: two fifths of the window, but never so little that the
 * pack's title and the Play button no longer fit together, nor more than [MainStackedPanelMax] of it.
 */
internal fun mainStackedPanelHeight(height: Dp): Dp =
	maxOf(height * 0.4f, minOf(MainStackedPanelMin, height * MainStackedPanelMax))

private val MainStackedPanelMin = 200.dp
private const val MainStackedPanelMax = 0.55f

/**
 * A tab of the main screen beside the rail: the list in the middle and the information panel, with
 * its main action, on the right. A narrow window (split screen, a phone held upright)
 * puts the panel under the list; there, while the search keyboard is up, the panel steps aside so the
 * results keep the room left.
 *
 * With [panelStepsAside] a panel under the list is left out and the list takes its room.
 *
 * [bottomInsets] keep the rail and the panel above the navigation bar. The list is told whether it
 * reaches the bottom of the window, where it takes the bottom inset in its own padding so its last
 * rows can scroll above it.
 *
 * The list and the panel move between the two arrangements rather than being made again, so a
 * window crossing [MainStackedBelow] keeps the list's scroll position, the search field and the
 * panel's own state. A move still clears focus, so the list is told whether the panel is under it
 * and can take its focus back. Without [showPanel] the list has the whole room.
 */
@Composable
fun MainBrowseLayout(
	bottomInsets: WindowInsets,
	searchKeyboardOpen: Boolean,
	panel: @Composable (Modifier) -> Unit,
	list: @Composable (modifier: Modifier, reachesBottom: Boolean, panelUnder: Boolean) -> Unit,
	modifier: Modifier = Modifier,
	showPanel: Boolean = true,
	panelStepsAside: Boolean = false,
) {
	val currentList by rememberUpdatedState(list)
	val currentPanel by rememberUpdatedState(panel)
	BoxWithConstraints(modifier.fillMaxSize()) {
		// Made in the composition that places them: the measured width decides where they go.
		val movableList = remember {
			movableContentOf { listModifier: Modifier, reachesBottom: Boolean, panelUnder: Boolean ->
				currentList(listModifier, reachesBottom, panelUnder)
			}
		}
		val movablePanel = remember { movableContentOf { panelModifier: Modifier -> currentPanel(panelModifier) } }
		val panelUnder = mainPanelUnderList(maxWidth)
		val stackedPanelHeight = mainStackedPanelHeight(maxHeight)
		Row(Modifier.fillMaxSize()) {
			if (!panelUnder) {
				movableList(Modifier.weight(1f).fillMaxHeight(), true, false)
				if (showPanel) movablePanel(
					Modifier
						.weight(MainPanelWeight)
						.fillMaxHeight()
						.windowInsetsPadding(bottomInsets)
						.padding(start = 4.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
				)
			} else Column(Modifier.weight(1f).fillMaxHeight()) {
				val panelShown = showPanel && !searchKeyboardOpen && !panelStepsAside
				movableList(Modifier.weight(1f).fillMaxWidth(), !panelShown, true)
				if (panelShown) movablePanel(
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

/**
 * The main screen while the library is first read: the background alone, so neither the pack screen
 * nor the getting-started screen shows before it is known which one the library needs. A read that
 * takes longer than a moment shows progress.
 */
@Composable
fun MainLoading(modifier: Modifier = Modifier) {
	var slow by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) {
		delay(MainLoadingQuietMillis)
		slow = true
	}
	Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
		if (slow) CircularProgressIndicator()
	}
}

private const val MainLoadingQuietMillis = 500L
