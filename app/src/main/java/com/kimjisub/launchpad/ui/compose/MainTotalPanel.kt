package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Blue
import com.kimjisub.launchpad.ui.theme.Orange
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel

/** What the side panel says about the whole library while no pack is selected. */
@Composable
fun MainLibrarySummary(
	vm: MainTotalPanelViewModel,
	modifier: Modifier = Modifier,
) {
	val openCount by vm.openCount.observeAsState(0)
	val count = vm.unipackCount
	val capacity = vm.unipackCapacity
	Column(modifier = modifier.fillMaxWidth().testTag("main_library_summary")) {
		SidePanelEyebrow(stringResource(R.string.main_library_eyebrow))
		SidePanelTitle(
			if (count != null) pluralStringResource(R.plurals.main_library_packs, count, count)
			else stringResource(R.string.measuring),
		)
		SidePanelNote(
			listOfNotNull(
				capacity?.let { "$it ${stringResource(R.string.mb)}" },
				pluralStringResource(R.plurals.main_library_plays, openCount.toInt(), openCount.toInt()),
			).joinToString(" · "),
		)
		Version(vm)
	}
}

/** The library's numbers and version, behind "Library info". */
@Composable
fun MainLibraryInfoDialog(
	vm: MainTotalPanelViewModel,
	onDismiss: () -> Unit,
	onCheckUpdateClick: (() -> Unit)? = null,
	checkingUpdate: Boolean = false,
) {
	AppDialog(onDismissRequest = onDismiss) {
		Surface(
			shape = RoundedCornerShape(10.dp),
			color = MaterialTheme.colorScheme.surface,
			modifier = Modifier.testTag("main_library_info"),
		) {
			Column(
				modifier = Modifier
					.verticalScroll(rememberScrollState())
					.padding(20.dp),
				verticalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Text(
					text = stringResource(R.string.main_library_info),
					fontSize = 20.sp,
					fontWeight = FontWeight.Bold,
					color = MaterialTheme.colorScheme.onSurface,
				)
				Version(vm)
				Stats(vm)
				CheckUpdateLink(onCheckUpdateClick, checkingUpdate)
				SidePanelButton(stringResource(R.string.main_close), onClick = onDismiss)
			}
		}
	}
}

@Composable
private fun Version(vm: MainTotalPanelViewModel) =
	SidePanelNote(vm.version, color = if (vm.premium) Orange else MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun CheckUpdateLink(onCheckUpdateClick: (() -> Unit)?, checkingUpdate: Boolean) {
	if (onCheckUpdateClick != null) {
		Row(
			modifier = Modifier
				.focusRing()
				.clickable(enabled = !checkingUpdate) { onCheckUpdateClick() }
				.padding(vertical = 14.dp)
				.testTag("app_update_check"),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = stringResource(R.string.update_check),
				color = Blue,
				fontSize = 13.sp,
				maxLines = 3,
				overflow = TextOverflow.Ellipsis,
			)
			if (checkingUpdate) {
				Spacer(Modifier.width(6.dp))
				CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = Blue)
			}
		}
	}
}

@Composable
private fun Stats(vm: MainTotalPanelViewModel) {
	val openCount by vm.openCount.observeAsState(0)
	val unipackCount = vm.unipackCount
	val unipackCapacity = vm.unipackCapacity
	Column(
		modifier = Modifier
			.fillMaxWidth()
			.background(
				MaterialTheme.colorScheme.surfaceContainerHighest,
				RoundedCornerShape(8.dp),
			)
			.padding(12.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		StatRow(
			label = stringResource(R.string.MPT_playCount),
			value = openCount.toString(),
		)
		StatRow(
			label = stringResource(R.string.MTP_count),
			value = unipackCount?.toString() ?: "-",
		)
		StatRow(
			label = stringResource(R.string.MTP_size),
			value = if (unipackCapacity != null) "$unipackCapacity ${stringResource(R.string.mb)}" else "-",
		)
	}
}

@Composable
private fun StatRow(
	label: String,
	value: String,
) {
	val content: @Composable () -> Unit = {
		Text(
			text = label,
			fontSize = 12.sp,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
		)
		Text(
			text = value,
			fontSize = 14.sp,
			fontWeight = FontWeight.Bold,
			color = MaterialTheme.colorScheme.onSurface,
		)
	}
	if (LocalDensity.current.fontScale > 1f) {
		Column(modifier = Modifier.fillMaxWidth()) { content() }
	} else {
		Row(
			modifier = Modifier.fillMaxWidth(),
			horizontalArrangement = Arrangement.SpaceBetween,
			verticalAlignment = Alignment.CenterVertically,
		) { content() }
	}
}
