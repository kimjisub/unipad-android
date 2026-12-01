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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.kimjisub.launchpad.ui.compose.ProposalLayout
import com.kimjisub.launchpad.ui.compose.ProposalLibraryPanel
import com.kimjisub.launchpad.ui.compose.ProposalPackPanel
import com.kimjisub.launchpad.ui.compose.ProposalPackRow
import com.kimjisub.launchpad.ui.compose.ProposalRail
import com.kimjisub.launchpad.ui.compose.ProposalSearchField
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
import com.kimjisub.launchpad.ui.compose.MainPackPanelScreen
import com.kimjisub.launchpad.ui.compose.MainTotalPanelScreen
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
		private const val FLAG_ANIMATION_MS = 500
		private const val GET_STARTED_URL = "https://unipad.io/docs/get-started"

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
	private var searchQuery by mutableStateOf("")
	private var resumed by mutableStateOf(false)
	// Prototype only: the two layouts being compared.
	private var proposalLayout by mutableStateOf(ProposalLayout.ListRight)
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
		scrollToTopTrigger++
		dropSelectionOutsideResults()
	}

	private fun toggleSearch() {
		if (searchOpen) closeSearch() else searchOpen = true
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
		selectedItem == null && !searchOpen && !importingState &&
			importResult == null && deleteTargetItem == null && !deleteFailed

	/** The list is in front and nothing else of the app (play screen, file work) is alive. */
	private fun listInFront(): Boolean =
		listIdle() && resumed && !listBusy && otherScreens?.anyAlive != true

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

	@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
	@Composable
	private fun MainScreen(
		onSettingsClick: () -> Unit,
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
		onRestoreClick: () -> Unit,
		onItemClick: (UniPackItem) -> Unit,
		onPlayClick: (UniPackItem) -> Unit,
	) {
		BackHandler(enabled = searchOpen) {
			closeSearch()
		}
		BackHandler(enabled = selectedItem != null) {
			deselect()
		}

		val updateState = appUpdate?.state?.collectAsState()?.value
		val updateSafe = canShowAppUpdate(updateState)
		LaunchedEffect(updateSafe) {
			if (updateSafe) appUpdate?.onListReady()
		}

		// The keyboard covers the panels rather than squeezing them, but the list's end takes it in so its
		// last rows can still be scrolled above it.
		val barsAndCutout = WindowInsets.barsAndCutout
		val safeBottom = barsAndCutout.only(WindowInsetsSides.Bottom)
		val listBottom = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
		val imeInsets = WindowInsets.ime
		val density = LocalDensity.current
		val keyboardVisible by remember(imeInsets, density) {
			derivedStateOf { imeInsets.getBottom(density) > 0 }
		}
		val searchKeyboardOpen = searchOpen && keyboardVisible
		Box(
			modifier = Modifier
				.fillMaxSize()
				.background(MaterialTheme.colorScheme.background)
				.semantics { testTagsAsResourceId = true },
		) {
			// Main two-panel layout
			Row(
				modifier = Modifier
					.fillMaxSize()
					.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal)),
			) {
				ProposalRail(
					searchOpen = searchOpen,
					sortTitles = totalPanelVM.sortMethodTitleResList,
					sortMethod = totalPanelVM.sortMethod,
					sortDescending = totalPanelVM.sortOrder,
					onSearchClick = { toggleSearch() },
					onSortMethod = { totalPanelVM.updateSortMethod(it) },
					onSortOrder = { totalPanelVM.updateSortOrder(it) },
					onStoreClick = onStoreClick,
					onImportClick = onLoadUniPackClick,
					onSettingsClick = onSettingsClick,
					onLogoLongClick = { proposalLayout = proposalLayout.next() },
					modifier = Modifier.windowInsetsPadding(safeBottom),
				)

				val panel: @Composable (Modifier) -> Unit = { panelModifier -> PackPanel(onPlayClick, panelModifier) }
				val panelModifier = Modifier
					.weight(0.8f)
					.fillMaxHeight()
					.windowInsetsPadding(safeBottom)
					.padding(top = 12.dp, end = if (proposalLayout.panelFirst) 8.dp else 12.dp, bottom = 12.dp, start = 4.dp)
				if (proposalLayout.panelFirst && unipackList.isNotEmpty()) panel(panelModifier)

				// Right panel (weight 3 = 60%)
				Box(
					modifier = Modifier
						.weight(1f)
						.fillMaxHeight(),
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
										.padding(horizontal = 16.dp, vertical = 16.dp),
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
						} else {
							val listState = rememberResizeLazyListState(scrollToTopTrigger)

							LaunchedEffect(scrollToCenterTrigger) {
								if (scrollToCenterIndex < 0) return@LaunchedEffect
								val visibleCount = listState.layoutInfo.visibleItemsInfo.size
								val targetIndex = maxOf(0, scrollToCenterIndex - visibleCount / 2)
								listState.animateScrollToItem(targetIndex)
							}

							Column {
								if (unipackList.isNotEmpty()) {
									// Leave room for complete result actions while typing, including large text.
									if (searchOpen) MainSearchField()
								}

								if (visibleList.isEmpty() && unipackList.isNotEmpty()) {
									NoSearchResults(
										query = searchQuery,
										onClearClick = { updateSearchQuery("") },
										bottomInsets = listBottom,
										modifier = Modifier.weight(1f),
									)
								} else LazyColumn(
									state = listState,
									contentPadding = PaddingValues(
										top = if (searchOpen) 4.dp else 12.dp,
										bottom = 12.dp + listBottom.asPaddingValues().calculateBottomPadding(),
									),
									verticalArrangement = Arrangement.spacedBy(2.dp),
									modifier = Modifier.weight(1f).padding(start = 4.dp, end = 8.dp),
								) {
									items(
										visibleList,
										key = { it.unipack.getPathString() },
									) { item ->
										val isSelected =
											selectedItem?.unipack?.getPathString() == item.unipack.getPathString()
										val ent by item.unipackENT.observeAsState()
										val isError = item.unipack.criticalError
										ProposalPackRow(
											title = if (isError) stringResource(string.errOccur) else item.unipack.displayTitle,
											producer = if (isError) item.unipack.getPathString() else item.unipack.producerName,
											hasLed = item.unipack.keyLedExist,
											hasAutoPlay = item.unipack.autoPlayExist,
											isBookmarked = ent?.bookmark == true,
											selected = isSelected,
											playInRow = proposalLayout.playInRow && !isError,
											previewing = proposalLayout == ProposalLayout.ListRightPreview,
											onClick = { onItemClick(item) },
											onPlayClick = { onPlayClick(item) },
											modifier = Modifier.testTag("main_pack_${item.unipack.id}"),
										)
									}
									item(key = "_footer") {
										GuidingActions(
											onStoreClick = onStoreClick,
											onLoadUniPackClick = onLoadUniPackClick,
											onRestoreClick = onRestoreClick,
											keyboardOpen = searchKeyboardOpen,
											modifier = Modifier.padding(
												horizontal = 16.dp,
												vertical = 8.dp,
											),
										)
									}
								}
							}
						}
					}
				}

				if (!proposalLayout.panelFirst && unipackList.isNotEmpty()) panel(panelModifier)
			}

		}
	}

	@Composable
	private fun PackPanel(onPlayClick: (UniPackItem) -> Unit, modifier: Modifier) {
		Box(modifier.testTag("main_left_panel")) {
			Crossfade(targetState = selectedItem, label = "panel") { item ->
				if (item == null) {
					ProposalLibraryPanel(totalPanelVM)
				} else {
					val packVM = remember(MainPackPanelViewModel.key(item.unipack)) {
						MainPackPanelViewModel.of(this@MainActivity, application, item.unipack)
					}
					if (packVM.deleteRequested) {
						packVM.clearDeleteRequest()
						showDeleteConfirmation(item)
					}
					ProposalPackPanel(
						vm = packVM,
						showPlay = !proposalLayout.playInRow,
						onPlayClick = { onPlayClick(item) },
						modifier = Modifier.testTag("main_detail_${item.unipack.id}"),
					)
				}
			}
		}
	}

	@OptIn(ExperimentalMaterial3Api::class)
	@Composable
	private fun SortBar(
		vm: MainTotalPanelViewModel,
		searchOpen: Boolean,
		onSearchClick: () -> Unit,
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
	) {
		val sortMethod = vm.sortMethod
		val sortOrder = vm.sortOrder

		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			var expanded by remember { mutableStateOf(false) }
			ExposedDropdownMenuBox(
				expanded = expanded,
				onExpandedChange = { expanded = it },
			) {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					modifier = Modifier
						.background(
							MaterialTheme.colorScheme.surfaceContainerHighest,
							RoundedCornerShape(6.dp),
						)
						.focusRing(RoundedCornerShape(6.dp))
						.clickable { expanded = true }
						.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
						.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
				) {
					Text(
						text = vm.sortMethodTitleResList.getOrNull(sortMethod)?.let { stringResource(it) }.orEmpty(),
						fontSize = 12.sp,
						color = Gray1,
					)
					// sortOrder true reverses each method's natural order: Z to A, newest first.
					val orderState = stringResource(if (sortOrder) string.sort_descending else string.sort_ascending)
					Icon(
						imageVector = if (sortOrder) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
						contentDescription = stringResource(string.sort_order),
						tint = Gray1,
						modifier = Modifier
							.size(18.dp)
							.focusRing(CircleShape)
							.semantics { stateDescription = orderState }
							.clickable(role = Role.Button) { vm.updateSortOrder(!sortOrder) },
					)
				}
				ExposedDropdownMenu(
					expanded = expanded,
					onDismissRequest = { expanded = false },
				) {
					vm.sortMethodTitleResList.forEachIndexed { index, titleRes ->
						DropdownMenuItem(
							text = { Text(stringResource(titleRes), fontSize = 13.sp) },
							onClick = {
								vm.updateSortMethod(index)
								expanded = false
							},
						)
					}
				}
			}

			Spacer(Modifier.weight(1f))

			MainActions(searchOpen, onSearchClick, onStoreClick, onLoadUniPackClick)
		}
	}

	@Composable
	private fun MainActions(
		searchOpen: Boolean,
		onSearchClick: () -> Unit,
		onStoreClick: () -> Unit,
		onLoadUniPackClick: () -> Unit,
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			IconButton(
				onClick = onSearchClick,
				modifier = Modifier
					.focusRing(CircleShape)
					.size(36.dp)
					.background(
						if (searchOpen) SkyBlue.copy(alpha = 0.15f) else Color.Transparent,
						CircleShape,
					),
			) {
				Icon(
					imageVector = Icons.Filled.Search,
					contentDescription = stringResource(string.transfer_search),
					modifier = Modifier.size(20.dp),
					tint = if (searchOpen) SkyBlue else Gray1,
				)
			}
			IconButton(onClick = onStoreClick, modifier = Modifier.focusRing(CircleShape).size(36.dp)) {
				Icon(
					painter = painterResource(R.drawable.baseline_shopping_basket_white_24),
					contentDescription = stringResource(string.store),
					modifier = Modifier.size(20.dp),
					tint = Gray1,
				)
			}
			IconButton(onClick = onLoadUniPackClick, modifier = Modifier.focusRing(CircleShape).size(36.dp)) {
				Icon(
					painter = painterResource(R.drawable.baseline_folder_open_white_24),
					contentDescription = stringResource(string.import_unipack),
					modifier = Modifier.size(20.dp),
					tint = Gray1,
				)
			}
		}
	}

	@Composable
	private fun MainSearchField(modifier: Modifier = Modifier) {
		val focusRequester = remember { FocusRequester() }
		val keyboard = LocalSoftwareKeyboardController.current
		ProposalSearchField(
			query = searchQuery,
			onQueryChange = { updateSearchQuery(it) },
			modifier = modifier
				.fillMaxWidth()
				.padding(start = 4.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)
				.focusRequester(focusRequester),
		)
		LaunchedEffect(Unit) {
			focusRequester.requestFocus()
			keyboard?.show()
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

	@Composable
	private fun UnipackListItem(
		item: UniPackItem,
		isSelected: Boolean,
		onItemClick: () -> Unit,
		onPlayClick: () -> Unit,
	) {
		val isError = item.unipack.criticalError
		val defaultColor = if (isError) Red else SkyBlue

		val flagColor by animateColorAsState(
			targetValue = if (isSelected) Red else defaultColor,
			animationSpec = tween(FLAG_ANIMATION_MS),
			label = "flagColor",
		)
		val contentOffset by animateDpAsState(
			targetValue = if (isSelected) 95.dp else 0.dp,
			animationSpec = tween(FLAG_ANIMATION_MS),
			label = "contentOffset",
		)

		// Observe bookmark from LiveData
		val unipackEnt by item.unipackENT.observeAsState()
		val isBookmarked = unipackEnt?.bookmark == true

		com.kimjisub.launchpad.ui.compose.UnipackListItem(
			title = if (isError) stringResource(string.errOccur) else item.unipack.displayTitle,
			subtitle = if (isError) item.unipack.getPathString() else item.unipack.producerName,
			hasLed = item.unipack.keyLedExist,
			hasAutoPlay = item.unipack.autoPlayExist,
			isBookmarked = isBookmarked,
			flagColor = flagColor,
			flagWidth = 105.dp,
			contentStartPadding = 10.dp + contentOffset,
			flagClickable = isSelected,
			onFlagClick = onPlayClick,
			flagContent = {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.Center,
				) {
					Icon(
						imageVector = Icons.Filled.PlayArrow,
						contentDescription = null,
						tint = Color.White,
						modifier = Modifier.size(24.dp),
					)
					Text(
						text = stringResource(string.unipack_play),
						color = Color.White,
						fontSize = 13.sp,
					)
				}
			},
			onClick = onItemClick,
			modifier = Modifier.testTag("main_pack_${item.unipack.id}"),
		)
	}

}
