package com.kimjisub.launchpad.ui.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.folders.PackFolder
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Notice
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Place
import java.text.Collator

/** Folders in the order people read names in the screen's language. */
@Composable
internal fun sortedFolders(folders: List<PackFolder>): List<PackFolder> {
	val locale = LocalConfiguration.current.locales[0]
	return remember(folders, locale) {
		val collator = Collator.getInstance(locale)
		folders.sortedWith(Comparator<PackFolder> { a, b -> collator.compare(a.name, b.name) }.thenBy { it.id })
	}
}

/** The open list's name over the library, with the way back to the folders and what can be done with the list. */
@Composable
fun LibraryHeader(folders: LibraryFoldersViewModel, modifier: Modifier = Modifier) {
	val place = folders.place
	Row(modifier.fillMaxWidth().heightIn(min = MainTouchSize).testTag("folders_header"), verticalAlignment = Alignment.CenterVertically) {
		if (folders.canGoBack) FolderIconButton(R.drawable.sym_arrow_back, stringResource(R.string.folders_back), "folders_back") { folders.back() }
		else Spacer(Modifier.width(12.dp))
		Text(
			text = when (place) {
				Place.Overview -> stringResource(R.string.folders_title)
				Place.All -> stringResource(R.string.folders_all)
				Place.Unfiled -> stringResource(R.string.folders_unfiled)
				is Place.Folder -> folders.currentFolder?.name.orEmpty()
			},
			fontSize = 20.sp,
			lineHeight = 26.sp,
			fontWeight = FontWeight.Medium,
			color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 6.dp).semantics { heading() }.testTag("folders_place"),
		)
		if (place == Place.Overview) return@Row
		// On the first list Back leaves the app, so the way to the folders is no arrow but says where it leads.
		if (!folders.canGoBack) FolderButton(
			stringResource(R.string.folders_back), FolderButtonKind.PLAIN, "folders_back", icon = R.drawable.sym_folder,
		) { folders.open(Place.Overview) }
		else if (folders.unreadable) {
			FolderIconButton(R.drawable.sym_folder, stringResource(R.string.folders_read_again), "folders_read_again") { folders.readAgain() }
		}
		if (folders.unreadable || folders.picking != null) return@Row
		FolderIconButton(R.drawable.sym_check_box, stringResource(R.string.folders_select_packs), "folders_select") { folders.startPicking() }
		// Only a folder of the person's own can be renamed or deleted.
		if (place is Place.Folder) {
			FolderIconButton(R.drawable.sym_more_vert, stringResource(R.string.folders_menu), "folders_menu") { folders.showFolderMenu() }
		}
	}
}

/** All packs and Unfiled over the person's own folders, each with how many packs it has. */
@Composable
fun FolderOverview(folders: LibraryFoldersViewModel, contentPadding: PaddingValues, modifier: Modifier = Modifier) {
	val organization = folders.organization ?: return
	val sorted = sortedFolders(organization.folders)
	LazyColumn(modifier.testTag("folders_overview"), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
		item(key = "all") {
			FolderRow(R.drawable.sym_list, stringResource(R.string.folders_all), folders.countAll.toString(), "folders_row_all") { folders.open(Place.All) }
		}
		item(key = "unfiled") {
			FolderRow(R.drawable.sym_inbox, stringResource(R.string.folders_unfiled), folders.count(null).toString(), "folders_row_unfiled") {
				folders.open(Place.Unfiled)
			}
		}
		item(key = "section") {
			FolderSection { FolderIconButton(R.drawable.sym_add, stringResource(R.string.folders_create), "folders_create") { folders.askNewFolder() } }
		}
		items(sorted, key = { "folder:${it.id}" }) { folder ->
			val count = folders.count(folder.id)
			FolderRow(R.drawable.sym_folder, folder.name, pluralStringResource(R.plurals.folders_count, count, count), "folders_row") {
				folders.open(Place.Folder(folder.id))
			}
		}
	}
}

/** The line that sets the person's folders apart from the built-in lists. */
@Composable
internal fun FolderSection(action: @Composable () -> Unit) {
	Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
		Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.surfaceVariant))
		Row(Modifier.fillMaxWidth().heightIn(min = MainTouchSize), verticalAlignment = Alignment.CenterVertically) {
			Text(
				stringResource(R.string.folders_section),
				fontSize = 14.sp,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.weight(1f).padding(start = 16.dp).semantics { heading() },
			)
			action()
		}
	}
}

@Composable
private fun FolderRow(@DrawableRes icon: Int, name: String, count: String, tag: String, onClick: () -> Unit) {
	Row(
		Modifier
			.fillMaxWidth()
			.heightIn(min = 56.dp)
			.clip(MainRowShape)
			.focusRing(MainRowShape)
			.clickable(role = Role.Button, onClick = onClick)
			.testTag(tag)
			.padding(horizontal = 16.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(16.dp),
	) {
		Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
		Text(name, fontSize = 15.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
		Text(count, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}

/** A pack while packs are being picked: a box to tick in place of the row's signs. */
@Composable
fun PickPackRow(title: String, producer: String, folder: String?, picked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
	val colors = MaterialTheme.colorScheme
	Row(
		modifier
			.fillMaxWidth()
			.heightIn(min = 56.dp)
			.clip(MainRowShape)
			.background(if (picked) colors.surfaceContainerHighest else Color.Transparent)
			.focusRing(MainRowShape)
			.toggleable(picked, role = Role.Checkbox, onValueChange = { onToggle() })
			.padding(horizontal = 16.dp, vertical = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(16.dp),
	) {
		Icon(
			painterResource(if (picked) R.drawable.sym_check_box else R.drawable.sym_check_box_outline_blank),
			null,
			Modifier.size(24.dp),
			tint = if (picked) colors.onSurface else colors.onSurfaceVariant,
		)
		Column(Modifier.weight(1f)) {
			Text(title, fontSize = 15.sp, lineHeight = 20.sp, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
			ProducerAndFolder(producer, folder)
		}
	}
}

/** The row's second line: who made the pack and, in All packs, where it is filed. A long one of the two leaves room for the other. */
@Composable
internal fun ProducerAndFolder(producer: String, folder: String?, modifier: Modifier = Modifier) {
	val line: @Composable (String, Modifier) -> Unit = { text, textModifier ->
		Text(
			text = text,
			fontSize = 12.sp,
			lineHeight = 16.sp,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = textModifier,
		)
	}
	if (folder == null) line(producer, modifier)
	else Row(modifier) {
		line(producer, Modifier.weight(1f, fill = false))
		line(" · $folder", Modifier.weight(1f, fill = false))
	}
}

/** How many packs are picked, and the two ways on. */
@Composable
fun PickBar(folders: LibraryFoldersViewModel, modifier: Modifier = Modifier) {
	val count = folders.picking?.packs?.size ?: return
	Column(modifier.fillMaxWidth().testTag("folders_pick_bar")) {
		Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.surfaceVariant))
		FlowRow(
			Modifier.fillMaxWidth().padding(vertical = 8.dp),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			itemVerticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				pluralStringResource(R.plurals.folders_selected, count, count),
				fontSize = 14.sp,
				color = MaterialTheme.colorScheme.onSurface,
				modifier = Modifier.padding(start = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
			)
			FolderButton(stringResource(R.string.cancel), FolderButtonKind.PLAIN, "folders_pick_cancel") { folders.stopPicking() }
			Spacer(Modifier.weight(1f))
			FolderButton(
				stringResource(R.string.folders_move), FolderButtonKind.PRIMARY, "folders_pick_move",
				enabled = count > 0, icon = R.drawable.sym_folder,
			) { folders.movePicked() }
		}
	}
}

/** A list without packs; a folder of the person's own offers to fill it. */
@Composable
fun EmptyFolder(onChoosePacks: (() -> Unit)?, modifier: Modifier = Modifier) {
	BoxWithConstraints(modifier.fillMaxWidth()) {
		Column(
			Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().heightIn(min = maxHeight).padding(16.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
		) {
			Icon(painterResource(R.drawable.sym_folder), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
			Text(stringResource(R.string.folders_empty), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
			if (onChoosePacks != null) FolderButton(
				stringResource(R.string.folders_choose_packs), FolderButtonKind.PRIMARY, "folders_choose_packs",
				icon = R.drawable.sym_add, onClick = onChoosePacks,
			)
		}
	}
}

/** What has just happened to the folders, with the one thing to do about it. */
@Composable
fun FolderNotice(notice: Notice, folders: LibraryFoldersViewModel, modifier: Modifier = Modifier) {
	val text = when (notice) {
		is Notice.Moved -> {
			val name = notice.folder ?: stringResource(R.string.folders_unfiled)
			val destination = stringResource(if (endsInConsonant(name)) R.string.folders_destination_closed else R.string.folders_destination, name)
			pluralStringResource(R.plurals.folders_moved, notice.count, notice.count, destination)
		}
		is Notice.Deleted -> if (notice.count == 0) stringResource(R.string.folders_deleted_empty)
		else pluralStringResource(R.plurals.folders_deleted, notice.count, notice.count)
		is Notice.Restored -> {
			val restored = pluralStringResource(R.plurals.folders_restored, notice.restored, notice.restored)
			if (notice.kept == 0) restored else restored + " · " + pluralStringResource(R.plurals.folders_kept, notice.kept, notice.kept)
		}
		is Notice.Imported -> stringResource(R.string.folders_imported, notice.title)
		is Notice.Unverified -> pluralStringResource(R.plurals.folders_unverified, notice.count, notice.count)
	}
	val action = when (notice) {
		is Notice.Moved, is Notice.Deleted -> R.string.folders_undo
		is Notice.Restored -> R.string.folders_dismiss
		is Notice.Imported -> R.string.folders_move
		is Notice.Unverified -> R.string.folders_show_unfiled
	}
	Row(
		modifier
			.fillMaxWidth()
			// A pad of the background around it sets it apart from the rows it covers.
			.background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
			.padding(4.dp)
			.background(MaterialTheme.colorScheme.surfaceVariant, MainRowShape)
			.heightIn(min = 56.dp)
			.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
			.testTag("folders_notice"),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(
			text,
			fontSize = 14.sp,
			lineHeight = 19.sp,
			color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
		)
		FolderButton(stringResource(action), FolderButtonKind.PLAIN, "folders_notice_action") {
			when (notice) {
				is Notice.Moved, is Notice.Deleted -> folders.undo()
				is Notice.Restored -> folders.dismissNotice()
				is Notice.Imported -> folders.askMove(notice.path, notice.title)
				is Notice.Unverified -> folders.open(Place.Unfiled)
			}
		}
	}
}

/** Whether a Korean ending after [name] takes the form for a final consonant; "ㄹ" takes the other one. */
internal fun endsInConsonant(name: String): Boolean {
	val last = name.lastOrNull { it.isLetterOrDigit() } ?: return false
	return when (last) {
		in '가'..'힣' -> (last - '가') % 28 !in listOf(0, 8)
		// Digits as they are read in Korean: 영, 삼 and 육 end in a consonant, 일, 칠 and 팔 in "ㄹ".
		'0', '3', '6' -> true
		else -> false
	}
}

internal enum class FolderButtonKind { PRIMARY, SECONDARY, PLAIN, DANGER }

/** The main screen's word buttons: orange for the one thing a view is for, plain words beside it. */
@Composable
internal fun FolderButton(
	text: String,
	kind: FolderButtonKind,
	tag: String,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	@DrawableRes icon: Int? = null,
	onClick: () -> Unit,
) {
	val colors = MaterialTheme.colorScheme
	val background = when (kind) {
		FolderButtonKind.PRIMARY -> BrandOrange
		FolderButtonKind.SECONDARY -> colors.surfaceVariant
		else -> Color.Transparent
	}
	val content = when (kind) {
		FolderButtonKind.PRIMARY -> OnBrandOrange
		FolderButtonKind.DANGER -> colors.error
		else -> colors.onSurface
	}
	Row(
		modifier
			.alpha(if (enabled) 1f else 0.4f)
			.focusRing(MainRowShape)
			.clip(MainRowShape)
			.background(background)
			.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
			.testTag(tag)
			.heightIn(min = MainTouchSize)
			.widthIn(min = MainTouchSize)
			.padding(horizontal = 16.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
	) {
		if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp), tint = content)
		Text(text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = content, textAlign = TextAlign.Center)
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderIconButton(@DrawableRes icon: Int, label: String, tag: String, onClick: () -> Unit) {
	val colors = MaterialTheme.colorScheme
	NamedOnLongPress(label, TooltipAnchorPosition.Below) { showName ->
		Box(
			Modifier
				.size(MainTouchSize)
				.focusRing(CircleShape)
				.clip(CircleShape)
				.combinedClickable(
					interactionSource = remember { MutableInteractionSource() },
					indication = ripple(color = colors.onSurface),
					role = Role.Button,
					onLongClick = showName,
					onClick = onClick,
				)
				.semantics { contentDescription = label }
				.testTag(tag),
			contentAlignment = Alignment.Center,
		) { Icon(painterResource(icon), null, Modifier.size(24.dp), tint = colors.onSurfaceVariant) }
	}
}

/** Room for [noticeHeight] under the last row, so the notice never hides it for good. */
internal fun listEndPadding(bottom: Dp, noticeHeight: Dp): Dp = bottom + if (noticeHeight > 0.dp) noticeHeight + 8.dp else 0.dp
