package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.DarkSurfaceHighest
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.Orange
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.viewmodel.FirstPlayPack
import com.kimjisub.launchpad.viewmodel.PlayNow

/**
 * A single space for the first action: "Play now" fetches one pack and opens it. While it does, the
 * same place shows how far it is, and what went wrong if it fails. The library's rail and information
 * panel return with a pack.
 */
@Composable
fun EmptyLibraryScreen(
	playNow: PlayNow.State,
	offline: Boolean,
	onPlayNow: () -> Unit,
	onCancelPlayNow: () -> Unit,
	onStore: () -> Unit,
	onOpenFile: () -> Unit,
	onGuide: () -> Unit,
	onSettings: () -> Unit,
	updateNotice: (@Composable () -> Unit)?,
	onCheckUpdate: (() -> Unit)?,
	checkingUpdate: Boolean,
	modifier: Modifier = Modifier,
) {
	BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom))) {
		val tablet = maxWidth >= 1000.dp && maxHeight >= 600.dp
		val small = maxWidth < 700.dp || maxHeight < 380.dp
		val largeText = LocalDensity.current.fontScale > 1.2f
		val scale = if (tablet) 1.3f else 1f
		val side = if (tablet) 48.dp else 24.dp
		val header = if (tablet) 72.dp else if (small) 52.dp else 56.dp
		Column(Modifier.fillMaxSize().testTag("empty_library")) {
			Row(
				Modifier.fillMaxWidth().heightIn(min = header).padding(horizontal = side),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Image(painterResource(R.drawable.logo_unipad_text_dark), stringResource(R.string.cd_logo), Modifier.width(if (tablet) 112.dp else 92.dp))
				Spacer(Modifier.weight(1f))
				if (updateNotice != null) updateNotice()
				else if (onCheckUpdate != null) TextButton(onClick = onCheckUpdate, enabled = !checkingUpdate) {
					Text(stringResource(R.string.update_check), fontSize = 11.sp, color = Gray1)
				}
				IconButton(onClick = onGuide, modifier = Modifier.size(48.dp).focusRing().testTag("empty_guide")) {
					Icon(Icons.AutoMirrored.Outlined.HelpOutline, stringResource(R.string.empty_guide), tint = Gray1, modifier = Modifier.size(24.dp))
				}
				IconButton(onClick = onSettings, modifier = Modifier.size(48.dp).focusRing().testTag("empty_settings")) {
					Icon(painterResource(R.drawable.sym_settings), stringResource(R.string.setting), tint = Color.White, modifier = Modifier.size(24.dp))
				}
			}
			Row(
				Modifier.weight(1f).fillMaxWidth().padding(horizontal = side, vertical = 8.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.Center,
			) {
				if (!largeText) {
					PadPicture(Modifier.size(if (tablet) 280.dp else if (small) 148.dp else 184.dp))
					Spacer(Modifier.width(if (tablet) 80.dp else if (small) 32.dp else 56.dp))
				}
				Column(
					Modifier.weight(1f, fill = false).widthIn(max = if (tablet) 480.dp else if (largeText) 520.dp else 360.dp).fillMaxSize(),
					verticalArrangement = Arrangement.Center,
				) {
					// The action stays in view even when a short screen needs to scroll the title and links.
					WholeWordsText(
						stringResource(R.string.empty_title), color = Color.White,
						style = TextStyle(fontSize = (24 * scale).sp, lineHeight = (31 * scale).sp, fontWeight = FontWeight.Bold),
						modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth(),
						textModifier = Modifier.semantics { heading() },
					)
					val busy = playNow is PlayNow.State.Receiving || playNow is PlayNow.State.Ready || playNow == PlayNow.State.Opening
					val slot = Modifier.padding(top = 20.dp).fillMaxWidth().heightIn(min = (56 * scale).dp)
					if (busy) PlayNowProgress((playNow as? PlayNow.State.Receiving)?.fraction, onCancelPlayNow, scale, slot)
					else Button(
						onClick = onPlayNow,
						modifier = slot.testTag("empty_play_now"),
						shape = RoundedCornerShape(8.dp),
						colors = ButtonDefaults.buttonColors(containerColor = BrandOrange, contentColor = OnBrandOrange),
					) {
						Icon(painterResource(R.drawable.sym_play_arrow_fill1), null, Modifier.size((24 * scale).dp))
						Spacer(Modifier.width(8.dp))
						Text(
							stringResource(if (playNow == PlayNow.State.Failed) R.string.update_retry else R.string.empty_primary),
							fontSize = (16 * scale).sp, fontWeight = FontWeight.Bold,
						)
					}
					PlayNowNote(failed = playNow == PlayNow.State.Failed, offline = offline && !busy, scale)
					FlowRow(
						Modifier.offset(x = (-12).dp).heightIn(max = if (largeText && small) 64.dp else 120.dp).verticalScroll(rememberScrollState()),
					) {
						QuietAction(R.drawable.sym_shopping_basket, R.string.store, "empty_store", scale, onStore)
						QuietAction(R.drawable.sym_folder_open, R.string.empty_file, "empty_file", scale, onOpenFile)
					}
				}
			}
		}
	}
}

/** The button's place while the pack is on its way: how far it is, and the way out. */
@Composable
private fun PlayNowProgress(fraction: Float?, onCancel: () -> Unit, scale: Float, modifier: Modifier) {
	Row(
		modifier.background(DarkSurfaceHighest, RoundedCornerShape(8.dp)).padding(start = 16.dp).testTag("empty_progress"),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			Row {
				Text(stringResource(R.string.empty_preparing), color = Color.White, fontSize = (14 * scale).sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
				if (fraction != null) Text("${(fraction * 100).toInt()}%", color = Color.White, fontSize = (14 * scale).sp)
			}
			val bar = Modifier.fillMaxWidth().height(4.dp)
			val track = Color.White.copy(alpha = 0.15f)
			if (fraction != null) LinearProgressIndicator({ fraction }, bar, color = BrandOrange, trackColor = track, gapSize = 0.dp, drawStopIndicator = {})
			else LinearProgressIndicator(bar, color = BrandOrange, trackColor = track, gapSize = 0.dp)
		}
		IconButton(onClick = onCancel, modifier = Modifier.padding(horizontal = 4.dp).size(48.dp).focusRing().testTag("empty_cancel")) {
			Icon(painterResource(R.drawable.sym_close), stringResource(R.string.cancel), tint = Gray1, modifier = Modifier.size(24.dp))
		}
	}
}

/** One line under the action: the song it plays, or why it could not. */
@Composable
private fun PlayNowNote(failed: Boolean, offline: Boolean, scale: Float) {
	val problem = if (offline) R.string.offline_notice else if (failed) R.string.empty_failed else null
	Row(
		Modifier.padding(top = 8.dp).testTag("empty_note"),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		val size = Modifier.size((16 * scale).dp)
		if (problem != null) Icon(Icons.Outlined.ErrorOutline, null, size, tint = Orange)
		else Icon(painterResource(R.drawable.sym_music_note), null, size, tint = Gray1)
		Text(
			if (problem != null) stringResource(problem) else "${FirstPlayPack.title} · ${FirstPlayPack.megabytes} MB",
			color = if (problem != null) Color.White else Gray1, fontSize = (12 * scale).sp, lineHeight = (16 * scale).sp,
		)
	}
}

@Composable
private fun QuietAction(icon: Int, label: Int, tag: String, scale: Float, onClick: () -> Unit) {
	TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).focusRing().testTag(tag)) {
		Icon(painterResource(icon), null, Modifier.size((18 * scale).dp), tint = Gray1)
		Spacer(Modifier.width(6.dp))
		Text(stringResource(label), color = Gray1, fontSize = (14 * scale).sp)
	}
}

/** The four-by-four pad illustration uses the logo's two colours; it is decorative and silent. */
@Composable
private fun PadPicture(modifier: Modifier) {
	Canvas(modifier.testTag("empty_pads")) {
		val gap = size.width * 0.05f
		val pad = (size.width - gap * 3) / 4
		val lit = mapOf(1 to BrandOrange, 3 to PadCyan, 4 to PadCyan, 6 to BrandOrange, 9 to PadCyan, 11 to BrandOrange, 12 to BrandOrange, 14 to PadCyan)
		repeat(16) { index ->
			drawRoundRect(lit[index] ?: DarkSurfaceHighest, Offset((index % 4) * (pad + gap), (index / 4) * (pad + gap)), Size(pad, pad), CornerRadius(pad * 0.18f))
		}
	}
}
