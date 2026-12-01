package com.kimjisub.launchpad.activity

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
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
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
import com.kimjisub.launchpad.ui.compose.ImportProgressDialog
import com.kimjisub.launchpad.ui.compose.ImportResult
import com.kimjisub.launchpad.ui.compose.ImportResultDialog
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import com.kimjisub.launchpad.ui.compose.MainLayout
import com.kimjisub.launchpad.ui.compose.MainLibraryInfoDialog
import com.kimjisub.launchpad.ui.compose.MainLibrarySummary
import com.kimjisub.launchpad.ui.compose.MainPackManageDialog
import com.kimjisub.launchpad.ui.compose.MainPackRow
import com.kimjisub.launchpad.ui.compose.MainQuickActions
import com.kimjisub.launchpad.ui.compose.MainSidebar
import com.kimjisub.launchpad.ui.compose.MainTouchTarget
import com.kimjisub.launchpad.ui.compose.SelectedPackSummary
import com.kimjisub.launchpad.ui.compose.SidePanelButton
import com.kimjisub.launchpad.ui.compose.rememberPackFeatureColumnWidth
import com.kimjisub.launchpad.ui.compose.SearchField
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
import com.kimjisub.launchpad.ui.theme.Red
import com.kimjisub.launchpad.ui.theme.SkyBlue
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.viewmodel.MainPackPanelViewModel
import com.kimjisub.launchpad.viewmodel.MainTotalPanelViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.activities.start
import java.io.File


class MainActivity : BaseActivity() {

	companion object {
		private const val GET_STARTED_URL = "https://unipad.io/docs/get-started"

		private val SEARCH_HEIGHT = 56.dp
		private val KEYBOARD_TOP_GAP = 4.dp
		private val MainHeadingText = Color(0xFFEDF3FC)
		private val MainHintText = Color(0xFFFFB95E)

		/** The released app. The test build has its own id, no store page and no in-app update. */
		private const val STORE_APP_ID = "com.kimjisub.launchpad"

		/** Same filter as iOS (.zip); picking an MP3 used to fail deep inside zip4j. */
		private val PACK_ZIP_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

		/** Device tests put Play's fake update manager here before the list opens. */
		@VisibleForTesting
		var appUpdateSourceForTest: ((ActivityResultLauncher<IntentSenderRequest>) -> AppUpdateSource)? = null
	}

	// Compose state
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
	private var scrollToCenterIndex by mutableIntStateOf(-1)
	private var scrollToCenterTrigger by mutableIntStateOf(0)
	private var currentSort by mutableStateOf<Pair<MainTotalPanelViewModel.SortMethod, Boolean>?>(null)
	private var importingState by mutableStateOf(false)
	private var importResult by mutableStateOf<ImportResult?>(null)
	private var deleteTargetItem by mutableStateOf<UniPackItem?>(null)
	private var deleteFailed by mutableStateOf(false)
	private var searchOpen by mutableStateOf(false)
	private var searchFocused by mutableStateOf(false)
	private var manageOpen by mutableStateOf(false)
	private var libraryInfoOpen by mutableStateOf(false)
	private var searchQuery by mutableStateOf("")
	private var resumed by mutableStateOf(false)
	private var otherScreens: OtherScreens? = null
	private var appUpdate: AppUpdatePrompter? = null

	// Filters the already-loaded list; typing never re-reads the pack folders.
	private val visibleList: List<UniPackItem> by derivedStateOf {
		PackSearch.filter(unipackList.toList(), searchQuery) {
			listOf(it.unipack.title, it.unipack.producerName)
		}
	}

	// ViewModels
	private lateinit var totalPanelVM: MainTotalPanelViewModel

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

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		configureSearchWindowInsets(window)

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
				MainScreen(
					onSettingsClick = {
						startActivity(Intent(applicationContext, SettingsActivity::class.java))
					},
					onStoreClick = {
						startActivity(Intent(applicationContext, FBStoreActivity::class.java))
					},
					onLoadUniPackClick = {
						if (!packPicker.launch()) {
							Toast.makeText(this@MainActivity, string.picker_unavailable, Toast.LENGTH_LONG).show()
						}
					},
					onRestoreClick = {
						startActivity(
							Intent(applicationContext, SettingsActivity::class.java).apply {
								putExtra(SettingsActivity.EXTRA_INITIAL_CATEGORY, SettingsActivity.CATEGORY_STORAGE)
								putExtra(SettingsActivity.EXTRA_HIGHLIGHT_BACKUP, true)
							}
						)
					},
					onItemClick = { item -> togglePlay(item) },
					onPlayClick = { item -> pressPlay(item) },
				)

				if (importingState) {
					ImportProgressDialog()
				}

				importResult?.let { result ->
					ImportResultDialog(
						result = result,
						onDismiss = { importResult = null },
						onPlayNow = { success ->
							importResult = null
							playUniPack(success.folder.path)
						},
					)
				}

				appUpdate?.let { prompter ->
					val state = prompter.state.collectAsState().value
					val dialog = state.dialog
					if (dialog != null && listInFront()) AppUpdateDialog(dialog, appUpdateActions(prompter), state.card)
				}

				deleteTargetItem?.let { item ->
					AppAlertDialog(
						onDismissRequest = { deleteTargetItem = null },
						title = { Text(stringResource(string.warning)) },
						text = { Text(stringResource(string.doYouWantToDeleteUniPack)) },
						confirmButton = {
							TextButton(onClick = {
								deleteTargetItem = null
								selectedItem = null
								deletingPack = true
								lifecycleScope.launch(Dispatchers.IO) {
									val result = ws.deleteUnipack(item.unipack)
									withContext(Dispatchers.Main) {
										deletingPack = false
										deleteFailed = result != WorkspaceManager.DeleteResult.DELETED
										update()
									}
								}
							}) {
								Text(stringResource(string.accept))
							}
						},
						dismissButton = {
							TextButton(onClick = { deleteTargetItem = null }) {
								Text(stringResource(string.cancel))
							}
						},
					)
				}

				if (deleteFailed) {
					AppAlertDialog(
						onDismissRequest = { deleteFailed = false },
						title = { Text(stringResource(string.error)) },
						text = { Text(stringResource(string.errOccur)) },
						confirmButton = {
							TextButton(onClick = { deleteFailed = false }) {
								Text(stringResource(android.R.string.ok))
							}
						},
					)
				}
			}
		}
	}

	// List management

	private fun update() {
		if (listBusy) {
			refreshAgain = true
			return
		}
		refreshAgain = false
		listRefreshing = true

		lifecycleScope.launch(Dispatchers.IO) {
			// Before the scan, so packs moved out of the old "Unipad" folder appear in this refresh.
			ws.migrateOldAppStorageFolder()
			withContext(Dispatchers.Main) { totalPanelVM.update() }
			val newList = ws.getUnipacks()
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

				if (selectedPath != null) {
					selectedItem = unipackList.firstOrNull { it.unipack.getPathString() == selectedPath }
					if (selectedItem == null) lastPlayPath = null
				}
				if (unipackList.isEmpty()) closeSearch() else dropSelectionOutsideResults()

				scrollToTopTrigger++
				listRefreshing = false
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
		start<PlayActivity> {
			putExtra("path", path)
		}
	}

	private fun deselect(): Boolean {
		return if (selectedItem != null) {
			selectedItem = null
			showSelectLPUI()
			true
		} else false
	}

	// MIDI navigation

	// Moves only within the search results, so the launchpad never picks a pack the list hides.
	private fun cursor() = ListCursor(visibleList.map { it.unipack.getPathString() }, lastPlayPath)

	private fun visibleItem(path: String?): UniPackItem? =
		path?.let { visibleList.firstOrNull { item -> item.unipack.getPathString() == it } }

	private fun next() {
		visibleItem(cursor().next())?.let { togglePlay(it, scrollToCenter = true) }
	}

	private fun prev() {
		visibleItem(cursor().prev())?.let { togglePlay(it, scrollToCenter = true) }
	}

	private fun currentClick() {
		visibleItem(cursor().current())?.let { pressPlay(it) }
	}

	// Search

	private fun updateSearchQuery(query: String) {
		searchQuery = query
		// Cleared from outside the field (its clear button, the no-results button), an empty search ends.
		if (query.isEmpty() && !searchFocused) searchOpen = false
		scrollToTopTrigger++
		dropSelectionOutsideResults()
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

	// UniPack import

	private fun importUniPack(unipackUri: Uri) {
		UniPackImporter(
			context = applicationContext,
			uri = unipackUri,
			workspace = { ws.downloadWorkspace.file },
			onEventListener = object : UniPackImporter.OnEventListener {
				override fun onImportStart() {
					importingState = true
				}

				override fun onImportComplete(folder: File, unipack: UniPack, byteSize: Long) {
					importingState = false
					importResult = when (unipack.errorDetail) {
						null -> ImportResult.Success(folder, unipack, byteSize)
						else -> ImportResult.Warning(unipack.errorDetail.orEmpty())
					}
					// Warning packs are kept too and must appear without another resume.
					update()
				}

				override fun onException(throwable: Throwable) {
					importingState = false
					importResult = ImportResult.Error(throwable.toString())
				}
			},
			usage = usageAnalytics.packImport(PackImportSource.FILE),
			scope = lifecycleScope,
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
		selectedItem == null && !searchOpen && !manageOpen && !libraryInfoOpen && !importingState &&
			importResult == null && deleteTargetItem == null && !deleteFailed

	/** The list is in front and nothing else of the app (play screen, file work) is alive. */
	private fun listInFront(): Boolean =
		listIdle() && resumed && !listBusy && otherScreens?.anyAlive != true

	private fun canShowAppUpdate(state: AppUpdatePrompter.State? = appUpdate?.state?.value): Boolean =
		listInFront() && state?.dialog == null

	/**
	 * The update choices open only over the bare list, and Library info is reachable with a pack selected or a
	 * search open: asking from there closes the dialog, the search and the selection first.
	 */
	private fun checkUpdateFromLibraryInfo(prompter: AppUpdatePrompter) {
		libraryInfoOpen = false
		closeSearch()
		deselect()
		prompter.openNotice()
	}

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
		val cursor = cursor()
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
		controller = midiController
		fbStoreCount.attachEventListener(true)
		update()
	}

	override fun onPause() {
		super.onPause()
		resumed = false
		removeController(midiController)
		fbStoreCount.attachEventListener(false)
	}

	override fun onDestroy() {
		super.onDestroy()
		appUpdate?.close()
		removeController(midiController)
	}

	// Compose UI

	@Composable
	private fun MainScreen(
		onSettingsClick: () -> Unit,
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
		onRestoreClick: () -> Unit,
		onItemClick: (UniPackItem) -> Unit,
		onPlayClick: (UniPackItem) -> Unit,
	) {
		// The later handler runs first: the search closes before the selection is dropped.
		BackHandler(enabled = selectedItem != null) {
			deselect()
		}
		BackHandler(enabled = searchOpen) {
			closeSearch()
		}

		val updateState = appUpdate?.state?.collectAsState()?.value
		val updateSafe = canShowAppUpdate(updateState)
		LaunchedEffect(updateSafe) {
			if (updateSafe) appUpdate?.onListReady()
		}
		val prompter = appUpdate
		val updateNotice: (@Composable () -> Unit)? = if (prompter != null) {
			{
				AppUpdateBadge(updateState?.card?.takeIf { listIdle() }, enabled = updateSafe, onClick = prompter::openNotice,
					checking = updateState?.checking == true)
			}
		} else null

		val selected = selectedItem
		val packVM = selected?.let { item ->
			remember(MainPackPanelViewModel.key(item.unipack)) {
				MainPackPanelViewModel.of(this@MainActivity, application, item.unipack)
			}
		}
		if (selected != null && packVM != null && packVM.deleteRequested) {
			packVM.clearDeleteRequest()
			manageOpen = false
			showDeleteConfirmation(selected)
		}
		LaunchedEffect(selected?.unipack?.getPathString()) { manageOpen = false }
		if (manageOpen && packVM != null) {
			MainPackManageDialog(packVM, onDismiss = { manageOpen = false })
		}
		if (libraryInfoOpen) {
			MainLibraryInfoDialog(
				vm = totalPanelVM,
				onDismiss = { libraryInfoOpen = false },
				onCheckUpdateClick = prompter?.let { { checkUpdateFromLibraryInfo(it) } },
				checkingUpdate = updateState?.checking == true,
			)
		}

		// The keyboard covers the side panel rather than squeezing it, but the list's end takes it in so its
		// last rows can still be scrolled above it. With one panel the bottom bar would sit under the keyboard,
		// so it gives way to the search and its results until the keyboard goes.
		val barsAndCutout = WindowInsets.barsAndCutout
		val safeBottom = barsAndCutout.only(WindowInsetsSides.Bottom)
		val listBottom = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
		val imeInsets = WindowInsets.ime
		val density = LocalDensity.current
		val keyboardVisible by remember(imeInsets, density) {
			derivedStateOf { imeInsets.getBottom(density) > 0 }
		}
		val searchKeyboardOpen = searchOpen && keyboardVisible
		val firstFocus = remember { FocusRequester() }
		BoxWithConstraints(
			modifier = Modifier
				.fillMaxSize()
				.background(MaterialTheme.colorScheme.background)
				.semantics { testTagsAsResourceId = true }
				// Opened or returned to with a keyboard or D-pad, Android gives the window's first control focus
				// downwards. That would be the search field, whose on-screen keyboard covers the list. A search
				// with its keyboard already up keeps it, and with one panel the bar holding Store is hidden then.
				.focusProperties {
					onEnter = { if (requestedFocusDirection == FocusDirection.Down && !searchKeyboardOpen) firstFocus.requestFocus() }
				}
				.focusGroup()
				.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal)),
		) {
			val layout = MainLayout.of(maxWidth, density.fontScale)
			val bottomBar = layout.onePanel && !searchKeyboardOpen
			// The list's column comes first and reaches the top-left corner, with the side panel drawn over its
			// start: a screen reader goes through the search, sort and list before the side panel whether it
			// follows the reading order, the layout order or the position on screen.
			Box(
				modifier = Modifier
					.fillMaxSize()
					.padding(start = layout.gap, end = layout.gap),
			) {
				// Each part of the list's column is its own group in reading order: by position alone the
				// pull-to-refresh indicator, which reaches up over the search row, would read them out of order.
				Column(
					modifier = Modifier
						.fillMaxSize()
						.readingGroup(0f)
						// Above the keyboard every row counts: with the largest text a landscape phone keeps only about
						// 70 dp for the list, so the search moves up to the top edge to fit a whole guide button below it.
						.padding(
							start = if (layout.onePanel) 0.dp else layout.sidebarWidth + layout.gap,
							top = if (searchKeyboardOpen) KEYBOARD_TOP_GAP else layout.gap,
						),
					verticalArrangement = Arrangement.spacedBy(8.dp),
				) {
					if (!layout.onePanel && !searchKeyboardOpen) ListHeading(selected != null)
					if (unipackList.isNotEmpty()) {
						Row(
							modifier = Modifier.readingGroup(1f),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(8.dp),
						) {
							MainSearchField(Modifier.weight(1f))
							SortButton(totalPanelVM, compact = layout.compactSort)
						}
					}
					Box(modifier = Modifier.weight(1f).readingGroup(2f)) {
						PackList(layout, bottomBar, listBottom, searchKeyboardOpen, onStoreClick, onLoadUniPackClick, onRestoreClick, onItemClick, onPlayClick)
					}
					// Without the side panel an update to tell about stays on the main screen; the plain check is in Library.
					if (bottomBar && updateNotice != null && updateState?.card != null && listIdle()) {
						Box(Modifier.readingGroup(3f)) { updateNotice() }
					}
					if (bottomBar) MainQuickActions(
						firstLabel = stringResource(if (selected != null) string.main_pack_info else string.main_library),
						onFirstClick = { if (selected != null) manageOpen = true else libraryInfoOpen = true },
						onStoreClick = onStoreClick,
						onImportClick = onLoadUniPackClick,
						onSettingsClick = onSettingsClick,
						storeFocus = firstFocus,
						modifier = Modifier
							.readingGroup(4f)
							.windowInsetsPadding(safeBottom)
							.padding(bottom = 12.dp),
					)
				}
				if (!layout.onePanel) MainSidebar(
					width = layout.sidebarWidth,
					onStoreClick = onStoreClick,
					onImportClick = onLoadUniPackClick,
					onLibraryInfoClick = { libraryInfoOpen = true },
					onSettingsClick = onSettingsClick,
					storeFocus = firstFocus,
					modifier = Modifier
						.padding(top = layout.gap)
						.windowInsetsPadding(safeBottom)
						.padding(bottom = layout.gap)
						.testTag("main_left_panel")
						.readingGroup(1f),
					bodyKey = selected?.unipack?.id,
					pinned = updateNotice.takeIf { selected == null },
				) {
					Crossfade(targetState = selected, label = "panel") { item ->
						if (item == null) MainLibrarySummary(vm = totalPanelVM) else SelectedPackSummary(
							title = packTitle(item),
							producer = packProducer(item),
							onManageClick = { manageOpen = true },
							modifier = Modifier.testTag("main_detail_${item.unipack.id}"),
						)
					}
				}
			}
		}
	}

	@Composable
	private fun ListHeading(packSelected: Boolean) {
		Row(
			modifier = Modifier.fillMaxWidth().readingGroup(0f),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(
				text = stringResource(string.main_heading),
				fontSize = 16.sp,
				fontWeight = FontWeight.Bold,
				color = MainHeadingText,
				modifier = Modifier.weight(1f).semantics { heading() },
			)
			// An empty library has its own guide below; there is nothing to pick yet.
			if (unipackList.isNotEmpty()) Text(
				text = if (packSelected) stringResource(string.main_hint_selected, stringResource(string.unipack_play))
				else stringResource(string.main_hint_pick),
				fontSize = 12.sp,
				color = MainHintText,
				textAlign = TextAlign.End,
				modifier = Modifier.padding(start = 8.dp),
			)
		}
	}

	@Composable
	private fun PackList(
		layout: MainLayout,
		bottomBar: Boolean,
		listBottom: WindowInsets,
		searchKeyboardOpen: Boolean,
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
		onRestoreClick: () -> Unit,
		onItemClick: (UniPackItem) -> Unit,
		onPlayClick: (UniPackItem) -> Unit,
	) {
		PullToRefreshBox(
			isRefreshing = listBusy,
			onRefresh = { update() },
		) {
			if (unipackList.isEmpty() && !listBusy) {
				// Empty state; scrolls so the guide stays reachable on short screens
				BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
					Column(
						modifier = Modifier
							.verticalScroll(rememberScrollState())
							.fillMaxWidth()
							.heightIn(min = maxHeight)
							.windowInsetsPadding(listBottom)
							.padding(vertical = 16.dp),
						horizontalAlignment = Alignment.CenterHorizontally,
						verticalArrangement = Arrangement.Center,
					) {
						EmptyGuide(onGuideClick = { browse(GET_STARTED_URL) })
						Spacer(Modifier.size(16.dp))
						GuidingActions(
							onStoreClick = onStoreClick,
							onLoadUniPackClick = onLoadUniPackClick,
							onRestoreClick = onRestoreClick,
						)
					}
				}
			} else if (visibleList.isEmpty() && unipackList.isNotEmpty()) {
				NoSearchResults(
					query = searchQuery,
					onClearClick = { updateSearchQuery("") },
					bottomInsets = listBottom,
				)
			} else BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
				val listState = rememberResizeLazyListState(scrollToTopTrigger)
				LaunchedEffect(scrollToCenterTrigger) {
					if (scrollToCenterIndex < 0) return@LaunchedEffect
					val visibleCount = listState.layoutInfo.visibleItemsInfo.size
					val targetIndex = maxOf(0, scrollToCenterIndex - visibleCount / 2)
					listState.animateScrollToItem(targetIndex)
				}
				val featureColumnWidth = rememberPackFeatureColumnWidth(maxWidth)
				LazyColumn(
					state = listState,
					contentPadding = PaddingValues(
						top = 2.dp,
						bottom = 8.dp + if (bottomBar) 0.dp else listBottom.asPaddingValues().calculateBottomPadding(),
					),
					verticalArrangement = Arrangement.spacedBy(8.dp),
					modifier = Modifier.fillMaxSize().testTag("main_list"),
				) {
					items(
						visibleList,
						key = { it.unipack.getPathString() },
					) { item ->
						val isSelected =
							selectedItem?.unipack?.getPathString() == item.unipack.getPathString()
						UnipackListItem(
							item = item,
							isSelected = isSelected,
							layout = layout,
							featureColumnWidth = featureColumnWidth,
							onItemClick = { onItemClick(item) },
							onPlayClick = { onPlayClick(item) },
						)
					}
					item(key = "_footer") {
						GuidingActions(
							onStoreClick = onStoreClick,
							onLoadUniPackClick = onLoadUniPackClick,
							onRestoreClick = onRestoreClick,
							keyboardOpen = searchKeyboardOpen,
							// The list's own end padding already keeps the last button off the keyboard's edge.
							modifier = Modifier.padding(top = 8.dp, bottom = if (searchKeyboardOpen) 0.dp else 8.dp),
						)
					}
				}
			}
		}
	}

	@Composable
	private fun SortButton(vm: MainTotalPanelViewModel, compact: Boolean) {
		val sortOrder = vm.sortOrder
		val methodName = vm.sortMethodTitleResList.getOrNull(vm.sortMethod)?.let { stringResource(it) }.orEmpty()
		// sortOrder true reverses each method's natural order: Z to A, newest first.
		val orderState = stringResource(if (sortOrder) string.sort_descending else string.sort_ascending)
		val orderName = stringResource(string.sort_order)
		val description = "${stringResource(string.main_sort)}, $methodName, $orderName, $orderState"
		var expanded by remember { mutableStateOf(false) }
		Box {
			SidePanelButton(
				text = if (compact) stringResource(string.main_sort) else "$methodName ${if (sortOrder) "↓" else "↑"}",
				modifier = Modifier
					.widthIn(min = if (compact) 56.dp else 96.dp)
					.heightIn(min = SEARCH_HEIGHT)
					.testTag("main_sort"),
				contentDescription = description,
				onClick = { expanded = true },
			)
			// The menu is its own window, so it exposes its test tags itself.
			DropdownMenu(
				expanded = expanded,
				onDismissRequest = { expanded = false },
				modifier = Modifier.semantics { testTagsAsResourceId = true },
			) {
				vm.sortMethodTitleResList.forEachIndexed { index, titleRes ->
					val current = index == vm.sortMethod
					DropdownMenuItem(
						text = { Text(stringResource(titleRes), fontSize = 14.sp, fontWeight = if (current) FontWeight.Bold else null) },
						trailingIcon = if (current) {
							{ Icon(Icons.Filled.Check, contentDescription = null) }
						} else null,
						onClick = {
							vm.updateSortMethod(index)
							expanded = false
						},
						modifier = Modifier
							.heightIn(min = MainTouchTarget)
							.semantics { selected = current },
					)
				}
				DropdownMenuItem(
					text = { Text("$orderName: $orderState", fontSize = 14.sp) },
					onClick = {
						vm.updateSortOrder(!sortOrder)
						expanded = false
					},
					modifier = Modifier.heightIn(min = MainTouchTarget).testTag("main_sort_order"),
				)
			}
		}
	}

	@Composable
	private fun MainSearchField(modifier: Modifier = Modifier) {
		val focusManager = LocalFocusManager.current
		val keyboard = LocalSoftwareKeyboardController.current
		SearchField(
			query = searchQuery,
			onQueryChange = { updateSearchQuery(it) },
			modifier = modifier
				.fillMaxWidth()
				.onFocusChanged {
					searchFocused = it.isFocused
					// The field is always on screen: passing through it empty does not leave the search open.
					if (it.isFocused) searchOpen = true else if (searchQuery.isEmpty()) searchOpen = false
				}
				.testTag("main_search"),
		)
		// Closing the search (system back, list emptied) also lets go of the field and its keyboard.
		LaunchedEffect(searchOpen) {
			if (!searchOpen && searchFocused) {
				focusManager.clearFocus()
				keyboard?.hide()
			}
		}
	}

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

	@Composable
	private fun EmptyGuide(onGuideClick: () -> Unit) {
		val steps = listOf(
			stringResource(
				string.guide_empty_step_get,
				stringResource(string.guide_download_new),
				stringResource(string.guide_import_external),
			),
			stringResource(string.guide_empty_step_play, stringResource(string.unipack_play)),
			stringResource(string.guide_empty_step_pads),
		)

		Column(modifier = Modifier.fillMaxWidth()) {
			Text(
				text = stringResource(string.guide_empty_title),
				fontSize = 16.sp,
				color = MaterialTheme.colorScheme.onBackground,
			)
			Spacer(Modifier.size(8.dp))
			steps.forEachIndexed { index, step ->
				Row(modifier = Modifier.padding(vertical = 2.dp)) {
					Text(text = "${index + 1}.", fontSize = 12.sp, color = Gray1)
					Spacer(Modifier.size(6.dp))
					Text(text = step, fontSize = 12.sp, color = Gray1)
				}
			}
			TextButton(
				onClick = onGuideClick,
				contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
			) {
				Text(
					text = stringResource(string.guide_empty_link),
					fontSize = 12.sp,
					color = SkyBlue,
					textDecoration = TextDecoration.Underline,
				)
			}
		}
	}

	private data class GuidingAction(val icon: Int, val text: String, val onClick: () -> Unit)

	@Composable
	private fun GuidingActions(
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
		onRestoreClick: () -> Unit,
		modifier: Modifier = Modifier,
		keyboardOpen: Boolean = false,
	) {
		val actions = buildList {
			add(GuidingAction(R.drawable.baseline_shopping_basket_white_24, stringResource(string.guide_download_new), onStoreClick))
			add(GuidingAction(R.drawable.baseline_folder_open_white_24, stringResource(string.guide_import_external), onLoadUniPackClick))
			if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
				add(GuidingAction(R.drawable.baseline_settings_white_24, stringResource(string.guide_restore_packs), onRestoreClick))
			}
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

	private fun packTitle(item: UniPackItem): String =
		if (item.unipack.criticalError) getString(string.errOccur) else item.unipack.displayTitle

	private fun packProducer(item: UniPackItem): String =
		if (item.unipack.criticalError) item.unipack.getPathString() else item.unipack.producerName

	@Composable
	private fun UnipackListItem(
		item: UniPackItem,
		isSelected: Boolean,
		layout: MainLayout,
		featureColumnWidth: Dp,
		onItemClick: () -> Unit,
		onPlayClick: () -> Unit,
	) {
		// Observe bookmark from LiveData
		val unipackEnt by item.unipackENT.observeAsState()
		MainPackRow(
			title = packTitle(item),
			producer = packProducer(item),
			hasLed = item.unipack.keyLedExist,
			hasAutoPlay = item.unipack.autoPlayExist,
			isError = item.unipack.criticalError,
			isBookmarked = unipackEnt?.bookmark == true,
			isSelected = isSelected,
			featureColumnWidth = featureColumnWidth,
			titleMaxLines = layout.titleMaxLines,
			playWidth = layout.playWidth,
			onClick = onItemClick,
			onPlayClick = onPlayClick,
			selectModifier = Modifier.testTag("main_pack_${item.unipack.id}"),
			playModifier = Modifier.testTag("main_play_${item.unipack.id}"),
		)
	}

}

/** A part of the screen a screen reader reads as a whole, at [index] among its siblings. */
private fun Modifier.readingGroup(index: Float): Modifier = semantics {
	isTraversalGroup = true
	traversalIndex = index
}
