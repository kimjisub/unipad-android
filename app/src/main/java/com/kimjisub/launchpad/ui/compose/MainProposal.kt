package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MotionPhotosAuto
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.viewmodel.MainPackPanelViewModel
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel

/**
 * Proposal for the main screen redesign (landscape phone): an icon rail, quiet dark pack rows and a
 * pack panel whose only colour is the orange Play button. Colours follow design/DESIGN.md tokens.
 */
object ProposalColors {
	val Stage = Color(0xFF161E2B)
	val Surface = Color(0xFF1E2736)
	val SurfaceHigh = Color(0xFF283446)
	val OnSurface = Color(0xFFFFFFFF)
	val Muted = Color(0xFFA6B4C9)
	val Faint = Color(0xFFA6B4C9).copy(alpha = 0.28f)
	val Orange = Color(0xFFFF8F00)
	val OnOrange = Color(0xFF1B1103)
	val Cyan = Color(0xFF00B8D4)
}

private val RailButtonSize = 48.dp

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
	modifier: Modifier = Modifier,
) {
	Column(
		modifier = modifier
			.fillMaxHeight()
			.width(64.dp)
			.padding(vertical = 8.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.spacedBy(4.dp),
	) {
		Image(
			painter = painterResource(R.drawable.ic_launcher_foreground),
			contentDescription = stringResource(R.string.cd_logo),
			contentScale = ContentScale.Fit,
			modifier = Modifier.size(44.dp).scale(1.45f),
		)
		Spacer(Modifier.height(8.dp))
		RailIcon(
			icon = { Icon(Icons.Filled.Search, null, Modifier.size(24.dp)) },
			label = stringResource(R.string.transfer_search),
			active = searchOpen,
			onClick = onSearchClick,
		)
		Box {
			var open by remember { mutableStateOf(false) }
			RailIcon(
				icon = {
					Icon(
						painterResource(if (sortDescending) R.drawable.ic_sort_desc else R.drawable.ic_sort_asc),
						null,
						Modifier.size(24.dp),
					)
				},
				label = stringResource(R.string.sort_order),
				active = open,
				onClick = { open = true },
			)
			DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
				sortTitles.forEachIndexed { index, res ->
					DropdownMenuItem(
						text = {
							Text(
								stringResource(res),
								fontSize = 14.sp,
								color = if (index == sortMethod) ProposalColors.Cyan else ProposalColors.OnSurface,
							)
						},
						onClick = { onSortMethod(index); open = false },
					)
				}
				DropdownMenuItem(
					text = {
						Text(
							stringResource(if (sortDescending) R.string.sort_descending else R.string.sort_ascending),
							fontSize = 14.sp,
						)
					},
					leadingIcon = {
						Icon(
							painterResource(if (sortDescending) R.drawable.ic_sort_desc else R.drawable.ic_sort_asc),
							null,
						)
					},
					onClick = { onSortOrder(!sortDescending) },
				)
			}
		}
		RailIcon(
			icon = { Icon(painterResource(R.drawable.baseline_shopping_basket_white_24), null, Modifier.size(24.dp)) },
			label = stringResource(R.string.store),
			onClick = onStoreClick,
		)
		RailIcon(
			icon = { Icon(painterResource(R.drawable.baseline_folder_open_white_24), null, Modifier.size(24.dp)) },
			label = stringResource(R.string.import_unipack),
			onClick = onImportClick,
		)
		Spacer(Modifier.weight(1f))
		RailIcon(
			icon = { Icon(painterResource(R.drawable.baseline_settings_white_24), null, Modifier.size(24.dp)) },
			label = stringResource(R.string.setting),
			onClick = onSettingsClick,
		)
	}
}

@Composable
private fun RailIcon(
	icon: @Composable () -> Unit,
	label: String,
	onClick: () -> Unit,
	active: Boolean = false,
) {
	IconButton(
		onClick = onClick,
		modifier = Modifier
			.size(RailButtonSize)
			.focusRing(CircleShape)
			.background(if (active) ProposalColors.Cyan.copy(alpha = 0.16f) else Color.Transparent, CircleShape)
			.semantics { contentDescription = label },
	) {
		androidx.compose.runtime.CompositionLocalProvider(
			androidx.compose.material3.LocalContentColor provides if (active) ProposalColors.Cyan else ProposalColors.Muted,
		) { icon() }
	}
}

@Composable
fun ProposalPackRow(
	title: String,
	producer: String,
	hasLed: Boolean,
	hasAutoPlay: Boolean,
	isBookmarked: Boolean,
	selected: Boolean,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val ledLabel = stringResource(R.string.led)
	val autoLabel = stringResource(R.string.autoPlay)
	Row(
		modifier = modifier
			.fillMaxWidth()
			.height(56.dp)
			.clip(RoundedCornerShape(8.dp))
			.background(if (selected) ProposalColors.SurfaceHigh else Color.Transparent)
			.focusRing(RoundedCornerShape(8.dp))
			.clickable(role = Role.Button, onClick = onClick)
			.semantics(mergeDescendants = true) { this.selected = selected },
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			Modifier
				.padding(start = 4.dp)
				.width(3.dp)
				.height(32.dp)
				.background(if (selected) ProposalColors.Cyan else Color.Transparent, RoundedCornerShape(2.dp)),
		)
		Spacer(Modifier.width(13.dp))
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
			Icon(
				painterResource(R.drawable.ic_bookmark_on),
				contentDescription = stringResource(R.string.cd_bookmark),
				tint = ProposalColors.Muted,
				modifier = Modifier.padding(start = 8.dp).size(18.dp),
			)
		}
		Icon(
			painterResource(R.drawable.ic_led_event_24dp),
			contentDescription = if (hasLed) ledLabel else null,
			tint = if (hasLed) ProposalColors.Muted else ProposalColors.Faint,
			modifier = Modifier.padding(start = 10.dp).size(18.dp),
		)
		Icon(
			Icons.Outlined.MotionPhotosAuto,
			contentDescription = if (hasAutoPlay) autoLabel else null,
			tint = if (hasAutoPlay) ProposalColors.Muted else ProposalColors.Faint,
			modifier = Modifier.padding(start = 10.dp, end = 14.dp).size(18.dp),
		)
	}
}

@Composable
fun ProposalPackPanel(
	vm: MainPackPanelViewModel,
	onPlayClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val unipackEnt by vm.unipackEnt.observeAsState()
	val unipack = vm.unipack
	val pending = stringResource(if (vm.countsUnknown) R.string.unknownCount else R.string.measuring)
	PanelSurface(modifier) {
		Row(verticalAlignment = Alignment.Top) {
			Column(Modifier.weight(1f).padding(top = 4.dp)) {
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
			PanelIconButton(
				painterResource(if (unipackEnt?.bookmark == true) R.drawable.ic_bookmark_on else R.drawable.ic_bookmark_off),
				stringResource(R.string.cd_bookmark),
			) { vm.bookmarkToggle() }
		}
		Spacer(Modifier.height(14.dp))
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			InfoTile(painterResource(R.drawable.ic_pad_24dp), "${unipack.buttonX}×${unipack.buttonY}",
				stringResource(R.string.MPP_padSize), Modifier.weight(1f))
			InfoTile(painterResource(R.drawable.ic_chain_24dp), unipack.chain.toString(),
				stringResource(R.string.MPP_chain), Modifier.weight(1f))
		}
		Spacer(Modifier.height(8.dp))
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			InfoTile(painterResource(R.drawable.ic_music_note_24dp), vm.soundCount?.toString() ?: pending,
				stringResource(R.string.MPP_soundFiles), Modifier.weight(1f))
			InfoTile(painterResource(R.drawable.ic_led_event_24dp), vm.ledCount?.toString() ?: pending,
				stringResource(R.string.MPP_ledEvents), Modifier.weight(1f))
		}
		Spacer(Modifier.weight(1f))
		Row(verticalAlignment = Alignment.CenterVertically) {
			PanelIconButton(painterResource(R.drawable.ic_youtube_24dp), stringResource(R.string.cd_youtube)) { vm.youtubeClick() }
			if (unipack.website != null) {
				PanelIconButton(painterResource(R.drawable.ic_web_24dp), stringResource(R.string.cd_website)) { vm.websiteClick() }
			}
			PanelIconButton(painterResource(R.drawable.ic_delete_24dp), stringResource(R.string.cd_delete)) { vm.delete() }
			Spacer(Modifier.weight(1f))
			PlayButton(onPlayClick)
		}
	}
}

@Composable
fun ProposalLibraryPanel(vm: MainTotalPanelViewModel, modifier: Modifier = Modifier) {
	val openCount by vm.openCount.observeAsState(0)
	PanelSurface(modifier) {
		Image(
			painter = painterResource(R.drawable.custom_logo),
			contentDescription = stringResource(R.string.cd_logo),
			modifier = Modifier.width(130.dp).height(50.dp),
			contentScale = ContentScale.Inside,
		)
		Spacer(Modifier.height(14.dp))
		InfoTile(rememberVector(Icons.Outlined.LibraryMusic), vm.unipackCount?.toString() ?: "-",
			stringResource(R.string.MTP_count), Modifier.fillMaxWidth())
		Spacer(Modifier.height(8.dp))
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			InfoTile(painterResource(R.drawable.ic_storage), vm.unipackCapacity?.let { "$it ${stringResource(R.string.mb)}" } ?: "-",
				stringResource(R.string.MTP_size), Modifier.weight(1f))
			InfoTile(rememberVector(Icons.Filled.PlayArrow), openCount.toString(),
				stringResource(R.string.MPT_playCount), Modifier.weight(1f))
		}
	}
}

@Composable
private fun rememberVector(v: ImageVector) = androidx.compose.ui.graphics.vector.rememberVectorPainter(v)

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

@Composable
private fun InfoTile(
	icon: androidx.compose.ui.graphics.painter.Painter,
	value: String,
	label: String,
	modifier: Modifier = Modifier,
) {
	Row(
		modifier = modifier
			.background(ProposalColors.SurfaceHigh, RoundedCornerShape(8.dp))
			.padding(horizontal = 12.dp, vertical = 9.dp)
			.semantics(mergeDescendants = true) {},
		verticalAlignment = Alignment.CenterVertically,
	) {
		Icon(icon, contentDescription = null, tint = ProposalColors.Muted, modifier = Modifier.size(22.dp))
		Spacer(Modifier.width(10.dp))
		Column {
			Text(value, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = ProposalColors.OnSurface, maxLines = 1)
			Text(label, fontSize = 11.sp, color = ProposalColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
	}
}

@Composable
private fun PanelIconButton(
	painter: androidx.compose.ui.graphics.painter.Painter,
	label: String,
	onClick: () -> Unit,
) {
	IconButton(onClick = onClick, modifier = Modifier.size(48.dp).focusRing(CircleShape)) {
		Icon(painter, contentDescription = label, tint = ProposalColors.Muted, modifier = Modifier.size(22.dp))
	}
}

@Composable
private fun PlayButton(onClick: () -> Unit) {
	Box(
		modifier = Modifier
			.size(64.dp)
			.clip(CircleShape)
			.background(ProposalColors.Orange)
			.focusRing(CircleShape)
			.clickable(role = Role.Button, onClick = onClick)
			.testTag("main_play"),
		contentAlignment = Alignment.Center,
	) {
		Icon(
			Icons.Filled.PlayArrow,
			contentDescription = stringResource(R.string.unipack_play),
			tint = ProposalColors.OnOrange,
			modifier = Modifier.size(36.dp),
		)
	}
}
