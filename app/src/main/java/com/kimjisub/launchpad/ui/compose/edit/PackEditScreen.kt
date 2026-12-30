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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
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
 * The pack editor: a rail with its four parts, the pack's own pads and chains, and a panel for what is
 * chosen, laid out by [PackEditLayout]. [onBack] asks before a change is lost; [onClose] leaves at once.
 * [onPickReplacement] picks one file for the chosen sound of the pack.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PackEditScreen(vm: PackEditViewModel, onBack: () -> Unit, onClose: () -> Unit, onPickSounds: () -> Unit, onPickReplacement: () -> Unit) {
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
			Phase.READY -> Editor(vm, bars, onBack, onClose, onPickSounds, onPickReplacement)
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
	StructureQuestions(vm)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Ask(
	title: String, yes: String, yesTag: String, losing: Boolean, no: String, onNo: () -> Unit, onYes: () -> Unit, text: (@Composable () -> Unit)? = null,
) = AppAlertDialog(
	onDismissRequest = onNo,
	modifier = Modifier.semantics { testTagsAsResourceId = true }, // A dialog is a window of its own.
	title = { Text(title, fontSize = 18.sp) },
	text = text,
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
private fun Editor(vm: PackEditViewModel, bars: WindowInsets, onBack: () -> Unit, onClose: () -> Unit, onPickSounds: () -> Unit, onPickReplacement: () -> Unit) {
	val density = LocalDensity.current
	val ime = WindowInsets.ime
	val surface = MaterialTheme.colorScheme.surface
	BoxWithConstraints(Modifier.fillMaxSize()) {
		val grid = vm.grid
		val painting = vm.tab == Tab.LIGHT && vm.lights.openId != null
		val layout = remember(maxWidth, maxHeight, grid, painting) {
			// A light's round buttons take the room of the chains and of a pad on each side.
			if (painting) PackEditLayout.of(maxWidth.value, maxHeight.value, grid.rows + 2, grid.columns + 2, 1)
			else PackEditLayout.of(maxWidth.value, maxHeight.value, grid.rows, grid.columns, grid.chains)
		}
		// The keyboard takes the bottom of the window: the panel moves above it, over the pads if it must.
		val keyboard = with(density) { (ime.getBottom(density) - bars.getBottom(density)).coerceAtLeast(0).toDp().value }
		val panel = if (keyboard == 0f || vm.tab != Tab.INFO) layout.panel else {
			val room = (maxHeight.value - keyboard).coerceAtLeast(MainTouchSize.value)
			val height = minOf(layout.panel.height, room)
			layout.panel.copy(y = minOf(layout.panel.y, room - height), height = height)
		}
		Rail(vm, onBack, Modifier.place(layout.rail))
		if (painting) LightCanvas(vm, layout.area, Modifier.place(layout.area))
		else if (vm.tab == Tab.LIGHT) LightPads(vm, layout.cell, Modifier.place(layout.grid))
		else EditPadGrid(vm, layout.cell, Modifier.place(layout.grid))
		if (layout.chainColumns > 0) EditChains(vm, layout.chainColumns, Modifier.place(layout.chains))
		Column(
			Modifier
				.place(panel)
				.drawBehind {
					// The pane's colour goes on under the cutout and the bars; what it holds stays clear of them.
					val top = if (layout.sideBySide) bars.getTop(this).toFloat() else 0f
					val right = bars.getRight(this, layoutDirection)
					drawRect(surface, Offset(0f, -top), Size(size.width + right, size.height + top + bars.getBottom(this)))
				}
				.semantics { isTraversalGroup = true }
				.padding(horizontal = layout.panelPadding.dp)
				.testTag("edit_panel"),
		) {
			val content = Modifier.weight(1f).fillMaxWidth()
			val narrow = panel.width < NarrowPanel
			// While typing in a low window the field needs the room; closing the keyboard brings the header back.
			if (panel.height == layout.panel.height || panel.height >= RoomForHeader) {
				Row(Modifier.fillMaxWidth().heightIn(min = HeaderHeight), verticalAlignment = Alignment.CenterVertically) {
					Box(Modifier.weight(1f).padding(end = 6.dp)) {
						when (vm.tab) {
							Tab.SOUND -> SoundTitle(vm, narrow)
							Tab.LIGHT -> LightTitle(vm, narrow)
							Tab.AUTO_PLAY -> AutoPlayTitle(vm, narrow)
							Tab.INFO -> PanelTitle(stringResource(R.string.pack_edit_tab_info), null, narrow)
						}
					}
					SaveButton(vm, narrow, onClose)
				}
			}
			when (vm.tab) {
				Tab.SOUND -> SoundPanel(vm, narrow, onPickSounds, onPickReplacement, content)
				Tab.LIGHT -> LightPanel(vm, narrow, short = panel.height < RoomForPalette * density.fontScale, content)
				Tab.AUTO_PLAY -> AutoPlayPanel(vm, layout.shortPanel(density.fontScale), narrow, roomy = panel.width >= InlineSteps * density.fontScale, width = panel.width - 2 * layout.panelPadding, content)
				Tab.INFO -> InfoPanel(vm, narrow, content)
			}
		}
	}
}

private const val NarrowPanel = 240f
private const val RoomForHeader = 150f
private val HeaderHeight = EditTouch

/** Lower than this the palette has no height of its own under the frames. */
private const val RoomForPalette = 300f

/** From this width the chosen step's buttons fit in its own line. */
private const val InlineSteps = 256f

/** The one orange button: saves what changed, and with nothing changed is simply done. */
@Composable
private fun SaveButton(vm: PackEditViewModel, narrow: Boolean, onClose: () -> Unit) {
	val name = stringResource(R.string.pack_edit_save)
	val shape = RoundedCornerShape(20.dp)
	// The drawn button is lower than the area that takes the press.
	Box(
		Modifier
			.heightIn(min = EditTouch)
			.widthIn(min = EditTouch)
			.focusRing(shape)
			.clip(shape)
			.clickable(enabled = !vm.busy, role = Role.Button) { if (vm.changed) vm.save() else onClose() }
			.semantics { contentDescription = name }
			.testTag("edit_save"),
		contentAlignment = Alignment.Center,
	) {
		Row(
			Modifier
				.heightIn(min = 32.dp)
				.background(if (vm.recording) MaterialTheme.colorScheme.surfaceVariant else BrandOrange, shape)
				.padding(horizontal = if (narrow) 8.dp else 12.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			if (vm.saving) CircularProgressIndicator(Modifier.size(18.dp), color = OnBrandOrange, strokeWidth = 2.dp)
			else Icon(painterResource(R.drawable.sym_check), null, Modifier.size(18.dp), tint = OnBrandOrange)
			if (!narrow) Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = OnBrandOrange, maxLines = 1, modifier = Modifier.padding(start = 4.dp).clearAndSetSemantics {})
		}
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
			Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
				RailItem(R.drawable.sym_arrow_back, stringResource(R.string.menu_back), "edit_back", enabled = !vm.saving, tint = MaterialTheme.colorScheme.onSurface, onClick = onBack)
				Box(Modifier.width(28.dp).height(1.dp).background(MaterialTheme.colorScheme.surfaceVariant))
				Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
					RailTab(vm, Tab.SOUND, R.drawable.sym_music_note, stringResource(R.string.pack_edit_tab_sound))
					RailTab(vm, Tab.LIGHT, R.drawable.sym_lightbulb, stringResource(R.string.pack_edit_tab_light))
					RailTab(vm, Tab.AUTO_PLAY, R.drawable.sym_autoplay, stringResource(R.string.autoPlay))
					RailTab(vm, Tab.INFO, R.drawable.sym_info, stringResource(R.string.pack_edit_tab_info))
				}
			}
			Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
				RailItem(R.drawable.sym_undo, stringResource(R.string.pack_edit_undo), "edit_undo", enabled = vm.canUndo, onClick = vm::undo)
				RailItem(R.drawable.sym_redo, stringResource(R.string.pack_edit_redo), "edit_redo", enabled = vm.canRedo, onClick = vm::redo)
			}
		}
	}
}

private val RailPadding = 4.dp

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
				.size(EditTouch)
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
