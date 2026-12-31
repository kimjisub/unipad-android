package com.kimjisub.launchpad.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.unit.Density
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import com.kimjisub.launchpad.ui.theme.Red
import kotlin.math.roundToInt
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.progressBarRangeInfo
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

/** Below this height the rail leaves the logo out, so its tabs and tools fit without scrolling. */
private val RailLogoMinHeight = 480.dp

/** The main screen's tabs, in the order they stand on the rail. */
enum class MainTab { LIBRARY, STORE, SETTINGS }

/** The library's own tools, shown on the rail while the library tab is open. */
class MainRailTools(
	/** False while there are no packs: there is nothing to search or sort, only to import. */
	val canSearchAndSort: Boolean,
	val searchOpen: Boolean,
	val sortTitles: List<Int>,
	val sortMethod: Int,
	val sortDescending: Boolean,
	val onSearchClick: () -> Unit,
	val onSortChoice: (Int) -> Unit,
	val onImportClick: () -> Unit,
)

/**
 * What the store tab says about downloads. Its ring is drawn only while another tab is open: the open
 * store shows each download in its own row.
 */
sealed interface StoreRailState {
	data object Idle : StoreRailState
	/** A download runs; [fraction] is the share received, then the share decoded, or null while unknown. */
	data class Downloading(val fraction: Float?) : StoreRailState
	/** A download failed while another tab was open; cleared when the store is opened. */
	data object Failed : StoreRailState
}

/**
 * The app's tab bar, top to bottom: the library and store tabs, the library's tools while the library
 * is open, and the settings tab at the bottom. It stays put while the tabs change what is beside it.
 * On a short window (640×360 with large text) it scrolls, so settings stays reachable.
 */
@Composable
fun MainRail(
	selectedTab: MainTab,
	onTabSelect: (MainTab) -> Unit,
	tools: MainRailTools?,
	store: StoreRailState,
	modifier: Modifier = Modifier,
	locked: Boolean = false,
) {
	val tabTops = remember { mutableStateMapOf<MainTab, Float>() }
	var railCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
	val density = LocalDensity.current
	val searchButtonRequester = remember { BringIntoViewRequester() }
	// Read as one group, top to bottom, before the content beside it.
	BoxWithConstraints(modifier.fillMaxHeight().width(64.dp).semantics { isTraversalGroup = true }.testTag("main_rail")) {
		val railHeight = maxHeight
		LaunchedEffect(railHeight, tools?.searchOpen) {
			if (tools?.searchOpen == true) {
				// Wait for the shorter viewport to place the button before revealing it.
				withFrameNanos { }
				searchButtonRequester.bringIntoView()
			}
		}
		val showLogo = railHeight >= RailLogoMinHeight
		Box(
			Modifier
				.verticalScroll(rememberScrollState())
				.heightIn(min = railHeight)
				.width(64.dp)
				.onGloballyPositioned { railCoordinates = it },
		) {
			Column(
				modifier = Modifier
					.heightIn(min = railHeight)
					.width(64.dp)
					.padding(vertical = 12.dp)
					.selectableGroup(),
				horizontalAlignment = Alignment.CenterHorizontally,
				verticalArrangement = Arrangement.SpaceBetween,
			) {
				val tab: @Composable (MainTab, Int, Int) -> Unit = { t, icon, label ->
					RailTab(
						tab = t,
						icon = icon,
						label = stringResource(label),
						selected = selectedTab == t,
						enabled = !locked,
						onClick = { onTabSelect(t) },
						badge = if (t == MainTab.STORE) store else StoreRailState.Idle,
						modifier = Modifier.onGloballyPositioned { coordinates ->
							railCoordinates?.let { rail -> tabTops[t] = rail.localPositionOf(coordinates, Offset.Zero).y }
						},
					)
				}
				Column(
					horizontalAlignment = Alignment.CenterHorizontally,
					verticalArrangement = Arrangement.spacedBy(8.dp),
				) {
					// The logo sits in the same 48dp cell as the buttons, so every step down the rail is equal.
					// It is decoration, shown only where the rail has room to spare.
					if (showLogo) Box(Modifier.size(MainTouchSize), contentAlignment = Alignment.Center) {
						Image(
							painter = painterResource(R.drawable.ic_launcher_foreground),
							contentDescription = null,
							contentScale = ContentScale.Fit,
							modifier = Modifier.size(40.dp).scale(1.45f),
						)
					}
					tab(MainTab.LIBRARY, R.drawable.sym_library_music, R.string.main_tab_library)
					tab(MainTab.STORE, R.drawable.sym_shopping_basket, R.string.store)
					if (tools != null) {
						Box(
							Modifier
								.padding(vertical = 2.dp)
								.width(32.dp)
								.height(1.dp)
								.background(MaterialTheme.colorScheme.outlineVariant),
						)
						if (tools.canSearchAndSort) {
							RailButton(
								icon = if (tools.searchOpen) R.drawable.sym_close else R.drawable.sym_search,
								label = stringResource(R.string.transfer_search),
								open = tools.searchOpen,
								onClick = tools.onSearchClick,
								modifier = Modifier.bringIntoViewRequester(searchButtonRequester),
							)
							SortButton(tools.sortTitles, tools.sortMethod, tools.sortDescending, tools.onSortChoice)
						}
						RailButton(R.drawable.sym_folder_open, stringResource(R.string.import_unipack), tools.onImportClick)
					}
				}
				Box(Modifier.padding(top = 8.dp)) {
					tab(MainTab.SETTINGS, R.drawable.sym_settings, R.string.setting)
				}
			}
			// One bar beside the chosen tab, sliding to the next one rather than jumping.
			val target = tabTops[selectedTab]
			if (target != null) {
				val barTop by animateFloatAsState(
					targetValue = target,
					animationSpec = tween(TabBarSlideMs, easing = MainEasing),
					label = "tabBar",
				)
				Box(
					Modifier
						.offset { IntOffset(with(density) { 8.dp.roundToPx() }, (barTop + with(density) { 14.dp.toPx() }).roundToInt()) }
						.width(3.dp)
						.height(20.dp)
						.background(PadCyan, RoundedCornerShape(2.dp)),
				)
			}
		}
	}
}

private const val TabBarSlideMs = 200
internal const val DisabledAlpha = 0.38f

/** Decelerating, without overshoot: the main screen's one motion curve. */
internal val MainEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

internal const val TabFadeOutMs = 90
internal const val TabFadeInDelayMs = 50
internal const val TabFadeInMs = 170
private val TabShift = 8.dp

/**
 * How the content beside the rail changes: the old tab fades out, then the new one fades in while
 * settling [TabShift] from the side of the rail it lies on, below for a tab further down.
 */
fun mainTabTransition(from: MainTab, to: MainTab, density: Density): ContentTransform {
	val shift = with(density) { TabShift.roundToPx() } * if (to.ordinal > from.ordinal) 1 else -1
	val enter = fadeIn(tween(TabFadeInMs, TabFadeInDelayMs, MainEasing)) +
		slideInVertically(tween(TabFadeInMs, TabFadeInDelayMs, MainEasing)) { shift }
	val exit = fadeOut(tween(TabFadeOutMs, easing = MainEasing))
	return enter togetherWith exit
}

private val SubScreenShift = 16.dp

/**
 * How a screen inside a tab (themes in the settings) opens and closes: with the same timing as a tab
 * change, the new content settles [SubScreenShift] from the right when going in and from the left
 * when coming back.
 */
fun subScreenTransition(goingIn: Boolean, density: Density): ContentTransform {
	val shift = with(density) { SubScreenShift.roundToPx() } * if (goingIn) 1 else -1
	val enter = fadeIn(tween(TabFadeInMs, TabFadeInDelayMs, MainEasing)) +
		slideInHorizontally(tween(TabFadeInMs, TabFadeInDelayMs, MainEasing)) { shift }
	val exit = fadeOut(tween(TabFadeOutMs, easing = MainEasing))
	return enter togetherWith exit
}

/**
 * A tab: read as "<name>, tab, selected" by a screen reader. The chosen one has the lighter cell and a
 * cyan icon; the bar beside it is drawn by the rail so it can slide.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RailTab(
	tab: MainTab,
	@DrawableRes icon: Int,
	label: String,
	selected: Boolean,
	enabled: Boolean,
	onClick: () -> Unit,
	badge: StoreRailState,
	modifier: Modifier = Modifier,
) {
	val interaction = remember { MutableInteractionSource() }
	val pressed by interaction.collectIsPressedAsState()
	val colors = MaterialTheme.colorScheme
	// The red dot is not left to colour alone: a screen reader hears the failure with the tab's name.
	val failed = if (badge is StoreRailState.Failed) stringResource(R.string.failed) else null
	NamedOnLongPress(label) { showName ->
		Box(
			modifier = modifier
				.size(MainTouchSize)
				.focusRing(RailButtonShape)
				.clip(RailButtonShape)
				.background(
					when {
						selected -> colors.surfaceContainerHighest
						pressed -> colors.surfaceVariant
						else -> Color.Transparent
					},
				)
				// Dimmed and held while something in a tab must not be left (a running transfer).
				.alpha(if (enabled) 1f else DisabledAlpha)
				.combinedClickable(
					interactionSource = interaction,
					indication = ripple(color = colors.onSurface),
					enabled = enabled,
					role = Role.Tab,
					onLongClick = showName,
					onClick = onClick,
				)
				.semantics {
					contentDescription = label
					this.selected = selected
					if (failed != null) stateDescription = failed
					// The open store draws no ring, but a screen reader still hears the tab's progress.
					if (selected && badge is StoreRailState.Downloading) {
						progressBarRangeInfo = badge.fraction?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
					}
				}
				.testTag("main_tab_${tab.name.lowercase()}"),
			contentAlignment = Alignment.Center,
		) {
			if (badge is StoreRailState.Downloading && !selected) {
				val ring = Modifier.size(34.dp)
				val fraction = badge.fraction
				if (fraction == null) CircularProgressIndicator(ring, color = PadCyan, strokeWidth = 2.dp)
				// The track shows a download has begun before any of it has arrived.
				else CircularProgressIndicator({ fraction }, ring, color = PadCyan, strokeWidth = 2.dp, trackColor = colors.surfaceVariant)
			}
			Icon(
				painterResource(icon),
				contentDescription = null,
				tint = when {
					selected -> PadCyan
					pressed -> colors.onSurface
					else -> colors.onSurfaceVariant
				},
				modifier = Modifier.size(24.dp),
			)
			if (badge is StoreRailState.Failed) Box(
				Modifier
					.align(Alignment.TopEnd)
					.padding(top = 9.dp, end = 9.dp)
					.size(8.dp)
					.background(Red, CircleShape),
			)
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
	modifier: Modifier = Modifier,
	open: Boolean = false,
	state: String? = null,
) {
	val interaction = remember { MutableInteractionSource() }
	val pressed by interaction.collectIsPressedAsState()
	val colors = MaterialTheme.colorScheme
	NamedOnLongPress(label) { showName ->
		Box(
			modifier = modifier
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
