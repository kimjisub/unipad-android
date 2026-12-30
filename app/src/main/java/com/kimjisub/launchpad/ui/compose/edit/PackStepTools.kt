package com.kimjisub.launchpad.ui.compose.edit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.compose.MainMenuRow
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.unipack.edit.AutoPlayStep
import com.kimjisub.launchpad.unipack.edit.ChainMove
import com.kimjisub.launchpad.unipack.edit.NEW_STEP_MS
import com.kimjisub.launchpad.viewmodel.PackEditViewModel
import com.kimjisub.launchpad.viewmodel.Placing

/** The line before the first step: the wait there, and removing the whole auto play. */
@Composable
internal fun LeadRow(vm: PackEditViewModel) {
	val colors = MaterialTheme.colorScheme
	val lead = vm.reading?.autoPlay?.leadMs ?: 0
	var typing by remember { mutableStateOf(false) }
	Row(verticalAlignment = Alignment.CenterVertically) {
		Row(
			Modifier
				.weight(1f)
				.heightIn(min = LineHeight)
				.focusRing(RowShape)
				.clip(RowShape)
				.clickable(enabled = !vm.busy && vm.steps.isNotEmpty(), role = Role.Button) { typing = true }
				.testTag("edit_lead")
				.padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(stringResource(R.string.pack_edit_lead), fontSize = 13.sp, lineHeight = 16.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f).padding(end = 6.dp))
			Text(stringResource(R.string.pack_edit_ms, lead.toString()), fontSize = 13.sp, color = colors.onSurface, maxLines = 1)
		}
		ToolIcon(R.drawable.sym_delete_sweep, stringResource(R.string.pack_edit_clear_auto_play), "edit_clear_auto_play", enabled = !vm.busy, onClick = vm.structure::askToClear)
	}
	if (typing) NumberDialog("${stringResource(R.string.pack_edit_lead)} (ms)", maxOf(0, lead), 0L..PackEditViewModel.MAX_GAP_MS, onDismiss = { typing = false }, onChoose = vm.structure::setLead)
}

/** A line that moves the song to another chain; a press chooses which. */
@Composable
internal fun ChainMoveRow(vm: PackEditViewModel, move: ChainMove) {
	val colors = MaterialTheme.colorScheme
	var open by remember { mutableStateOf(false) }
	Row(verticalAlignment = Alignment.CenterVertically) {
		Box(Modifier.weight(1f)) {
			Row(
				Modifier
					.fillMaxWidth()
					.heightIn(min = LineHeight)
					.focusRing(RowShape)
					.clip(RowShape)
					.clickable(enabled = !vm.busy && !vm.playing, role = Role.Button) { open = true }
					.testTag("edit_chain_move")
					.padding(horizontal = 8.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Box(Modifier.widthIn(min = 26.dp).padding(end = 6.dp)) { Icon(painterResource(R.drawable.sym_arrow_forward), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
				Text(stringResource(R.string.cd_chain, move.chain + 1), fontSize = 13.sp, color = colors.onSurfaceVariant)
			}
			ChainMenu(vm, open, move.chain, { open = false }) { vm.structure.setChainMove(move.id, it) }
		}
		ToolIcon(R.drawable.sym_delete, stringResource(R.string.pack_edit_remove_chain_move), "edit_remove_chain_move", enabled = !vm.busy && !vm.playing) { vm.structure.removeChainMove(move.id) }
	}
}

@Composable
private fun ChainMenu(vm: PackEditViewModel, open: Boolean, now: Int, onDismiss: () -> Unit, onChoose: (Int) -> Unit) = EditMenu(open, onDismiss) {
	for (chain in 0 until vm.grid.chains) {
		MainMenuRow(icon = if (chain == now) R.drawable.sym_check else null, text = stringResource(R.string.cd_chain, chain + 1), chosen = chain == now) {
			onDismiss()
			onChoose(chain)
		}
	}
}

/**
 * What can be done with the chosen step, in even rows of icons as wide as [width] allows. [withGap] has
 * the wait's buttons here too, where the step's own line has no room for them.
 */
@Composable
internal fun StepTools(vm: PackEditViewModel, index: Int, step: AutoPlayStep, withGap: Boolean, width: Float) {
	val edits = vm.structure
	val idle = !vm.busy
	var holding by remember { mutableStateOf(false) }
	var chains by remember { mutableStateOf(false) }
	val gap = step.gapMs
	val tools = buildList<@Composable (Modifier) -> Unit> {
		if (withGap && gap != null) {
			add { ToolIcon(R.drawable.sym_remove, stringResource(R.string.pack_edit_shorter), "edit_shorter", it, enabled = idle && gap > 0) { vm.setGap(step.id, gap - GapStepMs) } }
			add { ToolIcon(R.drawable.sym_add, stringResource(R.string.pack_edit_longer), "edit_longer", it, enabled = idle) { vm.setGap(step.id, gap + GapStepMs) } }
		}
		fun placing(icon: Int, name: Int, tag: String, what: Placing) = add { ToolIcon(icon, stringResource(name), tag, it, on = edits.placing == what, enabled = idle) { edits.toggle(what) } }
		placing(R.drawable.sym_add_row_above, R.string.pack_edit_step_before, "edit_step_before", Placing.StepBefore)
		placing(R.drawable.sym_add_row_below, R.string.pack_edit_step_after, "edit_step_after", Placing.StepAfter)
		placing(R.drawable.sym_touch_app, R.string.pack_edit_step_pad, "edit_step_pad", Placing.StepPad)
		add { ToolIcon(R.drawable.sym_timer, stringResource(R.string.pack_edit_step_hold), "edit_step_hold", it, on = step.held, enabled = idle) { holding = true } }
		add { ToolIcon(R.drawable.sym_arrow_upward, stringResource(R.string.pack_edit_step_earlier), "edit_step_earlier", it, enabled = idle && index > 0) { edits.moveStep(step.id, later = false) } }
		add { ToolIcon(R.drawable.sym_arrow_downward, stringResource(R.string.pack_edit_step_later), "edit_step_later", it, enabled = idle && index < vm.steps.lastIndex) { edits.moveStep(step.id, later = true) } }
		if (vm.grid.chains > 1) add {
			Box(it) {
				ToolIcon(R.drawable.sym_arrow_forward, stringResource(R.string.pack_edit_step_chain), "edit_step_chain", Modifier.fillMaxWidth(), enabled = idle) { chains = true }
				ChainMenu(vm, chains, step.pad.chain, { chains = false }) { chain -> edits.addChainMove(step.id, chain) }
			}
		}
		add { ToolIcon(R.drawable.sym_delete, stringResource(R.string.pack_edit_remove_step), "edit_remove_step", it, enabled = idle) { vm.removeStep(step.id) } }
	}
	// As many in a row as fit, but no single one left over in the last.
	val most = (width / PackEditLayout.TOUCH).toInt().coerceAtLeast(1)
	val rows = (tools.size + most - 1) / most
	val columns = (tools.size + rows - 1) / rows
	Column(Modifier.fillMaxWidth()) {
		for (line in tools.chunked(columns)) Row {
			for (tool in line) tool(Modifier.weight(1f))
			repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
		}
	}
	if (holding) NumberDialog(
		title = "${stringResource(R.string.pack_edit_step_hold)} (ms)",
		initial = step.holdMs ?: NEW_STEP_MS,
		range = 1L..PackEditViewModel.MAX_GAP_MS,
		onDismiss = { holding = false },
		other = if (step.held) stringResource(R.string.pack_edit_step_tap) to { edits.setHold(step.id, null) } else null,
	) { edits.setHold(step.id, it) }
}

internal const val GapStepMs = 10L
