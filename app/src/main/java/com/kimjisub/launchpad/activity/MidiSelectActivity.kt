package com.kimjisub.launchpad.activity

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.midi.MidiConnection
import com.kimjisub.launchpad.midi.MidiConnectionStatus
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.midi.driver.LaunchpadCoreFW
import com.kimjisub.launchpad.midi.driver.LaunchpadMK2
import com.kimjisub.launchpad.midi.driver.LaunchpadMK3
import com.kimjisub.launchpad.midi.driver.LaunchpadMiniMK3
import com.kimjisub.launchpad.midi.driver.LaunchpadPRO
import com.kimjisub.launchpad.midi.driver.LaunchpadPROCFW
import com.kimjisub.launchpad.midi.driver.LaunchpadS
import com.kimjisub.launchpad.midi.driver.LaunchpadX
import com.kimjisub.launchpad.midi.driver.MasterKeyboard
import com.kimjisub.launchpad.midi.driver.Matrix
import com.kimjisub.launchpad.midi.driver.MidiFighter
import com.kimjisub.launchpad.tool.splitties.browse
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.compose.moveScreenReaderFocusToFocused
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.Orange
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import kotlin.reflect.KClass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MidiSelectActivity : BaseActivity() {

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		turnWithDeviceOnCoverScreen()
		setContent {
			UniPadTheme {
				MidiConnectContent(onClose = { finish() })
			}
		}
	}
}

/**
 * What the Launchpad connection shows, mirrored from MidiConnection, and the picks made on it. Reading
 * never connects or applies a driver; a pick goes to the pad the status describes.
 */
internal class MidiSelectState(private val context: Context, initialTarget: Int?) {
	private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
	val status = mutableStateOf(MidiConnectionStatus())
	val selectedIndex = mutableIntStateOf(0)
	val dualPadModeEnabled = mutableStateOf(false)
	val reflectedModeEnabled = mutableStateOf(false)
	val reflectedSwapSides = mutableStateOf(false)
	val connectedSessions = mutableStateOf<List<MidiConnection.SessionSummary>>(emptyList())
	val selectedSessionId = mutableStateOf(initialTarget)

	init {
		read()
	}

	// Mirrors MidiConnection into the screen state without connecting or applying a driver.
	fun read() {
		val sessions = MidiConnection.connectedSessions
		connectedSessions.value = sessions
		val previousTarget = selectedSessionId.value
		val previousStatus = MidiConnection.connectionStatus(previousTarget, usbManager)
		val target = midiTargetAfterRead(sessions, previousTarget, previousStatus)
		selectedSessionId.value = target
		dualPadModeEnabled.value = MidiConnection.dualPadModeEnabled
		reflectedModeEnabled.value = MidiConnection.reflectedModeEnabled
		reflectedSwapSides.value = MidiConnection.reflectedSwapSides
		updateSelectedIndexForTarget()
		status.value = if (target == previousTarget) previousStatus else MidiConnection.connectionStatus(target, usbManager)
	}

	fun reconnect() {
		MidiConnection.reconnect(context)
		read()
	}

	fun requestPermission() = MidiConnection.requestUsbPermission(context, status.value.sessionId)

	fun selectTarget(sessionId: Int) {
		selectedSessionId.value = sessionId
		updateSelectedIndexForTarget()
		status.value = MidiConnection.connectionStatus(sessionId, usbManager)
	}

	fun selectModel(index: Int) {
		selectedIndex.intValue = index
		val targetSessionId = selectedSessionId.value
		if (targetSessionId != null && connectedSessions.value.size > 1) {
			// More than one pad connected - target the specific device
			// picked above, never disturbing the other connected pad.
			val driver = midiDriverForPick(index, MidiConnection.driverForSession(targetSessionId))
			MidiConnection.setDriverForSession(targetSessionId, driver)
			connectedSessions.value = MidiConnection.connectedSessions
		} else {
			MidiConnection.driver = midiDriverForPick(index, MidiConnection.driver)
		}
	}

	fun setDualPadMode(enabled: Boolean) {
		dualPadModeEnabled.value = enabled
		MidiConnection.dualPadModeEnabled = enabled
	}

	fun setReflectedMode(enabled: Boolean) {
		reflectedModeEnabled.value = enabled
		MidiConnection.reflectedModeEnabled = enabled
	}

	fun setReflectedSwapSides(swapped: Boolean) {
		reflectedSwapSides.value = swapped
		MidiConnection.reflectedSwapSides = swapped
	}

	private fun updateSelectedIndexForTarget() {
		midiModelIndexForTarget(connectedSessions.value, selectedSessionId.value, MidiConnection.driver::class)
			?.let { selectedIndex.intValue = it }
	}
}

/**
 * The Launchpad connection: the USB tab (status, help, models, two pads) and the MIDI apps tab. Shown
 * on a screen of its own and inside the settings tab; [onClose] is its confirm button.
 */
@Composable
internal fun MidiConnectContent(onClose: () -> Unit, modifier: Modifier = Modifier) {
	val context = LocalContext.current
	var savedTarget by rememberSaveable { mutableStateOf<Int?>(null) }
	val state = remember { MidiSelectState(context, savedTarget) }
	LaunchedEffect(state) {
		snapshotFlow { state.selectedSessionId.value }.collect { savedTarget = it }
	}
	val picker = remember { VirtualMidiPicker.shared(context) }
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	LaunchedEffect(state, lifecycle) {
		// Also reads again on coming back from the USB permission dialog or another screen.
		lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
			while (true) {
				state.read()
				picker.refreshUsb()
				// Pad input needs a quick sample; without a connection each read also lists the
				// USB devices to spot one waiting for permission, which can wait longer.
				delay(if (state.status.value.connected) 250 else 1000)
			}
		}
	}
	// The app offering a virtual device, by its label when this app may see it.
	fun providerName(packageName: String): String = try {
		val pm = context.packageManager
		pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
	} catch (_: Exception) { packageName }

	var tab by rememberSaveable { mutableIntStateOf(TAB_USB) }
	val barsAndCutout = WindowInsets.barsAndCutout
	// Selection (the tab underline, the chosen model, switches) is cyan as on the rail; the main
	// action is the orange button.
	MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(primary = PadCyan)) {
		Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
			PrimaryTabRow(
				selectedTabIndex = tab,
				containerColor = MaterialTheme.colorScheme.background,
				modifier = Modifier.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
			) {
				Tab(selected = tab == TAB_USB, onClick = { tab = TAB_USB }, modifier = Modifier.testTag("midiTabUsb"),
					text = { Text(stringResource(R.string.midi_tab_usb)) })
				Tab(selected = tab == TAB_APPS, onClick = { tab = TAB_APPS }, modifier = Modifier.testTag("midiTabApps"),
					text = { Text(stringResource(R.string.midi_tab_apps)) })
			}
			Box(Modifier.weight(1f).fillMaxWidth()) {
				if (tab == TAB_APPS) {
					// Opening the tab reads the list once; it never connects or changes a connection.
					LaunchedEffect(Unit) { picker.open() }
					val appUi by picker.ui.collectAsState()
					Box(Modifier.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal))) {
						MidiAppTab(
							ui = appUi,
							modelNames = midiDevices.map { stringResource(it.nameResId) },
							providerName = ::providerName,
							actions = picker,
							onBrowse = { context.browse(it) },
							bottomPadding = barsAndCutout.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding(),
						)
					}
				} else MidiSelectScreen(
					status = state.status.value,
					onAllow = state::requestPermission,
					onReconnect = state::reconnect,
					onBrowse = { context.browse(it) },
					selectedIndex = state.selectedIndex.intValue,
					dualPadModeEnabled = state.dualPadModeEnabled.value,
					reflectedModeEnabled = state.reflectedModeEnabled.value,
					reflectedSwapSides = state.reflectedSwapSides.value,
					connectedSessions = state.connectedSessions.value,
					selectedSessionId = state.selectedSessionId.value,
					onSessionTargetSelect = state::selectTarget,
					onDeviceSelect = state::selectModel,
					onDualPadModeChange = state::setDualPadMode,
					onReflectedModeChange = state::setReflectedMode,
					onReflectedSwapSidesChange = state::setReflectedSwapSides,
					onClose = onClose,
				)
			}
		}
	}
}

// The pad the screen targets after reading the connections. The last pad to leave stays targeted
// so its disconnection shows; while another pad is connected the target moves to it, so a model
// pick always reaches the pad the status describes.
internal fun midiTargetAfterRead(
	sessions: List<MidiConnection.SessionSummary>,
	target: Int?,
	targetStatus: MidiConnectionStatus,
): Int? {
	if (sessions.any { it.sessionId == target }) return target
	val lastPadDetached = sessions.isEmpty() && target != null && targetStatus.sessionId == target &&
		targetStatus.phase == MidiConnectionStatus.Phase.DISCONNECTED
	if (lastPadDetached) return target
	return sessions.firstOrNull { it.isPrimary }?.sessionId ?: sessions.firstOrNull()?.sessionId
}

// The model highlighted for the targeted pad, or for MidiConnection.driver when no pad is
// targeted (single pad or none connected). Null when the driver is not in the model list.
internal fun midiModelIndexForTarget(
	sessions: List<MidiConnection.SessionSummary>,
	targetSessionId: Int?,
	fallbackDriverClass: KClass<out DriverRef>,
): Int? {
	val targetClass = sessions.firstOrNull { it.sessionId == targetSessionId }?.driverClass
		?: fallbackDriverClass
	return midiDevices.indexOfFirst { it.driverClass == targetClass }.takeIf { it >= 0 }
}

// Picking the model the pad already runs re-applies its driver rather than a fresh one, so a
// driver set up at detection (CoreFW on the S and the first Mini keeps its red/green codes)
// survives a tap on its highlighted model.
internal fun midiDriverForPick(index: Int, current: DriverRef?): DriverRef =
	current?.takeIf { it::class == midiDevices[index].driverClass } ?: midiDevices[index].createDriver()

/** The connection screen's main action: the orange button, as the main screen's. */
@Composable
internal fun mainActionColors(): ButtonColors =
	ButtonDefaults.buttonColors(containerColor = BrandOrange, contentColor = OnBrandOrange)

private const val TAB_USB = 0
private const val TAB_APPS = 1

internal fun midiModelIndex(driverClass: KClass<out DriverRef>): Int? =
	midiDevices.indexOfFirst { it.driverClass == driverClass }.takeIf { it >= 0 }

internal fun midiModelDriver(index: Int): DriverRef = midiDevices[index].createDriver()

private data class MidiDeviceData(
	val iconResId: Int,
	val nameResId: Int,
	val driverClass: KClass<out DriverRef>,
	val createDriver: () -> DriverRef,
)

private val midiDevices = listOf(
	MidiDeviceData(R.drawable.midi_lp_s, R.string.midi_lp_s, LaunchpadS::class) { LaunchpadS() },
	MidiDeviceData(R.drawable.midi_lp_mk2, R.string.midi_lp_mk2, LaunchpadMK2::class) { LaunchpadMK2() },
	MidiDeviceData(R.drawable.midi_lp_pro, R.string.midi_lp_pro, LaunchpadPRO::class) { LaunchpadPRO() },
	MidiDeviceData(R.drawable.midi_lp_pro, R.string.midi_lp_pro_cfw, LaunchpadPROCFW::class) { LaunchpadPROCFW() },
	MidiDeviceData(R.drawable.midi_lp_x, R.string.midi_lp_x, LaunchpadX::class) { LaunchpadX() },
	MidiDeviceData(R.drawable.midi_lp_mini_mk3, R.string.midi_lp_mini_mk3, LaunchpadMiniMK3::class) { LaunchpadMiniMK3() },
	MidiDeviceData(R.drawable.midi_lp_mk3, R.string.midi_lp_mk3, LaunchpadMK3::class) { LaunchpadMK3() },
	MidiDeviceData(R.drawable.midi_midifighter, R.string.midi_midi_fighter, MidiFighter::class) { MidiFighter() },
	MidiDeviceData(R.drawable.midi_matrix, R.string.midi_matrix, Matrix::class) { Matrix() },
	MidiDeviceData(R.drawable.midi_master_keyboard, R.string.midi_master_keyboard, MasterKeyboard::class) { MasterKeyboard() },
	// Picking it by hand cannot tell the model, so it keeps pack colours as on the RGB models.
	MidiDeviceData(R.drawable.midi_lp_pro, R.string.midi_lp_core_fw, LaunchpadCoreFW::class) { LaunchpadCoreFW() },
)

@Composable
internal fun MidiSelectScreen(
	status: MidiConnectionStatus,
	onAllow: () -> Unit,
	onReconnect: () -> Unit = {},
	onBrowse: (String) -> Unit,
	selectedIndex: Int,
	dualPadModeEnabled: Boolean,
	reflectedModeEnabled: Boolean,
	reflectedSwapSides: Boolean,
	connectedSessions: List<MidiConnection.SessionSummary>,
	selectedSessionId: Int?,
	onSessionTargetSelect: (Int) -> Unit,
	onDeviceSelect: (Int) -> Unit,
	onDualPadModeChange: (Boolean) -> Unit,
	onReflectedModeChange: (Boolean) -> Unit,
	onReflectedSwapSidesChange: (Boolean) -> Unit,
	onClose: () -> Unit,
) {
	val scope = rememberCoroutineScope()
	val gridState = rememberLazyGridState()
	val firstModelFocus = remember { FocusRequester() }
	val view = LocalView.current
	var highlightModels by remember { mutableStateOf(false) }
	var reconnecting by remember { mutableStateOf(false) }
	val chooseModel: () -> Unit = {
		scope.launch {
			highlightModels = true
			gridState.scrollToItem(0)
			withFrameNanos {}
			// On its own, so waiting for the screen reader does not keep the highlight on longer.
			if (firstModelFocus.requestFocus()) launch { view.moveScreenReaderFocusToFocused() }
			delay(1500)
			highlightModels = false
		}
	}
	// Keep the confirmation button and final device row above the navigation bar.
	val barsAndCutout = WindowInsets.barsAndCutout
	val safeBottom = barsAndCutout.only(WindowInsetsSides.Bottom)
	val density = LocalDensity.current
	val minCardWidth = 112.dp * density.fontScale
	val measurer = rememberTextMeasurer()
	// The permission label is the longest status in both supported connection-screen languages.
	val titleWidth = with(density) {
		measurer.measure(stringResource(R.string.midi_status_permission), MaterialTheme.typography.titleSmall,
			softWrap = false, maxLines = 1).size.width.toDp()
	}
	BoxWithConstraints(
		modifier = Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.background)
			.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal)),
	) {
		// Reserve the icon, web button and padding without shrinking the user's chosen text size:
		// 24dp column and 16dp panel padding, 28dp icon and 4dp gap, the 32dp-wide web button and 4dp to spare.
		val leftWidth = maxOf(maxWidth * 0.35f, titleWidth + 108.dp)
			.coerceAtMost((maxWidth - minCardWidth - 32.dp).coerceAtLeast(0.dp))
		Row(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
			// Selected device preview and connection actions.
			Column(
				modifier = Modifier
					.width(leftWidth)
					.fillMaxHeight()
					.windowInsetsPadding(safeBottom)
					.padding(12.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Column(
					// Scrolling makes this column its own reading group unless an outer modifier says otherwise;
					// without that the help on the right is read after the model and switches.
					modifier = Modifier.weight(1f).fillMaxWidth().semantics { isTraversalGroup = false }
						.verticalScroll(rememberScrollState()),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {

					MidiStatusPanel(status, onAllow, onReconnect = {
						if (!reconnecting) scope.launch {
							reconnecting = true
							try { onReconnect(); delay(1000) } finally { reconnecting = false }
						}
					}, onChooseModel = chooseModel, onBrowse = onBrowse, reconnecting = reconnecting)
					// With two pads connected, picking a model below needs to know which
					// physical device it applies to - pick that here first.
					if (connectedSessions.size > 1) {
						Spacer(modifier = Modifier.height(12.dp))
						Row(
							modifier = Modifier.fillMaxWidth(),
							horizontalArrangement = Arrangement.spacedBy(8.dp),
						) {
							connectedSessions.forEach { session ->
								val isSelected = session.sessionId == selectedSessionId
								Text(
									text = if (session.isPrimary) "1: ${session.deviceName}" else "2: ${session.deviceName}",
									color = if (isSelected)
										MaterialTheme.colorScheme.primary
									else
										MaterialTheme.colorScheme.onSurfaceVariant,
									style = MaterialTheme.typography.labelMedium,
									modifier = Modifier
										.clip(RoundedCornerShape(8.dp))
										.background(
											if (isSelected)
												MaterialTheme.colorScheme.surface
											else
												Color.Transparent
										)
										.border(
											1.dp,
											if (isSelected)
												MaterialTheme.colorScheme.primary
											else
												MaterialTheme.colorScheme.surfaceVariant,
											RoundedCornerShape(8.dp),
										)
										.clickable { onSessionTargetSelect(session.sessionId) }
										.padding(horizontal = 10.dp, vertical = 6.dp),
								)
							}
						}
					}

					Spacer(modifier = Modifier.height(12.dp))

					Crossfade(
						targetState = selectedIndex,
						label = "devicePreview",
					) { index ->
						val device = midiDevices[index]
						Column(
							modifier = Modifier.semantics { isTraversalGroup = true; traversalIndex = 3f },
							horizontalAlignment = Alignment.CenterHorizontally,
						) {
							Image(
								painter = painterResource(device.iconResId),
								contentDescription = null,
								modifier = Modifier.size(120.dp),
							)
							Spacer(modifier = Modifier.height(8.dp))
							Text(
								text = stringResource(device.nameResId),
								color = MaterialTheme.colorScheme.onBackground,
								style = MaterialTheme.typography.titleMedium,
								textAlign = TextAlign.Center,
							)
						}
					}

					Spacer(modifier = Modifier.height(16.dp))

					HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

					Spacer(modifier = Modifier.height(16.dp))

					// Dual pad mode - pick this BEFORE plugging in a second Launchpad.
					// Off: only the first device found connects (original single-pad behavior).
					// On: a second device connecting is accepted as a mirrored session.
					Row(
						modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = 4f },
						horizontalArrangement = Arrangement.SpaceBetween,
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							text = stringResource(R.string.midi_dual_pad_mode),
							modifier = Modifier.weight(1f),
							color = MaterialTheme.colorScheme.onBackground,
							style = MaterialTheme.typography.bodyMedium,
						)
						Switch(
							checked = dualPadModeEnabled,
							onCheckedChange = onDualPadModeChange,
						)
					}

					Spacer(modifier = Modifier.height(8.dp))

					// Only meaningful once a second pad is connected via Dual Pad Mode - flips
					// the second pad's grid left-right instead of duplicating it.
					Row(
						modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = 4f },
						horizontalArrangement = Arrangement.SpaceBetween,
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							text = stringResource(R.string.midi_reflected),
							modifier = Modifier.weight(1f),
							color = if (dualPadModeEnabled)
								MaterialTheme.colorScheme.onBackground
							else
								MaterialTheme.colorScheme.onSurfaceVariant,
							style = MaterialTheme.typography.bodyMedium,
						)
						Switch(
							checked = reflectedModeEnabled,
							onCheckedChange = onReflectedModeChange,
							enabled = dualPadModeEnabled,
						)
					}

					// "Primary" (the unflipped side) is whichever pad connected first, which
					// may not match physical left/right - use this to correct it if the
					// mirror feels backwards.
					Row(
						modifier = Modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = 4f },
						horizontalArrangement = Arrangement.SpaceBetween,
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							text = stringResource(R.string.midi_swap_sides),
							modifier = Modifier.weight(1f),
							color = if (dualPadModeEnabled && reflectedModeEnabled)
								MaterialTheme.colorScheme.onBackground
							else
								MaterialTheme.colorScheme.onSurfaceVariant,
							style = MaterialTheme.typography.bodyMedium,
						)
						Switch(
							checked = reflectedSwapSides,
							onCheckedChange = onReflectedSwapSidesChange,
							enabled = dualPadModeEnabled && reflectedModeEnabled,
						)
					}

				}
				Spacer(modifier = Modifier.height(8.dp))

				Button(
					onClick = { onClose() },
					colors = mainActionColors(),
					modifier = Modifier.fillMaxWidth().semantics { traversalIndex = 5f },
				) {
					Text(text = stringResource(android.R.string.ok))
				}
			}

			// Keep up to four columns, with room for a complete word inside each card.
			BoxWithConstraints(
				modifier = Modifier
					.weight(1f)
					.fillMaxHeight()
					.padding(16.dp),
			) {
				val columns = ((maxWidth + 12.dp) / (minCardWidth + 12.dp)).toInt().coerceIn(1, 4)
				LazyVerticalGrid(
					columns = GridCells.Fixed(columns),
					state = gridState,
					modifier = Modifier.fillMaxSize().testTag("midiModelList")
						.border(2.dp, if (highlightModels) Orange else Color.Transparent, RoundedCornerShape(12.dp)).semantics { isTraversalGroup = true; traversalIndex = 6f },
					horizontalArrangement = Arrangement.spacedBy(12.dp),
					verticalArrangement = Arrangement.spacedBy(12.dp),
					contentPadding = PaddingValues(
						top = 8.dp,
						bottom = 8.dp + safeBottom.asPaddingValues().calculateBottomPadding(),
					),
				) {
					itemsIndexed(midiDevices) { index, device ->
						DeviceCard(
							device = device,
							modifier = if (index == 0) Modifier.focusRequester(firstModelFocus) else Modifier,
							isSelected = index == selectedIndex,
							onClick = { onDeviceSelect(index) },
						)
					}
				}
			}
		}
	}
}

@Composable
private fun DeviceCard(
	device: MidiDeviceData,
	modifier: Modifier = Modifier,
	isSelected: Boolean,
	onClick: () -> Unit,
) {
	val borderColor by animateColorAsState(
		targetValue = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
		label = "borderColor",
	)
	val backgroundColor by animateColorAsState(
		targetValue = if (isSelected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHighest,
		label = "backgroundColor",
	)

	val name = stringResource(device.nameResId)
	Column(
		modifier = modifier
			.clip(RoundedCornerShape(12.dp))
			.background(backgroundColor)
			.border(2.dp, borderColor, RoundedCornerShape(12.dp))
			.focusProperties { canFocus = true }
			.clickable { onClick() }
			// Named on the card itself: a card cut off at the screen's edge keeps its name for screen readers.
			.semantics { contentDescription = name }
			.padding(12.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center,
	) {
		Image(
			painter = painterResource(device.iconResId),
			contentDescription = null,
			modifier = Modifier.size(48.dp),
		)
		Spacer(modifier = Modifier.height(6.dp))
		Text(
			text = name,
			color = MaterialTheme.colorScheme.onSurface,
			fontSize = 11.sp,
			textAlign = TextAlign.Center,
			minLines = 2,
		)
	}
}
