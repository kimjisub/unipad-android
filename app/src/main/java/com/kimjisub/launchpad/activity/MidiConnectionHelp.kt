package com.kimjisub.launchpad.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.UsbOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.midi.MidiConnectionStatus
import com.kimjisub.launchpad.midi.MidiConnectionStatus.Phase
import com.kimjisub.launchpad.ui.compose.WholeWordsText
import com.kimjisub.launchpad.ui.theme.Green
import com.kimjisub.launchpad.ui.theme.Orange

/** Shared web address for connection guidance. */
internal object MidiHelpLinks {
	const val enabled = true
	const val guide = "https://unipad.io/docs/guide#launchpad"
}

@Composable
internal fun MidiStatusPanel(
	status: MidiConnectionStatus,
	onAllow: () -> Unit,
	onReconnect: () -> Unit,
	onChooseModel: () -> Unit,
	onBrowse: (String) -> Unit,
	reconnecting: Boolean = false,
) {
	val title = stringResource(when {
		status.phase == Phase.NONE -> R.string.midi_status_none
		status.phase == Phase.PERMISSION -> R.string.midi_status_permission
		status.phase == Phase.DISCONNECTED -> R.string.midi_status_disconnected
		status.modelUnknown -> R.string.midi_status_unknown
		status.phase == Phase.INPUT -> R.string.midi_status_input
		else -> R.string.midi_status_connected
	})
	val spokenStatus = if (status.phase != Phase.NONE && status.phase != Phase.DISCONNECTED && status.deviceName.isNotBlank())
		"$title, ${status.deviceName}" else title
	val tint = when {
		status.phase == Phase.NONE || status.phase == Phase.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
		status.phase == Phase.INPUT && status.padActive -> Green
		status.phase == Phase.PERMISSION || status.modelUnknown -> Orange
		else -> MaterialTheme.colorScheme.onSurface
	}
	Column(Modifier.fillMaxWidth().testTag("midiStatusPanel")
		.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(8.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Row(Modifier.weight(1f).clearAndSetSemantics {
				contentDescription = spokenStatus
				traversalIndex = 0f
				if (status.phase == Phase.INPUT || status.phase == Phase.DISCONNECTED) liveRegion = LiveRegionMode.Polite
			}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				Box(Modifier.size(28.dp)) {
					Icon(if (status.phase == Phase.NONE || status.phase == Phase.DISCONNECTED) Icons.Outlined.UsbOff else Icons.Outlined.Usb,
						contentDescription = null, tint = tint, modifier = Modifier.testTag("midiStatusIcon").size(24.dp))
					if (status.phase == Phase.PERMISSION || status.modelUnknown) {
						Icon(if (status.phase == Phase.PERMISSION) Icons.Filled.Lock else Icons.Filled.PriorityHigh,
							contentDescription = null, tint = Orange,
							modifier = Modifier.testTag("midiStatusBadge").align(Alignment.BottomEnd).size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape))
					}
				}
				Text(title, modifier = Modifier.testTag("midiStatusTitle"), maxLines = 1, overflow = TextOverflow.Ellipsis,
					color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
			}
			// The help icon is drawn at the status icon's size, so the status name stays the first thing read.
			// The row lays the button out 32dp wide and its 48dp touch area spills 8dp to each side: into the
			// title's end and the panel's padding, leaving the width it saves to the status name.
			IconButton(onClick = { onBrowse(MidiHelpLinks.guide) },
				modifier = Modifier.width(32.dp).requiredSize(48.dp).semantics { traversalIndex = 0.1f }) {
				Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = stringResource(R.string.midi_status_web_guide),
					tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("midiStatusHelpIcon").size(24.dp))
			}
		}
		val action = when {
			status.phase == Phase.PERMISSION -> R.string.midi_status_allow to onAllow
			status.phase == Phase.NONE || status.phase == Phase.DISCONNECTED -> R.string.midi_status_reconnect to onReconnect
			status.modelUnknown -> R.string.midi_status_choose_model to onChooseModel
			else -> null
		}
		if (action != null) {
			val actionLabel = stringResource(action.first)
			// Only as wide as its words and lined up with the status name: the screen's one wide button is OK.
			// The drawn button is 36dp tall inside a 48dp touch area.
			val interaction = remember { MutableInteractionSource() }
			val shape = RoundedCornerShape(8.dp)
			Box(Modifier.padding(start = 32.dp).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
				.clickable(interaction, indication = null, enabled = !reconnecting, role = Role.Button, onClick = action.second)
				.semantics { traversalIndex = 0.2f }, contentAlignment = Alignment.CenterStart) {
				Box(Modifier.testTag("midiStatusAction").clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
					.indication(interaction, ripple()).heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 6.dp),
					contentAlignment = Alignment.Center) {
					// The words keep their room while reconnecting, so the button does not change size.
					Text(actionLabel, Modifier.alpha(if (reconnecting) 0f else 1f), color = MaterialTheme.colorScheme.onSurface,
						style = MaterialTheme.typography.labelLarge)
					if (reconnecting) CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = actionLabel },
						color = MaterialTheme.colorScheme.onSurface, strokeWidth = 2.dp)
				}
			}
		}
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

@Composable
internal fun MidiConnectionHelp(
	expanded: Int,
	onExpand: (Int) -> Unit,
	onClose: () -> Unit,
	onBrowse: (String) -> Unit,
	questions: List<Pair<Int, Int>>,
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
			}
		}
		if (MidiHelpLinks.enabled) HelpButton(stringResource(R.string.midi_help_web_link),
			{ onBrowse(MidiHelpLinks.guide) }, Modifier.semantics { traversalIndex = 9f })
	}
}
