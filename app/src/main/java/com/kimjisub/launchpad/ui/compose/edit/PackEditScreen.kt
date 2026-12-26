package com.kimjisub.launchpad.ui.compose.edit

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.ui.compose.MainLoading
import com.kimjisub.launchpad.ui.compose.MainTouchSize
import com.kimjisub.launchpad.ui.compose.NamedOnLongPress
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.viewmodel.PackEditViewModel
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Phase
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Question
import com.kimjisub.launchpad.viewmodel.PackEditViewModel.Tab

/**
 * The pack editor: a rail with its three parts, the pack's own pads and chains, and a panel for what is
 * chosen, laid out by [PackEditLayout]. [onBack] asks before a change is lost; [onClose] leaves at once.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PackEditScreen(vm: PackEditViewModel, onBack: () -> Unit, onClose: () -> Unit, onPickSounds: () -> Unit) {
	val bars = WindowInsets.barsAndCutout
	Box(
		Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.background)
			.windowInsetsPadding(bars)
			.semantics { testTagsAsResourceId = true },
	) {
		when (vm.phase) {
			Phase.LOADING -> MainLoading()
			Phase.FAILED -> CannotOpen(onClose)
			Phase.READY -> Editor(vm, bars, onBack, onClose, onPickSounds)
		}
	}
	when (vm.question) {
		Question.LEAVE -> Ask(
			title = stringResource(R.string.pack_edit_leave_title),
			yes = stringResource(R.string.pack_edit_discard), yesTag = "edit_discard", losing = true,
			no = stringResource(R.string.pack_edit_keep),
			onNo = vm::dismissQuestion, onYes = onClose,
		)
		Question.REPLACE_AUTO_PLAY -> Ask(
			title = stringResource(R.string.pack_edit_replace_title),
			yes = stringResource(R.string.pack_edit_record), yesTag = "edit_record_confirm", losing = false,
			no = stringResource(R.string.cancel),
			onNo = vm::dismissQuestion, onYes = vm::startRecording,
		)
		null -> {}
	}
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Ask(title: String, yes: String, yesTag: String, losing: Boolean, no: String, onNo: () -> Unit, onYes: () -> Unit) = AppAlertDialog(
	onDismissRequest = onNo,
	modifier = Modifier.semantics { testTagsAsResourceId = true }, // A dialog is a window of its own.
	title = { Text(title, fontSize = 18.sp) },
	confirmButton = {
		TextButton(
			onClick = onYes,
			colors = ButtonDefaults.textButtonColors(contentColor = if (losing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface),
			modifier = Modifier.testTag(yesTag),
		) { Text(yes) }
	},
	dismissButton = {
		TextButton(onClick = onNo, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) { Text(no) }
	},
	containerColor = MaterialTheme.colorScheme.surface,
)

@Composable
private fun CannotOpen(onClose: () -> Unit) = Column(
	Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
	horizontalAlignment = Alignment.CenterHorizontally,
	verticalArrangement = Arrangement.Center,
) {
	Text(stringResource(R.string.pack_problem_cannot_open), fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
	TextButton(onClick = onClose, modifier = Modifier.padding(top = 12.dp)) { Text(stringResource(R.string.menu_back), color = MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun Editor(vm: PackEditViewModel, bars: WindowInsets, onBack: () -> Unit, onClose: () -> Unit, onPickSounds: () -> Unit) {
	val density = LocalDensity.current
	val ime = WindowInsets.ime
	BoxWithConstraints(Modifier.fillMaxSize()) {
		val grid = vm.grid
		val layout = remember(maxWidth, maxHeight, grid) {
			PackEditLayout.of(maxWidth.value, maxHeight.value, grid.rows, grid.columns, grid.chains)
		}
		// The keyboard takes the bottom of the window: the panel moves above it, over the pads if it must.
		val keyboard = with(density) { (ime.getBottom(density) - bars.getBottom(density)).coerceAtLeast(0).toDp().value }
		val panel = if (keyboard == 0f || vm.tab != Tab.INFO) layout.panel else {
			val room = (maxHeight.value - keyboard).coerceAtLeast(MainTouchSize.value)
			val height = minOf(layout.panel.height, room)
			layout.panel.copy(y = minOf(layout.panel.y, room - height), height = height)
		}
		Rail(vm, onBack, Modifier.place(layout.rail))
		EditPadGrid(vm, layout.cell, Modifier.place(layout.grid))
		if (layout.chainColumns > 0) EditChains(vm, layout.chainColumns, Modifier.place(layout.chains))
		Column(
			Modifier
				.place(panel)
				.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
				.semantics { isTraversalGroup = true }
				.padding(layout.panelPadding.dp)
				.testTag("edit_panel"),
		) {
			val content = Modifier.weight(1f).fillMaxWidth()
			val narrow = panel.width < NarrowPanel
			when (vm.tab) {
				Tab.SOUND -> SoundPanel(vm, narrow, onPickSounds, content)
				Tab.AUTO_PLAY -> AutoPlayPanel(vm, layout.shortPanel(density.fontScale), narrow, content)
				Tab.INFO -> InfoPanel(vm, content)
			}
			// While typing in a low window the field needs the room; closing the keyboard brings the row back.
			if (panel.height == layout.panel.height || panel.height >= RoomForActions) {
				Spacer(Modifier.height(8.dp))
				Row(Modifier.fillMaxWidth().height(layout.save.height.dp), verticalAlignment = Alignment.CenterVertically) {
					when (vm.tab) {
						Tab.SOUND -> SoundActions(vm)
						Tab.AUTO_PLAY -> if (!vm.recording) AutoPlayActions(vm)
						Tab.INFO -> {}
					}
					Spacer(Modifier.weight(1f))
					SaveButton(vm, layout.save.width, onClose)
				}
			}
		}
	}
}

private const val NarrowPanel = 240f
private const val RoomForActions = 210f

/** The one orange button: saves what changed, and with nothing changed is simply done. */
@Composable
private fun SaveButton(vm: PackEditViewModel, size: Float, onClose: () -> Unit) {
	val name = stringResource(R.string.pack_edit_save)
	Box(
		Modifier
			.size(size.dp)
			.focusRing(CircleShape)
			.clip(CircleShape)
			.background(if (vm.recording) MaterialTheme.colorScheme.surfaceVariant else BrandOrange)
			.clickable(enabled = !vm.busy, role = Role.Button) { if (vm.changed) vm.save() else onClose() }
			.semantics { contentDescription = name }
			.testTag("edit_save"),
		contentAlignment = Alignment.Center,
	) {
		if (vm.saving) CircularProgressIndicator(Modifier.size((size * 0.5f).dp), color = OnBrandOrange, strokeWidth = 3.dp)
		else Icon(painterResource(R.drawable.sym_check), null, Modifier.size((size * 0.52f).dp), tint = OnBrandOrange)
	}
}

@Composable
private fun Rail(vm: PackEditViewModel, onBack: () -> Unit, modifier: Modifier) {
	BoxWithConstraints(modifier.semantics { isTraversalGroup = true }.testTag("edit_rail")) {
		val height = maxHeight
		Column(
			Modifier
				.verticalScroll(rememberScrollState())
				.heightIn(min = height)
				.width(maxWidth)
				.padding(vertical = RailPadding),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.SpaceBetween,
		) {
			Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
				RailItem(R.drawable.sym_arrow_back, stringResource(R.string.menu_back), "edit_back", enabled = !vm.saving, tint = MaterialTheme.colorScheme.onSurface, onClick = onBack)
				Box(Modifier.width(32.dp).height(1.dp).background(MaterialTheme.colorScheme.surfaceVariant))
				Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
					RailTab(vm, Tab.SOUND, R.drawable.sym_music_note, stringResource(R.string.pack_edit_tab_sound))
					RailTab(vm, Tab.AUTO_PLAY, R.drawable.sym_autoplay, stringResource(R.string.autoPlay))
					RailTab(vm, Tab.INFO, R.drawable.sym_info, stringResource(R.string.pack_edit_tab_info))
				}
			}
			Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				RailItem(R.drawable.sym_undo, stringResource(R.string.pack_edit_undo), "edit_undo", enabled = vm.canUndo, onClick = vm::undo)
				RailItem(R.drawable.sym_redo, stringResource(R.string.pack_edit_redo), "edit_redo", enabled = vm.canRedo, onClick = vm::redo)
			}
		}
	}
}

private val RailPadding = 6.dp

@Composable
private fun RailTab(vm: PackEditViewModel, tab: Tab, @DrawableRes icon: Int, label: String) =
	RailItem(icon, label, "edit_tab_${tab.name.lowercase()}", enabled = !vm.recording && !vm.saving, chosen = vm.tab == tab) { vm.chooseTab(tab) }

/** [chosen] is null for a button and says which tab is open for a tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RailItem(
	@DrawableRes icon: Int,
	label: String,
	tag: String,
	enabled: Boolean,
	tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
	chosen: Boolean? = null,
	onClick: () -> Unit,
) {
	val interaction = remember { MutableInteractionSource() }
	val pressed by interaction.collectIsPressedAsState()
	val colors = MaterialTheme.colorScheme
	val shape = RoundedCornerShape(12.dp)
	NamedOnLongPress(label) { showName ->
		Box(
			Modifier
				.size(MainTouchSize)
				.focusRing(shape)
				.clip(shape)
				.background(if (chosen == true) colors.surfaceContainerHighest else if (pressed) colors.surfaceVariant else Color.Transparent)
				.alpha(if (enabled || chosen == true) 1f else DisabledAlpha)
				.combinedClickable(
					interactionSource = interaction,
					indication = ripple(color = colors.onSurface),
					enabled = enabled,
					role = if (chosen == null) Role.Button else Role.Tab,
					onLongClick = showName,
					onClick = onClick,
				)
				.semantics {
					contentDescription = label
					if (chosen != null) selected = chosen
				}
				.testTag(tag),
			contentAlignment = Alignment.Center,
		) {
			if (chosen == true) Box(
				Modifier.align(Alignment.CenterStart).width(3.dp).height(24.dp).background(PadCyan, RoundedCornerShape(2.dp)),
			)
			Icon(painterResource(icon), null, Modifier.size(24.dp), tint = if (chosen == true) PadCyan else tint)
		}
	}
}
