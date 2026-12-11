package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R

/**
 * The store tab's information panel while the first-play guide brought a new player here: what to do in the
 * list, that getting a pack needs the internet, and a way to end the guide. It stands where the
 * Store's own summary is and leaves the list untouched; with large text it scrolls.
 */
@Composable
fun StoreGuideTipContent(showSteps: Boolean, onHide: () -> Unit, modifier: Modifier = Modifier, offline: Boolean = false) {
	PanelSurface(modifier) {
		Column(
			Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			if (showSteps) FirstPlayStepRail(FirstPlayStep.GET, StepRailColors.OnDark, Modifier.fillMaxWidth())
			StoreWholeWordText(
				text = stringResource(R.string.first_play_store_title),
				color = MaterialTheme.colorScheme.onSurface,
				fontSize = 20.sp,
				lineHeight = 1.3.em,
				fontWeight = FontWeight.Bold,
				modifier = Modifier.semantics { heading() },
			)
			Text(
				text = stringResource(R.string.first_play_store_body),
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				fontSize = 14.sp,
				lineHeight = 1.45.em,
			)
			if (offline) Text(
				text = stringResource(R.string.first_play_store_net),
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				fontSize = 13.sp,
				lineHeight = 1.4.em,
			)
			TipLink(stringResource(R.string.first_play_store_hide), Icons.Outlined.Close, MaterialTheme.colorScheme.onSurfaceVariant, Role.Button, onHide)
		}
	}
}
