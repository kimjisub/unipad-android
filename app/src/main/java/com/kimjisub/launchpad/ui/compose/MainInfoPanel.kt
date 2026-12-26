package com.kimjisub.launchpad.ui.compose

import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Orange
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.viewmodel.MainPackPanelViewModel
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * The information panel beside the pack list. Before a pack is chosen it describes the library
 * (logo, version, pack count, storage used, plays) and holds the app update notice; once a pack is
 * chosen it describes that pack. Each fact is an icon and its value; its name is read by a screen
 * reader and shown on long press.
 */
@Composable
fun MainLibraryPanel(
	vm: MainTotalPanelViewModel,
	modifier: Modifier = Modifier,
	updateNotice: (@Composable () -> Unit)? = null,
	onCheckUpdateClick: (() -> Unit)? = null,
	checkingUpdate: Boolean = false,
) {
	val openCount by vm.openCount.observeAsState(0L)
	PanelSurface(modifier) {
		// Short windows and large text scroll rather than squeeze the facts.
		PeekingScroll(Modifier.weight(1f).fillMaxWidth()) { viewport ->
			FactsUnderHeader(
				viewport = viewport,
				facts = listOf(
					Fact(R.drawable.sym_library_music, vm.unipackCount?.toString() ?: "-", stringResource(R.string.MTP_count)),
					Fact(
						R.drawable.sym_hard_drive,
						vm.unipackCapacity?.let { "$it ${stringResource(R.string.mb)}" } ?: "-",
						stringResource(R.string.MTP_size),
					),
					Fact(R.drawable.sym_play_arrow, openCount.toString(), stringResource(R.string.MPT_playCount)),
				),
				tile = 52.dp,
				// The space under the version is the facts' own, so a short area can close it up
				// rather than end on an empty band.
				space = 16.dp,
				stretchLast = true,
				header = {
					// Top-aligned, so the update notice below can change its height without moving the logo;
					// only the facts fit themselves to the room it leaves.
					Column(
						Modifier.fillMaxWidth().padding(top = 16.dp),
						horizontalAlignment = Alignment.CenterHorizontally,
					) {
						Image(
							painter = painterResource(R.drawable.logo_unipad_text_dark),
							contentDescription = stringResource(R.string.cd_logo),
							modifier = Modifier.width(172.dp).height(44.dp),
							contentScale = ContentScale.Fit,
						)
						Spacer(Modifier.height(8.dp))
						Text(
							vm.version,
							fontSize = 13.sp,
							lineHeight = 16.sp,
							color = if (vm.premium) Orange else MaterialTheme.colorScheme.onSurfaceVariant,
						)
					}
				},
			)
		}
		// Settings moved to the rail, so the update notice has the panel's whole width to itself.
		UpdateControl(updateNotice, onCheckUpdateClick, checkingUpdate, endSpace = 0.dp)
	}
}

/**
 * The chosen pack: its title, what it has, its facts and, at the bottom right, the orange Play button
 * that opens it. The facts scroll when the panel is short; the buttons at the bottom always show.
 * [playFocus] lets the chosen row hand keyboard focus straight to Play.
 */
@Composable
fun MainPackInfoPanel(
	vm: MainPackPanelViewModel,
	onPlayClick: () -> Unit,
	modifier: Modifier = Modifier,
	playFocus: FocusRequester? = null,
	/** Opens the pack editor; null where the pack cannot be edited. */
	onEditClick: (() -> Unit)? = null,
) {
	val ent by vm.unipackEnt.observeAsState()
	val unipack = vm.unipack
	val pending = stringResource(if (vm.countsUnknown) R.string.unknownCount else R.string.measuring)
	val facts = buildList {
		add(Fact(R.drawable.sym_apps, "${unipack.buttonX}×${unipack.buttonY}", stringResource(R.string.MPP_padSize)))
		add(Fact(R.drawable.sym_link, unipack.chain.toString(), stringResource(R.string.MPP_chain)))
		add(Fact(R.drawable.sym_music_note, vm.soundCount?.toString() ?: pending, stringResource(R.string.MPP_soundFiles)))
		if (unipack.keyLedExist) {
			add(Fact(R.drawable.sym_lightbulb, vm.ledCount?.toString() ?: pending, stringResource(R.string.MPP_ledEvents)))
		}
		add(Fact(R.drawable.sym_play_arrow, (ent?.openCount ?: 0L).toString(), stringResource(R.string.MPP_playCount)))
		ent?.lastOpenedAt?.let { add(Fact(R.drawable.sym_history, dayAgo(it), stringResource(R.string.MPP_lastPlayed))) }
		add(Fact(R.drawable.sym_hard_drive, vm.fileSize?.let(::shortSize) ?: pending, stringResource(R.string.MPP_fileSize)))
		ent?.let { add(Fact(R.drawable.sym_download, dayAgo(it.createdAt), stringResource(R.string.MPP_downloadedDate))) }
	}
	PanelSurface(modifier) {
		// Short windows and large text scroll the facts rather than push Play off the panel.
		PeekingScroll(Modifier.weight(1f).fillMaxWidth()) { viewport ->
			FactsUnderHeader(
				viewport = viewport,
				facts = facts,
				tile = FactMaxHeight,
				space = 12.dp,
				header = {
					Column {
						Row(verticalAlignment = Alignment.Top) {
							Column(Modifier.weight(1f)) {
								Text(
									text = unipack.displayTitle,
									fontSize = 18.sp,
									lineHeight = 23.sp,
									fontWeight = FontWeight.Medium,
									color = MaterialTheme.colorScheme.onSurface,
									maxLines = 2,
									overflow = TextOverflow.Ellipsis,
								)
								Text(
									text = unipack.producerName,
									fontSize = 13.sp,
									lineHeight = 16.sp,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
									maxLines = 1,
									overflow = TextOverflow.Ellipsis,
								)
							}
							// The 48dp button hangs into the panel's padding, so its dots line up with the title.
							MoreMenu(Modifier.offset(x = 12.dp, y = (-10).dp), onDelete = { vm.delete() })
						}
						if (unipack.keyLedExist || unipack.autoPlayExist) {
							Spacer(Modifier.height(8.dp))
							// A narrow panel puts the second name under the first rather than cutting it.
							FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
								if (unipack.keyLedExist) FeatureName(R.drawable.sym_lightbulb, stringResource(R.string.led))
								if (unipack.autoPlayExist) FeatureName(R.drawable.sym_autoplay, stringResource(R.string.autoPlay))
							}
						}
					}
				},
				tail = {
					// Where the pack is kept, for finding it in a file manager.
					Text(
						text = unipack.getPathString(),
						fontSize = 11.sp,
						lineHeight = 14.sp,
						maxLines = 1,
						overflow = TextOverflow.Clip,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						modifier = Modifier.padding(top = FactGap).fillMaxWidth().basicMarquee(),
					)
				},
			)
		}
		Spacer(Modifier.height(8.dp))
		val buttons = buildList<@Composable () -> Unit> {
			add {
				val bookmarked = ent?.bookmark == true
				PanelButton(
					if (bookmarked) R.drawable.sym_bookmark_fill1 else R.drawable.sym_bookmark,
					stringResource(R.string.cd_bookmark),
					on = bookmarked,
				) { vm.bookmarkToggle() }
			}
			add { PanelButton(R.drawable.ic_youtube_24dp, stringResource(R.string.cd_youtube)) { vm.youtubeClick() } }
			if (unipack.website != null) add { PanelButton(R.drawable.sym_language, stringResource(R.string.cd_website)) { vm.websiteClick() } }
			if (onEditClick != null) add { PanelButton(R.drawable.sym_edit, stringResource(R.string.pack_edit_open), onClick = onEditClick) }
		}
		val playName = stringResource(R.string.unipack_play)
		val play: @Composable () -> Unit = {
			Box(
				Modifier
					.size(MainPlaySize)
					.then(if (playFocus != null) Modifier.focusRequester(playFocus) else Modifier)
					.focusRing(CircleShape)
					.clip(CircleShape)
					.clickable(role = Role.Button, onClick = onPlayClick)
					// The button itself carries the name, so a screen reader's Play item is the whole circle.
					.semantics { contentDescription = playName }
					.testTag("main_play"),
			) { PlayCircle(MainPlaySize, 36.dp) }
		}
		BoxWithConstraints(Modifier.fillMaxWidth()) {
			// A panel too narrow for the buttons and Play side by side puts Play on a line under them, at
			// its full size, with the buttons that did not fit on the first line.
			val width = maxWidth
			val lines = mainButtonLines(width, buttons.size)
			Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				var next = 0
				lines.forEachIndexed { index, count ->
					Row(verticalAlignment = Alignment.CenterVertically) {
						for (i in 0 until count) {
							if (i > 0) Spacer(Modifier.width(mainButtonGap(width, count, withPlay = index == lines.lastIndex)))
							buttons[next++]()
						}
						if (index == lines.lastIndex) {
							Spacer(Modifier.weight(1f))
							play()
						}
					}
				}
			}
		}
	}
}

/**
 * The store's panel before a pack is chosen: how many packs the store has and how many of them are
 * already in the library. [packCount] is null while the catalogue is still being read.
 */
@Composable
fun StoreSummaryPanel(packCount: Int?, downloadedCount: Int?, modifier: Modifier = Modifier) {
	PanelSurface(modifier) {
		BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
			Column(
				Modifier
					.verticalScroll(rememberScrollState())
					.heightIn(min = maxHeight)
					.fillMaxWidth(),
				verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Box(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
					Icon(painterResource(R.drawable.sym_shopping_basket), null, Modifier.size(44.dp), tint = PadCyan)
				}
				FactGrid(
					listOf(
						Fact(R.drawable.sym_library_music, packCount?.toString() ?: "-", stringResource(R.string.STP_count)),
						Fact(R.drawable.sym_download, downloadedCount?.toString() ?: "-", stringResource(R.string.STP_downloadedCount)),
					),
					52.dp,
				)
			}
		}
	}
}

/** What the store panel's main button does for the chosen pack. */
enum class StorePackAction { DOWNLOAD, DOWNLOADING, PLAY, RETRY }

/**
 * A store pack: its title, what it has and how often it was received, and at the bottom right one
 * orange button that changes with the pack's state: download, a progress ring while it comes in,
 * Play once it is in the library, download again after a failure. [status] is the word for the
 * state ("42%", "Downloaded", "Failed").
 */
@Composable
fun StorePackInfoPanel(
	title: String,
	producer: String,
	hasLed: Boolean,
	hasAutoPlay: Boolean,
	downloadCount: String,
	action: StorePackAction,
	progress: Float?,
	status: String,
	onAction: () -> Unit,
	onYoutubeClick: () -> Unit,
	onLibraryClick: () -> Unit,
	onImportClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	PanelSurface(modifier) {
		Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
			Text(
				text = title,
				fontSize = 18.sp,
				lineHeight = 23.sp,
				fontWeight = FontWeight.Medium,
				color = MaterialTheme.colorScheme.onSurface,
				maxLines = 2,
				overflow = TextOverflow.Ellipsis,
			)
			Text(
				text = producer,
				fontSize = 13.sp,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			if (hasLed || hasAutoPlay) {
				Spacer(Modifier.height(8.dp))
				FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
					if (hasLed) FeatureName(R.drawable.sym_lightbulb, stringResource(R.string.led))
					if (hasAutoPlay) FeatureName(R.drawable.sym_autoplay, stringResource(R.string.autoPlay))
				}
			}
			Spacer(Modifier.height(12.dp))
			FactGrid(listOf(Fact(R.drawable.sym_download, downloadCount, stringResource(R.string.SPP_downloadCount))), 52.dp)
			if (status.isNotEmpty()) {
				Spacer(Modifier.height(12.dp))
				Text(
					text = status,
					fontSize = 14.sp,
					color = if (action == StorePackAction.RETRY) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
					modifier = Modifier.testTag("store_status"),
				)
			}
		}
		Spacer(Modifier.height(8.dp))
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			PanelButton(R.drawable.ic_youtube_24dp, stringResource(R.string.cd_youtube), onClick = onYoutubeClick)
			when (action) {
				StorePackAction.PLAY -> PanelButton(R.drawable.sym_library_music, stringResource(R.string.main_tab_library), onClick = onLibraryClick)
				StorePackAction.RETRY -> PanelButton(R.drawable.sym_folder_open, stringResource(R.string.import_unipack), onClick = onImportClick)
				else -> {}
			}
			Spacer(Modifier.weight(1f))
			StoreActionButton(action, progress, status, onAction)
		}
	}
}

@Composable
private fun StoreActionButton(action: StorePackAction, progress: Float?, status: String, onClick: () -> Unit) {
	val name = when (action) {
		StorePackAction.PLAY -> stringResource(R.string.unipack_play)
		StorePackAction.DOWNLOADING -> status
		else -> stringResource(R.string.download)
	}
	Box(
		Modifier
			.size(MainPlaySize)
			.focusRing(CircleShape)
			.clip(CircleShape)
			.then(if (action == StorePackAction.DOWNLOADING) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
			.semantics { contentDescription = name }
			.testTag("store_action"),
		contentAlignment = Alignment.Center,
	) {
		when (action) {
			StorePackAction.DOWNLOADING -> {
				val ring = Modifier.size(MainPlaySize - 8.dp)
				if (progress == null) CircularProgressIndicator(ring, color = PadCyan, strokeWidth = 4.dp)
				else CircularProgressIndicator({ progress }, ring, color = PadCyan, strokeWidth = 4.dp, trackColor = MaterialTheme.colorScheme.surfaceVariant)
			}
			StorePackAction.PLAY -> PlayCircle(MainPlaySize, 36.dp)
			else -> OrangeCircle(R.drawable.sym_download, MainPlaySize, 32.dp)
		}
	}
}

/** The width [buttons] take in a line, with their usual gaps and, [withPlay], Play at its end. */
internal fun mainPlayRowWidth(buttons: Int, withPlay: Boolean = true): Dp =
	MainTouchSize * buttons + MainButtonGap * (buttons - 1).coerceAtLeast(0) + if (withPlay) MainPlaySize else 0.dp

/** How many of [buttons] stand on each line of a panel [width] wide; Play ends the last line. */
internal fun mainButtonLines(width: Dp, buttons: Int): List<Int> {
	if (width >= mainPlayRowWidth(buttons)) return listOf(buttons)
	val perLine = (width / MainTouchSize).toInt().coerceAtLeast(1)
	val besidePlay = ((width - MainPlaySize) / MainTouchSize).toInt().coerceAtLeast(0)
	val lines = ArrayList<Int>()
	var left = buttons
	while (left > 0) minOf(left, perLine).let {
		lines.add(it)
		left -= it
	}
	// The last line has room for Play only while few buttons are on it, and a full line never has.
	if (lines.size == 1 || lines.last() > besidePlay) lines.add(0)
	return lines
}

/** The gap between the buttons of a line: the usual one, or less where the line is short of room. */
internal fun mainButtonGap(width: Dp, buttons: Int, withPlay: Boolean): Dp {
	if (buttons < 2) return 0.dp
	val free = width - MainTouchSize * buttons - if (withPlay) MainPlaySize else 0.dp
	return (free / (buttons - 1)).coerceIn(0.dp, MainButtonGap)
}

private val MainButtonGap = 8.dp

/** The Play button's size: the largest control on the main screen. */
internal val MainPlaySize = 64.dp

/** The smallest and largest a fact tile gets, the gap between tiles, and how far a cut tile shows. */
internal val FactMinHeight = 44.dp
internal val FactMaxHeight = 64.dp
internal val FactGap = 8.dp
private val FactSpaceRange = 4..16
private val FactPeek = 16.dp
private val FactCutMin = 8.dp

/** How tall the facts are and how far below the header they start. */
internal data class FactPlacement(val tile: Dp, val space: Dp)

/**
 * Where the facts go in a scrolling area [viewport] tall, under a [header] and above a [tail]. Facts
 * that fit stay [tile] tall, or shrink as far as [FactMinHeight] to fit whole. When they cannot fit,
 * the tiles' height and the space above them are chosen so the area's bottom edge cuts through a
 * tile: its top shows at least [FactPeek] and at least [FactCutMin] of it is hidden. A bottom edge
 * on a gap or just past a tile would look like the end of the panel, so nobody would scroll on.
 * The space above the tiles stays in [FactSpaceRange] when that is enough, and only then narrows
 * towards nothing. A header that leaves less than [FactPeek] under it gets the tiles right below it,
 * so the edge still cuts the first tile, however little of it shows; a header taller than the area
 * leaves no tile to show, and the edge cuts the header.
 */
internal fun factPlacement(viewport: Dp, header: Dp, rows: Int, tail: Dp, tile: Dp, space: Dp): FactPlacement {
	if (rows <= 0) return FactPlacement(tile, space)
	fun fitTile(s: Dp) = (viewport - header - s - FactGap * (rows - 1) - tail) / rows
	val fit = fitTile(space)
	if (fit >= tile) return FactPlacement(tile, space)
	if (fit >= FactMinHeight) return FactPlacement(fit, space)
	if (header > viewport) return FactPlacement(FactMinHeight, space)
	val wanted = space.value.toInt()
	fun cheapest(spaces: IntRange): FactPlacement? {
		var best: FactPlacement? = null
		var bestCost = Int.MAX_VALUE
		for (s in spaces) {
			for (t in FactMinHeight.value.toInt()..FactMaxHeight.value.toInt()) {
				val shows = fitTile(s.dp) >= t.dp || cutsThroughTile(viewport - header - s.dp, rows, t.dp)
				// The tiles stay compact, and the space above them moves less than they do.
				val cost = (t - FactMinHeight.value.toInt()) + 2 * abs(s - wanted)
				if (shows && cost < bestCost) {
					best = FactPlacement(t.dp, s.dp)
					bestCost = cost
				}
			}
		}
		return best
	}
	return cheapest(FactSpaceRange)
		?: cheapest(0 until FactSpaceRange.first)
		?: FactPlacement(FactMinHeight, 0.dp)
}

/** Whether an edge [edge] below the first tile's top cuts a tile, showing its top and hiding its rest. */
private fun cutsThroughTile(edge: Dp, rows: Int, tile: Dp): Boolean = (0 until rows).any { row ->
	val top = (tile + FactGap) * row
	edge >= top + FactPeek && edge <= top + tile - FactCutMin
}

/**
 * A scrolling area whose bottom fades into the panel while more lies below it, so a short panel does
 * not look finished. [content] gets the area's height.
 */
@Composable
private fun PeekingScroll(modifier: Modifier, content: @Composable (viewport: Dp) -> Unit) {
	val scroll = rememberScrollState()
	val surface = MaterialTheme.colorScheme.surface
	BoxWithConstraints(
		modifier.drawWithContent {
			drawContent()
			val fade = FadeLength.toPx()
			// Fades in over the last stretch of scrolling, so it does not jump away at the end.
			val strength = ((scroll.maxValue - scroll.value) / fade).coerceIn(0f, 1f)
			if (strength > 0f) {
				drawRect(
					Brush.verticalGradient(
						listOf(Color.Transparent, surface.copy(alpha = strength)),
						startY = size.height - fade,
						endY = size.height,
					),
					topLeft = Offset(0f, size.height - fade),
					size = Size(size.width, fade),
				)
			}
		},
	) {
		val viewport = maxHeight
		Column(Modifier.fillMaxWidth().verticalScroll(scroll)) { content(viewport) }
	}
}

private val FadeLength = 20.dp

/**
 * A [header], the [facts] under it and an optional [tail], laid out by [factPlacement] once the
 * header's and tail's real heights are known.
 */
@Composable
private fun FactsUnderHeader(
	viewport: Dp,
	facts: List<Fact>,
	tile: Dp,
	space: Dp,
	header: @Composable () -> Unit,
	stretchLast: Boolean = false,
	tail: (@Composable () -> Unit)? = null,
) {
	val measurer = rememberTextMeasurer()
	val style = LocalTextStyle.current.copy(fontSize = FactValueSize)
	SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
		val loose = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
		val headerPlaced = subcompose("header", header).map { it.measure(loose) }
		val tailPlaced = tail?.let { t -> subcompose("tail", t).map { it.measure(loose) } }.orEmpty()
		val room = ((constraints.maxWidth.toDp() - FactGap) / 2 - FactChrome).toPx()
		val perRow = if (facts.all { measurer.measure(it.value, style, softWrap = false, maxLines = 1).size.width <= room }) 2 else 1
		val placement = factPlacement(
			viewport = viewport,
			header = headerPlaced.sumOf { it.height }.toDp(),
			rows = (facts.size + perRow - 1) / perRow,
			tail = tailPlaced.sumOf { it.height }.toDp(),
			tile = tile,
			space = space,
		)
		val grid = subcompose("facts") { FactRows(facts, perRow, placement.tile, stretchLast) }
			.map { it.measure(loose.copy(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth)) }
		val spacePx = placement.space.roundToPx()
		val height = headerPlaced.sumOf { it.height } + spacePx + grid.sumOf { it.height } + tailPlaced.sumOf { it.height }
		layout(constraints.maxWidth, height) {
			var y = 0
			headerPlaced.forEach { it.place(0, y); y += it.height }
			y += spacePx
			grid.forEach { it.place(0, y); y += it.height }
			tailPlaced.forEach { it.place(0, y); y += it.height }
		}
	}
}

/** "12.93 MB" → "12.9 MB", "128.41 MB" → "128 MB": three digits, so a narrow tile does not cut it. */
internal fun shortSize(size: String): String {
	val whole = size.takeWhile { it.isDigit() }
	if (whole.length < 2 || size.getOrNull(whole.length) != '.') return size
	val fraction = size.drop(whole.length + 1).takeWhile { it.isDigit() }
	val rest = size.drop(whole.length + 1 + fraction.length)
	return when (whole.length) {
		2 -> whole + "." + fraction.take(1) + rest
		else -> whole + rest
	}
}

/**
 * "Today", "Yesterday", "3 days ago", then the date: says what it is without a label. Written in the
 * screen's language, which below Android 13 can differ from the device's.
 */
@Composable
private fun dayAgo(date: Date): String {
	val locale: Locale = LocalConfiguration.current.locales[0]
	return remember(date, locale) { relativeDay(date, locale) }
}

private fun relativeDay(date: Date, locale: Locale): String {
	val zone = ZoneId.systemDefault()
	val days = ChronoUnit.DAYS.between(date.toInstant().atZone(zone).toLocalDate(), LocalDate.now(zone))
	if (days !in 0..6) return DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(date)
	val formatter = RelativeDateTimeFormatter.getInstance(
		ULocale.forLocale(locale), null, RelativeDateTimeFormatter.Style.LONG,
		DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE,
	)
	return when (days) {
		0L -> formatter.format(RelativeDateTimeFormatter.Direction.THIS, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
		1L -> formatter.format(RelativeDateTimeFormatter.Direction.LAST, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
		else -> formatter.format(days.toDouble(), RelativeDateTimeFormatter.Direction.LAST, RelativeDateTimeFormatter.RelativeUnit.DAYS)
	}
}

private class Fact(@param:DrawableRes val icon: Int, val value: String, val name: String)

/** The words for the row's signs, once on the screen. */
@Composable
private fun FeatureName(@DrawableRes icon: Int, name: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Icon(painterResource(icon), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
		Spacer(Modifier.width(6.dp))
		Text(name, fontSize = 13.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
	}
}

/**
 * Facts [perRow] to a row (two, or one when any value would not fit half the width, so a value is
 * never cut), each [height] tall. With [stretchLast] an odd last fact takes the whole row.
 */
@Composable
private fun FactRows(facts: List<Fact>, perRow: Int, height: Dp, stretchLast: Boolean) {
	Column(verticalArrangement = Arrangement.spacedBy(FactGap)) {
		facts.chunked(perRow).forEach { row ->
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FactGap)) {
				row.forEach { FactTile(it, height, Modifier.weight(1f)) }
				if (row.size < perRow && !stretchLast) Spacer(Modifier.weight(1f))
			}
		}
	}
}

/** [FactRows] for a panel whose facts need no placing around a header: the store's. */
@Composable
private fun FactGrid(facts: List<Fact>, height: Dp, stretchLast: Boolean = false) {
	val measurer = rememberTextMeasurer()
	val style = LocalTextStyle.current.copy(fontSize = FactValueSize)
	BoxWithConstraints(Modifier.fillMaxWidth()) {
		val room = with(LocalDensity.current) { ((maxWidth - FactGap) / 2 - FactChrome).toPx() }
		val perRow = if (facts.all { measurer.measure(it.value, style, softWrap = false, maxLines = 1).size.width <= room }) 2 else 1
		FactRows(facts, perRow, height, stretchLast)
	}
}

/** A fact's value size, and the width its tile takes besides the value: padding, icon and gap. */
private val FactValueSize = 17.sp
private val FactValueMinSize = 10.sp
private val FactChrome = 14.dp * 2 + 22.dp + 12.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FactTile(fact: Fact, height: Dp, modifier: Modifier) {
	Box(modifier) {
		NamedOnLongPress(fact.name, TooltipAnchorPosition.Above) { showName ->
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(min = height)
					.background(MaterialTheme.colorScheme.surfaceContainerHighest, MainRowShape)
					.pointerInput(showName) { detectTapGestures(onLongPress = { showName() }) }
					.padding(horizontal = 14.dp)
					// Read as one item, "name, value": the screen reader says the name, then the value's
					// text. The value stays text so its layout can be checked.
					.semantics(mergeDescendants = true) { contentDescription = fact.name },
				verticalAlignment = Alignment.CenterVertically,
			) {
				Icon(painterResource(fact.icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
				Spacer(Modifier.width(12.dp))
				Text(
					fact.value,
					color = MaterialTheme.colorScheme.onSurface,
					maxLines = 1,
					softWrap = false,
					overflow = TextOverflow.Ellipsis,
					// Shrinks only when even a whole row is too narrow (very large text in a narrow panel),
					// which is better than cutting the value.
					autoSize = TextAutoSize.StepBased(minFontSize = FactValueMinSize, maxFontSize = FactValueSize),
				)
			}
		}
	}
}

/** Things done to the pack less often than playing it; deleting asks first, as before. */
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
			containerColor = MaterialTheme.colorScheme.surfaceVariant,
			shadowElevation = 0.dp,
			tonalElevation = 0.dp,
		) {
			MainMenuRow(R.drawable.sym_delete, stringResource(R.string.cd_delete)) {
				open = false
				onDelete()
			}
		}
	}
}

@Composable
internal fun PanelSurface(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier = modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
			// Read as one group, after the rail and the list.
			.semantics { isTraversalGroup = true }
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
	val colors = MaterialTheme.colorScheme
	NamedOnLongPress(label, TooltipAnchorPosition.Above) { showName ->
		Box(
			Modifier
				.size(MainTouchSize)
				.focusRing(CircleShape)
				.clip(CircleShape)
				.background(if (pressed || open) colors.surfaceVariant else Color.Transparent)
				.combinedClickable(
					interactionSource = interaction,
					indication = ripple(color = colors.onSurface),
					role = Role.Button,
					onLongClick = showName,
					onClick = onClick,
				)
				.semantics {
					contentDescription = label
					if (on) selected = true
				},
			contentAlignment = Alignment.Center,
		) {
			Icon(
				painterResource(icon),
				null,
				Modifier.size(24.dp),
				tint = if (on) colors.onSurface else colors.onSurfaceVariant,
			)
		}
	}
}
