package com.kimjisub.launchpad.viewmodel

import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kimjisub.launchpad.R.string
import com.kimjisub.launchpad.analytics.InputSource
import com.kimjisub.launchpad.analytics.PlayTrigger
import com.kimjisub.launchpad.analytics.ScreenLayout
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.analytics.UsageErrorType
import com.kimjisub.launchpad.audio.AudioFocusPolicy
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.diagnostics.PlayCrashKeys
import com.kimjisub.launchpad.manager.ChannelManager
import com.kimjisub.launchpad.manager.AppVisibility
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.manager.ChannelManager.Channel
import com.kimjisub.launchpad.tool.FirebaseCrashContext
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.Log.log
import com.kimjisub.launchpad.tool.PlayLayout
import com.kimjisub.launchpad.tool.UniPackAutoMapper
import com.kimjisub.launchpad.tool.AutoPlayFileReplacer
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.challenge.FoundSection
import com.kimjisub.launchpad.unipack.challenge.ListedSections
import com.kimjisub.launchpad.unipack.challenge.SectionCatalog
import com.kimjisub.launchpad.unipack.challenge.SectionFingerprint
import com.kimjisub.launchpad.unipack.challenge.SectionTarget
import com.kimjisub.launchpad.unipack.runner.AudioEngineOwnership
import com.kimjisub.launchpad.unipack.runner.AutoPlayRunner
import com.kimjisub.launchpad.unipack.runner.ChainObserver
import com.kimjisub.launchpad.unipack.runner.LedChangeQueue
import com.kimjisub.launchpad.unipack.runner.LedRunner
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import com.kimjisub.launchpad.unipack.struct.AutoPlay
import com.kimjisub.launchpad.unipack.struct.LedAnimation
import com.kimjisub.launchpad.unipack.struct.Sound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

enum class PlayMode {
	None,
	AutoPlay,
	GuidePlay,
	StepPractice,
}

class PlayActivityViewModel(
	private val unipackRepo: UnipackRepository,
	usage: UsageAnalytics,
	private val soundEngine: SoundRunner.Engine = SoundRunner.OboeEngine,
	private val autoMapper: (UniPackFolder) -> UniPackAutoMapper = ::UniPackAutoMapper,
	private val autoPlayFiles: AutoPlayFileReplacer = AutoPlayFileReplacer(),
	private val crashKeys: PlayCrashKeys = PlayCrashKeys(FirebaseCrashContext),
	private val appVisible: StateFlow<Boolean> = AppVisibility.process.visible,
	firstPlayGuide: FirstPlayGuide? = null,
	private val sections: SectionCatalog = SectionCatalog(ListedSections.all),
) : ViewModel() {

	/** What screen readers are told about auto play and its sounds; nothing of it is drawn. */
	enum class AutoPlaySoundNotice {
		LOADING,
		READY,
		/** The files auto play uses are all prepared, but not every other file of the pack. */
		NEEDED_READY,
		READY_WITHOUT_SOME,
		READY_WITHOUT_SOUND,
		PLAYING_WITHOUT_SOME,
		PLAYING_WITHOUT_SOUND,
	}

	companion object {
		const val SOUND_PENDING_PRESS_NOTICE_MS = 3_000L

		/** The sound progress on screen changes at most this often while the pack's files are prepared. */
		const val SOUND_PROGRESS_INTERVAL_MS = 100L

		// Launchpad LED velocity color codes
		const val LED_RED_DIM = 1
		const val LED_RED = 3
		const val LED_RED_BRIGHT = 5
		const val LED_WARM = 11
		const val LED_ORANGE = 17
		const val LED_YELLOW = 19
		const val LED_BLUE = 40
		const val LED_LAVENDER = 43
		const val LED_CYAN = 52
		const val LED_LIGHT_BLUE = 55
		const val LED_GREEN = 61

		// Circle/chain layout constants
		const val CIRCLE_ARRAY_SIZE = 32
		const val CHAIN_INDEX_OFFSET = 8
		const val TOP_BAR_COUNT = 8
		const val MAX_CHAIN_BUTTONS = 24
		const val FUNCTION_KEY_COUNT = 36
		/** The top-row key that changes the play mode. */
		const val MODE_KEY = 2
		const val MODE_KEY_REFUSAL_MS = 500L
		const val VOLUME_LEVELS = 7

		const val LOCKED_ALPHA = 0.3f

		// A few milliseconds of main-thread work per task, so touches get through a large LED backlog.
		const val LED_CHANGES_PER_DRAIN = 1024

		// Section challenge: how long preparing waits for the audio output to open.
		private const val OUTPUT_WAIT_TRIES = 50
		private const val OUTPUT_WAIT_MS = 100L
	}

	// Compose checkbox state holder
	class CheckBoxState(initialChecked: Boolean = false) {
		private var _checked by mutableStateOf(initialChecked)
		val checked: Boolean get() = _checked
		var locked by mutableStateOf(false)
		var visible by mutableStateOf(true)
		var onCheckedChange: ((Boolean) -> Unit)? = null
		var onLongClick: (() -> Unit)? = null

		fun isChecked() = _checked

		fun setChecked(value: Boolean) {
			if (!locked) forceSetChecked(value)
		}

		fun forceSetChecked(value: Boolean) {
			_checked = value
			onCheckedChange?.invoke(value)
		}

		fun setCheckedSilently(value: Boolean) {
			_checked = value
		}

		fun toggleChecked() {
			if (!locked) forceSetChecked(!_checked)
		}
	}

	// UI callback for operations requiring Activity context
	interface UiCallback {
		fun setLedPad(x: Int, y: Int)
		fun setLedChain(c: Int)
		fun updateTraceLogOverlay()
		fun showToast(resId: Int)
		fun showStartFailure(resId: Int)
		fun copyToClipboard(text: String)
		fun setChainViewVisibility(index: Int, visibility: Int)
		fun startGuideAnimation(x: Int, y: Int, targetWallTimeMs: Long)
		fun stopGuideAnimation(x: Int, y: Int)
		fun sendGuideLedToLaunchpad(x: Int, y: Int, velocity: Int)
		fun cancelPadTouches() {}
		fun onRequestRelayout()
		fun closeScreen() {}
	}

	var uiCallback: UiCallback? = null
	private var preferences: PreferenceManager? = null

	/** Read once before input is enabled; recreation must not overwrite an in-session choice. */
	fun bindPreferences(preferences: PreferenceManager) {
		if (this.preferences != null) return
		this.preferences = preferences
		scbWatermark.setCheckedSilently(preferences.watermark)
	}

	// State
	lateinit var unipack: UniPack
	var uiLoaded = false
	var enable = true
	val chain = ChainObserver()

	// Checkbox states
	val scbFeedbackLight = CheckBoxState()
	val scbLed = CheckBoxState()
	val scbAutoPlay = CheckBoxState()
	val scbTraceLog = CheckBoxState()
	val scbRecord = CheckBoxState()
	val scbHideUI = CheckBoxState()
	val scbWatermark = CheckBoxState(initialChecked = true)
	val scbProLightMode = CheckBoxState()

	// Compose UI state
	var autoPlayControlVisible by mutableStateOf(false)
	var autoPlayProgress by mutableIntStateOf(0)
	var autoPlayProgressMax by mutableIntStateOf(0)
	var isAutoPlayPlaying by mutableStateOf(false)
	var isPracticeMode by mutableStateOf(false)
	private var interruptedMode by mutableStateOf<PlayMode?>(null)
	val playMode: PlayMode
		get() = interruptedMode ?: when {
			!scbAutoPlay.checked -> PlayMode.None
			!isPracticeMode -> PlayMode.AutoPlay
			isAutoPlayPlaying -> PlayMode.GuidePlay
			else -> PlayMode.StepPractice
		}
	var optionViewVisible by mutableStateOf(true)
	val firstPlayTip = FirstPlayTip(firstPlayGuide)

	/** The phrase "Play now" opens the pack with; off for every other way in. */
	val firstPhrase = FirstPhrase(firstPlayGuide)

	/**
	 * Turns step practice on for the phrase once the sounds are ready and the screen is showing. A pack
	 * without a usable auto play, or a mode chosen meanwhile, leaves the pack to the first-pad tip.
	 */
	private fun beginFirstPhrase() {
		if (firstPhrase.stage != FirstPhrase.Stage.WAITING || soundRunner == null || !soundResultsSettled || !screenVisible) return
		val presses = unipack.autoPlayTable?.elements.orEmpty().count { it is AutoPlay.Element.On && it.currChain in chain.range }
		if (presses > 0 && playMode == PlayMode.None) {
			switchPlayMode(PlayMode.StepPractice)
			if (playMode == PlayMode.StepPractice) return firstPhrase.begin(minOf(FirstPlayPack.phrasePresses, presses))
		}
		firstPhrase.skip()
		firstPlayTip.start(::readySoundPad)
	}

	/** Step practice makes no sound by itself, so the phrase goes on where it was once the screen has the audio again. */
	fun resumeFirstPhrase() {
		if (firstPhrase.playing && interruptedMode != null && screenVisible) autoPlayResume()
	}

	/** The phrase's close button and "keep playing": free play, with practice and its lights off. */
	fun closeFirstPhrase() {
		if (firstPhrase.playing) switchPlayMode(PlayMode.None) else firstPhrase.close()
	}

	/**
	 * The first-pad tip is drawn: it is still owed, and nothing else is showing which pad to press. The
	 * section challenge and the practice modes light their own next pad, so the tip waits, still owed,
	 * until they are closed; a direct press that requests a sound meanwhile still ends it.
	 */
	val firstPlayTipOnScreen: Boolean
		get() = firstPlayTip.visible && !challenge.active && playMode != PlayMode.GuidePlay && playMode != PlayMode.StepPractice

	/** The tip's words were drawn: counted as shown only while the tip is on the screen. */
	fun firstPlayTipTextDrawn() {
		if (firstPlayTipOnScreen) firstPlayTip.textDrawn()
	}

	/** "No sound?" help, from the first-pad tip or the menu's "Playing help" row. */
	var soundHelpVisible by mutableStateOf(false)
	var isOptionWindowVisible by mutableStateOf(false)

	// Unipack loading state
	var packFailureTitle by mutableStateOf<Int?>(null)
	var unipackLoading by mutableStateOf(true)
	var loadingPhase by mutableStateOf("")
	var loadingPhaseIndex by mutableIntStateOf(0)
	var loadingPhaseTotal by mutableIntStateOf(1)

	// Sound loading state. Progress counts distinct files: every file with a result, and the prepared
	// ones among them. The pads and chains stay usable throughout.
	var soundLoadingActive by mutableStateOf(false)
	var soundLoadingProgress by mutableIntStateOf(0)
	var soundLoadingMax by mutableIntStateOf(0)
	var soundLoadedFiles by mutableIntStateOf(0)
		private set
	/** No file of the pack is still waiting for its result (prepared, failed or excluded). */
	var soundResultsSettled by mutableStateOf(true)
		private set

	/** Prepared files out of all the pack's files, rounded down, so 100 means every file was prepared. */
	val soundLoadingPercent: Int
		get() = if (soundLoadingMax > 0) soundLoadedFiles * 100 / soundLoadingMax else 0

	/** A person pressed a pad whose sound was still being prepared; shown for about three seconds after the last such press. */
	var soundPendingPressNoticeVisible by mutableStateOf(false)
		private set
	private var soundPendingPressNoticeJob: Job? = null

	/** A pad pressed before its sound was prepared is still held now that it is: release and press again to hear it. */
	var soundReleaseNoticeVisible by mutableStateOf(false)
		private set
	// The sound each held press was waiting for, by pad and input; it never plays for that press.
	private val pressesAwaitingSound = mutableMapOf<Pair<Pair<Int, Int>, PadInput>, Sound>()

	private fun refreshReleaseNotice() {
		soundReleaseNoticeVisible = pressesAwaitingSound.values.any { it.id >= 0 }
	}

	/**
	 * Results of the files auto play's own presses use, or null while one of them is still waiting for
	 * its result. Auto play starts only once this is known; the other files never hold it back.
	 */
	var autoPlaySounds by mutableStateOf<SoundRunner.AutoPlaySounds?>(SoundRunner.AutoPlaySounds(0, 0))
		private set

	/** Auto play was asked for while its sounds were still being prepared; the guidance stays until ▶ or closing auto play. */
	private var autoPlayAwaitingSounds by mutableStateOf(false)

	/** Auto play is chosen but cannot start yet: ▶ is dimmed. */
	val autoPlayWaitingForSounds: Boolean
		get() = playMode == PlayMode.AutoPlay && !isAutoPlayPlaying && autoPlaySounds == null

	/** What the play indicator tells about auto play and its sounds, or null for nothing. */
	val autoPlaySoundNotice: AutoPlaySoundNotice?
		get() {
			val sounds = autoPlaySounds
			val report = soundLoadReport
			return when {
				playMode != PlayMode.AutoPlay -> null
				isAutoPlayPlaying -> when {
					sounds == null || sounds.complete -> null
					sounds.loaded == 0 -> AutoPlaySoundNotice.PLAYING_WITHOUT_SOUND
					else -> AutoPlaySoundNotice.PLAYING_WITHOUT_SOME
				}
				!autoPlayAwaitingSounds -> null
				sounds == null -> AutoPlaySoundNotice.LOADING
				sounds.loaded == 0 && sounds.files > 0 -> AutoPlaySoundNotice.READY_WITHOUT_SOUND
				!sounds.complete -> AutoPlaySoundNotice.READY_WITHOUT_SOME
				soundResultsSettled && report?.failures.isNullOrEmpty() -> AutoPlaySoundNotice.READY
				else -> AutoPlaySoundNotice.NEEDED_READY
			}
		}

	var soundLoadReport by mutableStateOf<SoundRunner.LoadReport?>(null)
		private set

	/** What the menu panel shows: the menu itself, or the sounds that failed and the retry inside it. */
	enum class MenuPage { MAIN, PACK_ISSUES, SOUND_FAILURES, RETRY_CONFIRM }
	var menuPage by mutableStateOf(MenuPage.MAIN)

	/** Opens the menu at the list of sounds that failed, as the indicator's red mark does. */
	fun openSoundFailures() {
		menuPage = MenuPage.SOUND_FAILURES
		toggleOptionWindow(true)
	}

	/**
	 * The audio output could not be opened again while the pack was open, so nothing can sound: every
	 * sound and held input was let go and auto play stopped. Cleared once the output opens again.
	 */
	private var engineOutputLost by mutableStateOf(false)
	private var audioFocusDenied by mutableStateOf(false)
	val audioOutputLost: Boolean get() = engineOutputLost
	/** A denied focus request uses the same mark, but a fresh pad or Play press can request it again. */
	val playbackAudioUnavailable: Boolean get() = engineOutputLost || audioFocusDenied

	/** "All sounds are ready" for screen readers: once for the sounds this view model prepares. */
	val soundReadyNotice = SoundReadyNotice()

	/** The mode key's short red light after a press that could not start a mode; null when none is lit. */
	private var modeKeyRefusalJob: Job? = null

	/** Prepared sounds of chain [c] in percent, or null when the chain has none or nothing is loading them. */
	fun chainSoundPercent(c: Int): Int? = soundRunner?.chainLoadedPercent(c)

	/** Playback stops only here, once the person confirmed loading the pack's sounds again. */
	fun prepareSoundRetry() {
		enable = false
		autoPlayRunner?.stop()
		ledRunner?.stop()
		soundRunner?.destroy()
	}

	// Auto mapping state
	var autoMappingActive by mutableStateOf(false)
	var autoMappingProgress by mutableIntStateOf(0)
	var autoMappingMax by mutableIntStateOf(0)
	var autoPlayBackupAvailable by mutableStateOf(false)
		private set

	// Core
	lateinit var channelManager: ChannelManager
	val isChannelManagerInitialized get() = ::channelManager.isInitialized

	// Runners
	var ledRunner: LedRunner? = null
	var autoPlayRunner: AutoPlayRunner? = null
	// Parent of the runs of every runner this screen creates, replaced ones included.
	private val autoPlayRuns = SupervisorJob()

	/** True until every auto-play run this screen started, stopped or replaced, has sent its last callbacks. */
	internal val autoPlayRunning: Boolean
		get() = autoPlayRuns.children.any { !it.isCompleted }
	var soundRunner: SoundRunner? = null

	// The runner hands each tick's changes over outside its lock. While playing they are applied on the
	// main thread in play order, every one of them, so the Launchpad still receives each LED command; the
	// queue only limits how many main-thread tasks carry them. Only ledInit() drops the ones still waiting,
	// all but their last chain change.
	private val ledChanges = LedChangeQueue {
		// Not Main.immediate: a follow-up drain requested on main must wait behind pending input.
		viewModelScope.launch(Dispatchers.Main) { applyLedChanges() }
	}

	internal val ledRunnerListener = object : LedRunner.Listener {
		override fun onLedChanges(changes: List<LedRunner.LedChange>) = ledChanges.offer(changes)

		// The rest run on the main thread, from applyLedChanges.
		override fun onPadLedTurnOn(x: Int, y: Int, color: Int, velocity: Int) {
			channelManager.add(x, y, Channel.LED, color, velocity)
			uiCallback?.setLedPad(x, y)
		}

		override fun onPadLedTurnOff(x: Int, y: Int) {
			channelManager.remove(x, y, Channel.LED)
			uiCallback?.setLedPad(x, y)
		}

		override fun onChainLedTurnOn(c: Int, color: Int, velocity: Int) {
			channelManager.add(-1, c, Channel.LED, color, velocity)
			uiCallback?.setLedChain(c)
		}

		override fun onChainLedTurnOff(c: Int) {
			channelManager.remove(-1, c, Channel.LED)
			uiCallback?.setLedChain(c)
		}

		override fun onChainChange(c: Int) {
			chain.assignFromPack(c)
		}
	}

	private fun applyLedChanges() {
		val batch = ledChanges.drain(LED_CHANGES_PER_DRAIN)
		for (change in batch.changes) {
			try {
				change.dispatchTo(ledRunnerListener)
			} catch (e: IndexOutOfBoundsException) {
				Log.err("LED change out of range: $change", e)
			}
		}
		if (batch.reset) clearLeds()
	}

	// Mirrors PlayActivity's onStart/onStop. Loading can finish, and turn the LED option on, while the
	// screen is in the background; the LED runner must not start until the screen is back. The audio
	// stream is open only while the screen is visible, including beside another app in split screen.
	var screenVisible = false
		set(value) {
			field = value
			if (!value) {
				challenge.pause()
				soundRunner?.cancelPendingWormholes()
			}
			syncLedRunner()
			syncSoundStream()
			beginFirstPhrase()
		}

	// Set while the screen is hidden but goes on playing a virtual MIDI app's input; the stream and
	// the lights stay as when visible.
	var playingHidden = false
		set(value) {
			field = value
			syncLedRunner()
			syncSoundStream()
		}

	private val outputOpen get() = screenVisible || playingHidden

	private fun syncSoundStream() {
		if (outputOpen) soundRunner?.resumeStream() else soundRunner?.pauseStream()
	}

	private fun syncLedRunner() {
		if (outputOpen && scbLed.isChecked()) ledRunner?.launch() else ledRunner?.stop()
	}

	// The activity supplies a fresh system request for each explicit start/resume.
	var requestAudioFocus: (() -> Boolean)? = null

	val audioFocusPolicy = AudioFocusPolicy(object : AudioFocusPolicy.Target {
		override fun onFocusGained() { audioFocusDenied = false }
		override fun pauseAutoPlay() {
			challenge.pause()
			suspendAutoPlay()
		}
		override fun silence() = silenceAllInputs()
	})

	private fun suspendAutoPlay() {
		if (interruptedMode == null && playMode != PlayMode.None) interruptedMode = playMode
		autoPlayRunner?.suspendPlayback()
		isAutoPlayPlaying = false
	}

	private fun suspendForLostOutput() {
		suspendAutoPlay()
		silenceAllInputs()
	}

	fun interruptPlayback() = audioFocusPolicy.onFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS)

	/**
	 * The screen was hidden while it goes on playing a virtual MIDI app's input: auto play and its
	 * pads stop as on any switch to another app, and resume only when pressed again after returning.
	 * What the other app holds keeps playing.
	 */
	fun pauseAutoPlayWhileHidden() {
		challenge.pause()
		suspendAutoPlay()
		releaseAutoPlayPads()
		autoPlayRemoveGuide()
	}

	private fun acquirePlaybackAudio(): Boolean {
		val allowed = requestAudioFocus?.invoke() ?: audioFocusPolicy.hasFocus
		audioFocusDenied = !allowed
		if (!allowed) {
			interruptPlayback()
		}
		return allowed
	}

	// Recording
	private var recPrevEventMs: Long = 0
	private val logBuilder = StringBuilder()

	// TraceLog
	lateinit var traceLogSequence: Array<ArrayList<Pair<Int, Int>>>
	val isTraceLogSequenceInitialized get() = ::traceLogSequence.isInitialized

	private val playSession = usage.newPlaySession()

	/** PlayActivity reports its window when it is created and each time it is rotated or resized; crash reports and the next `pack_load`, `play_start` or `play_end` carry the latest. */
	fun screenLayoutChanged(layout: ScreenLayout?) {
		playSession.screenLayoutChanged(layout)
		crashKeys.screenLayoutChanged(this, layout)
	}

	// This ViewModel outlives a recreated PlayActivity (e.g. a display size change). The pack, its
	// runners and the open count belong to it and are set up once; the new activity only rebuilds views.
	private var unipackLoad: Deferred<UniPack>? = null
	private var stateInitialized = false
	private var playbackInitialized = false

	fun loadUnipackOnce(path: String): Deferred<UniPack> = unipackLoad ?: run {
		playSession.loadStarted()
		viewModelScope.async(Dispatchers.IO) { loadUnipackReportingFailure(path) }.also { unipackLoad = it }
	}

	private fun loadUnipackReportingFailure(path: String): UniPack {
		try {
			return loadUnipack(path)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			playSession.loadFailed(UsageErrorType.classify(e))
			throw e
		}
	}

	/** Load unipack from path with progress reporting. */
	private fun loadUnipack(path: String): UniPack {
		loadingPhase = "info"
		loadingPhaseIndex = 0
		loadingPhaseTotal = 4 // info, keySound, keyLed, autoPlay
		val pack = UniPackFolder(File(path)).load()
		(pack as? UniPackFolder)?.autoPlayFile?.let { file ->
			autoPlayFiles.recover(file)
			autoPlayBackupAvailable = autoPlayFiles.hasBackup(file)
		}
		loadingPhaseIndex = 1
		pack.loadDetailWithProgress { phase, index, _ ->
			loadingPhase = phase
			loadingPhaseIndex = index + 1 // +1 because info is phase 0
		}
		unipack = pack
		if (pack.criticalError) playSession.loadFailed(UsageErrorType.INVALID_PACK)
		return pack
	}

	/** Initialize core state after unipack is loaded. */
	fun initState() {
		if (stateInitialized) return
		stateInitialized = true
		viewModelScope.launch(Dispatchers.IO) {
			unipackRepo.recordOpen(unipack.id)
		}
		chain.range = 0 until unipack.chain
		channelManager = ChannelManager(unipack.buttonX, unipack.buttonY)
		log("[04] Start ledTask (isKeyLed = ${unipack.keyLedExist})")
		challenge.packOpened()
	}

	fun setupCheckBoxVisibility() {
		if (unipack.squareButton) {
			if (!unipack.keyLedExist) {
				scbLed.visible = false
				scbLed.locked = true
			}
			if (!unipack.autoPlayExist) {
				scbAutoPlay.visible = false
				scbAutoPlay.locked = true
			}
		} else {
			scbFeedbackLight.visible = false
			scbLed.visible = false
			scbAutoPlay.visible = false
			scbTraceLog.visible = false
			scbRecord.visible = false
			scbFeedbackLight.locked = true
			scbLed.locked = true
			scbAutoPlay.locked = true
			scbTraceLog.locked = true
			scbRecord.locked = true
		}
	}

	fun setupCheckBoxListeners() {
		scbFeedbackLight.onCheckedChange = {
			padInit()
			refreshWatermark()
		}
		scbLed.onCheckedChange = { bool ->
			if (unipack.keyLedExist) {
				syncLedRunner()
				if (!bool) ledInit()
			}
			refreshWatermark()
		}
		scbAutoPlay.onCheckedChange = { bool ->
			if (!bool && playMode != PlayMode.None) {
				switchPlayMode(PlayMode.None)
			}
			refreshWatermark()
		}
		scbTraceLog.onLongClick = {
			traceLogInit()
			uiCallback?.showToast(string.traceLogClear)
			refreshWatermark()
		}
		scbRecord.onCheckedChange = {
			if (scbRecord.isChecked()) {
				recPrevEventMs = SystemClock.elapsedRealtime()
				logBuilder.clear()
				logBuilder.append("c ").append(chain.value + 1)
			} else {
				uiCallback?.copyToClipboard(logBuilder.toString())
				uiCallback?.showToast(string.copied)
				logBuilder.clear()
			}
			refreshWatermark()
		}
		scbHideUI.onCheckedChange = { bool ->
			optionViewVisible = !bool
			refreshWatermark()
		}
		scbWatermark.onCheckedChange = { checked ->
			preferences?.watermark = checked
			refreshWatermark()
		}
		scbProLightMode.onCheckedChange = { bool ->
			proLightMode(bool)
			uiCallback?.onRequestRelayout()
			refreshWatermark()
		}
	}

	fun initPlayback() {
		if (playbackInitialized) return
		playbackInitialized = true
		initRunner()
		restorePlaybackLights()
	}

	private fun initRunner() {
		if (unipack.keyLedExist) {
			ledRunner = LedRunner(unipack = unipack, chain = chain, listener = ledRunnerListener)
		}

		initAutoPlayRunner()

		// Loading starts now, on the caller's thread: the runner reports its file count from its own
		// thread, and nobody waiting for the end of loading may see it as already over before that.
		soundResultsSettled = false
		soundLoadingActive = true
		autoPlaySounds = null
		// The loader settles files on its own thread, thousands of them in a large pack. Counting there
		// and showing the counts at most every SOUND_PROGRESS_INTERVAL_MS keeps the main thread's work the
		// same however many files the pack has.
		val settledFiles = AtomicInteger(0)
		val loadedFiles = AtomicInteger(0)
		val progress = ThrottledUpdate(viewModelScope, SOUND_PROGRESS_INTERVAL_MS) {
			// Prepared first: a file is counted as prepared just before it is counted as settled.
			soundLoadedFiles = loadedFiles.get()
			soundLoadingProgress = settledFiles.get()
			refreshReleaseNotice()
		}
		soundRunner = SoundRunner(
			unipack = unipack,
			chain = chain,
			scope = viewModelScope,
			engine = soundEngine,
			loadingListener = object : SoundRunner.LoadingListener {
				override fun onStart(soundCount: Int) {
					viewModelScope.launch {
						loadingPhase = "audio"
						soundLoadingMax = soundCount
						soundLoadingProgress = 0
						soundLoadedFiles = 0
						soundLoadingActive = true
						unipackLoading = false
					}
				}

				override fun onFileLoaded() {
					loadedFiles.incrementAndGet()
				}

				override fun onProgressTick() {
					settledFiles.incrementAndGet()
					progress.request()
				}

				override fun onReport(report: SoundRunner.LoadReport) {
					if (report.compatibilityFailed || report.allFailed) {
						playSession.loadFailed(UsageErrorType.SOUND_ENGINE, canPlay = !report.allFailed)
					}
					viewModelScope.launch {
						progress.applyNow()
						// Failures are told by the indicator and the menu; nothing opens over the pads, and
						// even with no sound at all the pads, chains, lights and auto play stay usable.
						soundLoadReport = report
					}
				}

				override fun onOutputChanged(available: Boolean) {
					viewModelScope.launch {
						engineOutputLost = !available
						// Auto play does not start again by itself when the output returns.
						if (!available) suspendForLostOutput()
						// The menu's mode key goes dark while no mode can start, and lights again after.
						refreshWatermark()
					}
				}

				override fun onAutoPlaySoundsSettled(sounds: SoundRunner.AutoPlaySounds) {
					viewModelScope.launch {
						progress.applyNow()
						autoPlaySounds = sounds
					}
				}

				override fun onEnd() {
					// A report already settled a partial failure; this callback only records
					// success when no compatibility failure was reported.
					playSession.loadSucceeded()
					soundsSettled.value = true
					viewModelScope.launch {
						progress.applyNow()
						soundLoadingActive = false
						soundResultsSettled = true
						if (!enable || soundLoadReport?.allFailed == true) firstPhrase.skip()
						else if (firstPhrase.stage == FirstPhrase.Stage.WAITING) beginFirstPhrase()
						else firstPlayTip.start(::readySoundPad)
					}
				}

				override fun onException(throwable: Throwable) {
					playSession.loadFailed(UsageErrorType.SOUND_ENGINE)
					soundsSettled.value = true
					viewModelScope.launch {
						progress.applyNow()
						soundLoadingActive = false
						soundResultsSettled = true
						val title = when (throwable) {
								is SoundRunner.AudioOutputUnavailableException -> string.pack_problem_audio
								is OutOfMemoryError -> string.pack_problem_memory
								else -> string.pack_problem_start
						}
						packFailureTitle = title
						enable = false
						interruptPlayback()
						uiCallback?.showStartFailure(title)
					}
				}
			})
		syncSoundStream()

		chain.addObserver { curr: Int, _: Int ->
			try {
				chainBtnsRefresh()

				// Reset multi-mapping indices
				for (i in 0 until unipack.buttonX)
					for (j in 0 until unipack.buttonY) {
						unipack.soundPush(curr, i, j, 0)
						unipack.ledPush(curr, i, j, 0)
					}

				// Record chain change
				if (scbRecord.isChecked() && !challenge.active) {
					val currTime = SystemClock.elapsedRealtime()
					addLog("d ${currTime - recPrevEventMs}")
					addLog("chain ${curr + 1}")
					recPrevEventMs = currTime
				}

				uiCallback?.updateTraceLogOverlay()
				firstPlayTip.chainChanged(::readySoundPad)
			} catch (e: ArrayIndexOutOfBoundsException) {
				Log.err("Chain observer ArrayIndexOutOfBounds", e)
			}
		}
	}

	/**
	 * A pad whose next sound on the current chain is loaded, for the first-pad tip's outline; one whose
	 * next press also turns on a light of the pack first, so the press shows on a muted phone.
	 */
	private fun readySoundPad(): FirstPlayTip.Pad? =
		FirstPlayTip.nearestReadyPad(unipack.buttonX, unipack.buttonY, lights = ::pressLights, ready = ::soundReady)

	/**
	 * The next press of (x, y) on the current chain plays a pack light that turns a pad of the on-screen
	 * grid on in a colour that shows; a light only for the round buttons or the logo, or one in black or
	 * transparent, does not count. It only looks, moving no queue; a light queue caught mid-turn by a
	 * press counts as no light.
	 */
	private fun pressLights(x: Int, y: Int): Boolean = runCatching {
		val next: LedAnimation? = unipack.ledAnimationTable?.getOrNull(chain.value)?.getOrNull(x)?.getOrNull(y)?.firstOrNull()
		next?.ledEvents?.any { event ->
			event is LedAnimation.LedEvent.On &&
				event.x in 0 until unipack.buttonX && event.y in 0 until unipack.buttonY &&
				event.color ushr 24 != 0 && event.color and 0xFFFFFF != 0
		} == true
	}.getOrDefault(false)

	/** Pressing (x, y) now hands a loaded sound to the audio engine (see [SoundRunner.soundOn]). */
	private fun soundReady(x: Int, y: Int): Boolean =
		soundRunner != null && (unipack.soundGet(chain.value, x, y)?.let { it.id >= 0 } == true)

	private fun restorePlaybackLights() {
		log("[06] Set CheckBox Checked")
		if (unipack.keyLedExist) {
			scbFeedbackLight.forceSetChecked(false)
			scbLed.forceSetChecked(true)
		} else
			scbFeedbackLight.forceSetChecked(true)
	}

	// pad, chain

	/** User-selected chains outside the pack do nothing; scripted chain changes retain their clamping. */
	fun selectChain(c: Int) {
		if (c !in chain.range) return
		if (challenge.active) {
			challenge.chainRequested()
			return
		}
		soundRunner?.cancelPendingWormholes()
		chain.value = c
	}

	// Inputs remain held independently. Re-pressing still replaces the pad's current loop;
	// only a release from its current owner may end that loop.
	private data class PadInput(val trigger: PlayTrigger, val source: InputSource?, val pointerId: Long = 0)
	private val heldPads = mutableMapOf<Pair<Int, Int>, MutableSet<PadInput>>()
	private val padOutputOwner = mutableMapOf<Pair<Int, Int>, PadInput>()
	@Volatile private var autoPlayInputGeneration = 0L

	private fun silenceAllInputs() {
		autoPlayInputGeneration++
		for ((pad, inputs) in heldPads.toMap()) {
			for (input in inputs.toList())
				padEvent(pad.first, pad.second, false, input.trigger, input.source, pointerId = input.pointerId)
		}
		controllerHeldPads.clear()
		soundRunner?.stopAll()
		if (isChannelManagerInitialized) ledInit()
		autoPlayRemoveGuide()
	}

	private fun releaseAutoPlayPads() {
		autoPlayInputGeneration++
		val pads = heldPads.filterValues { PadInput(PlayTrigger.AUTOPLAY, null) in it }.keys.toList()
		for ((x, y) in pads) padEvent(x, y, false, PlayTrigger.AUTOPLAY, source = null)
	}

	/** Lets go of auto play's pads and clears the lights auto play left on. */
	private fun resetPadsAfterAutoPlay() {
		soundRunner?.cancelPendingWormholes()
		releaseAutoPlayPads()
		padInit()
		ledInitInOrder()
	}

	/**
	 * A person's press of a pad whose next sound is still being prepared stays silent and is never
	 * played later. It tells them so for a few seconds, and remembers the sound for as long as they
	 * hold the pad, so they can be told to press again once it is ready.
	 */
	private fun notePressBeforeSound(pad: Pair<Int, Int>, input: PadInput) {
		val sound = unipack.soundGet(chain.value, pad.first, pad.second) ?: return
		if (sound.id != Sound.NOT_LOADED) return
		pressesAwaitingSound[pad to input] = sound
		soundPendingPressNoticeVisible = true
		soundPendingPressNoticeJob?.cancel()
		soundPendingPressNoticeJob = viewModelScope.launch {
			delay(SOUND_PENDING_PRESS_NOTICE_MS)
			soundPendingPressNoticeVisible = false
		}
	}

	/** A pad the person pressed or released on the screen. */
	fun padTouch(x: Int, y: Int, upDown: Boolean, pointerId: Long = 0) {
		if (challenge.active) {
			if (upDown) challenge.press(x, y, pointerId) else challenge.release(pointerId)
			return
		}
		if (upDown && isOptionWindowVisible) return
		padEvent(x, y, upDown, PlayTrigger.PAD, InputSource.SCREEN, pointerId = pointerId)
	}

	// Pads (x, y) held down on the MIDI controller. The controller sends no release once it is
	// unplugged or stops being the screen's controller, so these are let go then.
	private val controllerHeldPads = LinkedHashSet<Pair<Int, Int>>()
	private val controllerCancelledPads = LinkedHashSet<Pair<Int, Int>>()

	/**
	 * A pad pressed or released on the MIDI controller. Presses are ignored while the option window
	 * is open, where the controller's buttons change settings. A button held across opening the
	 * window stays cancelled until its release, even if the window closes first.
	 */
	fun controllerPadTouch(x: Int, y: Int, upDown: Boolean) {
		if (challenge.active) {
			if (upDown) challenge.otherInput()
			return
		}
		val pad = x to y
		if (upDown) {
			if (isOptionWindowVisible) controllerCancelledPads += pad
			if (pad in controllerCancelledPads) return
			controllerHeldPads += pad
		} else if (controllerCancelledPads.remove(pad) || !controllerHeldPads.remove(pad)) {
			return
		}
		padEvent(x, y, upDown, PlayTrigger.PAD, InputSource.MIDI)
	}

	/** Lets go of the controller's holds, preserving any fingers still pressing on screen. */
	fun releaseControllerPads() {
		controllerCancelledPads.clear()
		val pads = controllerHeldPads.toList()
		controllerHeldPads.clear()
		for ((x, y) in pads) padEvent(x, y, false, PlayTrigger.PAD, InputSource.MIDI)
	}

	/** A pad auto play presses or releases, [atMs] (SystemClock.elapsedRealtime) being when the pack places it. */
	internal fun autoPlayPadTouch(x: Int, y: Int, upDown: Boolean, atMs: Long) =
		padEvent(x, y, upDown, PlayTrigger.AUTOPLAY, source = null, atMs = atMs)

	/**
	 * Auto play pressing (x, y) with the pad's [num]th sound and light of chain [c]. Set here, on the main
	 * thread, the order follows any chain change auto play sent before the press, whose reset returns the
	 * chain's pads to their first sound and light.
	 */
	internal fun autoPlayPadOn(x: Int, y: Int, c: Int, num: Int, atMs: Long) {
		unipack.soundPush(c, x, y, num)
		unipack.ledPush(c, x, y, num)
		autoPlayPadTouch(x, y, true, atMs)
	}

	/**
	 * [pressedBy] tells the person's own press from one auto play replays out of the pack's sequence;
	 * [source] is what the person pressed it on. The pad's LED animation runs from [atMs], however
	 * long the event took to get here.
	 */
	private fun padEvent(
		x: Int,
		y: Int,
		upDown: Boolean,
		pressedBy: PlayTrigger,
		source: InputSource?,
		atMs: Long = SystemClock.elapsedRealtime(),
		pointerId: Long = 0,
	) {
		if (autoMappingActive && upDown) return
		// A driver can hand over a coordinate outside the pack grid; the UI callbacks run later
		// on the main thread, outside the catch below, so reject it here.
		if (!::unipack.isInitialized || x !in 0 until unipack.buttonX || y !in 0 until unipack.buttonY) {
			Log.err("padTouch out of range: ($x, $y)")
			return
		}
		if (!isChannelManagerInitialized) return
		try {
			val input = PadInput(pressedBy, source, pointerId)
			if (upDown) {
				// A person's new press can request output; automatic input must stay suspended.
				if (!audioFocusPolicy.hasFocus &&
					(pressedBy != PlayTrigger.PAD || !acquirePlaybackAudio())) return
				if (pressedBy == PlayTrigger.PAD) resumeFirstPhrase()
				heldPads.getOrPut(x to y) { mutableSetOf() }.add(input)
				padOutputOwner[x to y] = input
				playSession.playTriggered(pressedBy, source)
				if (autoPlayRunner?.stepMode == true && interruptedMode == null) {
					autoPlayRunner?.stepPadPressed(x, y)
				}
				val requestsSound = pressedBy == PlayTrigger.PAD && firstPlayTip.visible && soundReady(x, y)
				if (pressedBy == PlayTrigger.PAD) notePressBeforeSound(x to y, input)
				soundRunner?.soundOn(x, y, followWormhole = pressedBy != PlayTrigger.AUTOPLAY)
				if (pressedBy == PlayTrigger.PAD) firstPlayTip.padPressed(requestsSound)
				if (scbRecord.isChecked()) {
					val currTime = SystemClock.elapsedRealtime()
					addLog("d ${currTime - recPrevEventMs}")
					addLog("t ${x + 1} ${y + 1}")
					recPrevEventMs = currTime
				}
				if (scbTraceLog.isChecked())
					traceLogLog(x, y)
				if (scbFeedbackLight.isChecked()) {
					channelManager.add(x, y, Channel.PRESSED, ChannelManager.NO_COLOR, LED_RED)
					uiCallback?.setLedPad(x, y)
				}
				ledRunner?.eventOn(x, y, atMs)
			} else {
				val pad = x to y
				val sources = heldPads[pad] ?: return
				if (!sources.remove(input)) return
				if (pressesAwaitingSound.remove(pad to input) != null) refreshReleaseNotice()
				// Sound and pack lights belong to the input that started them. Press feedback
				// stays on independently until every input holding this pad has released it.
				if (padOutputOwner[pad] == input) {
					padOutputOwner.remove(pad)
					soundRunner?.soundOff(x, y)
					ledRunner?.eventOff(x, y, atMs)
				}
				if (sources.isEmpty()) {
					heldPads.remove(pad)
					padOutputOwner.remove(pad)
					channelManager.remove(x, y, Channel.PRESSED)
				}
				uiCallback?.setLedPad(x, y)
			}
		} catch (e: ArrayIndexOutOfBoundsException) {
			Log.err("padTouch ArrayIndexOutOfBounds", e)
		} catch (e: NullPointerException) {
			Log.err("padTouch NullPointerException", e)
		}
	}

	fun padInit() {
		log("padInit")
		if (!isChannelManagerInitialized) return
		for (i in 0 until unipack.buttonX) for (j in 0 until unipack.buttonY) {
			if (i to j !in heldPads) {
				channelManager.remove(i, j, Channel.PRESSED)
				ledRunner?.eventOff(i, j)
			}
			uiCallback?.setLedPad(i, j)
		}
	}

	fun chainBtnsRefresh() {
		log("chainBtnsRefresh")
		if (!isChannelManagerInitialized) return
		try {
			for (c in 0 until MAX_CHAIN_BUTTONS) {
				val y = CHAIN_INDEX_OFFSET + c
				if (c == chain.value)
					channelManager.add(-1, y, Channel.CHAIN, ChannelManager.NO_COLOR, LED_RED)
				else
					channelManager.remove(-1, y, Channel.CHAIN)
				uiCallback?.setLedChain(y)
			}
		} catch (e: IndexOutOfBoundsException) {
			Log.err("chainBtnsRefresh failed", e)
		}
	}

	fun refreshWatermark() {
		log("refreshWatermark")
		if (!isChannelManagerInitialized) return
		val topBar = IntArray(TOP_BAR_COUNT)
		val showUi: Boolean
		val showUiUnipad: Boolean
		val showChain: Boolean
		if (!isOptionWindowVisible) {
			if (scbWatermark.isChecked()) {
				showUi = false
				showUiUnipad = true
				showChain = true
			} else {
				showUi = false
				showUiUnipad = false
				showChain = false
			}
		} else {
			if (!scbHideUI.isChecked()) {
				showUi = true
				showUiUnipad = false
				showChain = false
			} else {
				showUi = false
				showUiUnipad = false
				showChain = false
			}
		}
		channelManager.setCirIgnore(Channel.UI, !showUi)
		channelManager.setCirIgnore(Channel.UI_UNIPAD, !showUiUnipad)
		channelManager.setCirIgnore(Channel.CHAIN, !showChain)
		if (!isOptionWindowVisible) {
			topBar[0] = 0
			topBar[1] = 0
			topBar[2] = 0
			topBar[3] = 0
			topBar[4] = LED_GREEN
			topBar[5] = LED_BLUE
			topBar[6] = LED_GREEN
			topBar[7] = LED_BLUE
			for (i in 0 until TOP_BAR_COUNT) {
				if (topBar[i] != 0)
					channelManager.add(-1, i, Channel.UI_UNIPAD, ChannelManager.NO_COLOR, topBar[i])
				else channelManager.remove(-1, i, Channel.UI_UNIPAD)
				uiCallback?.setLedChain(i)
			}
		} else {
			topBar[0] =
				if (scbFeedbackLight.locked) 0 else if (scbFeedbackLight.isChecked()) LED_RED else LED_RED_DIM
			topBar[1] = if (scbLed.locked) 0 else if (scbLed.isChecked()) LED_CYAN else LED_LIGHT_BLUE
			topBar[2] = when {
				scbAutoPlay.locked -> 0
				playMode != PlayMode.None -> LED_ORANGE
				// No mode can start while the output is lost.
				audioOutputLost -> 0
				else -> LED_YELLOW
			}
			topBar[3] = 0
			topBar[4] = if (scbHideUI.locked) 0 else if (scbHideUI.isChecked()) LED_RED else LED_RED_DIM
			topBar[5] = if (scbWatermark.locked) 0 else if (scbWatermark.isChecked()) LED_GREEN else LED_WARM
			topBar[6] =
				if (scbProLightMode.locked) 0 else if (scbProLightMode.isChecked()) LED_BLUE else LED_LAVENDER
			topBar[7] = LED_RED_BRIGHT
			for (i in 0 until TOP_BAR_COUNT) {
				if (topBar[i] != 0) channelManager.add(
					-1, i, Channel.UI, ChannelManager.NO_COLOR, topBar[i]
				) else channelManager.remove(-1, i, Channel.UI)
				uiCallback?.setLedChain(i)
			}
		}
		chainBtnsRefresh()
	}

	fun proLightMode(bool: Boolean) {
		for (i in 0 until CIRCLE_ARRAY_SIZE) {
			uiCallback?.setChainViewVisibility(
				i,
				if (PlayLayout.chainButtonVisible(i, bool, unipack.chain)) View.VISIBLE else View.INVISIBLE,
			)
		}
		if (isChannelManagerInitialized) channelManager.setCirIgnore(Channel.LED, !bool)
		chainBtnsRefresh()
	}

	fun toggleOptionWindow(bool: Boolean = !isOptionWindowVisible) {
		if (bool && challenge.active) {
			challenge.otherInput()
			return
		}
		val opening = bool && !isOptionWindowVisible
		// A closed menu opens at its first page next time; the indicator's red mark opens it at the list itself.
		if (!bool) menuPage = MenuPage.MAIN
		isOptionWindowVisible = bool
		if (opening) {
			if (firstPhrase.stage == FirstPhrase.Stage.DONE) firstPhrase.close()
			// Cancel the gesture as well as its output so a held finger cannot slide onto another pad.
			uiCallback?.cancelPadTouches()
			controllerCancelledPads += controllerHeldPads
			controllerHeldPads.clear()
			for ((pad, inputs) in heldPads.toMap()) {
				for (input in inputs.toList()) {
					if (input.trigger == PlayTrigger.PAD)
						padEvent(pad.first, pad.second, false, input.trigger, input.source, pointerId = input.pointerId)
				}
			}
		}
		refreshWatermark()
	}

	// LED

	/**
	 * Turns every LED off now, for when LED output stops: the LED option is turned off or the screen is
	 * left. Changes still waiting for the main thread are dropped rather than shown, so neither a large
	 * backlog nor a tick delivered just before can light a pad after the reset. Only the chain they would
	 * have left selected is kept.
	 */
	fun ledInit() = resetLeds(dropWaiting = true)

	// Playback carries on around autoplay controls, so every change the runner produced before the reset
	// is still applied, before it. While some are waiting the reset queues behind them, so a large
	// backlog is applied a few changes per task instead of holding the main thread for all of it.
	private fun ledInitInOrder() = resetLeds(dropWaiting = false)

	private fun resetLeds(dropWaiting: Boolean) {
		log("ledInit dropWaiting=$dropWaiting")
		if (!isChannelManagerInitialized) return
		if (unipack.keyLedExist) {
			val runner = ledRunner ?: return
			if (dropWaiting) {
				val lastChainChange = runner.afterDelivery {
					runner.clear()
					ledChanges.discard()
				}
				// The chain picks the sounds of the next press, so the one the dropped changes ended on still applies.
				lastChainChange?.dispatchTo(ledRunnerListener)
				clearLeds()
			} else {
				val resetNow = runner.afterDelivery {
					stopLoopingLeds(runner)
					ledChanges.requestReset()
				}
				if (resetNow) clearLeds()
			}
		}
	}

	private fun stopLoopingLeds(runner: LedRunner) {
		for (i in 0 until unipack.buttonX)
			for (j in 0 until unipack.buttonY)
				runner.eventOffAll(i, j)
		for (i in 0 until FUNCTION_KEY_COUNT)
			runner.eventOffAll(-1, i)
	}

	private fun clearLeds() {
		try {
			for (i in 0 until unipack.buttonX) {
				for (j in 0 until unipack.buttonY) {
					channelManager.remove(i, j, Channel.LED)
					uiCallback?.setLedPad(i, j)
				}
			}
			for (i in 0 until FUNCTION_KEY_COUNT) {
				channelManager.remove(-1, i, Channel.LED)
				uiCallback?.setLedChain(i)
			}
		} catch (e: IndexOutOfBoundsException) {
			Log.err("ledInit failed", e)
		}
	}

	// autoPlay

	fun switchPlayMode(mode: PlayMode) {
		if ((autoMappingActive || challenge.active) && mode != PlayMode.None) return
		// With the output lost nothing can sound and the menu offers to load the pack again: the chosen
		// mode can still be turned off (choosing it again does), but no other mode can start.
		if (audioOutputLost && mode != PlayMode.None && mode != playMode) return
		log("switchPlayMode: $mode")
		val runner = autoPlayRunner ?: return
		val currentMode = playMode
		if (mode != PlayMode.None && mode != currentMode && !acquirePlaybackAudio()) return

		if (mode == currentMode && mode != PlayMode.None) {
			switchPlayMode(PlayMode.None)
			return
		}

		firstPhrase.modeChanged(mode.takeIf { it != PlayMode.None })
		if (mode == PlayMode.None) {
			stopPlayMode(runner)
			return
		}

		interruptedMode = null
		runner.resumeAfterInterruption()
		if (currentMode == PlayMode.None) {
			restorePlaybackLights()
			// None → Active: runner 시작 필요
			applyModeFlags(runner, mode)
			scbAutoPlay.setCheckedSilently(true)
			autoPlayControlVisible = unipack.squareButton
			runner.launch()
		} else {
			// Active → Active: 플래그만 변경
			applyModeFlags(runner, mode)
		}
		// Only auto play ends the first-pad tip; in the practice modes the person still presses the pads.
		if (mode == PlayMode.AutoPlay) firstPlayTip.autoPlayStarted()
		refreshWatermark()
	}

	/** [keepPressedLights] leaves the lights of the person's own last press to play out. */
	private fun stopPlayMode(runner: AutoPlayRunner, keepPressedLights: Boolean = false) {
		autoPlayAwaitingSounds = false
		interruptedMode = null
		runner.practiceGuide = false
		runner.stepMode = false
		runner.resetStepState()
		runner.playmode = false
		autoPlayRemoveGuide()
		if (runner.active) runner.stop()
		if (keepPressedLights) releaseAutoPlayPads() else resetPadsAfterAutoPlay()
		isPracticeMode = false
		isAutoPlayPlaying = false
		scbAutoPlay.setCheckedSilently(false)
		autoPlayControlVisible = false
		restorePlaybackLights()
		refreshWatermark()
	}

	private fun applyModeFlags(runner: AutoPlayRunner, mode: PlayMode) {
		if (mode != PlayMode.AutoPlay) releaseAutoPlayPads()
		when (mode) {
			PlayMode.AutoPlay -> {
				autoPlayRemoveGuide()
				isPracticeMode = false
				if (autoPlaySounds != null) {
					autoPlayAwaitingSounds = false
					isAutoPlayPlaying = true
					runner.startAutoPlay()
				} else {
					// Auto play opens at the start of the song and waits: ▶ starts it from there once every
					// file it uses has its result. Nothing starts by itself when preparation ends.
					autoPlayAwaitingSounds = true
					isAutoPlayPlaying = false
					runner.holdAutoPlayAtStart()
				}
			}
			PlayMode.GuidePlay -> {
				autoPlayRemoveGuide()
				isPracticeMode = true
				isAutoPlayPlaying = true
				runner.startGuidePlay()
			}
			PlayMode.StepPractice -> {
				runner.practiceGuide = true
				runner.playmode = false
				isPracticeMode = true
				isAutoPlayPlaying = false
				runner.stepMode = true
			}
			PlayMode.None -> {}
		}
	}

	fun cyclePlayMode() {
		// With the output lost the key only turns the chosen mode off. With none chosen it lights red
		// for a moment, so a press on the controller is not met by nothing; the screen says why.
		if (audioOutputLost) {
			if (playMode != PlayMode.None) switchPlayMode(PlayMode.None) else refuseModeKey()
			return
		}
		val next = when (playMode) {
			PlayMode.None -> PlayMode.AutoPlay
			PlayMode.AutoPlay -> PlayMode.GuidePlay
			PlayMode.GuidePlay -> PlayMode.StepPractice
			PlayMode.StepPractice -> PlayMode.None
		}
		switchPlayMode(next)
	}

	private fun refuseModeKey() {
		if (!isChannelManagerInitialized) return
		// The previous press's timer is let go before it is cancelled, so its ending leaves the light on.
		val previous = modeKeyRefusalJob
		modeKeyRefusalJob = null
		previous?.cancel()
		// The guide channel, as nothing else lights this key then and it is shown whether or not the menu
		// or the watermark is: the chain channel, which shares the press channel's slot, is hidden with them.
		channelManager.add(-1, MODE_KEY, Channel.GUIDE, ChannelManager.NO_COLOR, LED_RED)
		uiCallback?.setLedChain(MODE_KEY)
		modeKeyRefusalJob = viewModelScope.launch {
			val self = coroutineContext[Job]
			try {
				delay(MODE_KEY_REFUSAL_MS)
			} finally {
				// A second press cancels this one after lighting the key again; its light stays.
				if (modeKeyRefusalJob === self) {
					modeKeyRefusalJob = null
					channelManager.remove(-1, MODE_KEY, Channel.GUIDE)
					uiCallback?.setLedChain(MODE_KEY)
				}
			}
		}
	}

	fun autoPlayResume() {
		if (autoMappingActive || challenge.active) return
		log("autoPlayResume")
		val runner = autoPlayRunner ?: return
		// Nothing can sound until the output opens again; the menu offers to load the pack again.
		if (audioOutputLost) return
		if (autoPlaySounds == null && playMode == PlayMode.AutoPlay) {
			// The dimmed ▶: say what it waits for, and do not queue a start.
			autoPlayAwaitingSounds = true
			return
		}
		autoPlayAwaitingSounds = false
		if (!acquirePlaybackAudio()) return
		val interrupted = interruptedMode
		if (interrupted != null) {
			interruptedMode = null
			isPracticeMode = interrupted != PlayMode.AutoPlay
			isAutoPlayPlaying = interrupted != PlayMode.StepPractice
			runner.resumeAfterInterruption()
			if (interrupted != PlayMode.StepPractice) runner.resume()
		} else {
			resetPadsAfterAutoPlay()
			isAutoPlayPlaying = true
			restorePlaybackLights()
			runner.resume()
		}
	}

	fun autoPlayPause() {
		log("autoPlayPause")
		val runner = autoPlayRunner ?: return
		runner.playmode = false
		isAutoPlayPlaying = false
		resetPadsAfterAutoPlay()
		if (playMode == PlayMode.StepPractice) {
			runner.stepMode = true
		}
	}

	fun autoPlayPrev() {
		log("autoPlayPrev")
		val runner = autoPlayRunner ?: return
		resetPadsAfterAutoPlay()
		autoPlayRemoveGuide()
		runner.progressOffset(-40)
	}

	fun autoPlayNext() {
		log("autoPlayNext")
		val runner = autoPlayRunner ?: return
		resetPadsAfterAutoPlay()
		autoPlayRemoveGuide()
		runner.progressOffset(40)
	}

	private fun autoPlayGuidePad(x: Int, y: Int, onOff: Boolean, targetWallTimeMs: Long = 0) {
		if (onOff) {
			channelManager.add(x, y, Channel.GUIDE, ChannelManager.NO_COLOR, LED_ORANGE)
			uiCallback?.setLedPad(x, y)
			uiCallback?.startGuideAnimation(x, y, targetWallTimeMs)
		} else {
			channelManager.remove(x, y, Channel.GUIDE)
			uiCallback?.setLedPad(x, y)
			uiCallback?.stopGuideAnimation(x, y)
		}
	}

	fun autoPlayRemoveGuide() {
		log("autoPlayRemoveGuide")
		if (!isChannelManagerInitialized) return
		try {
			for (i in 0 until unipack.buttonX) for (j in 0 until unipack.buttonY) {
				channelManager.remove(i, j, Channel.GUIDE)
				uiCallback?.setLedPad(i, j)
				uiCallback?.stopGuideAnimation(i, j)
			}
			for (i in 0 until CIRCLE_ARRAY_SIZE) {
				channelManager.remove(-1, i, Channel.GUIDE)
				uiCallback?.setLedChain(i)
			}
			chainBtnsRefresh()
		} catch (e: IndexOutOfBoundsException) {
			Log.err("autoPlayRemoveGuide failed", e)
		}
	}

	// TraceLog

	fun traceLogInit() {
		log("traceLogInit")
		traceLogSequence = Array(unipack.chain) { ArrayList() }
		uiCallback?.updateTraceLogOverlay()
	}

	private fun traceLogLog(x: Int, y: Int) {
		traceLogSequence[chain.value].add(Pair(x, y))
		uiCallback?.updateTraceLogOverlay()
	}

	private fun addLog(msg: String) {
		logBuilder.append('\n').append(msg)
	}

	fun initAutoPlayRunner() {
		if (!unipack.autoPlayExist) return
		autoPlayRunner?.stop()
		interruptedMode = null
		releaseAutoPlayPads()
		// onEnd of a stopped runner arrives asynchronously; by then autoPlayRunner may already be
		// its replacement, whose flags the old one must not reset.
		var created: AutoPlayRunner? = null
		fun guideEvent(action: () -> Unit) {
			val runner = created ?: return
			val generation = autoPlayInputGeneration
			if (runner.suspended) return
			viewModelScope.launch {
				if (runner === autoPlayRunner && !runner.suspended && generation == autoPlayInputGeneration) action()
			}
		}
		autoPlayRunner = AutoPlayRunner(
			unipack = unipack,
			chain = chain,
			eventDispatcher = Dispatchers.Main.immediate,
			runs = autoPlayRuns,
			listener = object : AutoPlayRunner.Listener {
				override fun onStart() {
					viewModelScope.launch {
						if (unipack.squareButton) autoPlayControlVisible = true
						autoPlayProgressMax = unipack.autoPlayTable?.elements?.size ?: 0
						autoPlayProgress = 0
					}
				}

				override fun onPadTouchOn(x: Int, y: Int, c: Int, num: Int, atMs: Long) {
					val generation = autoPlayInputGeneration
					viewModelScope.launch {
						if (created === autoPlayRunner && generation == autoPlayInputGeneration &&
							playMode == PlayMode.AutoPlay && created?.playmode == true)
							autoPlayPadOn(x, y, c, num, atMs)
					}
				}

				override fun onPadTouchOff(x: Int, y: Int, atMs: Long) {
					val generation = autoPlayInputGeneration
					viewModelScope.launch {
						if (created === autoPlayRunner && generation == autoPlayInputGeneration)
							autoPlayPadTouch(x, y, false, atMs)
					}
				}

				override fun onChainChange(c: Int) {
					viewModelScope.launch { chain.assignFromPack(c) }
				}

				override fun onGuidePadOn(x: Int, y: Int, targetWallTimeMs: Long) {
					guideEvent { autoPlayGuidePad(x, y, true, targetWallTimeMs) }
				}

				override fun onGuidePadOff(x: Int, y: Int) {
					guideEvent { autoPlayGuidePad(x, y, false) }
				}

				override fun onStepPadPlayed(x: Int, y: Int) {
					viewModelScope.launch {
						val runner = created
						if (runner != null && runner === autoPlayRunner && firstPhrase.padPlayed()) stopPlayMode(runner, keepPressedLights = true)
					}
				}

				override fun onGuideLedUpdate(x: Int, y: Int, velocity: Int) {
					guideEvent { uiCallback?.sendGuideLedToLaunchpad(x, y, velocity) }
				}

				override fun onGuideChainOn(c: Int) {
					guideEvent {
						channelManager.add(-1, CHAIN_INDEX_OFFSET + c, Channel.GUIDE, ChannelManager.NO_COLOR, LED_ORANGE)
						uiCallback?.setLedChain(CHAIN_INDEX_OFFSET + c)
					}
				}

				override fun onRemoveGuide() {
					guideEvent { autoPlayRemoveGuide() }
				}

				override fun chainButsRefresh() {
					viewModelScope.launch { chainBtnsRefresh() }
				}

				override fun onProgressUpdate(progress: Int) {
					viewModelScope.launch { autoPlayProgress = progress }
				}

				override fun onEnd(runGeneration: Long) {
					val runner = created ?: return
					viewModelScope.launch {
						// Completion may have been queued before the same runner was restarted.
						if (runner !== autoPlayRunner || runGeneration != runner.runGeneration) return@launch
						firstPhrase.modeChanged(null)
						releaseAutoPlayPads()
						interruptedMode = null
						isAutoPlayPlaying = false
						autoPlayRunner?.practiceGuide = false
						autoPlayRunner?.stepMode = false
						isPracticeMode = false
						scbAutoPlay.setCheckedSilently(false)
						autoPlayControlVisible = false
						// keyLedExist, like switchPlayMode and both other platforms: an empty keyLed/
						// directory has a non-null table but no animations.
						restorePlaybackLights()
						refreshWatermark()
					}
				}
			})
		created = autoPlayRunner
	}

	// Section challenge

	private val soundsSettled = MutableStateFlow(false)

	/** What free play looked like when the challenge was opened. */
	private class FreePlay(val chain: Int, val feedbackLight: Boolean, val led: Boolean)
	private var freePlay: FreePlay? = null

	// Leave the existing playback scope untouched until the challenge is first used.
	val challenge: SectionChallenge by lazy { createChallenge() }

	private fun createChallenge() = SectionChallenge(viewModelScope, object : SectionChallenge.Host {
		override suspend fun findSection(): FoundSection? = withContext(Dispatchers.IO) {
			try {
				sections.find(unipack)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				Log.err("Section lookup failed", e)
				null
			}
		}

		override suspend fun prepare(found: FoundSection): SectionChallenge.Preparation {
			soundsSettled.first { it }
			val content = withContext(Dispatchers.IO) { checkSection(found) }
			if (content != SectionChallenge.Preparation.READY) return content
			// Returning to the screen reopens the output on another thread. A hidden screen keeps it
			// closed, so only the time the screen is shown counts toward giving up.
			var waited = 0
			while (waited < OUTPUT_WAIT_TRIES) {
				if (outputToken() != null) return SectionChallenge.Preparation.READY
				delay(OUTPUT_WAIT_MS)
				if (screenVisible) waited++
			}
			return SectionChallenge.Preparation.FAILED
		}

		override fun outputToken(): Int? = soundRunner?.outputToken()

		override fun silence() {
			silenceAllInputs()
			padInit()
		}

		override fun enter(found: FoundSection) {
			freePlay = FreePlay(chain.value, scbFeedbackLight.checked, scbLed.checked)
			if (playMode != PlayMode.None) switchPlayMode(PlayMode.None)
			freePlay?.let(::restoreLights)
			silence()
			toggleOptionWindow(false)
			chain.value = found.section.chain
			uiCallback?.updateTraceLogOverlay()
		}

		override suspend fun leave(): Boolean {
			val path = unipack.getPathString()
			val packThere = withContext(Dispatchers.IO) { File(path).isDirectory }
			freePlay?.let {
				chain.value = it.chain
				restoreLights(it)
			}
			freePlay = null
			return packThere
		}

		override fun left() {
			uiCallback?.updateTraceLogOverlay()
			refreshWatermark()
		}

		override fun dropTouches() {
			uiCallback?.cancelPadTouches()
		}

		override fun play(target: SectionTarget): Boolean {
			val c = chain.value
			unipack.soundPush(c, target.x, target.y, target.num)
			unipack.ledPush(c, target.x, target.y, target.num)
			if (soundRunner?.soundOn(target.x, target.y, followWormhole = false) != true) return false
			playSession.playTriggered(PlayTrigger.PAD, InputSource.SCREEN)
			if (scbFeedbackLight.isChecked()) {
				channelManager.add(target.x, target.y, Channel.PRESSED, ChannelManager.NO_COLOR, LED_RED)
				uiCallback?.setLedPad(target.x, target.y)
			}
			ledRunner?.eventOn(target.x, target.y, SystemClock.elapsedRealtime())
			return true
		}

		override fun release(x: Int, y: Int) {
			soundRunner?.soundOff(x, y)
			ledRunner?.eventOff(x, y, SystemClock.elapsedRealtime())
			channelManager.remove(x, y, Channel.PRESSED)
			uiCallback?.setLedPad(x, y)
		}

		override fun requestOutput(): Boolean = acquirePlaybackAudio()

		override fun closeScreen() {
			uiCallback?.closeScreen()
		}
	})

	private fun restoreLights(state: FreePlay) {
		if (scbFeedbackLight.checked != state.feedbackLight) scbFeedbackLight.forceSetChecked(state.feedbackLight)
		if (scbLed.checked != state.led) scbLed.forceSetChecked(state.led)
	}

	/** Whether the section is still what was listed, and every sound it needs is loaded. */
	private fun checkSection(found: FoundSection): SectionChallenge.Preparation {
		val now = SectionCatalog.matchLayout(unipack, found.listing)?.section ?: return SectionChallenge.Preparation.NO_SECTION
		try {
			// The same files with other bytes: the copy on the device was damaged.
			if (SectionFingerprint.sounds(unipack, now) != found.listing.fingerprint.sounds) return SectionChallenge.Preparation.DAMAGED
		} catch (e: IOException) {
			Log.err("Section sounds could not be read", e)
			return SectionChallenge.Preparation.FAILED
		}
		val reasons = soundLoadReport?.failures.orEmpty().associate { it.file.absolutePath to it.reason }
		for (target in now.targets) {
			val sound = unipack.soundGet(now.chain, target.x, target.y, target.num) ?: return SectionChallenge.Preparation.NO_SECTION
			if (sound.id >= 0) continue
			return when (reasons[sound.file.absolutePath]) {
				SoundRunner.FailureReason.DECODE, SoundRunner.FailureReason.UNREADABLE -> SectionChallenge.Preparation.DAMAGED
				else -> SectionChallenge.Preparation.FAILED
			}
		}
		return SectionChallenge.Preparation.READY
	}

	fun autoMapping() = changeAutoPlay(restore = false)

	fun restoreAutoPlay() = changeAutoPlay(restore = true)

	private fun changeAutoPlay(restore: Boolean) {
		val folder = unipack as? UniPackFolder ?: return
		val file = folder.autoPlayFile ?: return
		if (autoMappingActive || challenge.active || (restore && !autoPlayBackupAvailable)) return

		autoMappingActive = true
		autoMappingProgress = 0
		switchPlayMode(PlayMode.None)
		autoPlayRunner?.stop()
		silenceAllInputs()
		interruptedMode = null
		isAutoPlayPlaying = false
		isPracticeMode = false
		scbAutoPlay.setCheckedSilently(false)
		autoPlayControlVisible = false

		val previousTable = folder.autoPlayTable
		viewModelScope.launch {
			val operation = Any()
			try {
				if (restore) {
					withContext(Dispatchers.IO) {
						autoPlayFiles.restore(file) { folder.reloadAutoPlay() }
					}
				} else {
					crashKeys.autoMappingStarted(operation)
					// A launcher return may cover PlayActivity with the pack list. Only pause media
					// reads when the whole app is hidden, so that return can still finish saving.
					autoMapper(folder).run(object : UniPackAutoMapper.Listener {
						override fun onGetWorkSize(size: Int) { autoMappingMax = size }
						override fun onProgress(progress: Int) { autoMappingProgress = progress }
					}, awaitScreenVisible = { appVisible.first { it } }) { folder.reloadAutoPlay() }
				}
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				folder.autoPlayTable = previousTable
				Log.err("Autoplay save failed", e)
				uiCallback?.showToast(if (restore) string.autoPlayRestoreFailed else string.autoMappingFailed)
				return@launch
			} finally {
				if (!restore) crashKeys.autoMappingFinished(operation)
				autoMappingActive = false
			}
			autoPlayBackupAvailable = true
			initAutoPlayRunner()
			challenge.packOpened()
			uiCallback?.showToast(if (restore) string.autoPlayRestored else string.autoMappingSaved)
		}
	}

	override fun onCleared() {
		firstPhrase.close()
		playSession.ended()
		autoPlayRunner?.stop()
		ledRunner?.stop()
		soundRunner?.destroy()
		// Left before its sounds began to load: what the main screen's preview kept for it is let go.
		if (soundRunner == null) AudioEngineOwnership.shared.releaseUnclaimed(SoundRunner.OboeEngine)
		chain.clearObserver()
		// Last, so a crash in the teardown above still reports the play window.
		crashKeys.screenClosed(this)
	}

	class Factory(
		private val unipackRepo: UnipackRepository,
		private val usage: UsageAnalytics,
		private val crashKeys: PlayCrashKeys,
		private val soundEngine: SoundRunner.Engine = SoundRunner.OboeEngine,
		private val firstPlayGuide: FirstPlayGuide? = null,
		private val sections: SectionCatalog = SectionCatalog(ListedSections.all),
	) : ViewModelProvider.Factory {
		@Suppress("UNCHECKED_CAST")
		override fun <T : ViewModel> create(modelClass: Class<T>): T {
			return PlayActivityViewModel(unipackRepo, usage, soundEngine, crashKeys = crashKeys, firstPlayGuide = firstPlayGuide, sections = sections) as T
		}
	}
}
