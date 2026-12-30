package com.kimjisub.launchpad.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.viewmodel.FirstPlayPack
import com.kimjisub.launchpad.viewmodel.PlayNow

/**
 * The one row of a library without packs: [FirstPlayPack], offered and not yet there. A press receives
 * it, and the row itself shows how far it is with a way to stop, or why it could not be received. It
 * is no pack of the library, so nothing counts, sorts or finds it.
 */
@Composable
fun StarterPackRow(state: PlayNow.State, offline: Boolean, onReceive: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
	val waiting = state == PlayNow.State.Idle || state == PlayNow.State.Failed
	val problem = when {
		!waiting -> null
		offline -> R.string.offline_notice
		state == PlayNow.State.Failed -> R.string.empty_failed
		else -> null
	}
	val fraction = (state as? PlayNow.State.Receiving)?.fraction
	MainPackRow(
		title = FirstPlayPack.title,
		producer = "${FirstPlayPack.megabytes} ${stringResource(R.string.mb)}",
		hasLed = true,
		hasAutoPlay = true,
		isBookmarked = false,
		isError = false,
		selected = false,
		onClick = onReceive.takeIf { waiting },
		status = if (waiting) null else RowStatus(
			text = fraction?.let { "${(it * 100).toInt()}%" } ?: stringResource(R.string.empty_preparing),
			progress = RowStatus.Progress(fraction),
		),
		problem = problem?.let { stringResource(it) },
		trailing = {
			when {
				state is PlayNow.State.Receiving -> Box(
					Modifier.size(MainTouchSize).focusRing(CircleShape).clickable(role = Role.Button, onClick = onCancel).testTag("main_starter_cancel"),
					contentAlignment = Alignment.Center,
				) {
					RowCircle(painterResource(R.drawable.sym_close), stringResource(R.string.cancel))
				}
				// The whole row is the button; these say what it does.
				problem != null -> RowCircle(rememberVectorPainter(Icons.Filled.Refresh), stringResource(R.string.update_retry))
				waiting -> RowCircle(painterResource(R.drawable.sym_download), stringResource(R.string.download))
			}
		},
		modifier = modifier.testTag("main_starter_pack"),
	)
}
