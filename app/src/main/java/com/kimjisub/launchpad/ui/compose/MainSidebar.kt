package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R

/** Whether the side panel around this is the narrow one of small screens. */
private val LocalNarrowSidePanel = compositionLocalOf { false }

private object SidePanelStyle {
	val NarrowBelow = 200.dp
	val Eyebrow = Color(0xFFB8C5D7)
	val Text = Color(0xFFEDF3FC)
	val ButtonBackground = Color(0xFF283446)
	val ButtonBorder = Color(0xFF46556D)
	val QuietText = Color(0xFFC7D1DF)
	val Divider = Color(0xFF354052)
	val ButtonShape = RoundedCornerShape(6.dp)
}

/** Minimum size of anything pressed on the main screen. */
val MainTouchTarget = 48.dp

/**
 * The fixed side panel: logo, a scrolling body (the library or the selected pack), then what never scrolls
 * away: [pinned] (the update notice), Store and Import, Library info and Settings.
 */
@Composable
fun MainSidebar(
	width: Dp,
	onStoreClick: () -> Unit,
	onImportClick: () -> Unit,
	onLibraryInfoClick: () -> Unit,
	onSettingsClick: () -> Unit,
	storeFocus: FocusRequester,
	modifier: Modifier = Modifier,
	/** What [body] shows; showing something else starts from its top. */
	bodyKey: Any? = null,
	pinned: (@Composable () -> Unit)? = null,
	body: @Composable ColumnScope.() -> Unit,
) {
	val narrow = width < SidePanelStyle.NarrowBelow
	Column(
		modifier = modifier
			.width(width)
			.fillMaxHeight()
			.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(9.dp))
			.padding(if (narrow) 12.dp else 16.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Image(
			painter = painterResource(R.drawable.custom_logo),
			contentDescription = stringResource(R.string.cd_logo),
			modifier = Modifier.width(if (narrow) 118.dp else 136.dp).height(40.dp),
			contentScale = ContentScale.Fit,
			alignment = Alignment.CenterStart,
		)
		Column(
			modifier = Modifier
				.weight(1f)
				.fillMaxWidth()
				.verticalScroll(key(bodyKey) { rememberScrollState() }),
		) {
			CompositionLocalProvider(LocalNarrowSidePanel provides narrow) { body() }
		}
		pinned?.invoke()
		Row(
			modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			SidePanelButton(stringResource(R.string.store), Modifier.weight(1f).fillMaxHeight().focusRequester(storeFocus), onClick = onStoreClick)
			SidePanelButton(stringResource(R.string.main_import), Modifier.weight(1f).fillMaxHeight(), onClick = onImportClick)
		}
		HorizontalDivider(color = SidePanelStyle.Divider)
		Row(
			modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
			horizontalArrangement = Arrangement.spacedBy(4.dp),
		) {
			SidePanelButton(stringResource(R.string.main_library_info), Modifier.weight(1f).fillMaxHeight(), quiet = true, onClick = onLibraryInfoClick)
			SidePanelButton(stringResource(R.string.setting), Modifier.weight(1f).fillMaxHeight(), quiet = true, onClick = onSettingsClick)
		}
	}
}

/** What the side panel says about the selected pack; its full title wraps here rather than being cut. */
@Composable
fun SelectedPackSummary(
	title: String,
	producer: String,
	onManageClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Column(modifier = modifier.fillMaxWidth()) {
		SidePanelEyebrow(stringResource(R.string.main_selected_eyebrow))
		SidePanelTitle(title)
		SidePanelNote(producer)
		SidePanelButton(
			stringResource(R.string.main_pack_manage),
			Modifier.fillMaxWidth(),
			quiet = true,
			textAlign = TextAlign.Start,
			onClick = onManageClick,
		)
	}
}

/**
 * With large text there is no room for the side panel: these four stay at the bottom of the one list panel.
 * The first is the selected pack's info, or the library's while nothing is selected.
 */
@Composable
fun MainQuickActions(
	firstLabel: String,
	onFirstClick: () -> Unit,
	onStoreClick: () -> Unit,
	onImportClick: () -> Unit,
	onSettingsClick: () -> Unit,
	storeFocus: FocusRequester,
	modifier: Modifier = Modifier,
) {
	Row(
		modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		val cell = Modifier.weight(1f).fillMaxHeight()
		SidePanelButton(firstLabel, cell, onClick = onFirstClick)
		SidePanelButton(stringResource(R.string.store), cell.focusRequester(storeFocus), onClick = onStoreClick)
		SidePanelButton(stringResource(R.string.main_import), cell, onClick = onImportClick)
		SidePanelButton(stringResource(R.string.setting), cell, onClick = onSettingsClick)
	}
}

@Composable
fun SidePanelEyebrow(text: String) {
	Text(
		text = text,
		fontSize = 12.sp,
		lineHeight = 16.sp,
		color = SidePanelStyle.Eyebrow,
		modifier = Modifier.padding(top = 3.dp, bottom = 6.dp),
	)
}

@Composable
fun SidePanelTitle(text: String) {
	val narrow = LocalNarrowSidePanel.current
	Text(
		text = text,
		fontSize = if (narrow) 16.sp else 18.sp,
		lineHeight = if (narrow) 22.sp else 25.sp,
		fontWeight = FontWeight.Bold,
		color = SidePanelStyle.Text,
		modifier = Modifier.padding(bottom = 6.dp),
	)
}

@Composable
fun SidePanelNote(text: String, color: Color = SidePanelStyle.Eyebrow) {
	Text(
		text = text,
		fontSize = 12.sp,
		lineHeight = 19.sp,
		color = color,
		modifier = Modifier.padding(bottom = 4.dp),
	)
}

@Composable
fun SidePanelButton(
	text: String,
	modifier: Modifier = Modifier,
	quiet: Boolean = false,
	textAlign: TextAlign = TextAlign.Center,
	contentDescription: String? = null,
	onClick: () -> Unit,
) {
	Box(
		modifier = modifier
			.heightIn(min = MainTouchTarget)
			.then(
				if (quiet) Modifier
				else Modifier
					.background(SidePanelStyle.ButtonBackground, SidePanelStyle.ButtonShape)
					.border(1.dp, SidePanelStyle.ButtonBorder, SidePanelStyle.ButtonShape)
			)
			.focusRing(SidePanelStyle.ButtonShape)
			.clickable(role = Role.Button, onClick = onClick)
			.then(
				if (contentDescription != null) Modifier.clearAndSetSemantics { this.contentDescription = contentDescription }
				else Modifier
			)
			.padding(horizontal = if (quiet) 0.dp else 4.dp, vertical = 8.dp),
		contentAlignment = if (textAlign == TextAlign.Start) Alignment.CenterStart else Alignment.Center,
	) {
		Text(
			text = text,
			fontSize = 12.sp,
			lineHeight = 16.sp,
			letterSpacing = 0.sp,
			fontWeight = FontWeight.Medium,
			color = if (quiet) SidePanelStyle.QuietText else SidePanelStyle.Text,
			textAlign = textAlign,
		)
	}
}
