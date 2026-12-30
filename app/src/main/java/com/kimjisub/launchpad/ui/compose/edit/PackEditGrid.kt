package com.kimjisub.launchpad.ui.compose.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.ui.theme.PlayPalette
import com.kimjisub.launchpad.unipack.edit.PadPlace
import com.kimjisub.launchpad.viewmodel.PackEditViewModel
import com.kimjisub.launchpad.viewmodel.Placing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val PadWithSound = Color(0xFF283A54)
internal val PadPlain = Color(0xFF222E42)
internal val PadEmptyLine = Color(0xFF3A4B68)
internal val PadLabel = Color(0xFFC9D4E5)

/** What one pad shows. [after] counts the steps from the chosen one, 0 for the chosen one itself. */
private data class PadLook(
	val description: String,
	val selected: Boolean,
	val label: String = "",
	val count: Int = 0,
	val empty: Boolean = false,
	val step: Int? = null,
	val after: Int = 0,
	/** A press puts here what is being placed. */
	val target: Boolean = false,
)

/** The pack's own grid; `buttonX` rows from the top and `buttonY` columns from the left. */
@Composable
internal fun EditPadGrid(vm: PackEditViewModel, cell: Float, modifier: Modifier) {
	val grid = vm.grid
	val placing = vm.structure.placing
	val target = placing != null && placing !is Placing.CopyChain
	val from = (placing as? Placing.CopyPad)?.from ?: (placing as? Placing.MovePad)?.from
	val step = vm.steps.firstOrNull { it.id == vm.stepId }?.pad
	// Choosing a pad for a step takes knowing what the pads play.
	val sound = vm.tab == PackEditViewModel.Tab.SOUND || target
	val near = if (vm.tab == PackEditViewModel.Tab.AUTO_PLAY && !vm.recording) vm.nearSteps() else emptyMap()
	val chosen = near.values.minOrNull()
	Box(modifier.semantics { isTraversalGroup = true }.testTag("edit_grid")) {
		for (x in 0 until grid.rows) for (y in 0 until grid.columns) {
			val name = stringResource(R.string.pack_edit_pad, x + 1, y + 1)
			val look = if (sound) {
				val pad = PadPlace(vm.chain, x, y)
				val sounds = vm.sounds(pad)
				// A sound whose file is missing takes no turn, so it is not counted.
				val turns = sounds.count { it.file != null }
				val count = pluralStringResource(R.plurals.pack_edit_sound_count, turns, turns)
				val first = sounds.firstOrNull()?.mapped?.name?.let(::soundLabel)
				PadLook(
					description = if (first == null) "$name, ${stringResource(R.string.pack_edit_no_sound)}" else "$name, $first, $count",
					selected = pad == if (vm.tab == PackEditViewModel.Tab.SOUND) from ?: vm.pad else step,
					label = first.orEmpty(),
					count = turns,
					empty = first == null,
					target = target && pad != from,
				)
			} else {
				val index = near[x to y]
				PadLook(
					description = if (index == null) name else stringResource(R.string.pack_edit_step, index + 1, x + 1, y + 1),
					selected = index != null && index == chosen,
					step = index,
					after = if (index != null && chosen != null) index - chosen else 0,
				)
			}
			PadCell(vm, x, y, look, cell, Modifier.offset((cell * y).dp, (cell * x).dp))
		}
	}
}

/** A sound's name as a label: without its folder and extension. */
internal fun soundLabel(name: String): String = name.replace('\\', '/').substringAfterLast('/').let { it.substringBeforeLast('.', it).ifEmpty { it } }

@Composable
private fun PadCell(vm: PackEditViewModel, x: Int, y: Int, look: PadLook, cell: Float, modifier: Modifier) {
	val scope = rememberCoroutineScope()
	var pressed by remember { mutableStateOf(false) }
	val corner = (cell * 0.08f).coerceIn(1f, 6f).dp
	val shape = RoundedCornerShape(corner)
	Box(
		modifier
			.size(cell.dp)
			.padding((cell * 0.06f).dp)
			.focusRing(shape)
			.onKeyEvent { event ->
				if (event.key != Key.Enter && event.key != Key.Spacebar && event.key != Key.DirectionCenter && event.key != Key.NumPadEnter) return@onKeyEvent false
				// A held key repeats its down event; the pad is pressed once.
				if (event.type == KeyEventType.KeyDown && !pressed) {
					pressed = true
					vm.padDown(x, y)
				} else if (event.type == KeyEventType.KeyUp && pressed) {
					pressed = false
					vm.padUp(x, y)
				}
				true
			}
			.focusable()
			.pointerInput(vm, x, y) {
				awaitEachGesture {
					val down = awaitFirstDown(requireUnconsumed = false)
					down.consume()
					pressed = true
					vm.padDown(x, y, down.uptimeMillis)
					var up = down.uptimeMillis
					try {
						while (true) {
							val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
							up = change.uptimeMillis
							if (!change.pressed) break
							change.consume()
						}
					} finally {
						pressed = false
						vm.padUp(x, y, up)
					}
				}
			}
			// Outside the semantics below, which clears what is inside it.
			.testTag("edit_pad_${x + 1}_${y + 1}")
			.clearAndSetSemantics {
				contentDescription = look.description
				role = Role.Button
				selected = look.selected
				onClick {
					vm.padDown(x, y)
					scope.launch {
						delay(ScreenReaderHoldMs)
						vm.padUp(x, y)
					}
					true
				}
			}
			.drawBehind {
				val radius = CornerRadius(corner.toPx())
				val fill = when {
					look.step != null && look.after == 0 -> PlayPalette.accent
					look.step != null || (look.label.isNotEmpty()) -> PadWithSound
					look.empty -> Color.Transparent
					else -> PadPlain
				}
				if (fill != Color.Transparent) drawRoundRect(fill, cornerRadius = radius)
				if (look.empty) {
					val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
					drawRoundRect(PadEmptyLine, cornerRadius = radius, style = Stroke(1.dp.toPx(), pathEffect = dash))
				}
				if (look.step != null && look.after > 0) {
					drawRoundRect(PlayPalette.accent.copy(alpha = (1f - 0.2f * look.after).coerceAtLeast(0.2f)), cornerRadius = radius, style = Stroke(1.75.dp.toPx()))
				}
				if (look.target) drawRoundRect(PadCyan.copy(alpha = 0.6f), cornerRadius = radius, style = Stroke(1.dp.toPx()))
				if (pressed) drawRoundRect(Color.White.copy(alpha = 0.18f), cornerRadius = radius)
				if (look.selected && look.step == null) {
					// Around the pad, in the gap between pads, so it covers nothing of the label.
					val out = 1.5.dp.toPx()
					drawRoundRect(
						PadCyan,
						topLeft = Offset(-out, -out),
						size = Size(size.width + 2 * out, size.height + 2 * out),
						cornerRadius = CornerRadius(radius.x + out),
						style = Stroke(2.5.dp.toPx()),
					)
				}
			},
		contentAlignment = Alignment.Center,
	) {
		if (cell < LabelMinCell) return@Box
		if (look.step != null) {
			val number = (look.step + 1).toString()
			PadText(number, (cell * 0.34f * minOf(1f, 3f / number.length)).dp, if (look.after == 0) OnBrandOrange else Color.White, bold = look.after == 0)
		} else if (look.label.isNotEmpty()) {
			PadText(look.label, (cell * 0.21f).coerceIn(8f, 13f).dp, if (look.selected) Color.White else PadLabel)
			if (look.count > 1) PadText("×${look.count}", (cell * 0.19f).coerceIn(8f, 12f).dp, Color.White, bold = true, modifier = Modifier.align(Alignment.TopEnd).padding(end = 2.dp))
		}
	}
}

/** Sized to the pad, not to the text size setting: it has to fit inside it. */
@Composable
internal fun PadText(text: String, size: Dp, color: Color, modifier: Modifier = Modifier, bold: Boolean = false) {
	val sp = with(LocalDensity.current) { size.toSp() }
	Text(
		text,
		modifier = modifier,
		color = color,
		fontSize = sp,
		lineHeight = sp * 1.2f,
		fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
		maxLines = 1,
		softWrap = false,
		overflow = TextOverflow.Ellipsis,
	)
}

internal const val LabelMinCell = 26f

/** A screen reader's press has no length; a sound that lasts while held is let go after this. */
private const val ScreenReaderHoldMs = 600L

/** The chain buttons, down each column as on a Launchpad; those that do not fit are scrolled to. */
@Composable
internal fun EditChains(vm: PackEditViewModel, columns: Int, modifier: Modifier) {
	val chains = vm.grid.chains
	val rows = (chains + columns - 1) / columns
	Box(modifier.verticalScroll(rememberScrollState()).selectableGroup().semantics { isTraversalGroup = true }.testTag("edit_chains")) {
		Row {
			for (column in 0 until columns) Column {
				for (c in column * rows until minOf((column + 1) * rows, chains)) {
					val target = (vm.structure.placing as? Placing.CopyChain)?.let { it.from != c } == true
					ChainButton(c, c == vm.chain, target) { vm.chooseChain(c) }
				}
			}
		}
	}
}

@Composable
private fun ChainButton(chain: Int, chosen: Boolean, target: Boolean, onClick: () -> Unit) {
	val requester = remember { BringIntoViewRequester() }
	if (chosen) LaunchedEffect(Unit) { requester.bringIntoView() }
	val name = stringResource(R.string.cd_chain, chain + 1)
	val colors = MaterialTheme.colorScheme
	Box(
		Modifier
			.size(EditTouch)
			.bringIntoViewRequester(requester)
			.focusRing(CircleShape)
			.clip(CircleShape)
			.clickable(role = Role.Button, onClick = onClick)
			.semantics {
				contentDescription = name
				selected = chosen
			}
			.testTag("edit_chain_${chain + 1}")
			.padding(3.dp),
		contentAlignment = Alignment.Center,
	) {
		Box(
			Modifier
				.fillMaxSize()
				.background(Color.Transparent, CircleShape)
				.border(if (chosen) 3.dp else 1.5.dp, if (chosen) colors.onSurface else if (target) PadCyan else colors.surfaceVariant, CircleShape),
		)
		Text(
			(chain + 1).toString(),
			fontSize = 14.sp,
			color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
			modifier = Modifier.clearAndSetSemantics {},
		)
	}
}
