package com.kimjisub.launchpad.ui.compose

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Blue
import com.kimjisub.launchpad.ui.theme.DarkSurface
import com.kimjisub.launchpad.ui.theme.PlayPalette

/**
 * "No sound?", from the play menu's "Playing help" row: media volume, earphones or Bluetooth, pads without a sound. Its own window, so a
 * tap on the dimmed outside or the system back only closes it and never reaches a pad behind.
 * With large text the title and the button stay put and the sentences scroll between them.
 */
@Composable
fun SoundHelpDialog(onDismiss: () -> Unit) {
	// Read from the play screen's window before the dialog opens its own.
	val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { DpSize(it.width.toDp(), it.height.toDp()) } }
	AppDialog(
		onDismissRequest = onDismiss,
		properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
	) {
		Column(
			modifier = Modifier
				.width(min(440.dp, window.width - 64.dp))
				.heightIn(max = window.height - 32.dp)
				.background(DarkSurface, RoundedCornerShape(12.dp)),
		) {
			Text(
				text = stringResource(R.string.first_play_help_title),
				color = Color.White,
				fontSize = 20.sp,
				fontWeight = FontWeight.Bold,
				lineHeight = 1.3.em,
				style = TextStyle(lineBreak = phraseLineBreak),
				modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 10.dp).semantics { heading() },
			)
			Column(
				modifier = Modifier
					.weight(1f, fill = false)
					.verticalScroll(rememberScrollState())
					.padding(horizontal = 24.dp),
			) {
				HelpRow(Icons.AutoMirrored.Outlined.VolumeUp, R.string.first_play_help_volume)
				HelpRow(Icons.Outlined.Headphones, R.string.first_play_help_output)
				HelpRow(Icons.Outlined.GridView, R.string.first_play_help_silent_pads)
			}
			Box(
				modifier = Modifier
					.padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 16.dp)
					.fillMaxWidth()
					.heightIn(min = 48.dp)
					.focusRing()
					.background(Blue, RoundedCornerShape(8.dp))
					.clickable(role = Role.Button, onClick = onDismiss)
					.padding(horizontal = 20.dp, vertical = 8.dp),
				contentAlignment = Alignment.Center,
			) {
				Text(
					text = stringResource(R.string.first_play_help_back),
					color = Color.White,
					fontSize = 16.sp,
					fontWeight = FontWeight.Bold,
					textAlign = TextAlign.Center,
					style = TextStyle(lineBreak = phraseLineBreak),
				)
			}
		}
	}
}

@Composable
private fun HelpRow(icon: ImageVector, @StringRes text: Int) {
	Row(
		modifier = Modifier.padding(vertical = 10.dp),
		horizontalArrangement = Arrangement.spacedBy(14.dp),
	) {
		Icon(icon, contentDescription = null, tint = PlayPalette.firstPlayGuide, modifier = Modifier.padding(top = 1.dp).size(22.dp))
		Text(
			text = stringResource(text),
			color = Color.White,
			fontSize = 14.sp,
			lineHeight = 1.45.em,
			style = TextStyle(lineBreak = phraseLineBreak),
		)
	}
}
