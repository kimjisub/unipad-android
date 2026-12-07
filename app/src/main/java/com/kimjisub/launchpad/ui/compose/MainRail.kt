package com.kimjisub.launchpad.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.PadCyan
import kotlinx.coroutines.launch

/** Every control on the main screen is at least this big to touch, whatever its drawn size. */
internal val MainTouchSize = 48.dp

private val RailButtonShape = RoundedCornerShape(12.dp)

/**
 * The main screen's tools in one column, top to bottom: search, sort, store, import and, at the
 * bottom, settings. On a short window (640×360 with large text) it scrolls, so settings stays
 * reachable instead of being cut off.
 */
@Composable
fun MainRail(
	searchOpen: Boolean,
	sortTitles: List<Int>,
	sortMethod: Int,
	sortDescending: Boolean,
	onSearchClick: () -> Unit,
	onSortChoice: (Int) -> Unit,
	onStoreClick: () -> Unit,
	onImportClick: () -> Unit,
	onSettingsClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	// Read as one group, top to bottom, before the panel and the list beside it.
	BoxWithConstraints(modifier.fillMaxHeight().width(64.dp).semantics { isTraversalGroup = true }.testTag("main_rail")) {
		Column(
			modifier = Modifier
				.verticalScroll(rememberScrollState())
				.heightIn(min = maxHeight)
				.width(64.dp)
				.padding(vertical = 12.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.SpaceBetween,
		) {
			Column(
				horizontalAlignment = Alignment.CenterHorizontally,
				verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				// The logo sits in the same 48dp cell as the buttons, so every step down the rail is equal.
				// The information panel names the logo; here it is decoration.
				Box(Modifier.size(MainTouchSize), contentAlignment = Alignment.Center) {
					Image(
						painter = painterResource(R.drawable.ic_launcher_foreground),
						contentDescription = null,
						contentScale = ContentScale.Fit,
						modifier = Modifier.size(40.dp).scale(1.45f),
					)
				}
				RailButton(
					icon = if (searchOpen) R.drawable.sym_close else R.drawable.sym_search,
					label = stringResource(R.string.transfer_search),
					open = searchOpen,
					onClick = onSearchClick,
				)
				SortButton(sortTitles, sortMethod, sortDescending, onSortChoice)
				RailButton(R.drawable.sym_shopping_basket, stringResource(R.string.store), onStoreClick)
				RailButton(R.drawable.sym_folder_open, stringResource(R.string.import_unipack), onImportClick)
			}
			Box(Modifier.padding(top = 8.dp)) {
				RailButton(R.drawable.sym_settings, stringResource(R.string.setting), onSettingsClick)
			}
		}
	}
}

/**
 * One menu of the sort choices. Choosing another one sorts by it in its usual direction; choosing the
 * one already in use turns the direction around, so a change of direction takes no more taps than
 * picking a choice.
 */
@Composable
private fun SortButton(
	titles: List<Int>,
	method: Int,
	descending: Boolean,
	onChoice: (Int) -> Unit,
) {
	var open by remember { mutableStateOf(false) }
	val methodName = titles.getOrNull(method)?.let { stringResource(it) }.orEmpty()
	val orderName = stringResource(if (descending) R.string.sort_descending else R.string.sort_ascending)
	Box {
		RailButton(
			icon = R.drawable.sym_sort,
			label = stringResource(R.string.sort_order),
			onClick = { open = true },
			open = open,
			state = "$methodName, $orderName",
		)
		DropdownMenu(
			expanded = open,
			onDismissRequest = { open = false },
			offset = DpOffset(60.dp, (-48).dp),
			shape = RoundedCornerShape(12.dp),
			containerColor = MaterialTheme.colorScheme.surfaceVariant,
			shadowElevation = 0.dp,
			tonalElevation = 0.dp,
		) {
			titles.forEachIndexed { index, res ->
				val chosen = index == method
				MainMenuRow(
					icon = if (chosen) R.drawable.sym_check else null,
					text = stringResource(res),
					chosen = chosen,
					state = if (chosen) orderName else null,
					trailingIcon = if (!chosen) null
					else if (descending) R.drawable.sym_arrow_downward else R.drawable.sym_arrow_upward,
				) {
					onChoice(index)
					open = false
				}
			}
		}
	}
}

@Composable
internal fun MainMenuRow(
	@DrawableRes icon: Int?,
	text: String,
	chosen: Boolean = false,
	state: String? = null,
	@DrawableRes trailingIcon: Int? = null,
	onClick: () -> Unit,
) {
	val muted = MaterialTheme.colorScheme.onSurfaceVariant
	DropdownMenuItem(
		text = { Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface) },
		leadingIcon = {
			Box(Modifier.size(20.dp)) {
				if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp), tint = muted)
			}
		},
		trailingIcon = trailingIcon?.let { { Icon(painterResource(it), null, Modifier.size(20.dp), tint = muted) } },
		onClick = onClick,
		modifier = Modifier
			.heightIn(min = MainTouchSize)
			.semantics {
				// Only the choice in use says so; the others say nothing rather than "not selected".
				if (chosen) selected = true
				if (state != null) stateDescription = state
			},
	)
}

/** Open: lighter cell, cyan icon and the same cyan bar the selected pack row has. Pressed: lighter cell. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RailButton(
	@DrawableRes icon: Int,
	label: String,
	onClick: () -> Unit,
	open: Boolean = false,
	state: String? = null,
) {
	val interaction = remember { MutableInteractionSource() }
	val pressed by interaction.collectIsPressedAsState()
	val colors = MaterialTheme.colorScheme
	NamedOnLongPress(label) { showName ->
		Box(
			modifier = Modifier
				.size(MainTouchSize)
				.focusRing(RailButtonShape)
				.clip(RailButtonShape)
				.background(
					when {
						pressed -> colors.surfaceVariant
						open -> colors.surfaceContainerHighest
						else -> Color.Transparent
					},
				)
				.combinedClickable(
					interactionSource = interaction,
					indication = ripple(color = colors.onSurface),
					role = Role.Button,
					onLongClick = showName,
					onClick = onClick,
				)
				.semantics {
					contentDescription = label
					if (open) selected = true
					if (state != null) stateDescription = state
				},
			contentAlignment = Alignment.Center,
		) {
			if (open) Box(
				Modifier
					.align(Alignment.CenterStart)
					.width(4.dp)
					.height(24.dp)
					.background(PadCyan, RoundedCornerShape(2.dp)),
			)
			Icon(
				painterResource(icon),
				contentDescription = null,
				tint = when {
					open -> PadCyan
					pressed -> colors.onSurface
					else -> colors.onSurfaceVariant
				},
				modifier = Modifier.size(24.dp),
			)
		}
	}
}

/** An icon's name shown on long press, for people who do not know the icon. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NamedOnLongPress(
	name: String,
	position: TooltipAnchorPosition = TooltipAnchorPosition.Right,
	content: @Composable (showName: () -> Unit) -> Unit,
) {
	val state = rememberTooltipState()
	val scope = rememberCoroutineScope()
	// The control itself calls showName on long press. Left to the tooltip, the long press would be a
	// second, nameless item wrapped around the control that a screen reader stops on.
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(position),
		tooltip = {
			PlainTooltip(
				containerColor = MaterialTheme.colorScheme.surfaceVariant,
				contentColor = MaterialTheme.colorScheme.onSurface,
			) { Text(name, fontSize = 13.sp) }
		},
		state = state,
		enableUserInput = false,
	) { content { scope.launch { state.show() } } }
}
