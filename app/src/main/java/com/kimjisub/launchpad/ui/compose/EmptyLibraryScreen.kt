package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.DarkSurfaceHighest
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PadCyan

/** A single space for the first action; the library's rail and information panel return with a pack. */
@Composable
fun EmptyLibraryScreen(
	showSteps: Boolean,
	offline: Boolean,
	onGetPack: () -> Unit,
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
					Text(stringResource(R.string.update_check), fontSize = 11.sp, color = PadCyan)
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
					PadPicture(Modifier.size(if (tablet) 240.dp else if (small) 104.dp else 156.dp))
					Spacer(Modifier.width(if (tablet) 80.dp else if (small) 32.dp else 56.dp))
				}
				Column(
					Modifier.weight(1f, fill = false).widthIn(max = if (tablet) 680.dp else if (largeText) 720.dp else 520.dp).fillMaxSize(),
					verticalArrangement = Arrangement.Center,
				) {
					// The action stays in view even when a short screen needs to scroll the copy and links.
					Column(
						Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth(),
						verticalArrangement = Arrangement.spacedBy(8.dp),
					) {
						if (showSteps) {
							val density = LocalDensity.current
							CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * scale)) {
								FirstPlayStepRail(FirstPlayStep.GET, StepRailColors.OnDark, Modifier.testTag("empty_steps"))
							}
						}
						Text(
							stringResource(R.string.empty_title), color = Color.White,
							fontSize = (24 * scale).sp, lineHeight = (31 * scale).sp, fontWeight = FontWeight.Bold, style = TextStyle(lineBreak = LineBreak.Heading),
							modifier = Modifier.semantics { heading() },
						)
						Text(stringResource(R.string.empty_body), color = Gray1, fontSize = (14 * scale).sp, lineHeight = (20 * scale).sp, style = TextStyle(lineBreak = LineBreak.Heading))
						if (offline) Text(stringResource(R.string.offline_notice), color = Gray1, fontSize = (14 * scale).sp, lineHeight = (20 * scale).sp, style = TextStyle(lineBreak = LineBreak.Heading))
					}
					Button(
						onClick = onGetPack,
						modifier = Modifier.padding(top = 22.dp).heightIn(min = 52.dp).widthIn(min = if (tablet) 280.dp else 220.dp).testTag("empty_get_pack"),
						shape = RoundedCornerShape(8.dp),
						colors = ButtonDefaults.buttonColors(containerColor = BrandOrange, contentColor = OnBrandOrange),
					) {
						Icon(painterResource(R.drawable.sym_shopping_basket), null, Modifier.size(20.dp))
						Spacer(Modifier.width(8.dp))
						Text(stringResource(R.string.empty_primary), fontSize = (14 * scale).sp, fontWeight = FontWeight.Bold)
					}
					FlowRow(Modifier.fillMaxWidth().heightIn(max = if (largeText && small) 64.dp else 120.dp).verticalScroll(rememberScrollState())) {
						TextButton(onClick = onOpenFile, modifier = Modifier.heightIn(min = 48.dp).focusRing()) {
							Text(stringResource(R.string.empty_file), color = Color.White, fontSize = (14 * scale).sp)
						}
						TextButton(onClick = onGuide, modifier = Modifier.heightIn(min = 48.dp).focusRing()) {
							Text(stringResource(R.string.empty_guide), color = Gray1, fontSize = (14 * scale).sp)
						}
					}
				}
			}
		}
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
