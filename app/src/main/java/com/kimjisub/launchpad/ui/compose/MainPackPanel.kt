package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.viewmodel.MainPackPanelViewModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

fun formatDate(date: Date?): String =
	if (date != null) dateFormat.format(date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate()) else "-"

/**
 * "Pack info and actions" for the selected pack: bookmark, video, website, file details, storage place,
 * history and delete, in a dialog over the list. Delete closes it before the confirmation, so cancelling
 * the deletion returns to the selected pack.
 */
@Composable
fun MainPackManageDialog(vm: MainPackPanelViewModel, onDismiss: () -> Unit) {
	AppDialog(onDismissRequest = onDismiss) {
		Surface(
			shape = RoundedCornerShape(10.dp),
			color = Color.White,
		) {
			Column {
				MainPackPanelScreen(vm, modifier = Modifier.weight(1f, fill = false).testTag("main_pack_manage"))
				TextButton(
					onClick = onDismiss,
					modifier = Modifier
						.align(Alignment.End)
						.padding(end = 8.dp, bottom = 8.dp)
						.heightIn(min = MainTouchTarget)
						.focusRing(),
				) {
					Text(stringResource(R.string.main_close), color = Color(0xFF1A1A1A))
				}
			}
		}
	}
}

@Composable
fun MainPackPanelScreen(vm: MainPackPanelViewModel, modifier: Modifier = Modifier) {
	val largeText = LocalDensity.current.fontScale > 1f
	val unipackEnt by vm.unipackEnt.observeAsState()
	val soundCount = vm.soundCount
	val ledCount = vm.ledCount
	val fileSize = vm.fileSize
	val countPending = stringResource(if (vm.countsUnknown) R.string.unknownCount else R.string.measuring)
	val unipack = vm.unipack

	Surface(
		modifier = modifier.fillMaxWidth(),
		color = Color.White,
	) {
		Column(
			modifier = Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(16.dp),
		) {
			// Header: bookmark + action buttons
			HeaderRow(
				isBookmarked = unipackEnt?.bookmark == true,
				onBookmarkToggle = { vm.bookmarkToggle() },
				onDelete = { vm.delete() },
			)

			// The whole title, wrapped: the list may show only its start on small screens or with large text.
			Text(
				text = unipack.displayTitle,
				fontSize = 18.sp,
				fontWeight = FontWeight.Bold,
				color = Color(0xFF1A1A1A),
				modifier = Modifier.fillMaxWidth(),
			)

			// Subtitle + YouTube/Website buttons
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = unipack.producerName,
					fontSize = 12.sp,
					maxLines = 1,
					overflow = TextOverflow.Clip,
					color = Color(0xFF666666),
					modifier = Modifier
						.weight(1f)
						.basicMarquee(),
				)
				IconButton(onClick = { vm.youtubeClick() }, modifier = Modifier.focusRing(CircleShape).size(MainTouchTarget)) {
					Icon(painterResource(R.drawable.ic_youtube_24dp), contentDescription = stringResource(R.string.cd_youtube), tint = Color(0xFF555555))
				}
				if (unipack.website != null) {
					IconButton(onClick = { vm.websiteClick() }, modifier = Modifier.focusRing(CircleShape).size(MainTouchTarget)) {
						Icon(painterResource(R.drawable.ic_web_24dp), contentDescription = stringResource(R.string.cd_website), tint = Color(0xFF555555))
					}
				}
			}

			Spacer(Modifier.height(8.dp))

			// At large font sizes the history needs its own rows, above the property grid.
			if (largeText) {
				Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
					PlayCount(unipackEnt?.openCount ?: 0)
					PackDates(unipackEnt?.createdAt, unipackEnt?.lastOpenedAt)
				}
			} else {
				FlowRow(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.SpaceBetween,
					verticalArrangement = Arrangement.spacedBy(8.dp),
					itemVerticalAlignment = Alignment.CenterVertically,
				) {
					PlayCount(unipackEnt?.openCount ?: 0)
					PackDates(unipackEnt?.createdAt, unipackEnt?.lastOpenedAt)
				}
			}

			Spacer(Modifier.height(8.dp))

			// Two columns by default; larger text uses one column.
			Column(modifier = Modifier.fillMaxWidth()) {
				PropertyRow(largeText) { cellModifier ->
					PropertyBlock(
						icon = R.drawable.ic_pad_24dp,
						title = stringResource(R.string.MPP_padSize),
						value = "${unipack.buttonX} \u00D7 ${unipack.buttonY}",
						modifier = cellModifier,
					)
					PropertyBlock(
						icon = R.drawable.ic_chain_24dp,
						title = stringResource(R.string.MPP_chain),
						value = unipack.chain.toString(),
						modifier = cellModifier,
					)
				}
				PropertyRow(largeText) { cellModifier ->
					PropertyBlock(
						icon = R.drawable.ic_music_note_24dp,
						title = stringResource(R.string.MPP_soundFiles),
						value = soundCount?.toString() ?: countPending,
						modifier = cellModifier,
					)
					PropertyBlock(
						icon = R.drawable.ic_led_event_24dp,
						title = stringResource(R.string.MPP_ledEvents),
						value = ledCount?.toString() ?: countPending,
						modifier = cellModifier,
					)
				}
			}

			// Path + file size
			Row(
				modifier = Modifier.fillMaxWidth(),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = unipack.getPathString(),
					fontSize = 10.sp,
					maxLines = 1,
					overflow = TextOverflow.Clip,
					color = Color(0xFF888888),
					modifier = Modifier
						.weight(1f)
						.basicMarquee(),
				)
				Spacer(Modifier.width(4.dp))
				Text(
					text = fileSize ?: "",
					fontSize = 10.sp,
					color = Color(0xFF888888),
				)
			}
		}
	}
}

@Composable
private fun PlayCount(value: Long) {
	Column(horizontalAlignment = Alignment.CenterHorizontally) {
		Text(
			text = stringResource(R.string.MPT_playCount),
			fontSize = 10.sp,
			color = Color(0xFF888888),
		)
		Text(
			text = value.toString(),
			maxLines = 1,
			softWrap = false,
			fontWeight = FontWeight.Bold,
			color = Color(0xFF1A1A1A),
		)
	}
}

@Composable
private fun PackDates(createdAt: Date?, lastOpenedAt: Date?) {
	Column(horizontalAlignment = if (LocalDensity.current.fontScale > 1f) Alignment.Start else Alignment.End) {
		DateRow(stringResource(R.string.MPP_downloadedDate), formatDate(createdAt))
		DateRow(stringResource(R.string.MPP_lastPlayed), formatDate(lastOpenedAt))
	}
}

@Composable
private fun PropertyRow(largeText: Boolean, content: @Composable (Modifier) -> Unit) {
	if (largeText) {
		Column(modifier = Modifier.fillMaxWidth()) { content(Modifier.fillMaxWidth()) }
	} else {
		Row(modifier = Modifier.fillMaxWidth()) { content(Modifier.weight(1f)) }
	}
}

@Composable
fun HeaderRow(
	isBookmarked: Boolean,
	onBookmarkToggle: () -> Unit,
	onDelete: () -> Unit,
) {
	Row(
		modifier = Modifier.fillMaxWidth(),
		verticalAlignment = Alignment.CenterVertically,
	) {
		IconButton(onClick = onBookmarkToggle, modifier = Modifier.focusRing(CircleShape).size(MainTouchTarget)) {
			Icon(
				painter = painterResource(
					if (isBookmarked) R.drawable.ic_bookmark_on else R.drawable.ic_bookmark_off
				),
				contentDescription = stringResource(R.string.cd_bookmark),
				tint = Color(0xFF555555),
			)
		}
		Spacer(Modifier.weight(1f))
		IconButton(onClick = onDelete, modifier = Modifier.focusRing(CircleShape).size(MainTouchTarget)) {
			Icon(painterResource(R.drawable.ic_delete_24dp), contentDescription = stringResource(R.string.cd_delete), tint = Color(0xFF555555))
		}
	}
}

@Composable
fun DateRow(label: String, value: String) {
	if (LocalDensity.current.fontScale > 1f) {
		Column {
			Text(text = label, fontSize = 10.sp, color = Color(0xFF888888))
			Text(text = value, fontSize = 10.sp, maxLines = 1, color = Color(0xFF333333))
		}
	} else {
		FlowRow(
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			itemVerticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = label,
				fontSize = 10.sp,
				color = Color(0xFF888888),
			)
			Text(
				text = value,
				fontSize = 10.sp,
				maxLines = 1,
				softWrap = false,
				color = Color(0xFF333333),
			)
		}
	}
}

@Composable
fun PropertyBlock(
	icon: Int,
	title: String,
	value: String,
	modifier: Modifier = Modifier,
) {
	Surface(
		modifier = modifier.padding(2.dp),
		shape = RoundedCornerShape(4.dp),
		color = Color(0xFFF2F2F2),
	) {
		Row(
			modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				painter = painterResource(icon),
				contentDescription = title,
				modifier = Modifier.size(20.dp),
				tint = Color(0xFF888888),
			)
			Spacer(Modifier.width(8.dp))
			Column {
				Text(
					text = title,
					fontSize = 10.sp,
					color = Color(0xFF888888),
					lineHeight = 12.sp,
				)
				Text(
					text = value,
					fontWeight = FontWeight.Bold,
					fontSize = 14.sp,
					color = Color(0xFF1A1A1A),
					lineHeight = 16.sp,
				)
			}
		}
	}
}
