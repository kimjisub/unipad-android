package com.kimjisub.launchpad.ui.compose.edit

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.compose.focusRing

/**
 * Rows of any height that change places by dragging the handle each [row] puts somewhere, or with the
 * arrow keys while a handle has the keyboard's focus. A row offers a screen reader [moveActions].
 */
@Composable
internal fun <T> ReorderColumn(items: List<T>, id: (T) -> Int, onMove: (Int, Int) -> Unit, row: @Composable (Int, T, handle: @Composable () -> Unit) -> Unit) {
	var dragged by remember { mutableStateOf<Int?>(null) }
	var offset by remember { mutableFloatStateOf(0f) }
	val heights = remember { mutableStateMapOf<Int, Int>() }
	val gap = with(LocalDensity.current) { RowGap.toPx() }
	val rows by rememberUpdatedState(items)
	fun height(index: Int) = (heights[id(rows[index])] ?: 0) + gap

	/** Where the dragged row was and would land now: past each row it covers more than half of. */
	fun places(): Pair<Int, Int>? {
		val from = rows.indexOfFirst { id(it) == dragged }
		if (from < 0) return null
		var to = from
		var left = offset
		while (to < rows.lastIndex && left > height(to + 1) / 2) left -= height(++to)
		while (to > 0 && left < -height(to - 1) / 2) left += height(--to)
		return from to to
	}
	val (from, to) = places() ?: (-1 to -1)
	Column {
		items.forEachIndexed { index, item ->
			key(id(item)) {
				val at by rememberUpdatedState(index)
				val aside = when {
					from < 0 || index == from -> 0f
					index in (from + 1)..to -> -height(from)
					index in to until from -> height(from)
					else -> 0f
				}
				Box(
					Modifier
						.zIndex(if (index == from) 1f else 0f)
						.graphicsLayer { translationY = if (index == from) offset else aside }
						.onSizeChanged { heights[id(item)] = it.height },
				) {
					row(index, item) {
						Box(
							Modifier
								.pointerInput(Unit) {
									detectVerticalDragGestures(
										onDragStart = { dragged = id(item); offset = 0f },
										onDragEnd = {
											val places = places()
											dragged = null
											offset = 0f
											if (places != null && places.first != places.second) onMove(places.first, places.second)
										},
										onDragCancel = { dragged = null; offset = 0f },
									) { change, amount ->
										change.consume()
										offset += amount
									}
								}
								.size(HandleWidth, EditTouch)
								.focusRing(RowShape)
								.onKeyEvent { event ->
									val target = when (event.key) {
										Key.DirectionUp -> at - 1
										Key.DirectionDown -> at + 1
										else -> return@onKeyEvent false
									}
									if (target !in rows.indices) return@onKeyEvent false
									if (event.type == KeyEventType.KeyDown) onMove(at, target)
									true
								}
								.focusable()
								.testTag("edit_handle_$index")
								.clearAndSetSemantics {},
							contentAlignment = Alignment.Center,
						) { Icon(painterResource(R.drawable.sym_drag_indicator), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
					}
				}
			}
			Spacer(Modifier.height(RowGap))
		}
	}
}

/** What a row at [index] of [count] offers a screen reader instead of dragging. */
@Composable
internal fun moveActions(index: Int, count: Int, onMove: (Int, Int) -> Unit): List<CustomAccessibilityAction> {
	val up = stringResource(R.string.pack_edit_move_up)
	val down = stringResource(R.string.pack_edit_move_down)
	return buildList {
		if (index > 0) add(CustomAccessibilityAction(up) { onMove(index, index - 1); true })
		if (index < count - 1) add(CustomAccessibilityAction(down) { onMove(index, index + 1); true })
	}
}

private val HandleWidth = 32.dp
