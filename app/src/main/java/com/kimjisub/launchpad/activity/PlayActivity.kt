package com.kimjisub.launchpad.activity

import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.view.children
import androidx.core.view.isVisible
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.RelativeLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import com.kimjisub.launchpad.ui.compose.moveScreenReaderFocusToFocused
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.kimjisub.launchpad.ui.compose.resizeVerticalScroll
import com.kimjisub.design.touch.PadTouchTracker
import com.kimjisub.design.view.ChainView
import com.kimjisub.design.view.PadView
import com.kimjisub.design.view.TraceLogOverlayView
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.R.string
import com.kimjisub.launchpad.analytics.ScreenLayout
import com.kimjisub.launchpad.audio.AudioFocusController
import com.kimjisub.launchpad.audio.AudioOutputReceiver
import com.kimjisub.launchpad.manager.ChannelManager
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.manager.IThemeResources
import com.kimjisub.launchpad.manager.DefaultThemeResources
import com.kimjisub.launchpad.manager.loadTheme
import com.kimjisub.launchpad.manager.applyTraceLogTextStyle
import com.kimjisub.launchpad.manager.putClipboard
import com.kimjisub.launchpad.midi.MidiConnection
import com.kimjisub.launchpad.midi.MidiConnection.controller
import com.kimjisub.launchpad.midi.MidiConnection.driver
import com.kimjisub.launchpad.midi.MidiConnection.removeController
import com.kimjisub.launchpad.midi.controller.ControllerInputHold
import com.kimjisub.launchpad.midi.controller.MidiController
import com.kimjisub.launchpad.midi.driver.DriverRef
import com.kimjisub.launchpad.service.BackgroundPlayService
import com.kimjisub.launchpad.ui.compose.LogoLedImage
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.ui.compose.FirstPhraseDone
import com.kimjisub.launchpad.ui.compose.FirstPhraseProgress
import com.kimjisub.launchpad.ui.compose.GuideNext
import com.kimjisub.launchpad.ui.compose.GuideOverlay
import com.kimjisub.launchpad.ui.compose.GuideStep
import com.kimjisub.launchpad.ui.compose.GuideTarget
import com.kimjisub.launchpad.ui.compose.SoundHelpDialog
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.Log.log
import com.kimjisub.launchpad.tool.PlayLayout
import com.kimjisub.launchpad.tool.TraceLogText
import com.kimjisub.launchpad.ui.compose.PlayModeOption
import com.kimjisub.launchpad.ui.compose.PlayModeSelector
import com.kimjisub.launchpad.ui.compose.PackProblemAction
import com.kimjisub.launchpad.ui.compose.PackFailureContent
import com.kimjisub.launchpad.tool.splitties.browse
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.PackIssue
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextDecoration
import com.kimjisub.launchpad.ui.compose.PressOverlayIconButton
import com.kimjisub.launchpad.ui.compose.PressOverlayTextButton
import com.kimjisub.launchpad.ui.compose.WithoutRipple
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.compose.gridCell
import com.kimjisub.launchpad.ui.compose.guideTarget
import com.kimjisub.launchpad.ui.compose.guideTargetsInSight
import com.kimjisub.launchpad.ui.compose.union
import com.kimjisub.launchpad.ui.theme.PlayPalette
import com.kimjisub.launchpad.ui.theme.Red
import com.kimjisub.launchpad.ui.theme.White
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.AutoPlaySoundNotice
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.MenuPage
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.kimjisub.launchpad.viewmodel.FeatureTour.Point
import com.kimjisub.launchpad.viewmodel.FirstPhrase
import com.kimjisub.launchpad.viewmodel.FirstPlayTip
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.Companion.CHAIN_INDEX_OFFSET
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.Companion.CIRCLE_ARRAY_SIZE
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.Companion.LED_BLUE
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.Companion.LOCKED_ALPHA
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.Companion.MAX_CHAIN_BUTTONS
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.Companion.TOP_BAR_COUNT
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.Companion.VOLUME_LEVELS
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel.CheckBoxState
import com.kimjisub.launchpad.viewmodel.PlayMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.snackbar.BaseTransientBottomBar
import com.google.android.material.snackbar.Snackbar
import android.content.Intent
import kotlin.math.roundToInt
import org.koin.android.ext.android.getKoin

class PlayActivity : BaseActivity() {

	companion object {
		/** The person wants another song after the phrase: the main screen shows its store. */
		const val RESULT_FIND_SONGS = RESULT_FIRST_USER
	}

	private lateinit var vm: PlayActivityViewModel

	// Dialog state
	private var confirmPackDelete by mutableStateOf(false)
	private var deletingPack by mutableStateOf(false)
	private val deletion: PackDeletion<UniPack> by lazy {
		PackDeletion(
			scope = lifecycleScope, io = Dispatchers.IO,
			delete = {
				try { ws.deleteUnipack(it) == WorkspaceManager.DeleteResult.DELETED }
				catch (e: Exception) { Log.err("Pack deletion failed", e); false }
			},
			onBusyChange = { busy ->
				deletingPack = busy
				if (!busy) { confirmPackDelete = false; if (deletion.failed == null) finish() }
			},
		)
	}
	private var showRestartDialog by mutableStateOf(false)
	private var autoPlayChangeDialog by mutableStateOf<Boolean?>(null)

	// UI - Theme
	private var theme by mutableStateOf<IThemeResources?>(null)
	private var logoLedColor by mutableIntStateOf(0)
	private var startReady by mutableStateOf(false)
	/** Where the notice showing now sits in the window, so the open menu can keep its rows clear of it. */
	private data class NoticePosition(val view: View, val bounds: IntRect, val controlsTopAtChange: Int?)
	private var noticeInWindow by mutableStateOf<NoticePosition?>(null)
	/**
	 * Where the menu's play controls start, and where they started when a mapping or restore was confirmed. Rows above
	 * them (a lost output, failed sounds, pack problems) can come or go before its notice shows; a notice over the menu
	 * lifts the rows from where they were when it was confirmed.
	 */
	private var controlsTop by mutableIntStateOf(0)
	private var controlsTopAtChange: Int? = null
	/** The play indicator sits above the pads in its short form: the space beside them is too narrow. */
	private var indicatorAbove by mutableStateOf(false)
	/** The first phrase lies in a row above the pads: the space beside them is too narrow for it. */
	private var phraseAbove by mutableStateOf(false)
	private val padsTarget = GuideTarget()
	private val chainsTarget = GuideTarget()
	private val menuButtonTarget = GuideTarget()
	private val menuTargets = PlayMenuTargets()
	/** The open menu has come to rest, so what the guide points at in it stays where it is. */
	private var menuAtRest by mutableStateOf(false)
	/** The menu's panel is drawn, also while it slides away. */
	private var menuDrawn by mutableStateOf(false)
	/**
	 * The play indicator's box is drawn. Where it fits neither beside nor above the pads it is not, and
	 * the menu button's "!" alone tells a failure or a lost output. Written while the play screen is measured.
	 */
	private var indicatorDrawn by mutableStateOf(true)
	/**
	 * The indicator's box is left out while the menu is open over it: above the pads it lies under the
	 * menu's translucent panel, beside the menu's title. [indicatorDrawn] itself is kept.
	 */
	private val indicatorUnderMenu: Boolean
		get() = vm.isOptionWindowVisible && indicatorAbove && indicatorDrawn
	/** The menu button marks a lost output: the indicator's box has no room or is under the open menu. */
	private val outputLostOnMenuButton: Boolean
		get() = vm.playbackAudioUnavailable && (!indicatorDrawn || indicatorUnderMenu)
	/** What the play screen's announcer tells screen readers; null for nothing. */
	private var announcerText by mutableStateOf<String?>(null)
	/**
	 * The drawn red mark the announcer lies over and acts for, in [screenCoordinates], while both say the
	 * same: a lost output. Null while the mark is not drawn or says something else.
	 */
	private var announcerArea by mutableStateOf<IntRect?>(null)
	private var screenCoordinates: LayoutCoordinates? = null

	// UI - AndroidView references
	private var padsContainer: LinearLayout? = null
	private var chainsTopContainer: LinearLayout? = null
	private var chainsRightContainer: LinearLayout? = null
	private var chainsBottomContainer: LinearLayout? = null
	private var chainsLeftContainer: LinearLayout? = null

	// UI - Pad/chain views
	private lateinit var padViews: Array<Array<PadView?>>
	private lateinit var chainViews: Array<ChainView?>
	private var traceLogOverlayView: TraceLogOverlayView? = null
	private val playNoticesDelegate = lazy { PlayNotices(findViewById(android.R.id.content)) }
	private val playNotices by playNoticesDelegate
	// Pad touches of both input modes; internal so tests can check which mode is applied.
	internal val padTouch = PadTouchTracker { pointerId, x, y, down -> vm.padTouch(x, y, down, pointerId) }
	// Activity-scoped, unlike vm.uiLoaded: a recreated activity must rebuild its views even
	// though the retained ViewModel says the UI was loaded. The window can be resized, or turned
	// to put the cutout on the other side, without recreating the activity, which rebuilds the
	// pads for the new area; one posted layout serves every area requested before it runs.
	private var layoutArea: PlayLayout.Area? = null
	private var layoutPosted = false

	// Classic trace log (numbers on pads): what is drawn right now, so one new tap only touches one pad.
	private var classicTraceShown = false
	private var classicTraceChain = -1
	private var classicTraceCount = 0

	// Runners write LEDs from their own threads; while paused the launchpad belongs to whatever is in
	// front, so those writes are dropped here and onResume redraws the current state.
	@Volatile
	private var launchpadOutputEnabled = false

	private val audioManager: AudioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
	private val audioFocus by lazy {
		AudioFocusController(audioManager) {
			vm.audioFocusPolicy.onFocusChange(it)
			// Another app took the sound (a call, music): playing on out of sight ends with it.
			if (it != AudioManager.AUDIOFOCUS_GAIN) inputHold.endHidden()
		}
	}
	private val audioOutputReceiver = AudioOutputReceiver { vm.interruptPlayback() }
	private val windowFocusHandler = Handler(Looper.getMainLooper())
	private val windowFocusInterruption = WindowFocusInterruption(
		schedule = { task, delay -> windowFocusHandler.postDelayed(task, delay) },
		cancel = { windowFocusHandler.removeCallbacks(it) },
		interrupt = { vm.interruptPlayback() },
	)
	// Playing on while hidden: the service that keeps the app in the foreground, and its idle limit.
	private val backgroundPlay: BackgroundPlay = BackgroundPlay(
		clock = { SystemClock.elapsedRealtime() },
		schedule = { task, delay -> windowFocusHandler.postDelayed(task, delay) },
		cancel = { windowFocusHandler.removeCallbacks(it) },
		service = object : BackgroundPlay.Service {
			override fun start(session: Long) = BackgroundPlayService.start(
				this@PlayActivity,
				BackgroundPlayService.Request(session, vm.unipack.title) { backgroundPlay.stopped(it) },
			)

			override fun stop(session: Long) = BackgroundPlayService.stop(session)
		},
		onEnded = {
			inputHold.endHidden()
			backgroundPlay.end()
		},
	)

	// A virtual MIDI app beside this screen keeps playing it while that app's window has focus, and
	// goes on playing it out of sight while that app is full screen, at Home or with the phone locked.
	private val inputHold: ControllerInputHold = ControllerInputHold(
		keepWhileUnfocused = { MidiConnection.virtualTransportAttached && isInMultiWindowMode },
		pausesBesideOtherApp = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q,
		hidden = object : ControllerInputHold.Hidden {
			override fun allowed() = MidiConnection.virtualTransportAttached

			// Not for a screen being recreated, nor before the pack and its sounds are set up. Auto play
			// stops as on any switch away, also when a window over the screen only pauses it.
			override fun begin(): Boolean {
				if (isChangingConfigurations || !vm.uiLoaded || !backgroundPlay.begin()) return false
				vm.playingHidden = true
				vm.pauseAutoPlayWhileHidden()
				return true
			}

			override fun end(outOfSight: Boolean) {
				backgroundPlay.end()
				vm.playingHidden = false
				if (outOfSight) closeOutput()
			}
		},
		target = object : ControllerInputHold.Target {
			// The screen stays on while it takes input, including while held beside the other app.
			override fun take(redraw: Boolean) {
				window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
				launchpadOutputEnabled = true
				if (vm.uiLoaded) {
					controller = midiController
					if (redraw) redrawAllLaunchpadLeds()
				}
			}

			override fun release() {
				windowFocusInterruption.cancelPending()
				vm.interruptPlayback()
				launchpadOutputEnabled = false
				driver.sendClearLed()
				midiController?.let { removeController(it) }
				vm.releaseControllerPads()
				window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
			}

			override fun scheduleUnfocusedStop() = windowFocusInterruption.onFocusChanged(false)

			override fun cancelUnfocusedStop() = windowFocusInterruption.cancelPending()
		},
	)

	// Registered on the whole Settings.System tree: it fires for brightness, rotation, font scale...
	// so only volume keys (or an unknown uri) refresh the UI.
	private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
		override fun onChange(selfChange: Boolean) {
			log("changed volume 1")
			updateVolumeUI()
			super.onChange(selfChange)
		}

		override fun onChange(selfChange: Boolean, uri: Uri?) {
			val key = uri?.lastPathSegment
			if (key == null || key.contains("volume")) {
				log("changed volume 2")
				updateVolumeUI()
			}
			super.onChange(selfChange, uri)
		}
	}

	private val uiCallback = object : PlayActivityViewModel.UiCallback {
		override fun setLedPad(x: Int, y: Int) {
			if (vm.enable) {
				setLedLaunchpad(x, y)
				lifecycleScope.launch { setLedUI(x, y) }
			}
		}

		override fun setLedChain(c: Int) {
			if (vm.enable) {
				setLedLaunchpadChain(c)
				lifecycleScope.launch { setLedUIChain(c) }
			}
		}

		override fun updateTraceLogOverlay() {
			if (!vm.isTraceLogSequenceInitialized) return
			val chain = vm.chain.value
			val seq = vm.traceLogSequence[chain]
			val buttonX = vm.unipack.buttonX
			val buttonY = vm.unipack.buttonY
			if (p.traceLogClassic) {
				traceLogOverlayView?.setData(emptyList(), buttonX, buttonY)
				renderClassicTraceLog(chain, seq)
			} else {
				clearClassicTraceLog()
				traceLogOverlayView?.setData(ArrayList(seq), buttonX, buttonY)
			}
		}

		override fun showToast(resId: Int) {
			// Only this change's result takes its starting position. A preceding notice may still be leaving.
			val from = when (resId) {
				string.autoMappingSaved, string.autoMappingFailed, string.autoPlayRestored, string.autoPlayRestoreFailed ->
					controlsTopAtChange.also { controlsTopAtChange = null }
				else -> null
			}
			showNotice(getString(resId), from)
		}

		override fun showStartFailure(resId: Int) {
			this@PlayActivity.showStartFailure(resId)
		}

		override fun copyToClipboard(text: String) {
			putClipboard(text)
		}

		override fun setChainViewVisibility(index: Int, visibility: Int) {
			chainViews[index]?.visibility = visibility
		}

		override fun startGuideAnimation(x: Int, y: Int, targetWallTimeMs: Long) {
			if (!::padViews.isInitialized) return
			padViews.getOrNull(x)?.getOrNull(y)?.startGuideAnimation(targetWallTimeMs)
		}

		override fun stopGuideAnimation(x: Int, y: Int) {
			if (!::padViews.isInitialized) return
			padViews.getOrNull(x)?.getOrNull(y)?.stopGuideAnimation()
		}

		override fun sendGuideLedToLaunchpad(x: Int, y: Int, velocity: Int) {
			if (launchpadOutputEnabled) driver.sendPadLed(x, y, velocity)
		}

		override fun cancelPadTouches() = padTouch.cancel()

		override fun onRequestRelayout() {
			layoutArea?.let { area ->
				vm.uiLoaded = false
				initLayout(area)
			}
		}
	}

	// A pending mouse hover exit can hide a cancelled finger from Compose's synthetic releases.
	// End the held inputs while the window still has the actual cancellation.
	override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
		if (ev.actionMasked == MotionEvent.ACTION_CANCEL) padTouch.cancel()
		return super.dispatchTouchEvent(ev)
	}

	// The pack, a recording and autoplay live in the ViewModel and survive recreation, but redrawing
	// the screen mid-take or mid-autoplay would interrupt the performance; wait until both are off.
	override fun fontScaleRecreateBlocked() =
		::vm.isInitialized && (vm.scbRecord.isChecked() || vm.scbAutoPlay.isChecked())

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		vm = ViewModelProvider(
			this,
			PlayActivityViewModel.Factory(unipackRepo, usageAnalytics, playCrashKeys, getKoin().getOrNull<SoundRunner.Engine>() ?: SoundRunner.OboeEngine, firstPlayGuide)
		)[PlayActivityViewModel::class.java]
		vm.bindPreferences(p)
		vm.requestAudioFocus = { audioFocus.request() }
		vm.uiCallback = uiCallback
		// The pads, chains and lights stay usable even when no sound of the pack could be prepared.
		vm.enable = vm.packFailureTitle == null
		reportScreenLayout()
		addOnConfigurationChangedListener { reportScreenLayout(configuration = it) }
		addOnMultiWindowModeChangedListener {
			// Before API 26 the callback has no new configuration; the configuration change that follows corrects the size.
			val configuration = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) it.newConfig else resources.configuration
			reportScreenLayout(configuration, it.isInMultiWindowMode)
			inputHold.reevaluate()
		}

		val path = intent.getStringExtra("path") ?: run {
			finish()
			return
		}

		setContent {
			PlayTheme {
				BackHandler(enabled = true) {
					if (vm.packFailureTitle != null) {
						finish()
					} else if (!vm.isOptionWindowVisible && vm.firstPhrase.onScreen) {
						if (vm.firstPhrase.playing) vm.closeFirstPhrase() else vm.skipTourAfterPhrase()
					} else if (tourBubbleShown) {
						vm.tour.close()
					} else if (!vm.isOptionWindowVisible && vm.firstPlayTipOnScreen) {
						vm.firstPlayTip.close()
					} else if (vm.isOptionWindowVisible) {
						when (vm.menuPage) {
							MenuPage.RETRY_CONFIRM -> vm.menuPage = MenuPage.SOUND_FAILURES
							MenuPage.PACK_ISSUES, MenuPage.SOUND_FAILURES -> vm.menuPage = MenuPage.MAIN
							MenuPage.MAIN -> vm.toggleOptionWindow(false)
						}
					} else {
						vm.toggleOptionWindow(true)
					}
				}
				val failureTitle = vm.packFailureTitle
				if (failureTitle == null) PlayScreen()
				else PackFailureContent(failureTitle, failureTitle == string.pack_problem_cannot_open,
					onList = { finish() }, onRetry = ::reloadSounds, onDelete = { confirmPackDelete = true })
				if (vm.soundHelpVisible) SoundHelpDialog(onDismiss = { vm.soundHelpVisible = false })
				autoPlayChangeDialog?.let { restore ->
					AppAlertDialog(
						onDismissRequest = { autoPlayChangeDialog = null },
						text = { Text(stringResource(if (restore) string.autoPlayRestoreConfirm else string.autoMappingConfirm)) },
						confirmButton = {
							PressOverlayTextButton(enabled = !vm.autoMappingActive, onClick = {
								autoPlayChangeDialog = null
								controlsTopAtChange = controlsTop
								if (restore) vm.restoreAutoPlay() else vm.autoMapping()
								// A refused change has no result notice to take the position.
								if (!vm.autoMappingActive) controlsTopAtChange = null
							}) { Text(stringResource(if (restore) string.autoPlayRestoreApply else string.autoMappingApply)) }
						},
						dismissButton = {
							PressOverlayTextButton(onClick = { autoPlayChangeDialog = null }) { Text(stringResource(string.cancel)) }
						},
					)
				}


				if (confirmPackDelete || deletion.failed != null) {
					AppAlertDialog(
						onDismissRequest = { if (!deletingPack) { confirmPackDelete = false; deletion.dismiss() } },
						title = { Text(if (deletion.failed != null) stringResource(string.deleteFailed)
							else stringResource(string.deletePackTitle, vm.unipack.displayTitle)) },
						confirmButton = {
							PressOverlayTextButton(enabled = !deletingPack, onClick = { deleteBrokenPack() }) {
								Text(stringResource(if (deletion.failed != null) string.update_retry else string.delete), color = Red)
							}
						},
						dismissButton = {
							PressOverlayTextButton(enabled = !deletingPack, onClick = { confirmPackDelete = false; deletion.dismiss() }) {
								Text(stringResource(string.cancel), color = White)
							}
						},
					)
				}

				if (showRestartDialog) {
					AppAlertDialog(
						onDismissRequest = {},
						title = { Text(stringResource(string.pack_problem_memory)) },
						confirmButton = {
							PackProblemAction(string.pack_problem_restart, true, {
								showRestartDialog = false
								restartApp(this@PlayActivity)
							}, "theme_memory_restart")
						},
						dismissButton = {
							PackProblemAction(string.close, false, {
								showRestartDialog = false
								finish()
							}, "theme_memory_close")
						},
					)
				}
			}
		}

		// Load theme and unipack asynchronously after first frame
		lifecycleScope.launch {
			// Disk reads and up to ten BitmapFactory.decodeFile calls: off the main thread, with the
			// Snackbar/dialog fallbacks still applied on main.
			initTheme()
			if (showRestartDialog) { vm.unipackLoading = false; return@launch }

			try {
				val unipack = vm.loadUnipackOnce(path).await()
				if (!unipack.criticalError) {
					if (vm.packFailureTitle == null) start()
				} else {
					showStartFailure(string.pack_problem_cannot_open)
				}
			} catch (e: CancellationException) {
				// A recreated activity shares the same activity token, so finish() here would close it too.
				throw e
			} catch (e: OutOfMemoryError) {
				Log.err("UniPack load failed (OOM)", e)
				showStartFailure(string.pack_problem_memory)
			} catch (e: Exception) {
				Log.err("UniPack load failed", e)
				showStartFailure(string.pack_problem_start)
			}
		}
	}

	/**
	 * The ripple of the play screen's controls is a framework RippleDrawable, whose render thread
	 * animations were the main thread side of graphics library crashes while playing; this screen
	 * shows a flat press overlay instead, dialogs included.
	 */
	@Composable
	private fun PlayTheme(content: @Composable () -> Unit) {
		UniPadTheme { WithoutRipple(content) }
	}

	private fun showStartFailure(title: Int) {
		vm.unipackLoading = false
		vm.enable = false
		vm.interruptPlayback()
		vm.packFailureTitle = title
	}

	private fun deleteBrokenPack() {
		if (deletingPack) return
		confirmPackDelete = true
		deletion.start(vm.unipack)
	}

	private fun start() {
		vm.initState()
		padViews = Array(vm.unipack.buttonX) { Array(vm.unipack.buttonY) { null } }
		chainViews = Array(CIRCLE_ARRAY_SIZE) { null }
		startReady = theme != null
	}

	/**
	 * A short notice at the bottom of the screen. While the menu is open it sits beside the menu, not over
	 * it: a notice over the bottom rows took the tap meant for them (such as "Restore previous autoplay"
	 * right after a restore) until it went away.
	 */
	private fun showNotice(text: CharSequence, controlsAtChange: Int? = null) {
		playNotices.show(text) { trackNoticePosition(it, controlsAtChange) }
	}

	/**
	 * Where there is no room beside the menu (a small split screen), the notice still lies over the menu's bottom.
	 * Its position lets the menu add that much room below its rows and lift them above it while it shows.
	 */
	private fun trackNoticePosition(snackbar: Snackbar, controlsAtChange: Int?) {
		val notice = snackbar.view
		val measure = View.OnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
			val parent = view.parent as? View ?: return@OnLayoutChangeListener
			val at = IntArray(2).also(parent::getLocationInWindow)
			noticeInWindow = NoticePosition(
				view, IntRect(at[0] + left, at[1] + top, at[0] + right, at[1] + bottom), controlsAtChange,
			)
		}
		notice.addOnLayoutChangeListener(measure)
		snackbar.addCallback(object : BaseTransientBottomBar.BaseCallback<Snackbar>() {
			override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
				notice.removeOnLayoutChangeListener(measure)
				// A newer notice may already have taken its place; only the one still showing clears the position.
				if (noticeInWindow?.view === notice) {
					noticeInWindow = null
				}
			}
		})
	}

	private suspend fun initTheme() {
		val themeId = p.selectedTheme
		theme = try {
			withContext(Dispatchers.IO) { loadTheme(this@PlayActivity, themeId, true) }
		} catch (e: CancellationException) {
			throw e
		} catch (e: OutOfMemoryError) {
			Log.err("Theme OOM: $themeId", e)
			showRestartDialog = true
			null
		} catch (e: Exception) {
			Log.err("Theme load failed: $themeId", e)
			p.selectedTheme = getPackageName()
			// fullLoad, or the fallback carries no playbg/btn/chain drawables and the play screen
			// renders black instead of the default skin (unipad-android#72).
			DefaultThemeResources(this@PlayActivity, true)
		}
	}

	// region Compose UI

	@Composable
	private fun LoadingContent() {
		val phaseLabel = when (vm.loadingPhase) {
			"info" -> stringResource(string.loading_phase_info)
			"keySound" -> stringResource(string.loading_phase_keysound)
			"keyLed" -> stringResource(string.loading_phase_keyled)
			"autoPlay" -> stringResource(string.loading_phase_autoplay)
			else -> stringResource(string.loading)
		}
		val progress = vm.loadingPhaseIndex.toFloat() / vm.loadingPhaseTotal.toFloat()

		Column(
			modifier = Modifier
				.width(280.dp)
				.background(
					Color(0x99000000),
					RoundedCornerShape(16.dp),
				)
				.padding(24.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			Text(
				text = stringResource(string.loading),
				color = Color.White,
				fontSize = 18.sp,
				fontWeight = FontWeight.Bold,
			)
			Spacer(modifier = Modifier.height(16.dp))
			LinearProgressIndicator(
				progress = { progress },
				modifier = Modifier.fillMaxWidth().height(6.dp),
				color = Color(0xFF4FC3F7),
				trackColor = Color(0xFF333333),
			)
			Spacer(modifier = Modifier.height(12.dp))
			Text(
				text = phaseLabel,
				color = Color(0xFFCCCCCC),
				fontSize = 13.sp,
			)
		}
	}

	/**
	 * The play indicator: one small box in the top-left corner, clear of the pads and chains. It holds no
	 * sentence: the percentage and bar while sounds are prepared, and a red mark while some failed or the
	 * output is lost, which opens the menu where they are listed. The box leaves once neither is left.
	 *
	 * Where the space left of the pads is too narrow it sits above them ([indicatorAbove]); where it fits
	 * nowhere, the box is not drawn. Its announcer stays on screen in every case, so screen readers are
	 * told each change, the press and auto play guidance included.
	 */
	@Composable
	private fun PlayIndicator() {
		val report = vm.soundLoadReport
		val failed = report?.failures?.size ?: 0
		val loading = vm.soundLoadingActive
		val outputLost = vm.playbackAudioUnavailable
		val autoPlayNotice = vm.autoPlaySoundNotice?.let {
			stringResource(
				when (it) {
					AutoPlaySoundNotice.LOADING -> string.autoplay_sounds_loading
					AutoPlaySoundNotice.READY -> string.autoplay_sounds_ready
					AutoPlaySoundNotice.NEEDED_READY -> string.autoplay_sounds_needed_ready
					AutoPlaySoundNotice.READY_WITHOUT_SOME -> string.autoplay_sounds_ready_without_some
					AutoPlaySoundNotice.READY_WITHOUT_SOUND -> string.autoplay_sounds_ready_without_sound
					AutoPlaySoundNotice.PLAYING_WITHOUT_SOME -> string.autoplay_sounds_playing_without_some
					AutoPlaySoundNotice.PLAYING_WITHOUT_SOUND -> string.autoplay_sounds_playing_without_sound
				}
			)
		}
		val outputLostState = stringResource(string.sound_output_unavailable_state)
		// Told to screen readers only: on screen the dimmed ▶, the bar leaving and auto play starting say
		// the same. A lost output outranks everything. A held press outranks a recent one, and both stand
		// in for the auto play line until they end.
		val guidance = when {
			outputLost -> outputLostState
			vm.soundReleaseNoticeVisible -> stringResource(string.sound_prep_release)
			vm.soundPendingPressNoticeVisible -> stringResource(string.sound_prep_pressed)
			else -> autoPlayNotice
		}
		// Every sound prepared is told to screen readers only, for a few seconds. A press or release notice
		// told then is waited for; auto play's line or a lost output, which stay until the person acts,
		// take its turn instead. Guidance that appears while it is told ends it for good.
		val allReady = vm.soundResultsSettled && vm.soundLoadingMax > 0 && failed == 0
		val readyNotice = vm.soundReadyNotice
		val lastingGuidance = outputLost || autoPlayNotice != null
		val passingGuidance = vm.soundReleaseNoticeVisible || vm.soundPendingPressNoticeVisible
		LaunchedEffect(allReady, lastingGuidance, passingGuidance) {
			if (readyNotice.begin(allReady, lastingGuidance = lastingGuidance, passingGuidance = passingGuidance)) {
				try {
					delay(PLAY_INDICATOR_READY_SPOKEN_MS)
				} finally {
					readyNotice.end()
				}
			}
		}
		val readyText = stringResource(string.sound_prep_all_ready)
		// Screen readers hear a line when the kind of state changes, never each new percent or count:
		// only the announcer is a live region, and neither the progress nor the mark is inside it.
		val announcement = guidance ?: readyText.takeIf { readyNotice.speaking }
		val unread = vm.unipack.issueLineCount
		val problem = outputLost || failed > 0 || unread > 0
		// A lost output is both told and marked. So that a screen reader meets it at one stop, the mark is
		// not read itself: the announcer lies over it and opens the menu as the mark does. The open menu
		// covers the mark, so the announcer then waits in its corner instead.
		var markArea by remember { mutableStateOf<IntRect?>(null) }
		val announcerOverMark = markArea?.takeIf {
			outputLost && indicatorDrawn && !vm.isOptionWindowVisible
		}
		SideEffect {
			announcerText = announcement
			announcerArea = announcerOverMark
		}
		DisposableEffect(Unit) {
			onDispose {
				announcerText = null
				announcerArea = null
			}
		}
		// Measured even where it is not drawn, so the play screen knows whether it fits above the pads.
		Box(
			Modifier.layout { measurable, constraints ->
				val placeable = measurable.measure(constraints)
				layout(placeable.width, placeable.height) { if (indicatorDrawn && !indicatorUnderMenu) placeable.place(0, 0) }
			}
		) {
			AnimatedVisibility(
				visible = loading || problem,
				enter = fadeIn(tween(200)),
				exit = fadeOut(tween(200)),
			) {
				Column(
					modifier = Modifier
						// On the drawn box only: a box measured but not drawn leaves nothing in the tree.
						.testTag("play_indicator")
						.semantics { testTagsAsResourceId = true }
						.width(IntrinsicSize.Max)
						.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp)),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {
					if (loading) {
						val percent = vm.soundLoadingPercent
						val spoken = stringResource(string.sound_prep_progress_spoken, percent)
						Column(
							Modifier
								.padding(horizontal = 10.dp, vertical = 8.dp)
								.semantics(mergeDescendants = true) { contentDescription = spoken },
							verticalArrangement = Arrangement.spacedBy(4.dp),
						) {
							Text(
								text = stringResource(string.sound_prep_progress_short, percent),
								color = Color.White,
								fontSize = 12.sp,
							)
							Box(
								Modifier
									.fillMaxWidth()
									.height(3.dp)
									.background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(2.dp)),
							) {
								Box(
									Modifier
										.fillMaxWidth(percent / 100f)
										.fillMaxHeight()
										.background(PlayPalette.accent, RoundedCornerShape(2.dp)),
								)
							}
						}
					}
					if (problem) {
						val description = if (outputLost) outputLostState
						else if (failed > 0) pluralStringResource(R.plurals.sound_prep_failed, failed, failed)
						else pluralStringResource(R.plurals.pack_issue_lines, unread, unread)
						// The lost output is told at the top of the menu, the failed sounds in their own list.
						Box(
							Modifier
								.size(48.dp)
								.focusRing(CircleShape)
								.testTag("play_indicator_problem")
								// Cleared from the outside, so the click below is not a stop of its own either.
								.then(
									if (outputLost) Modifier.clearAndSetSemantics { testTagsAsResourceId = true }
									else Modifier.semantics { testTagsAsResourceId = true }
								)
								.clickable(role = Role.Button, onClick = ::openSoundProblem)
								.onGloballyPositioned { mark ->
									markArea = screenCoordinates?.takeIf { it.isAttached }?.localBoundingBoxOf(mark)?.roundToIntRect()
								},
							contentAlignment = Alignment.Center,
						) {
							// The count is said by the drawn circle, so the button reading it merges it, as an icon's name.
							Box(
								Modifier
									.size(20.dp)
									.background(Red, CircleShape)
									.clearAndSetSemantics { contentDescription = description },
								contentAlignment = Alignment.Center,
							) {
								Text("!", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
							}
						}
					}
				}
			}
		}
	}

	/**
	 * The play indicator's announcer: the only live region of the play screen, so screen readers hear a line
	 * when the kind of state changes. It is drawn last, above the menu, because a screen reader leaves out
	 * what lies fully under another element: it stays on screen while the indicator is hidden or has no
	 * room, and a change is told the moment it happens. It lies over the red mark while that marks a lost
	 * output, and is a 1 dp corner otherwise. That corner is kept inside the system bars and the display
	 * cutout: the screen is drawn edge to edge, and a navigation bar on the left would otherwise lie over
	 * it. The mark's box is measured from the left edge, so it is placed from there in right-to-left
	 * layouts too.
	 */
	@Composable
	private fun BoxScope.PlayAnnouncer() {
		val area = announcerArea
		val text = announcerText
		val density = LocalDensity.current
		Box(
			Modifier
				.align(AbsoluteAlignment.TopLeft)
				.then(
					if (area == null) Modifier.windowInsetsPadding(WindowInsets.safeDrawing).size(1.dp)
					else Modifier.absoluteOffset { area.topLeft }.size(with(density) { DpSize(area.width.toDp(), area.height.toDp()) })
				)
				.testTag("play_indicator_announcer")
				.semantics {
					testTagsAsResourceId = true
					liveRegion = LiveRegionMode.Polite
					if (text != null) contentDescription = text
					if (area != null) {
						role = Role.Button
						onClick { openSoundProblem(); true }
					}
				}
		)
	}

	/** The indicator's red mark: a lost output opens the menu, which tells it at its top; failed sounds open their list. */
	private fun openSoundProblem() {
		if (vm.playbackAudioUnavailable) {
			vm.menuPage = MenuPage.MAIN
			vm.toggleOptionWindow(true)
		} else if (vm.unipack.issues.isNotEmpty()) {
			vm.menuPage = MenuPage.MAIN
			vm.toggleOptionWindow(true)
		} else {
			vm.openSoundFailures()
		}
	}

	@Composable
	private fun PlayScreen() {
		val density = LocalDensity.current
		val paddingPx = PlayLayout.paddingPx(density)
		val chromeStripPx = with(density) { CHROME_STRIP.roundToPx() }
		// The play area spans the window's width so the pads centre on its centre line; the cutout
		// and a 3-button bar, which take one side only, are kept clear through the side margin.
		val safeDrawing = WindowInsets.safeDrawing
		val layoutDirection = LocalLayoutDirection.current
		val rightInsetPx = safeDrawing.getRight(density, layoutDirection)
		val leftInsetPx = safeDrawing.getLeft(density, layoutDirection)
		val sideMarginPx = PlayLayout.sideMargin(safeDrawing.getLeft(density, layoutDirection), rightInsetPx, chromeStripPx)
		val topInsetPx = safeDrawing.getTop(density)
		var playAreaSize by remember { mutableStateOf(IntSize.Zero) }
		LaunchedEffect(playAreaSize, sideMarginPx) {
			requestPlayLayout(PlayLayout.Area(playAreaSize.width - 2 * paddingPx, playAreaSize.height - 2 * paddingPx, sideMarginPx))
		}
		val logoBitmap = theme?.customLogo?.takeIf { vm.optionViewVisible }?.let { logo ->
			remember(logo) { logo.toBitmap().asImageBitmap() }
		}
		val logoLedBitmap = theme?.logoLed?.takeIf { vm.scbProLightMode.checked }?.let { logo ->
			remember(logo) { logo.toBitmap().asImageBitmap() }
		}
		// The open menu covers the chain buttons, so Tab must not reach them behind it.
		LaunchedEffect(vm.isOptionWindowVisible) { setChainsFocusable(!vm.isOptionWindowVisible) }

		Box(modifier = Modifier.fillMaxSize().acceptEveryTouch().onPlaced { screenCoordinates = it }) {
			// Background - always visible
			Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
				theme?.playbg?.let { bg ->
					val bitmap = remember(bg) { bg.toBitmap().asImageBitmap() }
					Image(
						bitmap = bitmap,
						contentDescription = null,
						contentScale = ContentScale.FillHeight,
						modifier = Modifier.fillMaxSize(),
					)
				}
			}

			if (startReady) {
				// Main play content, kept clear of the system bars and display cutout that edge-to-edge
				// windows (targetSdk 35+) draw under: by padding top and bottom, and by the side margin
				// at the left and right. The background above still fills the screen.
				Box(
					modifier = Modifier
						.fillMaxSize()
						.windowInsetsPadding(safeDrawing.only(WindowInsetsSides.Vertical))
						.onSizeChanged { playAreaSize = it }
						.padding(PlayLayout.PADDING)
				) {
					// Custom layout that centers pads independently and positions chains relative to pads
					Layout(
						content = {
							AndroidView(
								factory = { ctx -> LinearLayout(ctx).apply {
									orientation = LinearLayout.HORIZONTAL
									layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
								}.also { chainsTopContainer = it } },
								modifier = Modifier.wrapContentSize()
							)
							AndroidView(
								factory = { ctx -> LinearLayout(ctx).apply {
									orientation = LinearLayout.VERTICAL
									layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
								}.also { chainsLeftContainer = it } },
								modifier = Modifier.wrapContentSize().chainTouchInput { chainsLeftContainer }
							)
							AndroidView(
								factory = { ctx -> LinearLayout(ctx).apply {
									orientation = LinearLayout.VERTICAL
									layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
								}.also { padsContainer = it } },
								modifier = Modifier.wrapContentSize().guideTarget(padsTarget).padTouchInput()
							)
							AndroidView(
								factory = { ctx -> LinearLayout(ctx).apply {
									orientation = LinearLayout.VERTICAL
									layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
								}.also { chainsRightContainer = it } },
								modifier = Modifier.wrapContentSize().guideTarget(chainsTarget).chainTouchInput { chainsRightContainer }
							)
							AndroidView(
								factory = { ctx -> LinearLayout(ctx).apply {
									orientation = LinearLayout.HORIZONTAL
									layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
								}.also { chainsBottomContainer = it } },
								modifier = Modifier.wrapContentSize().chainTouchInput { chainsBottomContainer }
							)
							AndroidView(
								factory = { ctx -> TraceLogOverlayView(ctx).also { overlay ->
									traceLogOverlayView = overlay
								} },
								modifier = Modifier.wrapContentSize()
							)
							// A lost output the indicator has no room for keeps the menu button and its "!" on
							// screen through "Hide UI", as the indicator itself stays in a wider window.
							val chromeShown = vm.optionViewVisible || ((vm.playbackAudioUnavailable || vm.unipack.issues.isNotEmpty() || vm.soundLoadReport?.failures?.isNotEmpty() == true) && !indicatorDrawn)
							if (!vm.isOptionWindowVisible && chromeShown) {
								ChromeColumn()
							} else {
								Spacer(modifier = Modifier.size(0.dp))
							}
							// "Hide UI" (optionViewVisible) was written by the view model and read nowhere: the
							// switch only changed launchpad LEDs. It hides the logo and the chrome column, as web does.
							if (logoBitmap != null) {
								Image(
									bitmap = logoBitmap,
									contentDescription = null,
									contentScale = ContentScale.Fit,
									modifier = Modifier.testTag("play_logo").semantics { testTagsAsResourceId = true },
								)
							} else {
								Spacer(modifier = Modifier.size(0.dp))
							}
							if (logoLedBitmap != null) {
								LogoLedImage(logoLedBitmap) {
									if (vm.scbLed.checked && logoLedColor != 0) logoLedColor else theme?.logoLedOffColor ?: 0
								}
							} else {
								Spacer(Modifier.size(0.dp))
							}
							// Until the first press the guide's bubble says it all.
							if (vm.firstPhrase.onScreen && vm.firstPhrase.played > 0) FirstPhraseProgress(vm.firstPhrase, wide = phraseAbove, onClose = vm::closeFirstPhrase)
							else Spacer(Modifier.size(0.dp))
							PlayIndicator()
						},
						modifier = Modifier.fillMaxSize()
					) { measurables, constraints ->
						val unconstrained = constraints.copy(minWidth = 0, minHeight = 0)
						val topPlaceable = measurables[0].measure(unconstrained)
						val leftPlaceable = measurables[1].measure(unconstrained)
						val padPlaceable = measurables[2].measure(unconstrained)
						val rightPlaceable = measurables[3].measure(unconstrained)
						val bottomPlaceable = measurables[4].measure(unconstrained)
						val overlayPlaceable = measurables[5].measure(
							Constraints.fixed(padPlaceable.width, padPlaceable.height)
						)
						val chromePlaceable = measurables[6].measure(unconstrained)
						val placement = PlayLayout.place(
							constraints.maxWidth, constraints.maxHeight,
							pads = IntSize(padPlaceable.width, padPlaceable.height),
							top = IntSize(topPlaceable.width, topPlaceable.height),
							right = IntSize(rightPlaceable.width, rightPlaceable.height),
							bottom = IntSize(bottomPlaceable.width, bottomPlaceable.height),
							left = IntSize(leftPlaceable.width, leftPlaceable.height),
						)
						val (padX, padY) = placement.pads
						val leftPos = placement.left
						val rightPos = placement.right
						val topPos = placement.top
						val bottomPos = placement.bottom
						// Chrome column on the right, inside the right inset, vertically centered on pads
						val chromePos = IntOffset(
							constraints.maxWidth - rightInsetPx - chromeStripPx + (chromeStripPx - chromePlaceable.width) / 2,
							(padY + (padPlaceable.height - chromePlaceable.height) / 2).coerceAtLeast(0),
						)
						val logoLedBounds = if (logoLedBitmap != null) PlayLayout.logoLedBounds(
							constraints.maxWidth, constraints.maxHeight, placement,
							IntSize(padPlaceable.width, padPlaceable.height),
							IntSize(topPlaceable.width, topPlaceable.height),
							IntSize(rightPlaceable.width, rightPlaceable.height),
							IntRect(chromePos, IntSize(chromePlaceable.width, chromePlaceable.height)),
						) else IntRect.Zero
						// The logo keeps its place in the window's top-right corner, outside this padded
						// area, and gives up width where chains, the logo LED or the menu would cover it.
						val logoRight = constraints.maxWidth + paddingPx - LOGO_INSET.roundToPx()
						val logoTop = LOGO_INSET.roundToPx() - topInsetPx - paddingPx
						val logoPlaceable = logoBitmap?.let { bitmap ->
							val aspect = bitmap.width.toFloat() / bitmap.height
							val obstacles = (listOf(
								IntRect(IntOffset(padX, padY), IntSize(padPlaceable.width, padPlaceable.height)),
								IntRect(leftPos, IntSize(leftPlaceable.width, leftPlaceable.height)),
								IntRect(rightPos, IntSize(rightPlaceable.width, rightPlaceable.height)),
								IntRect(topPos, IntSize(topPlaceable.width, topPlaceable.height)),
								IntRect(bottomPos, IntSize(bottomPlaceable.width, bottomPlaceable.height)),
								IntRect(chromePos, IntSize(chromePlaceable.width, chromePlaceable.height)),
							) + if (logoLedBitmap != null) listOf(logoLedBounds) else emptyList()
							).filter { it.width > 0 && it.height > 0 }
							val width = PlayLayout.logoWidth(logoRight, logoTop, LOGO_WIDTH.roundToPx(), aspect, obstacles, LOGO_MARGIN.roundToPx())
							if (width < LOGO_MIN_WIDTH.roundToPx()) null
							else measurables[7].measure(Constraints.fixed(width, (width / aspect).toInt()))
						}
						val logoLedPlaceable = measurables[8].measure(Constraints.fixed(logoLedBounds.width, logoLedBounds.height))
						// The free space left of the pads and of any shown chain strip, clear of the
						// cutout. A strip whose chains are all hidden keeps its size but shows nothing, so it is free.
						val sideGap = PLAY_SIDE_GAP.roundToPx()
						val sideLeft = leftInsetPx + sideGap - paddingPx
						val chainSides = PlayLayout.chainSides(vm.scbProLightMode.isChecked(), vm.unipack.chain)
						val sideRight = listOfNotNull(
							IntRect(IntOffset(padX, padY), IntSize(padPlaceable.width, padPlaceable.height)),
							IntRect(leftPos, IntSize(leftPlaceable.width, leftPlaceable.height)).takeIf { chainSides.left },
							IntRect(topPos, IntSize(topPlaceable.width, topPlaceable.height)).takeIf { chainSides.top },
							IntRect(bottomPos, IntSize(bottomPlaceable.width, bottomPlaceable.height)).takeIf { chainSides.bottom },
						).filter { it.width > 0 && it.height > 0 }.minOfOrNull { it.left }?.minus(sideGap) ?: 0
						// The first phrase's progress stands in that space, or in the row above the pads where only that
						// one is wide enough (an upright tablet, a tall split screen).
						val phraseMin = PHRASE_PROGRESS_MIN.roundToPx()
						val besideWidth = (sideRight - sideLeft).coerceAtLeast(0)
						val phraseInRow = besideWidth < phraseMin && padY >= phraseMin
						if (phraseAbove != phraseInRow) phraseAbove = phraseInRow
						val phrasePlaceable = measurables[9].measure(
							Constraints(
								maxWidth = if (phraseInRow) (constraints.maxWidth - sideLeft - rightInsetPx - sideGap).coerceAtLeast(0) else besideWidth,
								maxHeight = constraints.maxHeight,
							)
						)
						val padBounds = IntRect(IntOffset(padX, padY), IntSize(padPlaceable.width, padPlaceable.height))
						// The top of the pads, or of the chain strip above them when it is shown.
						val above = listOfNotNull(
							padBounds,
							IntRect(topPos, IntSize(topPlaceable.width, topPlaceable.height)).takeIf { chainSides.top },
						).filter { it.width > 0 && it.height > 0 }.minOfOrNull { it.top } ?: 0
						// The indicator starts at the top of the same free space and never reaches the pads or chains.
						// Where that space is too narrow it takes the left end of the row above them, in its short
						// form and clear of the logo, the menu column and the cutout; where that row is too low for
						// it as well, it is not drawn. Its announcer is placed in every case.
						val indicatorWidth = sideRight - sideLeft
						val beside = indicatorWidth >= PLAY_INDICATOR_MIN_WIDTH.roundToPx()
						if (indicatorAbove == beside) indicatorAbove = !beside
						val indicatorPlaceable = if (beside) {
							if (!indicatorDrawn) indicatorDrawn = true
							measurables[10].measure(Constraints(maxWidth = indicatorWidth, maxHeight = constraints.maxHeight))
						} else {
							val rowHeight = above - sideGap
							val rowRight = listOfNotNull(
								logoPlaceable?.let { IntRect(IntOffset(logoRight - it.width, logoTop), IntSize(it.width, it.height)) },
								IntRect(chromePos, IntSize(chromePlaceable.width, chromePlaceable.height)),
								logoLedBounds,
							).filter { it.width > 0 && it.height > 0 && it.top < rowHeight && it.bottom > 0 && it.right > sideLeft }
								.minOfOrNull { it.left - sideGap }
								?: (constraints.maxWidth - (rightInsetPx - paddingPx).coerceAtLeast(0) - sideGap)
							val placeable = measurables[10].measure(
								Constraints(maxWidth = (rowRight - sideLeft).coerceAtLeast(0), maxHeight = constraints.maxHeight)
							)
							val fits = rowRight > sideLeft && placeable.height <= rowHeight
							if (indicatorDrawn != fits) indicatorDrawn = fits
							placeable
						}
						layout(constraints.maxWidth, constraints.maxHeight) {
							padPlaceable.place(padX, padY)
							overlayPlaceable.place(padX, padY)
							leftPlaceable.place(leftPos)
							rightPlaceable.place(rightPos)
							topPlaceable.place(topPos)
							bottomPlaceable.place(bottomPos)
							chromePlaceable.place(chromePos)
							logoPlaceable?.place(logoRight - logoPlaceable.width, logoTop)
							logoLedPlaceable.place(logoLedBounds.topLeft)
							if (phraseInRow) phrasePlaceable.place((constraints.maxWidth - phrasePlaceable.width) / 2, (padY - phrasePlaceable.height) / 2)
							else if (besideWidth >= phraseMin) phrasePlaceable.place(sideLeft, (constraints.maxHeight - phrasePlaceable.height) / 2)
							indicatorPlaceable.place(sideLeft, 0)
						}
					}
				}
				AnimatedVisibility(visible = vm.isOptionWindowVisible, enter = fadeIn(tween(200)), exit = fadeOut(tween(300))) {
					// While the scrim fades out of a closed window, a pad pressed under it plays.
					Box(
						modifier = Modifier
							.fillMaxSize()
							.background(PlayPalette.optionScrim)
							.focusProperties { canFocus = false }
							.then(if (vm.isOptionWindowVisible) Modifier.clickable { vm.toggleOptionWindow(false) } else Modifier)
					)
				}
				AnimatedVisibility(
					visible = vm.isOptionWindowVisible,
					enter = slideInHorizontally(tween(300)) { it },
					exit = slideOutHorizontally(tween(250)) { it },
					modifier = Modifier.align(Alignment.CenterEnd),
				) {
					val atRest = !transition.isRunning && vm.isOptionWindowVisible
					SideEffect { menuAtRest = atRest }
					DisposableEffect(Unit) {
						menuDrawn = true
						onDispose { menuDrawn = false }
					}
					OptionPanel()
				}
				// Over the menu too: the tour points at its entries.
				PlayGuide()
			}

			// Loading overlay while the pack itself is read. Once its pads and sounds are mapped the pads are
			// usable, and sound preparation shows in the play indicator instead.
			if (vm.unipackLoading) {
				Box(
					modifier = Modifier.fillMaxSize(),
					contentAlignment = Alignment.Center,
				) {
					LoadingContent()
				}
			}
			PlayAnnouncer()
		}
	}

	/**
	 * The guide over the play screen: the first phrase, or the first-pad tip for any other pack, then the
	 * tour. The scrim goes with the first press, so the pack's lights show; the next pad keeps its ring.
	 * A composable of its own, so a press redraws this and not the play screen.
	 */
	@Composable
	private fun PlayGuide() {
		val phrase = vm.firstPhrase
		val menuOpen = vm.isOptionWindowVisible
		if (phrase.stage == FirstPhrase.Stage.DONE) {
			var due by remember { mutableStateOf(false) }
			LaunchedEffect(Unit) {
				delay(PHRASE_DONE_DELAY_MS)
				due = true
			}
			if (due && !menuOpen && LocalWindowInfo.current.isWindowFocused) FirstPhraseDone(
				onPractice = vm::startTourAfterPhrase,
				onKeep = vm::skipTourAfterPhrase,
				onFindSongs = {
					vm.skipTourAfterPhrase()
					setResult(RESULT_FIND_SONGS)
					finish()
				},
			)
			return
		}
		if (!phrase.onScreen && !vm.firstPlayTip.visible) {
			TourGuide()
			return
		}
		val grid = padsTarget.bounds
		fun cell(pad: FirstPlayTip.Pad) = grid?.gridCell(pad.x, pad.y, vm.unipack.buttonX, vm.unipack.buttonY)
		val step = when {
			menuOpen || grid == null -> null
			phrase.playing -> GuideStep(
				targets = phrase.next.mapNotNull(::cell),
				text = stringResource(string.first_play_phrase_hint).takeIf { phrase.played == 0 },
				keepClear = grid,
			)
			vm.firstPlayTipOnScreen -> {
				val pad = vm.firstPlayTip.target?.let(::cell)
				GuideStep(
					targets = listOf(pad ?: grid),
					text = stringResource(if (pad != null) string.first_play_coach_title_ring else string.first_play_coach_title_any),
					keepClear = grid,
				)
			}
			else -> null
		}
		GuideOverlay(
			step = step,
			onClose = { if (phrase.onScreen) vm.closeFirstPhrase() else vm.firstPlayTip.close() },
			onShown = vm::firstPlayTipTextDrawn,
		)
	}

	/** The tour's bubble is on the screen, so Back closes it. */
	private var tourBubbleShown by mutableStateOf(false)

	/** The tour after the first play: step practice, then the menu's other entries and the chain buttons. */
	@Composable
	private fun TourGuide() {
		val tour = vm.tour
		val point = vm.tourPoint
		val inMenu = point == Point.CHOOSE_PRACTICE || point == Point.STOP_PRACTICE || point == Point.FEATURE && tour.step != FeatureStep.CHAINS
		val menuEntries = if (point == Point.FEATURE) menuTargets.of(tour.step) else listOf(menuTargets.stepPractice)
		val inSight = guideTargetsInSight(if (inMenu) point to tour.step else null, menuEntries, ready = menuAtRest)
		// What is under the closing menu is pointed at once the menu is gone.
		val uncovering = menuDrawn && !vm.isOptionWindowVisible
		val step = if (uncovering) null else when (point) {
			null -> null
			Point.OPEN_FOR_PRACTICE, Point.OPEN_TO_STOP, Point.OPEN_FOR_FEATURES -> menuButtonTarget.bounds?.let {
				GuideStep(
					targets = listOf(it),
					text = stringResource(
						when (point) {
							Point.OPEN_FOR_PRACTICE -> string.first_play_tour_open_practice
							Point.OPEN_TO_STOP -> string.first_play_tour_open_stop
							else -> string.first_play_tour_open_more
						}
					),
					round = true,
				)
			}
			Point.PRESS -> padsTarget.bounds?.let { grid ->
				GuideStep(
					targets = vm.firstPhrase.next.map { grid.gridCell(it.x, it.y, vm.unipack.buttonX, vm.unipack.buttonY) },
					text = stringResource(string.first_play_tour_press).takeIf { tour.played == 0 },
					keepClear = grid,
				)
			}
			Point.CHOOSE_PRACTICE, Point.STOP_PRACTICE -> menuTargets.stepPractice.bounds?.takeIf { inSight }?.let {
				GuideStep(
					targets = listOf(it),
					text = stringResource(
						if (point == Point.CHOOSE_PRACTICE) string.first_play_tour_practice else string.first_play_tour_stop,
						stringResource(string.stepPractice),
					),
					beside = menuTargets.modes.bounds ?: it,
				)
			}
			Point.FEATURE -> {
				val bounds = if (tour.step == FeatureStep.CHAINS) listOfNotNull(chainsTarget.bounds?.shownChains())
				else if (inSight) menuEntries.mapNotNull { it.bounds } else emptyList()
				if (bounds.isEmpty()) null else GuideStep(
					targets = bounds,
					text = when (tour.step) {
						FeatureStep.MODES -> stringResource(string.first_play_tour_modes, stringResource(string.autoPlay), stringResource(string.guidePlay))
						FeatureStep.LIGHTS -> stringResource(string.first_play_tour_lights)
						FeatureStep.HIDE_UI -> stringResource(string.first_play_tour_hide_ui)
						FeatureStep.TRACE -> stringResource(string.first_play_tour_trace)
						FeatureStep.RECORD -> stringResource(string.first_play_tour_record)
						else -> stringResource(string.first_play_tour_chains)
					},
					beside = if (tour.step == FeatureStep.MODES) menuTargets.modes.bounds else bounds.reduce { all, one -> all.union(one) },
					next = tour.position.let { (at, of) ->
						GuideNext("$at/$of", stringResource(if (tour.isLast) string.transfer_done else string.first_play_tour_next))
					},
				)
			}
		}
		val bubble = step?.text != null && step.targets.isNotEmpty()
		SideEffect { tourBubbleShown = bubble }
		DisposableEffect(Unit) { onDispose { tourBubbleShown = false } }
		GuideOverlay(step, onClose = tour::close, comingUp = point != null && (uncovering || inMenu && !inSight), onNext = vm::nextTourStep)
	}

	/** The part of the chain column right of the pads that shows buttons: a pack with fewer chains leaves the rest empty. */
	private fun IntRect.shownChains(): IntRect {
		val shown = if (vm.scbProLightMode.checked) PlayLayout.CHAINS_PER_SIDE else minOf(vm.unipack.chain, PlayLayout.CHAINS_PER_SIDE)
		return IntRect(left, top, right, top + height * shown / PlayLayout.CHAINS_PER_SIDE)
	}

	/**
	 * Keeps a gesture whose first finger lands on empty screen (a palm on the margin) with this
	 * window: when nothing takes the first finger, the window drops the rest of the gesture and
	 * later fingers on pads never arrive.
	 */
	private fun Modifier.acceptEveryTouch() = pointerInput(Unit) {
		awaitPointerEventScope { while (true) awaitPointerEvent() }
	}

	/**
	 * Pad input for both modes, per pointer, taken in Compose. The embedded pad views are handed
	 * the whole screen's touch event, and an Android view group ignores a finger that joins a
	 * gesture whose first finger landed outside it (a palm on the margin silenced every pad).
	 */
	private fun Modifier.padTouchInput() = pointerInput(Unit) {
		try {
			awaitPointerEventScope {
				while (true) {
					for (change in awaitPointerEvent().changes) {
						val id = change.id.value
						val (px, py) = change.position
						when {
							change.changedToUpIgnoreConsumed() -> padTouch.up(id)
							vm.isOptionWindowVisible -> Unit
							change.changedToDownIgnoreConsumed() -> padTouch.down(id, px, py, size.width, size.height)
							change.pressed -> padTouch.move(id, px, py, size.width, size.height)
						}
					}
				}
			}
		} finally {
			padTouch.cancel()
		}
	}

	/** Select once at the initial press, like the controller. Moves, lifts and cancels keep it. */
	private fun Modifier.chainTouchInput(container: () -> ViewGroup?) = pointerInput(Unit) {
		awaitPointerEventScope {
			while (true) {
				for (change in awaitPointerEvent().changes) {
					if (change.changedToDownIgnoreConsumed() && !change.isConsumed && !vm.isOptionWindowVisible) {
						container()?.chainAt(change.position)?.click()
					}
				}
			}
		}
	}

	private fun ViewGroup.chainAt(position: Offset): ChainView? = children.filterIsInstance<ChainView>().firstOrNull { chain ->
		chain.isVisible && position.x >= chain.left && position.x < chain.right && position.y >= chain.top && position.y < chain.bottom
	}

	@Composable
	private fun ChromeColumn() {
		val accentColor = theme?.checkbox?.let { Color(it) } ?: PlayPalette.accent
		val progressFraction = if (vm.autoPlayProgressMax > 0) vm.autoPlayProgress.toFloat() / vm.autoPlayProgressMax else 0f
		// The first phrase is step practice with nothing to steer: the lit pad is the only control.
		val showTransport = vm.autoPlayControlVisible && !vm.firstPhrase.playing

		Column(
			modifier = Modifier.testTag("play_controls").semantics { testTagsAsResourceId = true }
				.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
				.padding(vertical = 8.dp, horizontal = 4.dp),
			verticalArrangement = Arrangement.spacedBy(4.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			// Sounds that failed keep a "!" on the menu, where their list and the retry are. So does a lost
			// output while the indicator has no room to mark it; the menu tells it at its top in any case.
			val failed = vm.soundLoadReport?.failures?.size ?: 0
			val unread = vm.unipack.issueLineCount
			val outputLostState = stringResource(string.sound_output_unavailable_state)
			PressOverlayIconButton(
				onClick = { vm.toggleOptionWindow(true) },
				modifier = Modifier.guideTarget(menuButtonTarget).focusRing(CircleShape).size(36.dp),
			) {
				Box {
					Icon(
						imageVector = Icons.Default.Menu,
						contentDescription = if (failed > 0) pluralStringResource(R.plurals.cd_menu_sounds_failed, failed, failed)
						else if (unread > 0) stringResource(string.menu) + ", " + pluralStringResource(R.plurals.pack_issue_lines, unread, unread)
						else stringResource(string.menu),
						tint = Color.White.copy(alpha = 0.85f),
						modifier = Modifier
							.size(22.dp)
							.semantics { if (outputLostOnMenuButton) stateDescription = outputLostState },
					)
					if (failed > 0 || unread > 0 || outputLostOnMenuButton) {
						Text(
							"!",
							color = Red,
							fontSize = 12.sp,
							fontWeight = FontWeight.Bold,
							modifier = Modifier
								.align(Alignment.TopEnd)
								.offset(x = 6.dp, y = (-6).dp)
								// The button's own description says why the mark is there.
								.clearAndSetSemantics {},
						)
					}
				}
			}
			if (showTransport) {
				Spacer(
					modifier = Modifier
						.padding(vertical = 6.dp)
						.width(24.dp)
						.height(2.dp)
						.background(Color.White.copy(alpha = 0.25f), RoundedCornerShape(1.dp)),
				)
				PressOverlayIconButton(onClick = { vm.autoPlayPrev() }, modifier = Modifier.focusRing(CircleShape).size(32.dp)) {
					Icon(Icons.Default.SkipPrevious, stringResource(string.cd_autoplay_prev), tint = Color.White, modifier = Modifier.size(20.dp))
				}
				PressOverlayIconButton(
					onClick = { if (vm.autoPlayRunner?.playmode == true) vm.autoPlayPause() else vm.autoPlayResume() },
					modifier = Modifier.focusRing(CircleShape).size(40.dp),
				) {
					// Dimmed in auto play while the sounds it uses are still being prepared; pressing it then
					// only tells screen readers why. The practice modes never wait for sounds.
					val waiting = vm.autoPlayWaitingForSounds
					val outputLost = vm.playbackAudioUnavailable
					val sounds = vm.autoPlaySounds?.takeIf { vm.playMode == PlayMode.AutoPlay }
					Icon(
						imageVector = if (vm.isAutoPlayPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
						contentDescription = stringResource(
							when {
								vm.isAutoPlayPlaying -> string.cd_autoplay_pause
								outputLost -> string.cd_autoplay_play_output_lost
								waiting -> string.cd_autoplay_play_waiting
								sounds != null && sounds.files > 0 && sounds.loaded == 0 -> string.cd_autoplay_play_without_sound
								sounds != null && !sounds.complete -> string.cd_autoplay_play_without_some
								else -> string.cd_autoplay_play
							}
						),
						tint = Color.White.copy(alpha = if (waiting || outputLost) 0.4f else 1f),
						modifier = Modifier.size(26.dp),
					)
				}
				PressOverlayIconButton(onClick = { vm.autoPlayNext() }, modifier = Modifier.focusRing(CircleShape).size(32.dp)) {
					Icon(Icons.Default.SkipNext, stringResource(string.cd_autoplay_next), tint = Color.White, modifier = Modifier.size(20.dp))
				}
				Box(
					modifier = Modifier
						.padding(top = 4.dp)
						.width(3.dp)
						.height(72.dp)
						.background(Color.White.copy(alpha = 0.15f), RoundedCornerShape(2.dp)),
				) {
					Box(
						modifier = Modifier
							.fillMaxWidth()
							.height(72.dp * progressFraction.coerceIn(0f, 1f))
							.background(accentColor, RoundedCornerShape(2.dp)),
					)
				}
			}
		}
	}

	@OptIn(ExperimentalComposeUiApi::class)
	@Composable
	private fun OptionPanel() {
		// Theme colours (colors.json option_window / option_window_checkbox), as iOS and web apply them.
		val panelBg = theme?.optionWindow?.let { Color(it).copy(alpha = 0.94f) } ?: PlayPalette.panelBackground
		val accentColor = theme?.optionWindowCheckbox?.let { Color(it) } ?: PlayPalette.accent
		// Fills and switch parts keep the plain content tint; text is adjusted for contrast, and on mid greys the card fills are thinned.
		val tint = PlayPalette.panelContentOn(panelBg)
		val panelText = remember(panelBg) { PlayPalette.optionPanelText(panelBg) }
		val cardFill = remember(panelBg) { PlayPalette.optionPanelFill(panelBg, PlayPalette.INFO_CARD_FILL_ALPHA) }
		val cardText = cardFill.text
		val playModeFill = remember(panelBg) { PlayPalette.optionPanelFill(panelBg, PlayPalette.PLAY_MODE_FILL_ALPHA) }
		val textColor = panelText.primary
		val backdrops = remember(panelBg) { PlayPalette.optionPanelBackdrops(panelBg) }
		// A skin may set only option_window, leaving the default accent or the Quit red lost on its panel.
		val autoMappingColors = remember(backdrops, accentColor) {
			AutoMappingColors(
				label = PlayPalette.readableOn(accentColor, backdrops, PlayPalette.MIN_TEXT_CONTRAST),
				arrow = PlayPalette.readableOn(accentColor.copy(alpha = 0.7f), backdrops, PlayPalette.MIN_GRAPHIC_CONTRAST),
				progress = PlayPalette.readableOn(accentColor, backdrops, PlayPalette.MIN_GRAPHIC_CONTRAST),
			)
		}
		val quitTint = remember(backdrops) {
			PlayPalette.readableOn(PlayPalette.danger, backdrops, PlayPalette.MIN_GRAPHIC_CONTRAST)
		}
		val sectionColor = panelText.secondary
		val problemGroupColor = remember(backdrops) {
			PlayPalette.readableOn(PlayPalette.problemGroupOnLight, backdrops, PlayPalette.MIN_TEXT_CONTRAST)
		}
		var infoExpanded by remember { mutableStateOf(false) }
		// Keep the notice out of the panel until its closing animation has finished.
		DisposableEffect(Unit) {
			onDispose { playNotices.setMenuWidth(0) }
		}
		val report = vm.soundLoadReport?.takeIf { it.failures.isNotEmpty() }
		// The failure list scrolls by itself, lazily, as a pack may list very many files. The menu keeps
		// its own position while one of its pages is open, so going back returns to where it was.
		val subPage = vm.menuPage == MenuPage.PACK_ISSUES || (report != null && vm.menuPage != MenuPage.MAIN)
		val mainScroll = rememberScrollState()
		// A notice with no room beside the menu lies over its bottom. While it shows, the rows get that much more room
		// below them and move up by it, so the row just pressed, and every row after scrolling, stays above the notice.
		// They move back by as much as they moved when it goes, so notice after notice leaves the menu where it was.
		var viewport by remember { mutableStateOf(IntRect.Zero) }
		val notice = noticeInWindow?.bounds
		val underNotice = if (notice == null || notice.right <= viewport.left || notice.left >= viewport.right) 0
		else (viewport.bottom - notice.top).coerceAtLeast(0)
		val clearOfNotice by rememberUpdatedState(if (subPage) 0 else underNotice)
		var roomUnderRows by remember { mutableIntStateOf(0) }
		var roomLaidOut by remember { mutableIntStateOf(0) }
		LaunchedEffect(mainScroll) {
			var lifted = 0f
			// Where the controls started for this lift: rows that came or went above them since move the rows that much more.
			var controlsTopAtLift: Int? = null
			var liftedFor: View? = null
			suspend fun liftTo(target: Int) {
				val change = target - lifted
				if (change == 0f) return
				try {
					// One step, at once: it holds off a drag only for that step.
					mainScroll.scroll(MutatePriority.PreventUserInput) { lifted += scrollBy(change) }
				} catch (cancelled: CancellationException) {
					currentCoroutineContext().ensureActive()
				}
			}
			snapshotFlow { Triple(clearOfNotice, controlsTop, noticeInWindow) }.collect { (clear, top, position) ->
				if (clear == 0 || position == null) {
					// Moving back comes before the room goes, which would otherwise clamp the menu scrolled to its end.
					liftTo(0)
					lifted = 0f
					controlsTopAtLift = null
					liftedFor = null
					roomUnderRows = 0
					return@collect
				}
				// Consecutive notices can have identical bounds without an empty frame between them.
				if (liftedFor !== position.view) {
					liftedFor = position.view
					controlsTopAtLift = null
				}
				val from = controlsTopAtLift ?: (position.controlsTopAtChange ?: top).also { controlsTopAtLift = it }
				// Rows disappearing above the controls must not reduce the space needed to clear the notice itself.
				val target = clear + (top - from).coerceAtLeast(0)
				if (clear > roomUnderRows) {
					roomUnderRows = clear
					// The added room reaches the scroll range only once laid out.
					snapshotFlow { roomLaidOut }.first { it == clear }
					liftTo(target)
				} else {
					liftTo(target)
					roomUnderRows = clear
				}
			}
		}

		Column(
			modifier = Modifier
				.onSizeChanged { playNotices.setMenuWidth(it.width) }
				.fillMaxHeight()
				.background(panelBg)
				.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
				.width(280.dp)
				.onGloballyPositioned { viewport = it.boundsInWindow().roundToIntRect() }
				.then(if (subPage) Modifier else Modifier.resizeVerticalScroll(mainScroll))
				.testTag("play_options")
				.semantics { testTagsAsResourceId = true }
				.padding(vertical = 24.dp)
				.layout { measurable, constraints ->
					val room = roomUnderRows
					val rows = measurable.measure(constraints.offset(vertical = -room))
					roomLaidOut = room
					layout(rows.width, rows.height + room) { rows.place(0, 0) }
				},
		) {
			when {
				vm.menuPage == MenuPage.PACK_ISSUES -> PackIssuesPage(textColor, tint, problemGroupColor)
				report != null && vm.menuPage == MenuPage.SOUND_FAILURES ->
					SoundFailuresPage(report, textColor, problemGroupColor, tint)
				report != null && vm.menuPage == MenuPage.RETRY_CONFIRM ->
					RetryConfirmPage(textColor, tint, accentColor)
				else -> {
				// Header: title + single Quit icon (single source of truth)
				Row(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 24.dp, vertical = 8.dp),
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.SpaceBetween,
				) {
					Text(text = stringResource(string.menu), color = textColor, fontSize = 22.sp)
					Icon(
						painter = painterResource(R.drawable.ic_exit),
						contentDescription = stringResource(string.quit),
						tint = quitTint,
						modifier = Modifier.focusRing(CircleShape, outset = 6.dp).clickable { finish() }.size(24.dp),
					)
				}

				Spacer(modifier = Modifier.height(8.dp))
				OutputLostRow(textColor, accentColor)
				SoundFailuresRow(textColor, sectionColor)
				PackIssuesRow(textColor, sectionColor)

				// Collapsible Unipack info (reduces viewport usage so primary controls stay near top)
				Column(
					modifier = Modifier
						.fillMaxWidth()
						.padding(horizontal = 24.dp)
						.background(tint.copy(alpha = cardFill.alpha), shape = RoundedCornerShape(12.dp))
						.focusRing(RoundedCornerShape(12.dp))
						.clickable { infoExpanded = !infoExpanded }
						.padding(horizontal = 14.dp, vertical = 10.dp),
				) {
					Row(verticalAlignment = Alignment.CenterVertically) {
						Text(
							text = vm.unipack.title.ifEmpty { stringResource(string.play_info_untitled) },
							color = cardText.primary,
							fontSize = 14.sp,
							fontWeight = FontWeight.SemiBold,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
							modifier = Modifier.weight(1f),
						)
						Icon(
							imageVector = if (infoExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
							contentDescription = null,
							tint = cardText.primary.copy(alpha = 0.6f),
							modifier = Modifier.size(18.dp),
						)
					}
					if (infoExpanded) {
						Spacer(modifier = Modifier.height(6.dp))
						if (vm.unipack.producerName.isNotEmpty()) {
							Text(vm.unipack.producerName, color = cardText.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
						}
						Text(
							text = pluralStringResource(R.plurals.play_info_size_chains, vm.unipack.chain, vm.unipack.buttonX, vm.unipack.buttonY, vm.unipack.chain),
							color = cardText.secondary,
							fontSize = 12.sp,
						)
					}
				}

				Spacer(modifier = Modifier.height(8.dp))
				PlayingHelpRow(textColor, sectionColor, tint)
				Spacer(modifier = Modifier.height(8.dp))

				Spacer(Modifier.onPlaced { controlsTop = it.positionInParent().y.roundToInt() })

				// PLAY MODE — top of Performance (most frequently changed during a session)
				if (vm.scbAutoPlay.visible && !vm.scbAutoPlay.locked) {
					SectionTitle(string.play_section_play_mode, sectionColor)
					PlayModeSegmented(playModeFill.text.primary, tint.copy(alpha = playModeFill.alpha))
					// AutoMapping sits next to Play Mode: it is an AutoPlay-context tool (moved out of Tools section)
					if (vm.unipack.autoPlayExist) {
						AutoMappingRow(autoMappingColors, textColor, tint)
					}
					Spacer(modifier = Modifier.height(16.dp))
				}

				SectionTitle(string.play_section_performance, sectionColor)
				OptionSwitch(vm.scbFeedbackLight, string.feedbackLight, textColor, tint, accentColor, menuTargets.feedbackLight)
				OptionSwitch(vm.scbLed, string.led, textColor, tint, accentColor, menuTargets.led)
				// NOTE: AutoPlay transport controls intentionally removed here — the chrome column
				// is now the single surface for Prev/Play/Next and progress while playing.

				Spacer(modifier = Modifier.height(16.dp))

				SectionTitle(string.play_section_display, sectionColor)
				OptionSwitch(vm.scbHideUI, string.hideUI, textColor, tint, accentColor, menuTargets.hideUi)
				OptionSwitch(vm.scbWatermark, string.watermark, textColor, tint, accentColor)
				OptionSwitch(vm.scbProLightMode, string.proLightMode, textColor, tint, accentColor)

				Spacer(modifier = Modifier.height(16.dp))

				SectionTitle(string.play_section_tools, sectionColor)
				OptionSwitch(vm.scbTraceLog, string.traceLog, textColor, tint, accentColor, menuTargets.traceLog, hasLongClick = true)
				if (vm.scbTraceLog.visible) TraceOptions(textColor, tint, accentColor)
				OptionSwitch(vm.scbRecord, string.record, textColor, tint, accentColor, menuTargets.record)

				Spacer(modifier = Modifier.weight(1f))
				// Footer Quit removed — header icon is the single Quit entry point.
				}
			}
		}
	}

	/**
	 * A lost output, at the top of the menu: its state and the one thing that brings the sounds back,
	 * opening the pack again. Drawn like the failure row.
	 */
	@Composable
	private fun OutputLostRow(textColor: Color, accentColor: Color) {
		if (!vm.playbackAudioUnavailable) return
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = 48.dp)
				.testTag("menu_output_lost")
				.semantics { testTagsAsResourceId = true }
				.padding(start = 24.dp, end = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Text("!", color = Red, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics {})
			Text(stringResource(string.sound_output_unavailable_state), color = textColor, fontSize = 14.sp, modifier = Modifier.weight(1f))
			PressOverlayTextButton(
				onClick = ::reloadSounds,
				modifier = Modifier.focusRing().testTag("menu_output_reload"),
			) {
				Text(stringResource(string.sound_retry_load_again), color = accentColor)
			}
		}
	}

	/** Stops playback and opens the pack again, so its sounds are prepared anew. */
	private fun reloadSounds() {
		// A second tap before this screen closes would open the pack twice.
		if (isFinishing) return
		// Release synchronously before a fresh activity starts its engine. Re-read the original pack so
		// the retry repeats selection rather than recycling reservations.
		vm.prepareSoundRetry()
		// The main screen waits for a result, now from the new screen.
		startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT))
		finish()
	}

	/** The menu's first row while some sounds failed: it opens their list in the panel. */
	@Composable
	private fun SoundFailuresRow(textColor: Color, secondaryColor: Color) {
		val count = vm.soundLoadReport?.failures?.size ?: 0
		if (count == 0) return
		ProblemMenuRow(pluralStringResource(R.plurals.sound_prep_failed, count, count), textColor, secondaryColor, "menu_sound_failures") {
			vm.menuPage = MenuPage.SOUND_FAILURES
		}
	}

	@Composable
	private fun PackIssuesRow(textColor: Color, secondaryColor: Color) {
		val count = vm.unipack.issueLineCount
		if (count == 0) return
		ProblemMenuRow(pluralStringResource(R.plurals.pack_issue_lines, count, count), textColor, secondaryColor, "menu_pack_issues") {
			vm.menuPage = MenuPage.PACK_ISSUES
		}
	}

	@Composable
	private fun ProblemMenuRow(label: String, textColor: Color, secondaryColor: Color, tag: String, onClick: () -> Unit) {
		Row(
			Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick)
				.testTag(tag).semantics { testTagsAsResourceId = true }.padding(horizontal = 24.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Text("!", color = Red, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clearAndSetSemantics {})
			Text(label, color = textColor, fontSize = 14.sp, modifier = Modifier.weight(1f))
			Text("→", color = secondaryColor, fontSize = 13.sp, modifier = Modifier.clearAndSetSemantics {})
		}
	}

	@Composable
	private fun ColumnScope.PackIssuesPage(textColor: Color, tint: Color, sectionColor: Color) {
		val issues = vm.unipack.issues
		val count = vm.unipack.issueLineCount
		MenuSubPageHeader(pluralStringResource(R.plurals.pack_issue_lines, count, count), textColor, tint) {
			vm.menuPage = MenuPage.MAIN
		}
		LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("menu_pack_issue_list").semantics { testTagsAsResourceId = true },
			contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
			for ((group, lines) in issues.groupBy { it.file to it.reason }) {
				item {
					val reason = when (group.second) {
						PackIssue.Reason.FORMAT -> stringResource(string.pack_issue_format, group.first.displayName)
						PackIssue.Reason.MISSING_SOUND -> stringResource(string.pack_issue_missing_sound)
						PackIssue.Reason.MISSING_FILE -> stringResource(string.pack_issue_missing_file)
						PackIssue.Reason.MISSING_VALUE -> stringResource(string.pack_issue_missing_value)
					}
					Text(stringResource(string.pack_issue_group, reason, lines.size), color = sectionColor, fontSize = 12.sp,
						modifier = Modifier.semantics { heading() })
				}
				items(lines) { issue ->
					Column {
						if (issue.file == com.kimjisub.launchpad.unipack.PackFile.KEY_LED && issue.lineNumber != null)
							Text(issue.fileName, color = sectionColor, fontSize = 12.sp)
						val spokenLine = listOfNotNull(issue.lineNumber?.let { getString(string.pack_issue_line_number, it) },
							issue.line.ifEmpty { issue.fileName }).joinToString(", ")
						Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spokenLine }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
							Text(issue.lineNumber?.toString() ?: "—", color = sectionColor, fontSize = 12.sp,
								modifier = Modifier.widthIn(min = 32.dp).clearAndSetSemantics {})
							Text(issue.line.ifEmpty { issue.fileName }, color = textColor, fontSize = 14.sp, modifier = Modifier.weight(1f))
						}
					}
				}
			}
		}
		val file = issues.map { it.file }.distinct().singleOrNull()
		PressOverlayTextButton(onClick = { browse("https://unipad.io/docs/unipack" + (file?.guidePath?.let { "/$it" } ?: "")) },
			modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp).align(Alignment.CenterHorizontally).focusRing().testTag("pack_issue_guide")) {
			Text(stringResource(string.pack_issue_guide), color = textColor, textDecoration = TextDecoration.Underline)
			Spacer(Modifier.width(4.dp))
			Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = textColor, modifier = Modifier.size(14.dp))
		}
	}

	/**
	 * A sub-page header of the menu panel: back to the page before, and the page's title. The title takes
	 * the focus when the page opens, so a screen reader and the keyboard start on the new page.
	 */
	@Composable
	private fun MenuSubPageHeader(title: String, textColor: Color, tint: Color, onBack: () -> Unit) {
		val titleFocus = remember { FocusRequester() }
		val view = LocalView.current
		LaunchedEffect(Unit) {
			if (runCatching { titleFocus.requestFocus() }.getOrDefault(false)) view.moveScreenReaderFocusToFocused()
		}
		Row(
			modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			PressOverlayIconButton(onClick = onBack, modifier = Modifier.focusRing(CircleShape).testTag("menu_back")) {
				Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(string.menu_back), tint = tint)
			}
			Text(
				title,
				color = textColor,
				fontSize = 18.sp,
				modifier = Modifier
					.weight(1f)
					.focusRequester(titleFocus)
					.focusable()
					.testTag("menu_page_title")
					.semantics { heading(); testTagsAsResourceId = true },
			)
		}
	}

	@Composable
	private fun ColumnScope.SoundFailuresPage(
		report: SoundRunner.LoadReport,
		textColor: Color,
		secondaryColor: Color,
		tint: Color,
	) {
		val failed = report.failures.size
		val groups = remember(report) { report.failures.groupBy { it.reason } }
		MenuSubPageHeader(pluralStringResource(R.plurals.sound_prep_failed, failed, failed), textColor, tint) {
			vm.menuPage = MenuPage.MAIN
		}
		LazyColumn(
			modifier = Modifier
				.weight(1f)
				.fillMaxWidth()
				.testTag("menu_sound_failure_list")
				.semantics { testTagsAsResourceId = true },
			contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
			for ((reason, failures) in groups) {
				val reasonId = when (reason) {
					SoundRunner.FailureReason.LIMIT -> string.audio_load_reason_limit
					SoundRunner.FailureReason.UNREADABLE -> string.audio_load_reason_unreadable
					SoundRunner.FailureReason.DECODE -> string.audio_load_reason_decode
					SoundRunner.FailureReason.MEMORY -> string.audio_load_reason_memory
				}
				item {
					Text(stringResource(string.pack_issue_group, stringResource(reasonId), failures.size),
						color = secondaryColor, fontSize = 12.sp, modifier = Modifier.semantics { heading() })
				}
				items(failures) { failure -> Text(failure.originalName, color = textColor, fontSize = 14.sp) }
			}

		}
		PackProblemAction(string.audio_load_retry, false, { vm.menuPage = MenuPage.RETRY_CONFIRM }, "menu_sound_retry",
			modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
			backgroundColor = textColor, contentColor = PlayPalette.panelContentOn(textColor))
	}

	/** Loading the sounds again stops playback, so it is asked once more in the same panel. */
	@Composable
	private fun ColumnScope.RetryConfirmPage(textColor: Color, tint: Color, accentColor: Color) {
		MenuSubPageHeader(stringResource(string.audio_load_retry), textColor, tint) {
			vm.menuPage = MenuPage.SOUND_FAILURES
		}
		Row(
			modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
			horizontalArrangement = Arrangement.End,
		) {
			PressOverlayTextButton(
				onClick = { vm.menuPage = MenuPage.SOUND_FAILURES },
				modifier = Modifier.focusRing().testTag("menu_retry_cancel"),
			) {
				Text(stringResource(string.cancel), color = textColor)
			}
			PressOverlayTextButton(
				onClick = ::reloadSounds,
				modifier = Modifier.focusRing().testTag("menu_retry_confirm"),
			) {
				Text(stringResource(string.sound_retry_load_again), color = accentColor)
			}
		}
	}

	/** Opens the "No sound?" help in place of the menu. */
	@Composable
	private fun PlayingHelpRow(textColor: Color, secondaryColor: Color, tint: Color) {
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.heightIn(min = 48.dp)
				.focusRing()
				.clickable(role = Role.Button) {
					vm.toggleOptionWindow(false)
					vm.soundHelpVisible = true
				}
				.testTag("play_help")
				.padding(horizontal = 24.dp, vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = null, tint = tint.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
			Column(modifier = Modifier.weight(1f)) {
				Text(stringResource(string.first_play_menu_help), color = textColor, fontSize = 14.sp)
				Text(stringResource(string.first_play_menu_help_desc), color = secondaryColor, fontSize = 12.sp)
			}
			Text("→", color = secondaryColor, fontSize = 13.sp)
		}
	}

	@Composable
	private fun TraceOptions(textColor: Color, tint: Color, accentColor: Color) {
		var classic by remember { mutableStateOf(p.traceLogClassic) }
		Text(stringResource(string.trace_display_style), color = tint, fontSize = 13.sp,
			modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
		Column(Modifier.selectableGroup()) {
			listOf(true to string.trace_numbers, false to string.trace_lines).forEach { (numbers, label) ->
				Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing()
					.selectable(selected = classic == numbers, role = Role.RadioButton) {
						p.traceLogClassic = numbers
						classic = numbers
						uiCallback.updateTraceLogOverlay()
					}.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
					RadioButton(selected = classic == numbers, onClick = null,
						colors = RadioButtonDefaults.colors(selectedColor = accentColor, unselectedColor = tint))
					Text(stringResource(label), color = textColor, fontSize = 14.sp,
						modifier = Modifier.padding(start = 8.dp))
				}
			}
		}
		PressOverlayTextButton(onClick = { vm.scbTraceLog.onLongClick?.invoke() },
			modifier = Modifier.padding(horizontal = 12.dp)) {
			Text(stringResource(string.trace_clear_all), color = textColor)
		}
	}

	@Composable
	private fun PlayModeSegmented(textColor: Color, fillColor: Color) {
		val modes = listOf(
			Triple(PlayMode.AutoPlay, string.autoPlay, PlayPalette.modeAutoPlay),
			Triple(PlayMode.GuidePlay, string.guidePlay, PlayPalette.modeGuidePlay),
			Triple(PlayMode.StepPractice, string.stepPractice, PlayPalette.modeStepPractice),
		)
		// With the output lost no other mode can start: they are dimmed like ▶ and say why. The chosen mode
		// can still be turned off.
		val outputLost = vm.audioOutputLost
		val unavailable = stringResource(string.sound_output_unavailable_state)
		PlayModeSelector(
			options = modes.map { (mode, labelRes, color) ->
				val selected = vm.playMode == mode
				PlayModeOption(
					stringResource(labelRes), color, selected = selected,
					unavailableReason = unavailable.takeIf { outputLost && !selected },
					modifier = Modifier.guideTarget(menuTargets.mode(mode)),
				) {
					// Turned off for the tour, the menu stays: the tour goes on with its other entries.
					val tourGoesOn = mode == PlayMode.StepPractice && vm.tourPoint == Point.STOP_PRACTICE
					vm.switchPlayMode(mode)
					if (!tourGoesOn) vm.toggleOptionWindow(false)
				}
			},
			textColor = textColor,
			fillColor = fillColor,
			modifier = Modifier.padding(horizontal = 24.dp).guideTarget(menuTargets.modes),
		)
	}

	@Composable
	private fun AutoMappingRow(colors: AutoMappingColors, textColor: Color, tint: Color) {
		Spacer(modifier = Modifier.height(6.dp))
		if (vm.autoMappingActive) {
			Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
				Text(stringResource(string.autoMappingRunning), color = textColor, fontSize = 13.sp)
				Spacer(modifier = Modifier.height(4.dp))
				androidx.compose.material3.LinearProgressIndicator(
					progress = { if (vm.autoMappingMax > 0) vm.autoMappingProgress.toFloat() / vm.autoMappingMax else 0f },
					modifier = Modifier.fillMaxWidth(),
					color = colors.progress,
					trackColor = tint.copy(alpha = 0.1f),
				)
			}
		} else {
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.focusRing()
					.clickable { autoPlayChangeDialog = false }
					.padding(horizontal = 24.dp, vertical = 10.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(stringResource(string.autoMapping), color = colors.label, fontSize = 13.sp, modifier = Modifier.weight(1f))
				Text("→", color = colors.arrow, fontSize = 13.sp)
			}
		}
		Column(
			modifier = Modifier.fillMaxWidth()
				.clickable(enabled = !vm.autoMappingActive && vm.autoPlayBackupAvailable) { autoPlayChangeDialog = true }
				.padding(horizontal = 24.dp, vertical = 10.dp),
		) {
			Text(
				stringResource(string.autoPlayRestore), color = textColor, fontSize = 13.sp,
				modifier = Modifier.semantics {
					if (vm.autoMappingActive || !vm.autoPlayBackupAvailable) disabled()
				},
			)
			if (!vm.autoPlayBackupAvailable) {
				Text(stringResource(string.autoPlayNoBackup), color = textColor, fontSize = 11.sp)
			}
		}

	}

	@Composable
	private fun SectionTitle(@StringRes titleRes: Int, color: Color) {
		Text(
			text = stringResource(titleRes).uppercase(),
			color = color,
			fontSize = 11.sp,
			letterSpacing = 1.sp,
			modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
		)
	}

	@OptIn(ExperimentalFoundationApi::class)
	@Composable
	private fun OptionSwitch(state: CheckBoxState, textResId: Int, textColor: Color, tint: Color, accentColor: Color, target: GuideTarget? = null, hasLongClick: Boolean = false) {
		if (!state.visible) return
		val alpha = if (state.locked) LOCKED_ALPHA else 1f
		Row(
			modifier = Modifier.testTag("play_option_$textResId")
				.then(if (target != null) Modifier.guideTarget(target) else Modifier)
				.fillMaxWidth()
				.alpha(alpha)
				.focusRing()
				.then(
					if (!state.locked) {
						if (hasLongClick && state.onLongClick != null)
							Modifier.combinedClickable(onClick = { state.toggleChecked() }, onLongClick = state.onLongClick)
						else
							Modifier.clickable { state.toggleChecked() }
					} else Modifier
				)
				.padding(horizontal = 24.dp, vertical = 10.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = stringResource(textResId),
				color = textColor,
				fontSize = 14.sp,
				modifier = Modifier.weight(1f),
			)
			Switch(
				checked = state.checked,
				onCheckedChange = if (!state.locked) { { state.setChecked(it) } } else null,
				modifier = Modifier.focusProperties { canFocus = false },
				colors = SwitchDefaults.colors(
					checkedThumbColor = Color.White,
					checkedTrackColor = accentColor,
					uncheckedThumbColor = tint.copy(alpha = 0.7f),
					uncheckedTrackColor = tint.copy(alpha = 0.1f),
					uncheckedBorderColor = tint.copy(alpha = 0.2f),
				),
			)
		}
	}

	@Composable
	private fun DrawableView(drawable: Drawable?, modifier: Modifier = Modifier, scaleType: ImageView.ScaleType = ImageView.ScaleType.FIT_CENTER) {
		if (drawable == null) return
		AndroidView(factory = { ctx -> ImageView(ctx).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; this.scaleType = scaleType; setImageDrawable(drawable) } }, modifier = modifier)
	}

	// endregion

	// region Layout initialization

	/** Lays the pads out for [area] once the current frame is done, unless that area is already laid out. */
	private fun requestPlayLayout(area: PlayLayout.Area) {
		if (area.width <= 0 || area.height <= 0 || area == layoutArea) return
		layoutArea = area
		if (layoutPosted) return
		layoutPosted = true
		Handler(Looper.getMainLooper()).post {
			layoutPosted = false
			initLayout(layoutArea ?: return@post)
			vm.initPlayback()
		}
	}

	private fun initLayout(area: PlayLayout.Area) {
		try {
			log("[05] Set Button Layout (squareButton = ${vm.unipack.squareButton})")
			padTouch.cancel()
			vm.setupCheckBoxVisibility()

			val buttonSize = PlayLayout.buttonSize(
				area = area,
				rows = vm.unipack.buttonX,
				columns = vm.unipack.buttonY,
				square = vm.unipack.squareButton,
				sides = PlayLayout.chainSides(vm.scbProLightMode.isChecked(), vm.unipack.chain),
			)

			vm.setupCheckBoxListeners()
			padsContainer?.removeAllViews()
			chainsTopContainer?.removeAllViews()
			chainsRightContainer?.removeAllViews()
			chainsBottomContainer?.removeAllViews()
			chainsLeftContainer?.removeAllViews()
			classicTraceShown = false
			setupPads(buttonSize.x, buttonSize.y)
			setupChains(buttonSize.chain)
			padTouch.setGrid(vm.unipack.buttonX, vm.unipack.buttonY)
			padTouch.slide = p.slideMode
			theme?.traceLog?.let { traceLogOverlayView?.setTraceColor(it) }
			// A recreated activity keeps the retained trace log and redraws LEDs lit before it was rebuilt.
			if (vm.isTraceLogSequenceInitialized) uiCallback.updateTraceLogOverlay() else vm.traceLogInit()
			redrawAllLedUI()
			vm.proLightMode(vm.scbProLightMode.isChecked())
			// Restore the logo from the same channel state after changing LED visibility.
			setLedUIChain(DriverRef.LOGO_FUNCTION_KEY)
			setLedLaunchpadChain(DriverRef.LOGO_FUNCTION_KEY)
			vm.uiLoaded = true
			vm.refreshWatermark()
			updateVolumeUI()
			// initLayout runs from a posted runnable; if onPause already removed the controller,
			// re-registering here would leave a paused activity receiving MIDI. onResume re-adds it.
			if (inputHold.receiving) controller = midiController
		} catch (e: RuntimeException) {
			Log.err("initLayout failed", e)
		}
	}

	/** Classic trace log: prints the 1-based tap order on each pad (Settings > Play). */
	private fun renderClassicTraceLog(chain: Int, seq: List<Pair<Int, Int>>) {
		if (!::padViews.isInitialized) return
		val appendOnly = classicTraceShown && chain == classicTraceChain && seq.size == classicTraceCount + 1
		if (appendOnly) {
			val (x, y) = seq.last()
			padViews.getOrNull(x)?.getOrNull(y)?.appendTraceLog("${seq.size} ")
		} else {
			val texts = TraceLogText.perPad(seq, vm.unipack.buttonX, vm.unipack.buttonY)
			for (x in texts.indices) for (y in texts[x].indices) padViews.getOrNull(x)?.getOrNull(y)?.setTraceLogText(texts[x][y])
		}
		classicTraceShown = true
		classicTraceChain = chain
		classicTraceCount = seq.size
	}

	private fun clearClassicTraceLog() {
		if (!classicTraceShown) return
		if (::padViews.isInitialized) for (row in padViews) for (pad in row) pad?.setTraceLogText("")
		classicTraceShown = false
		classicTraceChain = -1
		classicTraceCount = 0
	}

	private fun setupPads(buttonSizeX: Int, buttonSizeY: Int) {
		for (x in 0 until vm.unipack.buttonX) {
			val row = LinearLayout(this)
			row.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1F)
			for (y in 0 until vm.unipack.buttonY) {
				val view = PadView(this)
				view.layoutParams = LayoutParams(buttonSizeX, buttonSizeY)
				view.setBackgroundImageDrawable(theme?.btn)
				theme?.applyTraceLogTextStyle(view)
				padViews[x][y] = view
				row.addView(view)
			}
			padsContainer?.addView(row)
		}
		if (vm.unipack.buttonX < 16 && vm.unipack.buttonY < 16) {
			for (i in 0 until vm.unipack.buttonX)
				for (j in 0 until vm.unipack.buttonY)
					padViews[i][j]?.setPhantomImageDrawable(theme?.phantom)
			if (vm.unipack.buttonX % 2 == 0 && vm.unipack.buttonY % 2 == 0 && vm.unipack.squareButton && theme?.phantomVariant != null) {
				val x = vm.unipack.buttonX / 2 - 1
				val y = vm.unipack.buttonY / 2 - 1
				padViews[x][y]?.setPhantomImageDrawable(theme?.phantomVariant)
				padViews[x + 1][y]?.setPhantomImageDrawable(theme?.phantomVariant)
				padViews[x + 1][y]?.setPhantomRotation(270f)
				padViews[x][y + 1]?.setPhantomImageDrawable(theme?.phantomVariant)
				padViews[x][y + 1]?.setPhantomRotation(90f)
				padViews[x + 1][y + 1]?.setPhantomImageDrawable(theme?.phantomVariant)
				padViews[x + 1][y + 1]?.setPhantomRotation(180f)
			}
		}
	}

	private fun setChainsFocusable(focusable: Boolean) {
		val mode = if (focusable) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
		listOf(chainsTopContainer, chainsRightContainer, chainsBottomContainer, chainsLeftContainer)
			.forEach { it?.descendantFocusability = mode }
	}

	private fun setupChains(chainSize: Int) {
		for (i in 0 until CIRCLE_ARRAY_SIZE) {
			val c = i - CHAIN_INDEX_OFFSET
			val view = ChainView(this)
			view.layoutParams = RelativeLayout.LayoutParams(chainSize, chainSize)
			if (theme?.isChainLed == true) { view.setBackgroundImageDrawable(theme?.btn); view.setPhantomImageDrawable(theme?.chainled) }
			else { view.setPhantomImageDrawable(theme?.chain); view.setLedVisibility(View.GONE) }
			chainViews[i] = view
			if (c >= 0) describeChain(view, c)
			when (i / PlayLayout.CHAINS_PER_SIDE) {
				0 -> chainsTopContainer?.addView(view)
				1 -> { view.setOnClickListener { vm.selectChain(c) }; chainsRightContainer?.addView(view) }
				2 -> { view.setOnClickListener { vm.selectChain(c) }; chainsBottomContainer?.addView(view, 0) }
				3 -> { view.setOnClickListener { vm.selectChain(c) }; chainsLeftContainer?.addView(view, 0) }
			}
		}
	}

	/**
	 * Gives a chain button its screen-reader text: its number, how much of its sounds is ready and
	 * whether it is the selected chain. The text is built only when a screen reader asks for it, so a
	 * new percentage is never announced by itself.
	 */
	private fun describeChain(view: View, c: Int) {
		ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
			override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
				super.onInitializeAccessibilityNodeInfo(host, info)
				val percent = vm.chainSoundPercent(c)
				info.contentDescription = if (percent != null) getString(string.cd_chain_sounds, c + 1, percent)
				else getString(string.cd_chain, c + 1)
				info.isSelected = vm.chain.value == c
				info.className = android.widget.Button::class.java.name
			}
		})
	}

	// endregion

	// region LED rendering

	private fun setLedUI(x: Int, y: Int) {
		if (!::padViews.isInitialized) return
		val pad = padViews.getOrNull(x)?.getOrNull(y) ?: return
		val item = vm.channelManager.get(x, y)
		if (item != null) {
			when (item.channel) {
				Channel.GUIDE -> pad.setLedBackgroundColor(item.color)
				// A theme without btn_ used to show no press feedback at all; iOS/web fall back to the colour.
				Channel.PRESSED -> theme?.btnPressed?.let { pad.setLedBackground(it) } ?: pad.setLedBackgroundColor(item.color)
				Channel.LED -> pad.setLedBackgroundColor(item.color)
				else -> {}
			}
		} else pad.setLedBackgroundColor(0)
	}

	private fun redrawAllLedUI() {
		for (x in 0 until vm.unipack.buttonX)
			for (y in 0 until vm.unipack.buttonY)
				setLedUI(x, y)
		for (c in 0 until CIRCLE_ARRAY_SIZE)
			setLedUIChain(c)
		setLedUIChain(DriverRef.LOGO_FUNCTION_KEY)
	}

	private fun setLedLaunchpad(x: Int, y: Int) {
		if (!launchpadOutputEnabled) return
		val item = vm.channelManager.get(x, y)
		if (item != null) driver.sendPadLed(x, y, item.code) else driver.sendPadLed(x, y, 0)
	}

	private fun setLedUIChain(y: Int) {
		if (y == DriverRef.LOGO_FUNCTION_KEY) {
			logoLedColor = vm.channelManager.get(-1, y)?.color ?: 0
			return
		}
		// The volume observer can fire before start() allocates chainViews (Crashlytics 89bc2683).
		if (!::chainViews.isInitialized || y !in chainViews.indices) return
		val item = vm.channelManager.get(-1, y)
		val circle = chainViews[y] ?: return
		if (theme?.isChainLed == true) {
			if (item != null) {
				when (item.channel) {
					Channel.GUIDE -> circle.setLedBackgroundColor(item.color)
					Channel.CHAIN -> circle.setLedBackgroundColor(item.color)
					Channel.LED -> circle.setLedBackgroundColor(item.color)
					else -> {}
				}
			} else circle.setLedBackgroundColor(0)
		} else {
			if (item != null) {
				when (item.channel) {
					Channel.GUIDE -> circle.setBackgroundImageDrawable(theme?.chainGuide)
					Channel.CHAIN -> circle.setBackgroundImageDrawable(theme?.chainSelected)
					Channel.LED -> circle.setBackgroundImageDrawable(theme?.chain)
					else -> {}
				}
			} else circle.setBackgroundImageDrawable(theme?.chain)
		}
	}

	private fun setLedLaunchpadChain(c: Int) {
		if (!launchpadOutputEnabled) return
		val item = vm.channelManager.get(-1, c)
		if (item != null) driver.sendFunctionKeyLed(c, item.code) else driver.sendFunctionKeyLed(c, 0)
	}

	private fun redrawAllLaunchpadLeds() {
		driver.sendClearLed()
		for (x in 0 until vm.unipack.buttonX)
			for (y in 0 until vm.unipack.buttonY)
				setLedLaunchpad(x, y)
		for (c in 0 until CIRCLE_ARRAY_SIZE)
			setLedLaunchpadChain(c)
		setLedLaunchpadChain(DriverRef.LOGO_FUNCTION_KEY)
	}

	// endregion

	// region MIDI controller

	private var midiController: MidiController? = object : MidiController() {
		override fun onAttach() {
			// A USB device connecting to a screen paused beside another app follows the USB rules.
			inputHold.reevaluate()
			if (!inputHold.receiving) return
			redrawAllLaunchpadLeds(); vm.chainBtnsRefresh(); vm.refreshWatermark()
		}
		override fun onDetach() {
			vm.releaseControllerPads()
			inputHold.reevaluate()
		}
		override fun onPadTouch(x: Int, y: Int, upDown: Boolean, velocity: Int) {
			backgroundPlay.input()
			vm.controllerPadTouch(x, y, upDown)
		}
		override fun onFunctionKeyTouch(f: Int, upDown: Boolean) {
			backgroundPlay.input()
			if (upDown) {
				if (!vm.isOptionWindowVisible) {
					when (f) {
						0 -> vm.scbFeedbackLight.toggleChecked()
						1 -> vm.scbLed.toggleChecked()
						2 -> vm.cyclePlayMode()
						3 -> vm.toggleOptionWindow()
						4, 5, 6, 7 -> vm.scbWatermark.toggleChecked()
					}
				} else {
					if (f in 0 until TOP_BAR_COUNT) when (f) {
						0 -> vm.scbFeedbackLight.toggleChecked()
						1 -> vm.scbLed.toggleChecked()
						2 -> vm.cyclePlayMode()
						3 -> vm.toggleOptionWindow()
						4 -> vm.scbHideUI.toggleChecked()
						5 -> vm.scbWatermark.toggleChecked()
						6 -> vm.scbProLightMode.toggleChecked()
						7 -> finish()
					} else if (f in CHAIN_INDEX_OFFSET until CHAIN_INDEX_OFFSET + TOP_BAR_COUNT) {
						setVolume(CHAIN_INDEX_OFFSET + VOLUME_LEVELS - f)
					}
				}
			}
		}
		override fun onChainTouch(c: Int, upDown: Boolean) {
			backgroundPlay.input()
			if (!vm.isOptionWindowVisible && upDown) vm.selectChain(c)
		}
		override fun onUnknownEvent(cmd: Int, sig: Int, note: Int, velocity: Int) {
			if (cmd == 7 && sig == 46 && note == 0 && velocity == -9) { vm.chainBtnsRefresh(); vm.refreshWatermark() }
		}
	}

	// endregion

	// region Volume

	private fun setVolume(level: Int) {
		val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
		audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVolume * level / VOLUME_LEVELS).toInt(), 0)
	}

	private fun updateVolumeUI() {
		if (!::vm.isInitialized || !vm.isChannelManagerInitialized) return
		val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
		val volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
		var level = (volume / maxVolume * VOLUME_LEVELS).roundToInt() + 1
		if (level == 1) level = 0
		val range = VOLUME_LEVELS downTo TOP_BAR_COUNT - level
		for (c in 0 until TOP_BAR_COUNT) {
			val y = CHAIN_INDEX_OFFSET + c
			if (c in range) vm.channelManager.add(-1, y, Channel.UI, ChannelManager.NO_COLOR, LED_BLUE) else vm.channelManager.remove(-1, y, Channel.UI)
			uiCallback.setLedChain(y)
		}
	}

	// endregion

	// region Lifecycle

	private fun reportScreenLayout(
		configuration: Configuration = resources.configuration,
		multiWindow: Boolean = isInMultiWindowMode,
	) = vm.screenLayoutChanged(ScreenLayout.of(configuration.screenWidthDp, configuration.screenHeightDp, multiWindow))

	override fun onResume() {
		super.onResume()
		contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
		// Reconnect output permission without starting the interrupted song.
		if (!audioFocus.request()) vm.interruptPlayback()
		inputHold.onResume()
		// The setting may have changed in SettingsActivity while this activity sat in the back stack.
		padTouch.slide = p.slideMode
	}

	override fun onWindowFocusChanged(hasFocus: Boolean) {
		super.onWindowFocusChanged(hasFocus)
		if (::vm.isInitialized) {
			inputHold.onFocusChanged(hasFocus)
			// A covering window can swallow the finger's release, even if focus returns quickly.
			if (!hasFocus) padTouch.cancel()
			else if (!audioFocus.request()) vm.interruptPlayback()
		}
	}

	// A window opened over the screen pauses it while it stays visible, and a finger resting on a pad
	// gets no cancel from the system, so its pad (and its loop) is let go here rather than at the lift.
	// Controller input is let go too, unless a virtual MIDI app beside this screen is being played.
	override fun onPause() {
		super.onPause()
		inputHold.onPause(finishing = isFinishing)
		contentResolver.unregisterContentObserver(volumeObserver)
		padTouch.cancel()
	}

	override fun onStart() {
		super.onStart()
		// Visible first, so the stream kept open while playing out of sight is not closed in between.
		vm.screenVisible = true
		inputHold.onStart()
		audioOutputReceiver.start(this)
	}

	// Hidden screens also stop the audio stream. Returning reconnects it, but keeps the song suspended.
	// Played out of sight by a virtual MIDI app, they keep it open until that ends.
	override fun onStop() {
		super.onStop()
		inputHold.onStop()
		vm.screenVisible = false
		if (!inputHold.playingHidden) closeOutput()
	}

	private fun closeOutput() {
		audioOutputReceiver.stop(this)
		audioFocus.abandon()
		vm.audioFocusPolicy.onFocusChange(AudioManager.AUDIOFOCUS_LOSS)
		vm.ledInit()
	}

	override fun onDestroy() {
		if (playNoticesDelegate.isInitialized()) playNotices.close()
		super.onDestroy()
		inputHold.endHidden()
		backgroundPlay.end()
		windowFocusInterruption.cancelPending()
		vm.requestAudioFocus = null
		vm.uiCallback = null
		vm.enable = false
		midiController?.let { removeController(it) }
		audioFocus.abandon()
	}

	// endregion
}

/** Between what stands left of the pads and the screen edge, and between it and the pads. */
private val PLAY_SIDE_GAP = 16.dp
// The first phrase's progress is as wide as its 48 dp close button beside the pads, and as high above them.
private val PHRASE_PROGRESS_MIN = 48.dp
// How long the light of the phrase's last press plays before the card dims the pads.
private const val PHRASE_DONE_DELAY_MS = 800L
// Narrower than this, there is no room for the indicator beside the pads: its red mark is a 48 dp target.
private val PLAY_INDICATOR_MIN_WIDTH = 48.dp
// How long the screen reader's "all sounds are ready" stays reachable after it was announced.
private const val PLAY_INDICATOR_READY_SPOKEN_MS = 5_000L
// Right-hand column for Menu, the AutoPlay transport and its vertical progress.
private val CHROME_STRIP = 56.dp
private val LOGO_WIDTH = 90.dp
private val LOGO_INSET = 16.dp
private val LOGO_MARGIN = 4.dp
private val LOGO_MIN_WIDTH = 24.dp

/** The menu entries the tour points at. Each is marked where it is built, so the tour follows it wherever the menu puts it. */
private class PlayMenuTargets {
	/** The mode names together, which a sentence about one of them must not cover. */
	val modes = GuideTarget()
	val autoPlay = GuideTarget()
	val guidePlay = GuideTarget()
	val stepPractice = GuideTarget()
	val feedbackLight = GuideTarget()
	val led = GuideTarget()
	val hideUi = GuideTarget()
	val traceLog = GuideTarget()
	val record = GuideTarget()

	fun mode(mode: PlayMode) = when (mode) {
		PlayMode.AutoPlay -> autoPlay
		PlayMode.GuidePlay -> guidePlay
		else -> stepPractice
	}

	fun of(step: FeatureStep?): List<GuideTarget> = when (step) {
		FeatureStep.PRACTICE -> listOf(stepPractice)
		FeatureStep.MODES -> listOf(autoPlay, guidePlay)
		FeatureStep.LIGHTS -> listOf(feedbackLight, led)
		FeatureStep.HIDE_UI -> listOf(hideUi)
		FeatureStep.TRACE -> listOf(traceLog)
		FeatureStep.RECORD -> listOf(record)
		else -> emptyList()
	}
}

/** Auto Mapping row colours, each kept readable on the option panel. */
private data class AutoMappingColors(val label: Color, val arrow: Color, val progress: Color)
