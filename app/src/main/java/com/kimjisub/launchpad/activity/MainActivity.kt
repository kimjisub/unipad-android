package com.kimjisub.launchpad.activity

import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.kimjisub.launchpad.ui.compose.MainTab
import com.kimjisub.launchpad.ui.compose.MainRailTools
import com.kimjisub.launchpad.ui.compose.StoreRailState
import com.kimjisub.launchpad.ui.compose.mainTabTransition
import com.kimjisub.launchpad.viewmodel.StoreGuideStep
import com.kimjisub.launchpad.viewmodel.StoreGuideStep.ChosenPack
import com.kimjisub.launchpad.viewmodel.StoreViewModel
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import org.koin.android.ext.android.inject
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.runtime.snapshotFlow
import com.kimjisub.launchpad.audio.PreviewPlatform
import com.kimjisub.launchpad.unipack.UniPackFolder
import com.kimjisub.launchpad.unipack.runner.AudioEngineOwnership
import com.kimjisub.launchpad.unipack.runner.PackPreview
import com.kimjisub.launchpad.unipack.runner.PackPreviewController
import com.kimjisub.launchpad.unipack.runner.PreviewTimeline
import com.kimjisub.launchpad.unipack.runner.SoundRunner
import kotlinx.coroutines.flow.distinctUntilChangedBy
import com.google.android.material.snackbar.Snackbar
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.kimjisub.launchpad.ui.compose.MainBrowseLayout
import com.kimjisub.launchpad.ui.compose.MainLibraryPanel
import com.kimjisub.launchpad.ui.compose.MainLoading
import com.kimjisub.launchpad.ui.compose.MainPackInfoPanel
import com.kimjisub.launchpad.ui.compose.MainPackRow
import com.kimjisub.launchpad.ui.compose.tabToPlay
import com.kimjisub.launchpad.ui.compose.MainRail
import com.kimjisub.launchpad.ui.compose.rememberResizeLazyListState
import com.kimjisub.launchpad.BuildConfig
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.R.string
import com.kimjisub.launchpad.adapter.UniPackItem
import com.kimjisub.launchpad.analytics.PackImportSource
import com.kimjisub.launchpad.ui.compose.AppUpdateActions
import com.kimjisub.launchpad.ui.compose.AppUpdateBadge
import com.kimjisub.launchpad.ui.compose.AppUpdateDialog
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.tool.ImportFailure
import com.kimjisub.launchpad.ui.compose.ImportProgressDialog
import com.kimjisub.launchpad.ui.compose.ImportResult
import com.kimjisub.launchpad.ui.compose.ImportResultDialog
import com.kimjisub.launchpad.ui.compose.DeletePackDialog
import com.kimjisub.launchpad.ui.compose.EmptyFolder
import com.kimjisub.launchpad.ui.compose.FolderDialogs
import com.kimjisub.launchpad.ui.compose.FolderNotice
import com.kimjisub.launchpad.ui.compose.FolderOverview
import com.kimjisub.launchpad.ui.compose.LibraryHeader
import com.kimjisub.launchpad.ui.compose.PickBar
import com.kimjisub.launchpad.ui.compose.PickPackRow
import com.kimjisub.launchpad.ui.compose.listEndPadding
import com.kimjisub.launchpad.ui.compose.SearchField
import com.kimjisub.launchpad.ui.compose.guideTarget
import com.kimjisub.launchpad.ui.compose.ZipFolderDialog
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.compose.configureSearchWindowInsets
import com.kimjisub.launchpad.ui.compose.focusRing
import com.kimjisub.launchpad.ui.compose.rememberZipPicker
import com.kimjisub.launchpad.midi.MidiConnection.controller
import com.kimjisub.launchpad.midi.MidiConnection.driver
import com.kimjisub.launchpad.midi.MidiConnection.removeController
import com.kimjisub.launchpad.midi.controller.MidiController
import com.kimjisub.launchpad.network.Networks.FirebaseManager
import com.kimjisub.launchpad.manager.AppUpdatePrompter
import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.manager.AppUpdateSchedule
import com.kimjisub.launchpad.manager.AppUpdateSource
import com.kimjisub.launchpad.manager.OtherScreens
import com.kimjisub.launchpad.manager.PlayAppUpdateSource
import com.kimjisub.launchpad.manager.PreferenceAppUpdateStore
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.tool.ListCursor
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.PackSearch
import com.kimjisub.launchpad.tool.UniPackImporter
import com.kimjisub.launchpad.tool.splitties.browse
import com.kimjisub.launchpad.tool.splitties.openPlayStorePage
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel
import com.kimjisub.launchpad.viewmodel.LibraryFoldersViewModel.Place
import com.kimjisub.launchpad.viewmodel.MainPackPanelViewModel
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors


class MainActivity : BaseActivity() {

	companion object {
		private const val STATE_TAB = "main_tab"
		private const val STATE_PLACE = "library_place"
		private const val PACK_STRUCTURE_URL = "https://unipad.io/docs/unipack"

		/** The released app. The test build has its own id, no store page and no in-app update. */
		private const val STORE_APP_ID = "com.kimjisub.launchpad"

		/** How much of auto play a preview reads: its length, and as much again for sounds that cannot be read. */
		private const val PREVIEW_READ_MS = PackPreview.LENGTH_MS * 2

		/** Same filter as iOS (.zip); picking an MP3 used to fail deep inside zip4j. */
		private val PACK_ZIP_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

		/** Device tests put Play's fake update manager here before the list opens. */
		@VisibleForTesting
		var appUpdateSourceForTest: ((ActivityResultLauncher<IntentSenderRequest>) -> AppUpdateSource)? = null

		/** Device tests hold the first read of the library here to see the screen before it ends. */
		@VisibleForTesting
		var firstReadHoldForTest: java.util.concurrent.CountDownLatch? = null
	}

	// Compose state
	// The first-play guide is still owed; read again wherever something may have ended it or asked for it.
	private var guideDue by mutableStateOf(false)
	private val storeGuideTargets = StoreGuideTargets()
	// The tour's step on this screen, once the play screen has shown its part.
	private var mainTour by mutableStateOf<FeatureStep?>(null)
	// They asked for another song, so the tour lets them look for one first.
	private var findingSongs by mutableStateOf(false)
	private val unipackList = mutableStateListOf<UniPackItem>()
	private var selectedItem by mutableStateOf<UniPackItem?>(null)
	private var lastPlayPath by mutableStateOf<String?>(null)
	private var listRefreshing by mutableStateOf(false)
	private var deletingPack by mutableStateOf(false)
	private val listBusy get() = listRefreshing || deletingPack
	// Set when a refresh is asked for while one is reading; that one may have read the folders too early.
	private var refreshAgain = false
	// Set from the first play press until the list is back, so a double press opens one play screen.
	private var playOpening = false
	private var scrollToTopTrigger by mutableIntStateOf(0)
	// How many times this screen has read the pack folders; device tests count it.
	private var listReads by mutableIntStateOf(0)
	private var scrollToCenterIndex by mutableIntStateOf(-1)
	private var scrollToCenterTrigger by mutableIntStateOf(0)
	private var currentSort by mutableStateOf<Pair<MainTotalPanelViewModel.SortMethod, Boolean>?>(null)
	private var importingState by mutableStateOf(false)
	private var importResult by mutableStateOf<ImportResult?>(null)
	// The pack just imported, until its result is closed and the list has it.
	private var importedPath: String? = null
	private var deleteTargetItem by mutableStateOf<UniPackItem?>(null)
	private val deletion by lazy {
		PackDeletion<UniPackItem>(
			scope = lifecycleScope,
			io = Dispatchers.IO,
			delete = { ws.deleteUnipack(it.unipack) == WorkspaceManager.DeleteResult.DELETED },
			onBusyChange = { busy ->
				deletingPack = busy
				if (busy) selectedItem = null else {
					store.onLibraryChanged()
					update()
				}
			},
		)
	}
	private var searchOpen by mutableStateOf(false)
	private var searchQuery by mutableStateOf("")
	private var resumed by mutableStateOf(false)
	// Until the first read the list is empty without meaning there are no packs.
	private var listLoaded by mutableStateOf(false)

	/**
	 * Whether the library has been read, so the screen shows the packs or the guide, and no read is
	 * running that would bring the list back to its top when it ends.
	 */
	@get:VisibleForTesting
	val libraryRead: Boolean get() = listLoaded && !listRefreshing
	private var otherScreens: OtherScreens? = null

	// Pack preview: the chosen row plays the opening of its pack's auto play.
	private var previewDisplay by mutableStateOf(PackPreviewController.Display(null, PackPreviewController.State.HIDDEN))
	@get:VisibleForTesting
	val previewState: PackPreviewController.State get() = previewDisplay.state
	private val previewReader = Executors.newSingleThreadExecutor { Thread(it, "UniPadPreviewRead").apply { isDaemon = true } }
	private var preview: PackPreviewController? = null
	// Set while a Launchpad key moves the choice, so the preview waits for the choice to rest.
	private var choosingByLaunchpad = false
	// Set while the app chooses the pack just imported, which nobody asked to hear.
	private var choosingByApp = false
	private var mainTab by mutableStateOf(MainTab.LIBRARY)
	private var storeScrollTopTrigger by mutableIntStateOf(0)
	// Choosing the settings tab again closes the themes opened inside it.
	private var settingsTopTrigger by mutableIntStateOf(0)
	// Theme imports run in the settings tab's composition scope, which recreating the screen would cancel.
	private var themeImports by mutableIntStateOf(0)
	// The settings' move, backup or restore screen: null while closed, true while a transfer runs.
	private var transferScreen by mutableStateOf<Boolean?>(null)
	private var appUpdate: AppUpdatePrompter? = null

	private lateinit var folders: LibraryFoldersViewModel

	// The packs of the open list: all of them, the unfiled ones or those of one folder.
	private val placeList: List<UniPackItem> by derivedStateOf {
		unipackList.filter { folders.shows(it.unipack.getPathString()) }
	}

	// Filters the already-loaded list; typing never re-reads the pack folders.
	private val visibleList: List<UniPackItem> by derivedStateOf {
		PackSearch.filter(placeList, searchQuery) {
			listOf(it.unipack.title, it.unipack.producerName)
		}
	}

	// ViewModels
	private lateinit var totalPanelVM: MainTotalPanelViewModel
	private val catalog: StoreCatalog by inject()
	private val accounting: StoreDownloadAccounting by inject()
	// Held by this screen, not by the store tab, so downloads go on in the other tabs and while playing.
	private val store: StoreViewModel by lazy {
		ViewModelProvider(this, StoreViewModel.Factory(application, catalog, accounting, ws, p, usageAnalytics))[StoreViewModel::class.java]
	}
	private val notificationPermission = NotificationPermissionAsker(this)

	// Opened for a result: after the first phrase the person may ask for the store.
	private val playScreen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
		if (it.resultCode == PlayActivity.RESULT_FIND_SONGS) {
			openStore()
			findingSongs = true
		}
	}

	// Firebase
	private val fbStoreCount: FirebaseManager by lazy {
		val firebaseManager = FirebaseManager("storeCount")
		firebaseManager.setEventListener(object : ValueEventListener {
			override fun onDataChange(dataSnapshot: DataSnapshot) {
				val data: Long? = dataSnapshot.getValue(Long::class.java)
				val prev = p.prevStoreCount
				if (data != prev) {
					Log.test("Store count changed: $prev -> $data")
				}
			}

			override fun onCancelled(databaseError: DatabaseError) {}
		})
		firebaseManager
	}

	// MIDI controller
	private val midiController: MidiController by lazy {
		object : MidiController() {
			override fun onAttach() {
				Log.driverCycle("MainActivity onConnected()")
				driver.sendClearLed()
				updateLP()
			}

			override fun onDetach() {
				Log.driverCycle("MainActivity onDisconnected()")
			}

			override fun onPadTouch(x: Int, y: Int, upDown: Boolean, velocity: Int) {
				if (!((x == 3 || x == 4) && (y == 3 || y == 4))) {
					if (upDown) driver.sendPadLed(
						x, y, intArrayOf(40, 61).random()
					) else driver.sendPadLed(x, y, 0)
				}
			}

			override fun onFunctionKeyTouch(f: Int, upDown: Boolean) {
				// The keys move through the pack list, so they wait while another tab is open.
				if (mainTab != MainTab.LIBRARY) return
				if (f == 0 && upDown) prev()
				else if (f == 1 && upDown) next()
				else if (f == 2 && upDown) currentClick()
			}

			override fun onChainTouch(c: Int, upDown: Boolean) {}

			override fun onUnknownEvent(cmd: Int, sig: Int, note: Int, velocity: Int) {
				if ((cmd == 7) && (sig == 46) && (note == 0) && (velocity == -9)) updateLP()
			}
		}
	}

	// Keep both the work and its result until the user closes the result dialog.
	override fun fontScaleRecreateBlocked() =
		importingState || deletingPack || importResult != null || deletion.failed != null || themeImports > 0 ||
			transferScreen != null

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		turnWithDeviceOnCoverScreen()
		configureSearchWindowInsets(window)
		savedInstanceState?.getString(STATE_TAB)?.let { saved ->
			mainTab = MainTab.entries.firstOrNull { it.name == saved } ?: MainTab.LIBRARY
		}
		if (mainTab == MainTab.STORE) {
			store.open()
		}

		folders = ViewModelProvider(this, LibraryFoldersViewModel.Factory(ws.packFolders))[LibraryFoldersViewModel::class.java]
		if (folders.organization == null) folders.restore(savedInstanceState?.getString(STATE_PLACE))
		folders.onPlaceChange = ::onPlaceChange
		folders.onPickingStart = { deselect() }
		folders.onStale = { update(keepPosition = true) }

		totalPanelVM = ViewModelProvider(
			this,
			MainTotalPanelViewModel.Factory(application, p, ws)
		)[MainTotalPanelViewModel::class.java]

		// The saved sort arrives while attaching; onResume reads the list with it.
		totalPanelVM.onSortChanged = { sort, order ->
			currentSort = Pair(sort, order)
			if (resumed) update()
		}

		otherScreens = OtherScreens.install(application, MainActivity::class.java)
		preview = PackPreviewController(
			platform = PreviewPlatform(applicationContext),
			read = { path -> PreviewTimeline.of(UniPackFolder(File(path)).loadForPreview(), PREVIEW_READ_MS) },
			background = previewReader,
			main = PreviewPlatform.MainThread(),
			newPlayer = { timeline, listener -> PackPreview(timeline, SoundRunner.OboeEngine, listener) },
			onChange = { previewDisplay = it },
		)
		// A pack moved out of the open folder is no longer chosen, like one the search leaves out.
		lifecycleScope.launch {
			snapshotFlow { folders.organization }.collect { if (listLoaded) dropSelectionOutsideResults() }
		}
		// Every change of the chosen pack, however it came, reaches the preview the same way.
		lifecycleScope.launch {
			snapshotFlow { selectedItem?.unipack }
				.distinctUntilChangedBy { it?.getPathString() }
				.collect(::tellPreview)
		}
		val updateConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
			appUpdate?.onConsentResult(it.resultCode)
		}
		appUpdate = createAppUpdateSource(updateConsent)?.let { source ->
			AppUpdatePrompter(
				source = source,
				schedule = AppUpdateSchedule(PreferenceAppUpdateStore(applicationContext)),
				scope = lifecycleScope,
				isSafe = { canShowAppUpdate() },
				openStore = { openPlayStorePage(STORE_APP_ID) },
			)
		}

		setContent {
			UniPadTheme {
				val packPicker = rememberZipPicker(ActivityResultContracts.OpenDocument(), PACK_ZIP_TYPES, ::importUniPack)
				ZipFolderDialog(packPicker)
				val pickPack = {
					if (!packPicker.launch()) {
						Toast.makeText(this@MainActivity, string.picker_unavailable, Toast.LENGTH_LONG).show()
					}
				}
				MainScreen(
					onStoreClick = ::openStore,
					onLoadUniPackClick = pickPack,
					onItemClick = { item -> togglePlay(item) },
					onPlayClick = { item -> pressPlay(item) },
				)

				if (importingState) {
					ImportProgressDialog()
				}

				importResult?.let { result ->
					ImportResultDialog(
						result = result,
						onDismiss = {
							importResult = null
							showImported()
						},
						onPlayNow = { success ->
							importResult = null
							importedPath = null
							playUniPack(success.folder.path)
						},
						onPickAnother = {
							importResult = null
							pickPack()
						},
						onOpenPackStructure = { browse(PACK_STRUCTURE_URL) },
					)
				}

				appUpdate?.let { prompter ->
					val state = prompter.state.collectAsState().value
					val dialog = state.dialog
					if (dialog != null && listInFront()) AppUpdateDialog(dialog, appUpdateActions(prompter), state.card)
				}

				FolderDialogs(folders) { path -> visibleItem(path)?.let(::showDeleteConfirmation) }

				deleteTargetItem?.let { item ->
					DeletePackDialog(
						title = item.unipack.displayTitle,
						onDelete = {
							deleteTargetItem = null
							deletion.start(item)
						},
						onDismiss = { deleteTargetItem = null },
					)
				}

				if (deletion.failed != null) {
					AppAlertDialog(
						onDismissRequest = deletion::dismiss,
						title = { Text(stringResource(string.deleteFailed)) },
						confirmButton = {
							TextButton(onClick = deletion::retry) {
								Text(stringResource(string.update_retry))
							}
						},
						dismissButton = {
							TextButton(onClick = deletion::dismiss) {
								Text(stringResource(string.update_close))
							}
						},
					)
				}
			}
		}
	}

	// List management

	/** Reads the pack folders again; the list goes back to its top unless [keepPosition]. */
	private fun update(keepPosition: Boolean = false) {
		if (listBusy) {
			refreshAgain = true
			return
		}
		refreshAgain = false
		listRefreshing = true
		val firstRead = !listLoaded

		lifecycleScope.launch(Dispatchers.IO) {
			if (firstRead) firstReadHoldForTest?.await(30, java.util.concurrent.TimeUnit.SECONDS)
			// Before the scan, so packs moved out of the old "Unipad" folder appear in this refresh.
			ws.migrateOldAppStorageFolder()
			withContext(Dispatchers.Main) { totalPanelVM.update() }
			val newList = ws.getUnipacks()
			val paths = newList.map { it.unipack.getPathString() }
			folders.register(paths)
			firstPlayGuide.settle(newList.size)

			val comparator: Comparator<UniPackItem> = currentSort?.let { sort ->
				Comparator { a, b ->
					sort.first.comparator.compare(a, b) * if (p.sortOrder) 1 else -1
				}
			} ?: Comparator { _, _ -> 0 }

			val sorted = try {
				newList
					.distinctBy { it.unipack.getPathString() }
					.sortedWith(comparator)
			} catch (e: RuntimeException) {
				Log.err("List sort failed", e)
				newList
			}

			withContext(Dispatchers.Main) {
				val selectedPath = selectedItem?.unipack?.getPathString()
				unipackList.clear()
				unipackList.addAll(sorted)
				folders.onLibraryRead(paths)

				if (selectedPath != null) {
					selectedItem = unipackList.firstOrNull { it.unipack.getPathString() == selectedPath }
					if (selectedItem == null) lastPlayPath = null
				}
				if (unipackList.isEmpty()) closeSearch() else dropSelectionOutsideResults()

				if (!keepPosition) scrollToTopTrigger++
				listReads++
				readGuide()
				listLoaded = true
				listRefreshing = false
				showImported()
				if (refreshAgain) update()
			}
		}
	}

	private fun togglePlay(target: UniPackItem?, scrollToCenter: Boolean = false) {
		if (target == null) {
			selectedItem = null
			return
		}

		val path = target.unipack.getPathString()
		val index = visibleList.indexOfFirst { it.unipack.getPathString() == path }
		if (index == -1) return

		if (selectedItem?.unipack?.getPathString() == path) {
			selectedItem = null
		} else {
			lastPlayPath = path
			selectedItem = target
			if (scrollToCenter) {
				scrollToCenterIndex = index
				scrollToCenterTrigger++
			}
		}
		showSelectLPUI()
	}

	private fun pressPlay(item: UniPackItem) = playUniPack(item.unipack.getPathString())

	private fun playUniPack(path: String) {
		if (playOpening) return
		playOpening = true
		findingSongs = false
		preview?.handOver(path)
		playScreen.launch(Intent(this, PlayActivity::class.java).apply { putExtra("path", path) })
	}

	private fun deselect(): Boolean {
		return if (selectedItem != null) {
			selectedItem = null
			showSelectLPUI()
			true
		} else false
	}

	private fun readGuide() {
		guideDue = firstPlayGuide.playTipDue
		mainTour = firstPlayGuide.tour?.takeIf { it.onMainScreen }
	}

	private fun nextTourStep() {
		firstPlayGuide.tour = FeatureStep.mainScreen.firstOrNull { it > (mainTour ?: return) }
		readGuide()
	}

	/** Closing it at any step ends the whole guide, the play screen's part too. A running download goes on. */
	private fun closeGuide() {
		firstPlayGuide.end()
		readGuide()
	}

	private fun openStore() {
		store.toggle(null)
		selectTab(MainTab.STORE)
	}

	// Tabs

	/**
	 * Opens [tab] beside the rail. Choosing the tab already open takes it back to its start: the top of
	 * its list.
	 */
	private fun selectTab(tab: MainTab) {
		// A running transfer cannot be left, as when it was a screen of its own.
		if (transferScreen == true) return
		if (tab == mainTab) {
			when (tab) {
				MainTab.LIBRARY -> scrollToTopTrigger++
				MainTab.STORE -> storeScrollTopTrigger++
				MainTab.SETTINGS -> settingsTopTrigger++
			}
			return
		}
		if (tab == MainTab.STORE) store.open()
		// The preview belongs to the library's chosen row: another tab ends it, as dragging the list does.
		if (tab != MainTab.LIBRARY) {
			preview?.stop()
			folders.leave()
		}
		mainTab = tab
		findingSongs = false
		// The settings offer to show the guide again.
		readGuide()
		// The settings may have moved the pack folder, as they could when they were a screen of their own.
		// Coming back to the library keeps the place in its list.
		if (tab == MainTab.LIBRARY) update(keepPosition = true)
		showSelectLPUI()
	}

	/**
	 * A pack the store received: plays it from the store tab, which the play screen returns to, or
	 * shows it chosen in the library. Until the library has read it, the library is shown as it is.
	 */
	private fun openStorePack(code: String, play: Boolean) {
		val item = unipackList.firstOrNull { it.unipack.id == code }
		if (play && item != null) {
			pressPlay(item)
			return
		}
		selectTab(MainTab.LIBRARY)
		if (item == null) return
		if (searchOpen) closeSearch()
		folders.reveal(item.unipack.getPathString())
		if (selectedItem?.unipack?.getPathString() != item.unipack.getPathString()) togglePlay(item, scrollToCenter = true)
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putString(STATE_TAB, mainTab.name)
		outState.putString(STATE_PLACE, folders.saved())
	}

	// MIDI navigation

	// Moves only within the packs shown, so the launchpad never picks a pack the list hides, and stays
	// out of the folders themselves and of picking packs.
	private fun cursor() =
		if (folders.browsing) ListCursor(visibleList.map { it.unipack.getPathString() }, lastPlayPath) else ListCursor(emptyList(), null)

	private fun visibleItem(path: String?): UniPackItem? =
		path?.let { visibleList.firstOrNull { item -> item.unipack.getPathString() == it } }

	private fun next() {
		visibleItem(cursor().next())?.let { chooseByLaunchpad(it) }
	}

	private fun prev() {
		visibleItem(cursor().prev())?.let { chooseByLaunchpad(it) }
	}

	private fun chooseByLaunchpad(item: UniPackItem) {
		val before = selectedItem?.unipack?.getPathString()
		choosingByLaunchpad = true
		togglePlay(item, scrollToCenter = true)
		// No change of choice reaches the preview, so the next one, perhaps by touch, must not count as this.
		if (selectedItem?.unipack?.getPathString() == before) choosingByLaunchpad = false
	}

	private fun tellPreview(chosen: UniPack?) {
		preview?.select(chosen?.getPathString(), chosen?.autoPlayExist == true, byTouch = !choosingByLaunchpad, byApp = choosingByApp)
		choosingByLaunchpad = false
		choosingByApp = false
	}

	private fun currentClick() {
		visibleItem(cursor().current())?.let { pressPlay(it) }
	}

	// Search

	private fun updateSearchQuery(query: String) {
		searchQuery = query
		scrollToTopTrigger++
		dropSelectionOutsideResults()
	}

	private fun toggleSearch() {
		if (searchOpen) return closeSearch()
		// The folders are not searched; a search started there looks through all packs.
		if (folders.place == Place.Overview) folders.open(Place.All)
		searchOpen = true
	}

	private fun closeSearch() {
		searchOpen = false
		if (searchQuery.isNotEmpty()) updateSearchQuery("")
	}

	private fun dropSelectionOutsideResults() {
		val path = selectedItem?.unipack?.getPathString()
		if (path != null && visibleItem(path) == null) {
			selectedItem = null
			lastPlayPath = null
		}
		showSelectLPUI()
	}

	// Folders

	/** Another list opened: nothing chosen, heard or searched in the last one goes on in it. */
	private fun onPlaceChange() {
		preview?.stop()
		selectedItem = null
		lastPlayPath = null
		closeSearch()
		scrollToTopTrigger++
		showSelectLPUI()
	}

	/** Shows the pack just imported, chosen, once its result is closed and the list has it, whichever comes last. */
	private fun showImported() {
		if (importResult != null) return
		val item = unipackList.firstOrNull { it.unipack.getPathString() == importedPath } ?: return
		importedPath = null
		val path = item.unipack.getPathString()
		val before = selectedItem?.unipack?.getPathString()
		if (searchOpen) closeSearch()
		folders.showImported(path, item.unipack.displayTitle)
		if (selectedItem?.unipack?.getPathString() != path) togglePlay(item, scrollToCenter = true)
		// As with the Launchpad: a choice that did not change must not make the next one, by touch, silent.
		choosingByApp = selectedItem?.unipack?.getPathString() != before
	}

	// UniPack import

	private fun importUniPack(unipackUri: Uri) {
		// A document provider may take time to return its name, before onImportStart.
		importingState = true
		UniPackImporter(
			context = applicationContext,
			uri = unipackUri,
			workspace = { ws.downloadWorkspace.file },
			onEventListener = object : UniPackImporter.OnEventListener {
				override fun onImportStart() {
					importingState = true
				}

				override fun onImportComplete(folder: File, unipack: UniPack, byteSize: Long) {
					importedPath = folder.path
					importResult = when (unipack.errorDetail) {
						null -> ImportResult.Success(folder, unipack, byteSize)
						else -> ImportResult.Warning(resources.getQuantityString(R.plurals.pack_issue_lines, unipack.issueLineCount, unipack.issueLineCount))
					}
					importingState = false
					// Warning packs are kept too and must appear without another resume.
					store.onLibraryChanged()
					update()
				}

				override fun onException(throwable: Throwable) {
					importResult = ImportResult.Error(ImportFailure.of(throwable))
					importingState = false
				}
			},
			usage = usageAnalytics.packImport(PackImportSource.FILE),
			scope = lifecycleScope,
			onPlaced = ws.packFolders::installed,
		)
	}

	// New version notice

	private fun createAppUpdateSource(consent: ActivityResultLauncher<IntentSenderRequest>): AppUpdateSource? {
		appUpdateSourceForTest?.let { return it(consent) }
		if (BuildConfig.APPLICATION_ID != STORE_APP_ID) return null
		return PlayAppUpdateSource(AppUpdateManagerFactory.create(applicationContext), consent)
	}

	/** What the person sees is the bare pack list: nothing selected, searched, imported or asked. */
	private fun listIdle(): Boolean =
		selectedItem == null && !searchOpen && !importingState && folders.dialog == null && folders.picking == null &&
			importResult == null && deleteTargetItem == null && deletion.failed == null

	/** The list is in front and nothing else of the app (play screen, file work) is alive. */
	private fun listInFront(): Boolean =
		mainTab == MainTab.LIBRARY && listIdle() && resumed && !listBusy && otherScreens?.anyAlive != true

	private fun canShowAppUpdate(state: AppUpdatePrompter.State? = appUpdate?.state?.value): Boolean =
		listInFront() && state?.dialog == null

	private fun appUpdateActions(prompter: AppUpdatePrompter) = AppUpdateActions(
		download = { prompter.dismissDialog(); prompter.download() },
		later = { prompter.dismissDialog(); prompter.later() },
		install = { prompter.dismissDialog(); prompter.install() },
		retry = { prompter.dismissDialog(); prompter.retry() },
		askStore = prompter::askStore,
		openStore = prompter::openStore,
		checkAgain = {
			prompter.dismissDialog()
			prompter.checkByHand()
		},
		dismissDialog = prompter::dismissDialog,
	)

	// Launchpad LED controller

	private fun updateLP() {
		showWatermark()
		showSelectLPUI()
	}

	private fun showSelectLPUI() {
		// A folder refresh may finish after another screen takes over the launchpad.
		if (controller !== midiController) return
		val cursor = if (mainTab == MainTab.LIBRARY) cursor() else ListCursor(emptyList(), null)
		if (cursor.hasPrev) driver.sendFunctionKeyLed(0, 63)
		else driver.sendFunctionKeyLed(0, 5)
		if (cursor.hasCurrent) driver.sendFunctionKeyLed(2, 61)
		else driver.sendFunctionKeyLed(2, 0)
		if (cursor.hasNext) driver.sendFunctionKeyLed(1, 63)
		else driver.sendFunctionKeyLed(1, 5)
	}

	private fun showWatermark() {
		driver.sendPadLed(3, 3, 61)
		driver.sendPadLed(3, 4, 40)
		driver.sendPadLed(4, 3, 40)
		driver.sendPadLed(4, 4, 61)
	}

	// Delete confirmation

	private fun showDeleteConfirmation(item: UniPackItem) {
		deleteTargetItem = item
	}

	// Activity lifecycle

	override fun onResume() {
		super.onResume()
		resumed = true
		playOpening = false
		// The play screen may have ended the guide.
		readGuide()
		// A play screen left before it took what the preview handed it (back while loading, a failed load).
		AudioEngineOwnership.shared.releaseUnclaimed(SoundRunner.OboeEngine)
		controller = midiController
		fbStoreCount.attachEventListener(true)
		update()
	}

	override fun onPause() {
		super.onPause()
		resumed = false
		preview?.stop()
		removeController(midiController)
		fbStoreCount.attachEventListener(false)
	}

	override fun onStop() {
		super.onStop()
		if (!isChangingConfigurations) folders.leave()
	}

	override fun onDestroy() {
		super.onDestroy()
		folders.onPlaceChange = {}
		folders.onPickingStart = {}
		folders.onStale = {}
		preview?.stop()
		previewReader.shutdown()
		appUpdate?.close()
		removeController(midiController)
	}

	// Compose UI

	@OptIn(ExperimentalComposeUiApi::class)
	@Composable
	private fun MainScreen(
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
		onItemClick: (UniPackItem) -> Unit,
		onPlayClick: (UniPackItem) -> Unit,
	) {
		val library = mainTab == MainTab.LIBRARY
		// Back leads from the store and the settings to the library, and from the library out of the app.
		// What is open inside a tab closes first: the later handler wins.
		BackHandler(enabled = !library) {
			selectTab(MainTab.LIBRARY)
		}
		BackHandler(enabled = mainTab == MainTab.STORE && store.selectedItem != null) {
			store.toggle(null)
		}
		// Back from the library can end this screen, and with it a store download running in its scope:
		// as the store's own screen did, it stays and says why.
		BackHandler(enabled = library && store.downloading) {
			Snackbar.make(findViewById(android.R.id.content), string.canNotQuitWhileDownloading, Snackbar.LENGTH_SHORT).show()
		}
		BackHandler(enabled = library && unipackList.isNotEmpty() && folders.canGoBack) {
			folders.back()
		}
		BackHandler(enabled = library && searchOpen) {
			closeSearch()
		}
		BackHandler(enabled = library && selectedItem != null) {
			deselect()
		}

		// A pack the store installed appears in the library without waiting for the next resume.
		val installed = store.installedCount
		LaunchedEffect(installed) {
			if (installed > 0) update(keepPosition = true)
		}
		LaunchedEffect(mainTab) {
			store.visible = mainTab == MainTab.STORE
		}
		val downloadingItem = store.storeItems.firstOrNull { it.downloading }
		val storeRail = when {
			downloadingItem != null -> StoreRailState.Downloading(downloadingItem.downloadFraction)
			store.failedWhileAway -> StoreRailState.Failed
			else -> StoreRailState.Idle
		}

		val barsAndCutout = WindowInsets.barsAndCutout
		val density = LocalDensity.current
		val tabStates = rememberSaveableStateHolder()
		Row(
			modifier = Modifier
				.fillMaxSize()
				.background(MaterialTheme.colorScheme.background)
				.belowCoverScreenCamera()
				.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal))
				.semantics { testTagsAsResourceId = true },
		) {
			MainRail(
				selectedTab = mainTab,
				onTabSelect = ::selectTab,
				tools = if (library) MainRailTools(
					canSearchAndSort = !(unipackList.isEmpty() && listLoaded),
					searchOpen = searchOpen,
					sortTitles = totalPanelVM.sortMethodTitleResList,
					sortMethod = totalPanelVM.sortMethod,
					sortDescending = totalPanelVM.sortOrder,
					onSearchClick = { toggleSearch() },
					onSortChoice = totalPanelVM::chooseSort,
					onImportClick = onLoadUniPackClick,
				) else null,
				store = storeRail,
				locked = transferScreen == true,
				tabTargets = storeGuideTargets.tabs,
				modifier = Modifier.windowInsetsPadding(barsAndCutout.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)),
			)
			AnimatedContent(
				targetState = mainTab,
				transitionSpec = { mainTabTransition(initialState, targetState, density) },
				label = "tab",
				modifier = Modifier.weight(1f).fillMaxHeight(),
			) { tab ->
				// Each tab keeps its scroll position and choices while another one is open.
				tabStates.SaveableStateProvider(tab.name) {
					when (tab) {
						MainTab.LIBRARY -> LibraryTab(onStoreClick, onLoadUniPackClick, onItemClick, onPlayClick)
						MainTab.STORE -> StoreContent(
							store = store,
							guideTargets = storeGuideTargets.takeIf { guideDue },
							onBackClick = null,
							onDownloadStarted = notificationPermission::askIfUnanswered,
							scrollTopKey = storeScrollTopTrigger,
							onPlayPack = { code -> openStorePack(code, play = true) },
							onShowInLibrary = { code -> openStorePack(code, play = false) },
							onImportClick = onLoadUniPackClick,
							modifier = Modifier.testTag("main_store"),
						)
						MainTab.SETTINGS -> SettingsContent(
							activity = this@MainActivity,
							prefManager = p,
							workspaceManager = ws,
							firstPlayGuide = firstPlayGuide,
							openStorage = false,
							onBackClick = null,
							topKey = settingsTopTrigger,
							onThemeImportCount = { themeImports += it },
							onTransferScreen = { transferScreen = it },
							modifier = Modifier.testTag("main_settings"),
						)
					}
				}
			}
		}
		StoreGuide(
			step = if (!guideDue || !listLoaded) null else StoreGuideStep.of(
				tab = mainTab,
				chosen = store.selectedItem?.let { ChosenPack(downloaded = it.downloaded, failed = it.failed) },
				downloading = store.downloading,
				libraryEmpty = unipackList.isEmpty(),
			),
			targets = storeGuideTargets,
			onClose = ::closeGuide,
		)
		// The settings are a step of their own; a search, folders being filled and a download are left alone.
		val tourInWay = !listLoaded || findingSongs || searchOpen || folders.picking != null || store.downloading
		MainTour(
			step = mainTour.takeIf { mainTab != MainTab.SETTINGS && !tourInWay },
			targets = storeGuideTargets,
			onNext = ::nextTourStep,
			onClose = ::closeGuide,
		)
	}

	/** The library tab: the pack list with its panel. */
	@Composable
	private fun LibraryTab(
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
		onItemClick: (UniPackItem) -> Unit,
		onPlayClick: (UniPackItem) -> Unit,
	) {
		val updateState = appUpdate?.state?.collectAsState()?.value
		val updateSafe = canShowAppUpdate(updateState)
		LaunchedEffect(updateSafe) {
			if (updateSafe) appUpdate?.onListReady()
		}
		val checkingUpdate = updateState?.checking == true
		val updateNotice: (@Composable () -> Unit)? = appUpdate?.let { prompter ->
			{
				AppUpdateBadge(updateState?.card?.takeIf { listIdle() }, enabled = updateSafe,
					onClick = prompter::openNotice, checking = checkingUpdate)
			}
		}
		val onCheckUpdateClick = appUpdate?.let { it::checkByHand }

		// The keyboard covers the panels rather than squeezing them, but the list's end takes it in so its
		// last rows can still be scrolled above it.
		val safeBottom = WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom)
		val listBottom = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
		val imeInsets = WindowInsets.ime
		val density = LocalDensity.current
		val keyboardVisible by remember(imeInsets, density) {
			derivedStateOf { imeInsets.getBottom(density) > 0 }
		}
		val searchKeyboardOpen = searchOpen && keyboardVisible
		// Tab from the chosen row goes straight to Play in the panel, not through the rest of the list.
		val playFocus = remember { FocusRequester() }
		val guidingActions: @Composable (Modifier) -> Unit = { modifier ->
			GuidingActions(
				onStoreClick = onStoreClick,
				onLoadUniPackClick = onLoadUniPackClick,
				keyboardOpen = searchKeyboardOpen,
				modifier = modifier,
			)
		}
		Box(modifier = Modifier.fillMaxSize()) {
			// Until the library is first read it is not known whether it has packs.
			if (!listLoaded) MainLoading()
			else MainBrowseLayout(
				bottomInsets = safeBottom,
				searchKeyboardOpen = searchKeyboardOpen,
				showPanel = folders.picking == null,
				panel = { modifier ->
					Crossfade(targetState = selectedItem, label = "panel", modifier = modifier.testTag("main_info_panel")) { item ->
						if (item == null) MainLibraryPanel(
							vm = totalPanelVM,
							updateNotice = updateNotice,
							onCheckUpdateClick = onCheckUpdateClick,
							checkingUpdate = checkingUpdate,
						) else {
							val packVM = remember(MainPackPanelViewModel.key(item.unipack)) {
								MainPackPanelViewModel.of(this@MainActivity, application, item.unipack)
							}
							MainPackInfoPanel(
								vm = packVM,
								onPlayClick = { onPlayClick(item) },
								onMenuClick = { folders.showPackMenu(item.unipack.getPathString(), item.unipack.displayTitle) },
								// Only the chosen pack's panel takes the focus, not the one fading out.
								playFocus = playFocus.takeIf { item == selectedItem },
								modifier = Modifier.testTag("main_detail_${item.unipack.id}"),
							)
						}
					}
				},
				list = { modifier, reachesBottom, panelUnder ->
					PackList(listBottom.takeIf { reachesBottom }, panelUnder, searchKeyboardOpen, guidingActions, onItemClick, playFocus, modifier)
				},
			)
		}
	}

	@OptIn(ExperimentalMaterial3Api::class)
	@Composable
	private fun PackList(
		listBottom: WindowInsets?,
		panelUnder: Boolean,
		searchKeyboardOpen: Boolean,
		guidingActions: @Composable (Modifier) -> Unit,
		onItemClick: (UniPackItem) -> Unit,
		playFocus: FocusRequester,
		modifier: Modifier,
	) {
		PullToRefreshBox(isRefreshing = listBusy, onRefresh = { update() }, modifier = modifier) {
			val listState = rememberResizeLazyListState(scrollToTopTrigger)
			// A finger dragging the list ends the preview; the Launchpad's own scrolling does not.
			LaunchedEffect(listState) {
				listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) preview?.stop() }
			}

			LaunchedEffect(scrollToCenterTrigger) {
				if (scrollToCenterIndex < 0) return@LaunchedEffect
				val visibleCount = listState.layoutInfo.visibleItemsInfo.size
				val targetIndex = maxOf(0, scrollToCenterIndex - visibleCount / 2)
				listState.animateScrollToItem(targetIndex)
			}

			// Without packs there is nothing to file: only the two ways to get some.
			val noPacks = unipackList.isEmpty()
			val picking = folders.picking
			val notice = folders.notice
			var noticeHeight by remember { mutableIntStateOf(0) }
			val bottom = listBottom?.asPaddingValues()?.calculateBottomPadding() ?: 0.dp
			val noticeSpace = if (notice == null) 0.dp else with(LocalDensity.current) { noticeHeight.toDp() }
			// The bar under the list while packs are picked takes the bottom inset instead of the list.
			val listPadding = PaddingValues(
				top = 4.dp,
				bottom = listEndPadding(12.dp + if (picking == null) bottom else 0.dp, noticeSpace),
			)
			Column {
				// In the little room over the search keyboard the results come first.
				if (!searchKeyboardOpen && !noPacks) LibraryHeader(folders, Modifier.padding(start = 4.dp, end = 8.dp, top = 8.dp))
				if (searchOpen) MainSearchField(panelUnder, searchKeyboardOpen)
				Box(Modifier.weight(1f)) {
					if (!noPacks && folders.place == Place.Overview) FolderOverview(folders, listPadding, Modifier.padding(start = 4.dp, end = 8.dp))
					else if (!noPacks && placeList.isEmpty()) EmptyFolder(
						onChoosePacks = folders.currentFolder?.let { { folders.startPickingInto(it) } },
						Modifier.padding(bottom = bottom),
					) else if (!noPacks && visibleList.isEmpty()) NoSearchResults(
						query = searchQuery,
						onClearClick = { updateSearchQuery("") },
						bottomInsets = listBottom ?: WindowInsets(0),
						modifier = Modifier.fillMaxSize(),
					) else LazyColumn(
						state = listState,
						contentPadding = listPadding,
						verticalArrangement = Arrangement.spacedBy(2.dp),
						modifier = Modifier.fillMaxSize().padding(start = 4.dp, end = 8.dp),
					) {
						items(
							visibleList,
							key = { it.unipack.getPathString() },
						) { item -> PackListRow(item, onItemClick, playFocus) }
						// What is received or imported is not put in a folder, so a folder does not offer it.
						if (noPacks || picking == null && folders.place !is Place.Folder) item(key = "_footer") {
							guidingActions(Modifier.padding(horizontal = 8.dp, vertical = 8.dp).guideTarget(storeGuideTargets.footer))
						}
					}
					if (notice != null) FolderNotice(
						notice,
						folders,
						Modifier
							.align(Alignment.BottomCenter)
							.padding(start = 4.dp, end = 8.dp, bottom = 8.dp + bottom)
							.onSizeChanged { noticeHeight = it.height },
					)
				}
				if (picking != null) PickBar(folders, Modifier.padding(start = 4.dp, end = 8.dp, bottom = bottom))
			}
		}
	}

	@Composable
	private fun PackListRow(item: UniPackItem, onItemClick: (UniPackItem) -> Unit, playFocus: FocusRequester) {
		val path = item.unipack.getPathString()
		val isError = item.unipack.criticalError
		val title = if (isError) stringResource(string.errOccur) else item.unipack.displayTitle
		val producer = if (isError) path else item.unipack.producerName
		// All packs says where each is filed, once there are folders at all.
		val folder = if (folders.place != Place.All || !folders.hasFolders) null
		else folders.folderOf(path)?.name ?: stringResource(string.folders_unfiled)
		folders.picking?.let { picking ->
			PickPackRow(
				title, producer, folder,
				picked = path in picking.packs,
				onToggle = { folders.togglePick(path) },
				modifier = Modifier.testTag("main_pick_${item.unipack.id}"),
			)
			return
		}
		val ent by item.unipackENT.observeAsState()
		val selected = selectedItem?.unipack?.getPathString() == path
		MainPackRow(
			title = title,
			producer = producer,
			hasLed = item.unipack.keyLedExist,
			hasAutoPlay = item.unipack.autoPlayExist,
			isBookmarked = ent?.bookmark == true,
			isError = isError,
			selected = selected,
			onClick = { onItemClick(item) },
			preview = previewDisplay.state.takeIf { selected && previewDisplay.path == path },
			onPreviewClick = { preview?.toggle() },
			folder = folder,
			modifier = Modifier
				.testTag("main_pack_${item.unipack.id}")
				.then(if (selected) Modifier.onPreviewKeyEvent { tabToPlay(it, playFocus) } else Modifier),
		)
	}

	/**
	 * The search field takes focus and the keyboard when it opens. Moving the list to the other
	 * arrangement ([panelUnder] changes) clears its focus, so a field that had focus takes it back,
	 * with the keyboard only if the keyboard was open ([keyboardOpen]): one the user put away stays
	 * away. What the move took is read while composing the move, before the move clears it, and is
	 * kept until it is given back, so a second move before the first is answered does not lose it.
	 */
	@Composable
	private fun MainSearchField(panelUnder: Boolean, keyboardOpen: Boolean, modifier: Modifier = Modifier) {
		val focusRequester = remember { FocusRequester() }
		val keyboard = LocalSoftwareKeyboardController.current
		var focused by remember { mutableStateOf(false) }
		val held = remember { TakenByMove() }
		val takenByMove = remember(panelUnder) { held.apply { if (focused) withKeyboard = keyboardOpen } }
		SearchField(
			query = searchQuery,
			onQueryChange = { updateSearchQuery(it) },
			modifier = modifier
				.fillMaxWidth()
				.padding(start = 4.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)
				.onFocusChanged { focused = it.hasFocus }
				.focusRequester(focusRequester),
		)
		LaunchedEffect(Unit) {
			focusRequester.requestFocus()
			keyboard?.show()
		}
		LaunchedEffect(panelUnder) {
			val keyboardWasOpen = takenByMove.withKeyboard ?: return@LaunchedEffect
			takenByMove.withKeyboard = null
			focusRequester.requestFocus()
			// Taking focus brings the keyboard up by itself; asking in the same frame keeps it down.
			if (keyboardWasOpen) keyboard?.show() else keyboard?.hide()
		}
	}

	/** Focus a move of the search field took away: null when none, otherwise whether the keyboard was open. */
	private class TakenByMove(var withKeyboard: Boolean? = null)

	@Composable
	private fun NoSearchResults(
		query: String,
		onClearClick: () -> Unit,
		bottomInsets: WindowInsets,
		modifier: Modifier = Modifier,
	) {
		BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
			Column(
				modifier = Modifier
					.verticalScroll(rememberScrollState())
					.fillMaxWidth()
					.heightIn(min = maxHeight)
					.windowInsetsPadding(bottomInsets)
					.padding(16.dp),
				horizontalAlignment = Alignment.CenterHorizontally,
				verticalArrangement = Arrangement.Center,
			) {
				Icon(
					imageVector = Icons.Filled.Search,
					contentDescription = null,
					modifier = Modifier.size(40.dp),
					tint = Gray1,
				)
				Spacer(Modifier.size(12.dp))
				Text(
					text = stringResource(string.main_search_no_results, query.trim()),
					fontSize = 14.sp,
					color = Gray1,
					textAlign = TextAlign.Center,
				)
				Spacer(Modifier.size(12.dp))
				TextButton(
					onClick = onClearClick,
					modifier = Modifier.background(
						MaterialTheme.colorScheme.surfaceContainerHighest,
						RoundedCornerShape(8.dp),
					),
				) {
					Text(
						text = stringResource(string.main_search_clear),
						fontSize = 13.sp,
						color = MaterialTheme.colorScheme.onBackground,
					)
				}
			}
		}
	}

	private data class GuidingAction(val icon: Int, val text: String, val tag: String, val onClick: () -> Unit)

	@Composable
	private fun GuidingActions(
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
		modifier: Modifier = Modifier,
		keyboardOpen: Boolean = false,
	) {
		val actions = buildList {
			add(GuidingAction(R.drawable.baseline_shopping_basket_white_24, stringResource(string.guide_download_new), "main_get_packs", onStoreClick))
			add(GuidingAction(R.drawable.baseline_folder_open_white_24, stringResource(string.guide_import_external), "main_open_file", onLoadUniPackClick))
		}
		if (keyboardOpen) {
			// Full-width rows avoid tall, wrapped labels in the short viewport above the keyboard.
			Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				actions.forEach { action ->
					GuidingChip(action, Modifier.fillMaxWidth(), horizontal = true)
				}
			}
		} else {
			Row(
				modifier = modifier.fillMaxWidth().height(IntrinsicSize.Min),
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				actions.forEach { action -> GuidingChip(action, Modifier.weight(1f).fillMaxHeight()) }
			}
		}
	}

	@Composable
	private fun GuidingChip(action: GuidingAction, modifier: Modifier, horizontal: Boolean = false) {
		val chipModifier = modifier
			.testTag(action.tag)
			.background(
				MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
				RoundedCornerShape(8.dp),
			)
			.focusRing()
			.clickable(onClick = action.onClick)
			.padding(horizontal = 10.dp, vertical = 10.dp)
		val icon: @Composable () -> Unit = {
			Icon(painterResource(action.icon), contentDescription = null, modifier = Modifier.size(18.dp), tint = Gray1)
		}
		val label: @Composable () -> Unit = {
			Text(text = action.text, fontSize = 11.sp, color = Gray1, textAlign = if (horizontal) TextAlign.Start else TextAlign.Center)
		}
		if (horizontal) {
			Row(modifier = chipModifier, verticalAlignment = Alignment.CenterVertically) {
				icon()
				Spacer(Modifier.size(6.dp))
				label()
			}
		} else {
			Column(modifier = chipModifier, horizontalAlignment = Alignment.CenterHorizontally) {
				icon()
				Spacer(Modifier.size(6.dp))
				label()
			}
		}
	}

}
