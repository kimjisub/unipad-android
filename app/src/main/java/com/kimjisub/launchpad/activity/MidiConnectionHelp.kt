package com.kimjisub.launchpad.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.midi.MidiConnectionStatus
import com.kimjisub.launchpad.midi.MidiConnectionStatus.Phase
import com.kimjisub.launchpad.ui.compose.WholeWordsText

/** Both web rows can be omitted together if the guide is still unavailable at release. */
internal object MidiHelpLinks {
	const val enabled = true
	const val guide = "https://unipad.io/docs/guide#launchpad"
	const val firmware = "https://unipad.io/docs/guide#custom-firmware"
}

@Composable
internal fun MidiStatusPanel(status: MidiConnectionStatus, onAllow: () -> Unit) {
	val title = when (status.phase) {
		Phase.NONE -> stringResource(R.string.midi_status_none)
		Phase.PERMISSION -> stringResource(R.string.midi_status_permission)
		Phase.DISCONNECTED -> stringResource(R.string.midi_status_disconnected)
		else -> stringResource(R.string.midi_status_connected, status.deviceName)
	}
	val detail = when {
		status.phase == Phase.NONE -> R.string.midi_status_none_detail
		status.phase == Phase.PERMISSION -> R.string.midi_status_permission_detail
		status.phase == Phase.DISCONNECTED -> R.string.midi_status_disconnected_detail
		status.phase == Phase.INPUT -> R.string.midi_status_input
		status.modelUnknown -> R.string.midi_status_unknown_detail
		status.phase == Phase.WAITING_LONG -> R.string.midi_status_wait_long
		else -> R.string.midi_status_wait
	}
	Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(10.dp)) {
		Column(Modifier.semantics(mergeDescendants = true) {
			traversalIndex = 0f
			if (status.phase == Phase.INPUT || status.phase == Phase.DISCONNECTED) liveRegion = LiveRegionMode.Polite
		}) {
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
				Box(Modifier.size(8.dp).background(
					when {
						status.phase == Phase.INPUT -> Color(0xFF66BB6A)
						status.modelUnknown || status.phase == Phase.PERMISSION -> Color(0xFFFFA726)
						else -> MaterialTheme.colorScheme.onSurfaceVariant
					}, CircleShape))
				WholeWordsText(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
			}
			WholeWordsText(stringResource(detail), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
			if (status.connected && status.modelUnknown) Text(stringResource(R.string.midi_status_unknown), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall)
			if (status.connected) status.firmware?.let {
				Text(stringResource(R.string.midi_status_firmware, it), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall)
			}
		}
		if (status.phase == Phase.PERMISSION) TextButton(onClick = onAllow) { Text(stringResource(R.string.midi_status_allow)) }
	}
}

/**
 * A button of the help that carries its label itself: in one scrolled so far that only its edge shows,
 * the label is out of sight, and a screen reader would not read it there and call the button nothing.
 */
@Composable
internal fun HelpButton(
	label: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	labelModifier: Modifier = Modifier,
	color: Color = Color.Unspecified,
) {
	TextButton(onClick = onClick, modifier = modifier.semantics { text = AnnotatedString(label) }) {
		Text(label, labelModifier.clearAndSetSemantics { }, color = color)
	}
}

internal val usbHelpQuestions = listOf(
	R.string.midi_help_find to R.string.midi_help_find_body,
	R.string.midi_help_press to R.string.midi_help_press_body,
	R.string.midi_help_lights to R.string.midi_help_lights_body,
	R.string.midi_help_wrong to R.string.midi_help_wrong_body,
	R.string.midi_help_chain to R.string.midi_help_chain_body,
	R.string.midi_help_firmware to R.string.midi_help_firmware_body,
	R.string.midi_help_crash to R.string.midi_help_crash_body,
)

@Composable
internal fun MidiConnectionHelp(
	expanded: Int,
	onExpand: (Int) -> Unit,
	onClose: () -> Unit,
	onBrowse: (String) -> Unit,
	questions: List<Pair<Int, Int>> = usbHelpQuestions,
) {
	val expandedDescription = stringResource(R.string.midi_help_expanded)
	val collapsedDescription = stringResource(R.string.midi_help_collapsed)
	Column(Modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = 2f }
		.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(stringResource(R.string.midi_help_title), color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium,
			modifier = Modifier.semantics { heading(); traversalIndex = -3f })
		HelpButton(stringResource(R.string.midi_help_close), onClose, Modifier.semantics { traversalIndex = -2f })
		questions.forEachIndexed { index, (question, body) ->
			HelpButton(stringResource(question), { onExpand(index) }, Modifier.fillMaxWidth().semantics {
				traversalIndex = if (expanded == index) 0f else index + 1f
				stateDescription = if (expanded == index) expandedDescription else collapsedDescription
			}, Modifier.fillMaxWidth())
			if (expanded == index) {
				WholeWordsText(stringResource(body), Modifier.fillMaxWidth().padding(horizontal = 12.dp), Modifier.semantics { traversalIndex = 0.1f },
					color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyMedium)
				if (question == R.string.midi_help_firmware && MidiHelpLinks.enabled) HelpButton(stringResource(R.string.midi_help_firmware_link),
					{ onBrowse(MidiHelpLinks.firmware) }, Modifier.semantics { traversalIndex = 0.2f })
			}
		}
		if (MidiHelpLinks.enabled) HelpButton(stringResource(R.string.midi_help_web_link),
			{ onBrowse(MidiHelpLinks.guide) }, Modifier.semantics { traversalIndex = 9f })
	}
}
