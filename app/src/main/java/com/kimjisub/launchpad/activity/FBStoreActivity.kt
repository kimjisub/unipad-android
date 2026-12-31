package com.kimjisub.launchpad.activity

import android.Manifest.permission
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.snackbar.Snackbar
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.tool.splitties.browse
import com.kimjisub.launchpad.manager.FeatureStep
import com.kimjisub.launchpad.ui.compose.GuideNext
import com.kimjisub.launchpad.ui.compose.GuideOverlay
import com.kimjisub.launchpad.ui.compose.GuideStep
import com.kimjisub.launchpad.ui.compose.GuideTarget
import com.kimjisub.launchpad.ui.compose.MainBrowseLayout
import com.kimjisub.launchpad.ui.compose.MainPackRow
import com.kimjisub.launchpad.ui.compose.MainRowShape
import com.kimjisub.launchpad.ui.compose.PackProblemAction
import com.kimjisub.launchpad.ui.compose.RowStatus
import com.kimjisub.launchpad.ui.compose.StoreWholeWordText
import com.kimjisub.launchpad.ui.compose.StorePackAction
import com.kimjisub.launchpad.ui.compose.StorePackInfoPanel
import com.kimjisub.launchpad.ui.compose.StoreSummaryPanel
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.compose.MainTab
import com.kimjisub.launchpad.ui.compose.guideTarget
import com.kimjisub.launchpad.ui.compose.guideTargetsInSight
import com.kimjisub.launchpad.ui.compose.rememberResizeLazyListState
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.kimjisub.launchpad.viewmodel.StoreGuideStep
import com.kimjisub.launchpad.viewmodel.StoreViewModel
import com.kimjisub.launchpad.viewmodel.StoreViewModel.CatalogState
import org.koin.android.ext.android.inject
import java.text.NumberFormat

class StoreItemState(
	storeVO: StoreVO,
	downloaded: Boolean = false,
	/** Firebase child key: unique per entry, unlike the server-controlled, nullable `code`. */
	val key: String = storeVO.code ?: "",
) {
	var storeVO by mutableStateOf(storeVO)
	var downloaded by mutableStateOf(downloaded)
	var downloading by mutableStateOf(false)
	var isToggle by mutableStateOf(false)
	var playText by mutableStateOf("")
	/** Share of the pack received; null while its size is unknown or it is being unpacked. */
	var downloadFraction by mutableStateOf<Float?>(0f)
	/** The last download of this pack failed; cleared when it is tried again. */
	var failed by mutableStateOf(false)
}

/** The store on its own screen. The main screen shows the same store as one of its tabs. */
class FBStoreActivity : BaseActivity() {
	private val catalog: StoreCatalog by inject()
	private val accounting: StoreDownloadAccounting by inject()
	private val store: StoreViewModel by lazy {
		ViewModelProvider(this, StoreViewModel.Factory(application, catalog, accounting, ws, p, usageAnalytics))[StoreViewModel::class.java]
	}
	private val notificationPermission = NotificationPermissionAsker(this)

	// Recreating the screen would cancel the downloads.
	override fun fontScaleRecreateBlocked() = store.downloading

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		turnWithDeviceOnCoverScreen()
		// StoreScreen keeps itself clear of the system bars from the insets, so the window must be
		// edge-to-edge on every device instead of relying on API 35 enforcing it. The store is always
		// dark, so the navigation bar stays transparent over it instead of taking the light system scrim.
		enableEdgeToEdge(navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
		store.open()

		setContent {
			UniPadTheme {
				// The top arrow and system Back both close the detail first, and the store is not left
				// mid-download: its downloads run in this screen's scope and would be cancelled.
				val onBack = {
					if (store.selectedItem != null) {
						store.toggle(null)
					} else if (store.downloading) {
						Snackbar.make(findViewById(android.R.id.content), R.string.canNotQuitWhileDownloading, Snackbar.LENGTH_SHORT).show()
					} else {
						finish()
					}
				}
				BackHandler(onBack = onBack)
				StoreContent(store, onBackClick = onBack, onDownloadStarted = notificationPermission::askIfUnanswered, modifier = Modifier.belowCoverScreenCamera())
			}
		}
	}
}

/**
 * Asks once for the notification permission on Android 13 and later, the first time a pack download
 * starts. Downloads run whatever the answer; the permission only lets their progress notification show.
 */
class NotificationPermissionAsker(private val activity: ComponentActivity) {
	private var asking = false
	private val launcher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { asking = false }

	fun askIfUnanswered() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || asking) return
		if (ContextCompat.checkSelfPermission(activity, permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
		// Once denied, the system would still show the dialog one more time; skip it so a user who said no is not asked again.
		if (activity.shouldShowRequestPermissionRationale(permission.POST_NOTIFICATIONS)) return
		asking = true
		launcher.launch(permission.POST_NOTIFICATIONS)
	}
}


/**
 * The store: its packs in a list and, beside it, the panel for the chosen pack with its one main
 * button. [onBackClick] puts a back arrow above it on the store's own screen; the main screen's store
 * tab has none, since the tab bar beside it leads away. [onPlayPack] and [onShowInLibrary] receive a
 * received pack's code; without them (the store's own screen) the pack is only received.
 */
@Composable
internal fun StoreContent(
	store: StoreViewModel,
	onBackClick: (() -> Unit)?,
	onDownloadStarted: () -> Unit,
	modifier: Modifier = Modifier,
	/** A new value scrolls the list back to its top. */
	scrollTopKey: Any? = null,
	onPlayPack: (String) -> Unit = {},
	onShowInLibrary: (String) -> Unit = {},
	onImportClick: (() -> Unit)? = null,
	/** Set while the first-play guide points at parts of the store. */
	guideTargets: StoreGuideTargets? = null,
) {
	val context = LocalContext.current
	val selected = store.selectedItem
	val barsAndCutout = WindowInsets.barsAndCutout
	val safeBottom = barsAndCutout.only(WindowInsetsSides.Bottom)
	val loaded = store.catalogState == CatalogState.LOADED || store.storeItems.isNotEmpty()
	// Upright on a cover screen the counts alone would take two fifths of the height from the packs.
	val coverScreen = onUprightCoverScreen()
	Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
		if (onBackClick != null) Row(
			Modifier.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal)).padding(start = 4.dp, top = 4.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			IconButton(onClick = onBackClick, modifier = Modifier.testTag("store_back")) {
				Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
			}
			Text(stringResource(R.string.store), style = MaterialTheme.typography.titleMedium)
		}
		MainBrowseLayout(
			bottomInsets = safeBottom,
			searchKeyboardOpen = false,
			panelStepsAside = coverScreen && selected == null && guideTargets == null,
			modifier = Modifier.weight(1f).then(
				if (onBackClick != null) Modifier.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal)) else Modifier,
			),
			panel = { panelModifier ->
				Crossfade(targetState = selected, label = "panel", modifier = panelModifier) { item ->
					if (item == null) StoreSummaryPanel(
						packCount = if (loaded) store.storeItems.size else null,
						downloadedCount = if (loaded) store.storeItems.count { it.downloaded } else null,
						modifier = Modifier.testTag("store_summary"),
					) else StorePackInfoPanel(
						title = item.storeVO.title ?: "",
						producer = item.storeVO.producerName ?: "",
						hasLed = item.storeVO.isLED,
						hasAutoPlay = item.storeVO.isAutoPlay,
						downloadCount = NumberFormat.getInstance().format(item.storeVO.downloadCount.toLong()),
						action = item.action(),
						progress = item.downloadFraction,
						status = item.playText,
						onAction = {
							val code = item.storeVO.code
							if (item.downloaded && code != null) onPlayPack(code)
							else if (store.download(item)) onDownloadStarted()
						},
						onYoutubeClick = {
							context.browse(
								"https://www.youtube.com/results?search_query=" +
									android.net.Uri.encode("UniPad ${item.storeVO.title} ${item.storeVO.producerName}"),
							)
						},
						onLibraryClick = { item.storeVO.code?.let(onShowInLibrary) },
						onImportClick = onImportClick ?: {},
						modifier = Modifier.testTag("store_detail"),
						actionModifier = if (guideTargets != null) Modifier.guideTarget(guideTargets.action) else Modifier,
					)
				}
			},
			list = { listModifier, reachesBottom, _ ->
				val bottom = if (reachesBottom) safeBottom.asPaddingValues().calculateBottomPadding() else 0.dp
				when {
					loaded -> StoreList(
						store, scrollTopKey, bottom,
						if (guideTargets != null) listModifier.guideTarget(guideTargets.list) else listModifier,
						keepChosenInSight = coverScreen,
					)
					store.catalogState == CatalogState.FAILED -> StoreUnreachable(store::retry, onImportClick, listModifier)
					else -> StoreListLoading(listModifier)
				}
			},
		)
	}
}

/** What [StoreGuide] points at, and the two actions under an empty library's list, which it keeps clear. */
internal class StoreGuideTargets {
	val tabs = MainTab.entries.associateWith { GuideTarget() }
	val tab = tabs.getValue(MainTab.STORE)
	val footer = GuideTarget()
	val list = GuideTarget()
	val action = GuideTarget()
}

/** The first-play guide over the main screen, from the empty library to a received pack's play button. */
@Composable
internal fun StoreGuide(step: StoreGuideStep?, targets: StoreGuideTargets, onClose: () -> Unit) {
	val bounds = when (step) {
		null -> null
		StoreGuideStep.OPEN -> targets.tab.bounds
		StoreGuideStep.PICK -> targets.list.bounds
		StoreGuideStep.GET, StoreGuideStep.PLAY -> targets.action.bounds
	}
	BackHandler(enabled = bounds != null, onBack = onClose)
	GuideOverlay(
		step = if (step == null || bounds == null) null else GuideStep(
			targets = listOf(bounds),
			text = stringResource(
				when (step) {
					StoreGuideStep.OPEN -> R.string.first_play_store_open
					StoreGuideStep.PICK -> R.string.first_play_store_title
					StoreGuideStep.GET -> R.string.first_play_store_get
					StoreGuideStep.PLAY -> R.string.first_play_store_play
				}
			),
			round = step == StoreGuideStep.GET || step == StoreGuideStep.PLAY,
			keepClear = targets.footer.bounds.takeIf { step == StoreGuideStep.OPEN },
		),
		onClose = onClose,
	)
}

/** The tour's last steps, on the rail's tabs: what the app does outside the play screen. */
@Composable
internal fun MainTour(step: FeatureStep?, targets: StoreGuideTargets, onNext: () -> Unit, onClose: () -> Unit) {
	val tab = targets.tabs.getValue(if (step == FeatureStep.SETTINGS) MainTab.SETTINGS else MainTab.LIBRARY)
	val inSight = guideTargetsInSight(step, listOf(tab))
	val bounds = if (inSight) tab.bounds else null
	BackHandler(enabled = bounds != null, onBack = onClose)
	GuideOverlay(
		step = if (step == null || bounds == null) null else GuideStep(
			targets = listOf(bounds),
			text = stringResource(if (step == FeatureStep.SETTINGS) R.string.first_play_tour_settings else R.string.first_play_tour_library),
			next = FeatureStep.mainScreen.let { all ->
				GuideNext(
					"${all.indexOf(step) + 1}/${all.size}",
					stringResource(if (step == all.last()) R.string.transfer_done else R.string.first_play_tour_next),
				)
			},
		),
		onClose = onClose,
		comingUp = step != null && !inSight,
		onNext = onNext,
	)
}

private fun StoreItemState.action(): StorePackAction = when {
	downloading -> StorePackAction.DOWNLOADING
	downloaded -> StorePackAction.PLAY
	failed -> StorePackAction.RETRY
	else -> StorePackAction.DOWNLOAD
}

/** With [keepChosenInSight] the chosen row scrolls clear of the panel that comes up under the list with it. */
@Composable
private fun StoreList(store: StoreViewModel, scrollTopKey: Any?, bottom: androidx.compose.ui.unit.Dp, modifier: Modifier, keepChosenInSight: Boolean) {
	val downloadedText = stringResource(R.string.downloaded)
	val failedText = stringResource(R.string.failed)
	val error = MaterialTheme.colorScheme.error
	val listState = rememberResizeLazyListState(scrollTopKey)
	if (keepChosenInSight) {
		val chosen = store.storeItems.indexOfFirst { it.isToggle }
		LaunchedEffect(chosen) {
			if (chosen < 0) return@LaunchedEffect
			// Wait until the list has been measured with the panel under it.
			withFrameNanos {}
			val layout = listState.layoutInfo
			val rowEnd = layout.visibleItemsInfo.firstOrNull { it.index == chosen }?.let { it.offset + it.size }
			val listEnd = layout.viewportEndOffset - layout.afterContentPadding
			val rowSize = layout.visibleItemsInfo.firstOrNull()?.size ?: 0
			if (rowEnd == null || rowEnd > listEnd) listState.animateScrollToItem(chosen, rowSize - listEnd)
		}
	}
	LazyColumn(
		state = listState,
		modifier = modifier.padding(start = 4.dp, end = 8.dp).testTag("store_list"),
		contentPadding = PaddingValues(top = 12.dp, bottom = 12.dp + bottom),
		verticalArrangement = Arrangement.spacedBy(2.dp),
	) {
		// Two entries sharing a code (or two null codes) crashed the list with duplicate keys.
		items(store.storeItems, key = { it.key }) { item ->
			MainPackRow(
				title = item.storeVO.title ?: "",
				producer = item.storeVO.producerName ?: "",
				hasLed = item.storeVO.isLED,
				hasAutoPlay = item.storeVO.isAutoPlay,
				isBookmarked = false,
				isError = false,
				selected = item.isToggle,
				onClick = { store.toggle(item) },
				status = when {
					item.downloading -> RowStatus(
						text = item.downloadFraction?.let { "${(it * 100).toInt()}%" } ?: item.playText,
						progress = RowStatus.Progress(item.downloadFraction),
					)
					item.downloaded -> RowStatus(downloadedText, icon = R.drawable.sym_check)
					item.failed -> RowStatus(failedText, color = error)
					else -> null
				},
				modifier = Modifier.testTag("store_pack_${item.key}"),
			)
		}
	}
}

/** Grey rows where the packs will be, while the catalogue is read. */
@Composable
private fun StoreListLoading(modifier: Modifier) {
	Column(
		modifier.padding(start = 12.dp, end = 8.dp, top = 12.dp).testTag("store_loading"),
		verticalArrangement = Arrangement.spacedBy(10.dp),
	) {
		repeat(6) {
			Box(
				Modifier
					.fillMaxWidth()
					.height(46.dp)
					.background(MaterialTheme.colorScheme.surface, MainRowShape),
			)
		}
	}
}

/**
 * The list's place when the catalogue could not be read: what happened, then trying again and, when
 * the screen can import, opening a pack file instead. Where the list's place is short (a small phone
 * with the panel under the list) the icon steps aside and the two actions sit side by side, so both
 * stay on screen; anything still too tall scrolls.
 */
@Composable
internal fun StoreUnreachable(onRetry: () -> Unit, onImport: (() -> Unit)?, modifier: Modifier) {
	BoxWithConstraints(modifier.fillMaxSize().testTag("store_unreachable")) {
		val compact = maxHeight < StoreUnreachableCompactBelow
		Column(
			Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.heightIn(min = maxHeight)
				.padding(horizontal = 16.dp, vertical = if (compact) 8.dp else 16.dp),
			horizontalAlignment = Alignment.CenterHorizontally,
			verticalArrangement = Arrangement.Center,
		) {
			if (!compact) {
				Icon(
					painterResource(R.drawable.ic_error),
					contentDescription = null,
					modifier = Modifier.size(56.dp),
					tint = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				Spacer(Modifier.height(8.dp))
			}
			StoreWholeWordText(
				stringResource(R.string.store_listfail_title),
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				fontSize = MaterialTheme.typography.bodyLarge.fontSize,
				textAlign = TextAlign.Center,
			)
			Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
			FlowRow(
				horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
				verticalArrangement = Arrangement.spacedBy(8.dp),
				itemVerticalAlignment = Alignment.CenterVertically,
				maxItemsInEachRow = if (compact) Int.MAX_VALUE else 1,
			) {
				PackProblemAction(R.string.update_retry, primary = true, onClick = onRetry, tag = "store_retry")
				if (onImport != null) PackProblemAction(R.string.import_unipack, primary = false, onClick = onImport, tag = "store_import")
			}
		}
	}
}

/**
 * Below this height the failure's icon, title and two actions do not fit one above the other: 56 dp
 * icon, a two-line title at the 1.3 text cap and two 48 dp actions with their gaps come to about 270 dp.
 */
private val StoreUnreachableCompactBelow = 300.dp
