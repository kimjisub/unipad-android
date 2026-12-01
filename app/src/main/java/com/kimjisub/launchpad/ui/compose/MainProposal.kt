package com.kimjisub.launchpad.ui.compose

import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.viewmodel.MainPackPanelViewModel
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel

/**
 * Proposal for the main screen redesign (landscape phone): an icon rail, quiet dark pack rows and a
 * pack panel. Colours follow design/DESIGN.md tokens; every icon is Material Symbols Outlined,
 * filled only for play and for "on".
 */
object ProposalColors {
	val Stage = Color(0xFF161E2B)
	val Surface = Color(0xFF1E2736)
	val SurfaceHigh = Color(0xFF283446)
	val SurfaceVariant = Color(0xFF414F66)
	val OnSurface = Color(0xFFFFFFFF)
	val Muted = Color(0xFFA6B4C9)
	val Orange = Color(0xFFFF8F00)
	val OnOrange = Color(0xFF1B1103)
	val Cyan = Color(0xFF00B8D4)
}

/** Prototype only: which layout is on screen. Long press on the rail's logo goes to the next one. */
enum class ProposalLayout {
	/** Rail, panel, list; the chosen row carries Play. */
	ListRight,

	/** Rail, list, panel; the panel carries Play. */
	PanelRight,

	/** [ListRight] with the place kept for the pack preview, playing; the preview itself does not exist. */
	PreviewPlaying,

	/** The same place, stopped. */
	PreviewStopped,
	;

	/** Null: no preview place; otherwise whether it shows as playing. */
	val preview: Boolean?
		get() = when (this) {
			PreviewPlaying -> true
			PreviewStopped -> false
			else -> null
		}

	val panelFirst get() = this != PanelRight
	val playInRow get() = this != PanelRight

	fun next() = entries[(ordinal + 1) % entries.size]
}

private val TouchSize = 48.dp
private val RowShape = RoundedCornerShape(8.dp)

// ---- Rail

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProposalRail(
	searchOpen: Boolean,
	sortTitles: List<Int>,
	sortMethod: Int,
	sortDescending: Boolean,
	onSearchClick: () -> Unit,
	onSortMethod: (Int) -> Unit,
	onSortOrder: (Boolean) -> Unit,
	onStoreClick: () -> Unit,
	onImportClick: () -> Unit,
	onSettingsClick: () -> Unit,
	onLogoLongClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Column(
		modifier = modifier
			.fillMaxHeight()
			.width(64.dp)
			.padding(vertical = 12.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		// The logo sits in the same 48dp cell as the buttons, so every step down the rail is equal.
		Box(
			Modifier.size(TouchSize).combinedClickable(
				interactionSource = null,
				indication = null,
				onLongClick = onLogoLongClick,
				onClick = {},
			),
			contentAlignment = Alignment.Center,
		) {
			Image(
				painter = painterResource(R.drawable.ic_launcher_foreground),
				contentDescription = stringResource(R.string.cd_logo),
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
		SortButton(sortTitles, sortMethod, sortDescending, onSortMethod, onSortOrder)
		RailButton(R.drawable.sym_shopping_basket, stringResource(R.string.store), onStoreClick)
		RailButton(R.drawable.sym_folder_open, stringResource(R.string.import_unipack), onImportClick)
		Spacer(Modifier.weight(1f))
		RailButton(R.drawable.sym_settings, stringResource(R.string.setting), onSettingsClick)
	}
}

@Composable
private fun SortButton(
	titles: List<Int>,
	method: Int,
	descending: Boolean,
	onMethod: (Int) -> Unit,
	onOrder: (Boolean) -> Unit,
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
			containerColor = ProposalColors.SurfaceVariant,
			shadowElevation = 0.dp,
			tonalElevation = 0.dp,
		) {
			titles.forEachIndexed { index, res ->
				MenuRow(
					icon = if (index == method) R.drawable.sym_check else null,
					text = stringResource(res),
					chosen = index == method,
				) { onMethod(index); open = false }
			}
			HorizontalDivider(color = ProposalColors.Muted.copy(alpha = 0.3f))
			MenuRow(
				icon = if (descending) R.drawable.sym_arrow_downward else R.drawable.sym_arrow_upward,
				text = orderName,
			) { onOrder(!descending) }
		}
	}
}

@Composable
private fun MenuRow(@DrawableRes icon: Int?, text: String, chosen: Boolean = false, onClick: () -> Unit) {
	DropdownMenuItem(
		text = {
			Text(
				text,
				fontSize = 14.sp,
				fontWeight = FontWeight.Normal,
				color = ProposalColors.OnSurface,
			)
		},
		leadingIcon = {
			Box(Modifier.size(20.dp)) {
				if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp), tint = ProposalColors.Muted)
			}
		},
		onClick = onClick,
		modifier = Modifier.semantics { selected = chosen },
	)
}

/**
 * Open: lighter cell, cyan icon and the same cyan bar the selected pack row has. Pressed: lighter cell.
 */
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
	NamedOnLongPress(label) {
		Box(
			modifier = Modifier
				.size(TouchSize)
				.focusRing(RoundedCornerShape(12.dp))
				.clip(RoundedCornerShape(12.dp))
				.background(
					when {
						pressed -> ProposalColors.SurfaceVariant
						open -> ProposalColors.SurfaceHigh
						else -> Color.Transparent
					},
				)
				.clickable(interaction, ripple(color = ProposalColors.OnSurface), role = Role.Button, onClick = onClick)
				.semantics {
					contentDescription = label
					selected = open
					if (state != null) stateDescription = state
				},
			contentAlignment = Alignment.Center,
		) {
			if (open) Box(
				Modifier
					.align(Alignment.CenterStart)
					.width(4.dp)
					.height(24.dp)
					.background(ProposalColors.Cyan, RoundedCornerShape(2.dp)),
			)
			Icon(
				painterResource(icon),
				contentDescription = null,
				tint = if (open) ProposalColors.Cyan else if (pressed) ProposalColors.OnSurface else ProposalColors.Muted,
				modifier = Modifier.size(24.dp),
			)
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NamedOnLongPress(
	name: String,
	position: TooltipAnchorPosition = TooltipAnchorPosition.Right,
	content: @Composable () -> Unit,
) {
	TooltipBox(
		positionProvider = TooltipDefaults.rememberTooltipPositionProvider(position),
		tooltip = {
			PlainTooltip(containerColor = ProposalColors.SurfaceVariant, contentColor = ProposalColors.OnSurface) {
				Text(name, fontSize = 13.sp)
			}
		},
		state = rememberTooltipState(),
		content = content,
	)
}

// ---- Search

@Composable
fun ProposalSearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
	BasicTextField(
		value = query,
		onValueChange = onQueryChange,
		singleLine = true,
		textStyle = TextStyle(color = ProposalColors.OnSurface, fontSize = 15.sp),
		cursorBrush = SolidColor(ProposalColors.OnSurface),
		modifier = modifier,
		decorationBox = { inner ->
			Row(
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier
					.background(ProposalColors.SurfaceHigh, RowShape)
					.border(1.dp, ProposalColors.Muted, RowShape)
					.heightIn(min = 48.dp)
					.padding(start = 12.dp),
			) {
				Icon(painterResource(R.drawable.sym_search), null, Modifier.size(20.dp), tint = ProposalColors.Muted)
				Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
					if (query.isEmpty()) Text(stringResource(R.string.transfer_search), color = ProposalColors.Muted, fontSize = 15.sp)
					inner()
				}
				if (query.isNotEmpty()) PanelButton(R.drawable.sym_close, stringResource(R.string.main_search_clear)) { onQueryChange("") }
			}
		},
	)
}

// ---- Pack row

@Composable
fun ProposalPackRow(
	title: String,
	producer: String,
	hasLed: Boolean,
	hasAutoPlay: Boolean,
	isBookmarked: Boolean,
	selected: Boolean,
	playInRow: Boolean,
	preview: Boolean?,
	onClick: () -> Unit,
	onPlayClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Row(
		modifier = modifier
			.fillMaxWidth()
			.height(56.dp)
			.clip(RowShape)
			.background(if (selected) ProposalColors.SurfaceHigh else Color.Transparent)
			.focusRing(RowShape)
			.clickable(role = Role.Button, onClick = onClick)
			.semantics(mergeDescendants = true) { this.selected = selected },
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			Modifier
				.padding(start = 4.dp)
				.width(4.dp)
				.height(32.dp)
				.background(if (selected) ProposalColors.Cyan else Color.Transparent, RoundedCornerShape(2.dp)),
		)
		Spacer(Modifier.width(12.dp))
		Column(Modifier.weight(1f)) {
			Text(
				text = title,
				fontSize = 15.sp,
				color = ProposalColors.OnSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			Text(
				text = producer,
				fontSize = 12.sp,
				color = ProposalColors.Muted,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
		if (isBookmarked) {
			RowSign(R.drawable.sym_bookmark_fill1, stringResource(R.string.cd_bookmark))
		}
		// Only what the pack has; the place stays empty otherwise so the signs line up down the list.
		RowSign(if (hasLed) R.drawable.sym_lightbulb else null, stringResource(R.string.led))
		if (selected && preview != null && hasAutoPlay) {
			// Place kept for the pack preview: the autoplay sign becomes a button, bars while playing.
			Box(Modifier.padding(start = 4.dp).size(TouchSize), contentAlignment = Alignment.Center) {
				Box(Modifier.size(36.dp).background(ProposalColors.SurfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
					Icon(
						painterResource(if (preview) R.drawable.sym_graphic_eq else R.drawable.sym_autoplay),
						contentDescription = null,
						tint = ProposalColors.OnSurface,
						modifier = Modifier.size(20.dp),
					)
				}
			}
		} else {
			RowSign(if (hasAutoPlay) R.drawable.sym_autoplay else null, stringResource(R.string.autoPlay))
			Spacer(Modifier.width(12.dp))
		}
		AnimatedVisibility(
			visible = selected && playInRow,
			enter = expandHorizontally(tween(180)) + fadeIn(tween(180)),
			exit = shrinkHorizontally(tween(150)) + fadeOut(tween(150)),
		) {
			// The whole end of the row is the target; the drawn circle is smaller.
			Box(
				Modifier
					.width(64.dp)
					.fillMaxHeight()
					.focusRing(RowShape)
					.clickable(role = Role.Button, onClick = onPlayClick)
					.testTag("main_play"),
				contentAlignment = Alignment.Center,
			) { PlayCircle(44.dp, 28.dp) }
		}
	}
}

@Composable
private fun RowSign(@DrawableRes icon: Int?, name: String) {
	Box(Modifier.padding(start = 12.dp).size(20.dp)) {
		if (icon != null) Icon(painterResource(icon), name, Modifier.size(20.dp), tint = ProposalColors.Muted)
	}
}

// ---- Pack panel

/** "12.93 MB" → "12.9 MB", "128.41 MB" → "128 MB": three digits, so the tile never cuts it. */
private fun shortSize(size: String): String {
	val whole = size.takeWhile { it.isDigit() }
	if (whole.length < 2) return size
	return when (whole.length) {
		2 -> size.take(4) + size.substring(5)
		else -> whole + size.substring(whole.length + 3)
	}
}

private class Fact(@param:DrawableRes val icon: Int, val value: String, val name: String)

@Composable
fun ProposalPackPanel(
	vm: MainPackPanelViewModel,
	showPlay: Boolean,
	onPlayClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val ent by vm.unipackEnt.observeAsState()
	val unipack = vm.unipack
	val pending = stringResource(if (vm.countsUnknown) R.string.unknownCount else R.string.measuring)
	val facts = buildList {
		add(Fact(R.drawable.sym_apps, "${unipack.buttonX}×${unipack.buttonY}", stringResource(R.string.MPP_padSize)))
		add(Fact(R.drawable.sym_link, unipack.chain.toString(), stringResource(R.string.MPP_chain)))
		add(Fact(R.drawable.sym_music_note, vm.soundCount?.toString() ?: pending, stringResource(R.string.MPP_soundFiles)))
		if (unipack.keyLedExist) {
			add(Fact(R.drawable.sym_lightbulb, vm.ledCount?.toString() ?: pending, stringResource(R.string.led)))
		}
		// History only once there is some: "0 plays, never" says nothing.
		val played = ent?.takeIf { it.openCount > 0 }
		if (played != null) {
			add(Fact(R.drawable.sym_play_arrow, played.openCount.toString(), stringResource(R.string.MPP_playCount)))
			played.lastOpenedAt?.let { add(Fact(R.drawable.sym_history, dayAgo(it.time), stringResource(R.string.MPP_lastPlayed))) }
		} else {
			// Until then the same place says how big it is and when it came.
			add(Fact(R.drawable.sym_hard_drive, vm.fileSize?.let(::shortSize) ?: pending, stringResource(R.string.MPP_fileSize)))
			ent?.let { add(Fact(R.drawable.sym_download, dayAgo(it.createdAt.time), stringResource(R.string.MPP_downloadedDate))) }
		}
	}
	PanelSurface(modifier) {
		Row(verticalAlignment = Alignment.Top) {
			Column(Modifier.weight(1f)) {
				Text(
					text = unipack.displayTitle,
					fontSize = 18.sp,
					lineHeight = 23.sp,
					fontWeight = FontWeight.Medium,
					color = ProposalColors.OnSurface,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
				Text(
					text = unipack.producerName,
					fontSize = 13.sp,
					color = ProposalColors.Muted,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
			// The 48dp button hangs into the panel's padding, so its dots line up with the title.
			MoreMenu(Modifier.offset(x = 12.dp, y = (-10).dp), onDelete = { vm.delete() })
		}
		if (unipack.keyLedExist || unipack.autoPlayExist) {
			Spacer(Modifier.height(8.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
				if (unipack.keyLedExist) FeatureName(R.drawable.sym_lightbulb, stringResource(R.string.led))
				if (unipack.autoPlayExist) FeatureName(R.drawable.sym_autoplay, stringResource(R.string.autoPlay))
			}
		}
		Spacer(Modifier.height(12.dp))
		FactGrid(facts, Modifier.weight(1f).fillMaxWidth())
		Spacer(Modifier.height(8.dp))
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			val bookmarked = ent?.bookmark == true
			PanelButton(
				if (bookmarked) R.drawable.sym_bookmark_fill1 else R.drawable.sym_bookmark,
				stringResource(R.string.cd_bookmark),
				on = bookmarked,
			) { vm.bookmarkToggle() }
			PanelButton(R.drawable.ic_youtube_24dp, stringResource(R.string.cd_youtube)) { vm.youtubeClick() }
			if (unipack.website != null) {
				PanelButton(R.drawable.sym_language, stringResource(R.string.cd_website)) { vm.websiteClick() }
			}
			if (showPlay) {
				Spacer(Modifier.weight(1f))
				Box(
					Modifier
						.size(64.dp)
						.clip(CircleShape)
						.focusRing(CircleShape)
						.clickable(role = Role.Button, onClick = onPlayClick)
						.testTag("main_play"),
				) { PlayCircle(64.dp, 36.dp) }
			}
		}
	}
}

/** "Today", "3 days ago": says what it is without a label, in the device's language. */
@Composable
private fun dayAgo(time: Long): String =
	DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString()

/** The words for the row's signs, once on the screen. */
@Composable
private fun FeatureName(@DrawableRes icon: Int, name: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Icon(painterResource(icon), null, Modifier.size(18.dp), tint = ProposalColors.Muted)
		Spacer(Modifier.width(6.dp))
		Text(name, fontSize = 13.sp, color = ProposalColors.Muted, maxLines = 1)
	}
}

/** Two columns that take the height the panel leaves, so nothing floats between them and the buttons. */
@Composable
private fun FactGrid(facts: List<Fact>, modifier: Modifier) {
	BoxWithConstraints(modifier) {
		val rows = facts.chunked(2)
		val gap = 8.dp
		val height = ((maxHeight - gap * (rows.size - 1)) / rows.size).coerceIn(40.dp, 64.dp)
		Column(
			Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
			verticalArrangement = Arrangement.spacedBy(gap),
		) {
			rows.forEach { row ->
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
					row.forEach { FactTile(it, height, Modifier.weight(1f)) }
				}
			}
		}
	}
}

@Composable
private fun FactTile(fact: Fact, height: Dp, modifier: Modifier) {
	NamedTile(fact.name, modifier) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = height)
				.background(ProposalColors.SurfaceHigh, RowShape)
				.padding(horizontal = 14.dp)
				.clearAndSetSemantics { contentDescription = "${fact.name} ${fact.value}" },
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(painterResource(fact.icon), null, Modifier.size(22.dp), tint = ProposalColors.Muted)
			Spacer(Modifier.width(12.dp))
			Text(
				fact.value,
				fontSize = 17.sp,
				color = ProposalColors.OnSurface,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NamedTile(name: String, modifier: Modifier, content: @Composable () -> Unit) {
	Box(modifier) { NamedOnLongPress(name, TooltipAnchorPosition.Above, content) }
}

@Composable
private fun MoreMenu(modifier: Modifier, onDelete: () -> Unit) {
	var open by remember { mutableStateOf(false) }
	Box(modifier) {
		PanelButton(R.drawable.sym_more_vert, stringResource(R.string.cd_more), open = open) { open = true }
		DropdownMenu(
			expanded = open,
			onDismissRequest = { open = false },
			// Ends where the button ends, so it stays over the panel instead of covering the list.
			offset = DpOffset((-64).dp, 0.dp),
			shape = RoundedCornerShape(12.dp),
			containerColor = ProposalColors.SurfaceVariant,
			shadowElevation = 0.dp,
			tonalElevation = 0.dp,
		) {
			MenuRow(R.drawable.sym_delete, stringResource(R.string.cd_delete)) { open = false; onDelete() }
		}
	}
}

@Composable
fun ProposalLibraryPanel(vm: MainTotalPanelViewModel, modifier: Modifier = Modifier) {
	val openCount by vm.openCount.observeAsState(0L)
	PanelSurface(modifier) {
		Column(
			Modifier.weight(1f).fillMaxWidth(),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			Image(
				painter = painterResource(R.drawable.logo_unipad_text_dark),
				contentDescription = stringResource(R.string.cd_logo),
				modifier = Modifier.width(172.dp).height(44.dp),
				contentScale = ContentScale.Fit,
			)
			Spacer(Modifier.height(12.dp))
			Text(vm.version, fontSize = 13.sp, color = ProposalColors.Muted)
		}
		val facts = buildList {
			add(Fact(R.drawable.sym_library_music, vm.unipackCount?.toString() ?: "…", stringResource(R.string.MTP_count)))
			add(Fact(R.drawable.sym_hard_drive, vm.unipackCapacity?.let { "$it ${stringResource(R.string.mb)}" } ?: "…",
				stringResource(R.string.MTP_size)))
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			facts.forEach { FactTile(it, 56.dp, Modifier.weight(1f)) }
		}
		if (openCount > 0L) {
			Spacer(Modifier.height(8.dp))
			FactTile(Fact(R.drawable.sym_play_arrow, openCount.toString(), stringResource(R.string.MPT_playCount)), 56.dp, Modifier.fillMaxWidth())
		}
	}
}

@Composable
private fun PanelSurface(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier = modifier
			.fillMaxSize()
			.background(ProposalColors.Surface, RoundedCornerShape(16.dp))
			.padding(16.dp),
		content = content,
	)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PanelButton(
	@DrawableRes icon: Int,
	label: String,
	on: Boolean = false,
	open: Boolean = false,
	onClick: () -> Unit,
) {
	val interaction = remember { MutableInteractionSource() }
	val pressed by interaction.collectIsPressedAsState()
	NamedOnLongPress(label, TooltipAnchorPosition.Above) {
		Box(
			Modifier
				.size(TouchSize)
				.focusRing(CircleShape)
				.clip(CircleShape)
				.background(if (pressed || open) ProposalColors.SurfaceVariant else Color.Transparent)
				.clickable(interaction, ripple(color = ProposalColors.OnSurface), role = Role.Button, onClick = onClick)
				.semantics {
					contentDescription = label
					selected = on
				},
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painterResource(icon),
				null,
				Modifier.size(24.dp),
				tint = if (on) ProposalColors.OnSurface else ProposalColors.Muted,
			)
		}
	}
}

@Composable
private fun PlayCircle(size: Dp, iconSize: Dp) {
	Box(
		Modifier.size(size).background(ProposalColors.Orange, CircleShape),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			painterResource(R.drawable.sym_play_arrow_fill1),
			contentDescription = stringResource(R.string.unipack_play),
			tint = ProposalColors.OnOrange,
			modifier = Modifier.size(iconSize),
		)
	}
}
