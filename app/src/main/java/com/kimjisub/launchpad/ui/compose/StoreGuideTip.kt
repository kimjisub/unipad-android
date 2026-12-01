package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.theme.Gray1

/**
 * The Store's left panel while the first-play guide brought a new player here: what to do in the
 * list, that getting a pack needs the internet, and a way to end the guide. It stands where the
 * Store's own summary is and leaves the list untouched; with large text it scrolls.
 */
@Composable
fun StoreGuideTipContent(showSteps: Boolean, onHide: () -> Unit, modifier: Modifier = Modifier) {
	ProvideTabletScale {
		Surface(
			modifier = modifier.fillMaxSize(),
			shape = RoundedCornerShape(8.dp),
			color = MaterialTheme.colorScheme.surface,
			border = BorderStroke(1.dp, Gray1.copy(alpha = 0.6f)),
		) {
			BoxWithConstraints {
				Column(
					modifier = Modifier
						.verticalScroll(rememberScrollState())
						.heightIn(min = maxHeight)
						.padding(horizontal = 24.dp, vertical = 16.dp),
					verticalArrangement = Arrangement.Center,
				) {
					if (showSteps) {
						FirstPlayStepRail(FirstPlayStep.GET, StepRailColors.OnDark, Modifier.fillMaxWidth())
						Spacer(Modifier.height(14.dp))
					}
					Text(
						text = stringResource(R.string.first_play_store_title),
						color = Color.White,
						fontSize = 20.sp,
						lineHeight = 1.3.em,
						fontWeight = FontWeight.Bold,
						modifier = Modifier.semantics { heading() },
					)
					Spacer(Modifier.height(8.dp))
					Text(
						text = stringResource(R.string.first_play_store_body),
						color = Color.White.copy(alpha = 0.88f),
						fontSize = 14.sp,
						lineHeight = 1.45.em,
					)
					Spacer(Modifier.height(12.dp))
					Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						val iconSize = with(LocalDensity.current) { 16.sp.toDp() }
						Icon(Icons.Outlined.Info, contentDescription = null, tint = Gray1, modifier = Modifier.padding(top = 1.dp).size(iconSize))
						Text(
							text = stringResource(R.string.first_play_store_net),
							color = Gray1,
							fontSize = 13.sp,
							lineHeight = 1.4.em,
						)
					}
					Spacer(Modifier.height(8.dp))
					TipLink(stringResource(R.string.first_play_store_hide), Icons.Outlined.Close, Gray1, Role.Button, onHide)
				}
			}
		}
	}
}
