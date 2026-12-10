package com.kimjisub.launchpad.activity

import android.Manifest.permission
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.kimjisub.launchpad.ui.compose.rememberResizeLazyListState
import com.kimjisub.launchpad.BuildConfig
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.adapter.UniPackItem
import com.kimjisub.launchpad.analytics.PackImportSource
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.network.accounting.StoreDownloadSource
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.UniPackDownloader
import com.kimjisub.launchpad.tool.splitties.browse
import com.kimjisub.launchpad.ui.compose.FirstPlayStep
import com.kimjisub.launchpad.ui.compose.StoreGuideTipContent
import com.kimjisub.launchpad.ui.compose.StoreListFailure
import com.kimjisub.launchpad.ui.compose.StoreListLoading
import com.kimjisub.launchpad.ui.compose.StorePackActions
import com.kimjisub.launchpad.ui.compose.StorePackPanelContent
import com.kimjisub.launchpad.ui.compose.StorePackStatus
import com.kimjisub.launchpad.ui.compose.StoreTotalPanelContent
import com.kimjisub.launchpad.ui.compose.UnipackListItem
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.Green
import com.kimjisub.launchpad.ui.theme.Orange
import com.kimjisub.launchpad.ui.theme.Red
import com.kimjisub.launchpad.ui.theme.SkyBlue
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.viewmodel.StoreGuideVisit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.snackbar.Snackbar
import org.koin.android.ext.android.inject
import java.io.File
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
	/** Received in full and being unpacked into the library. */
	var unpacking by mutableStateOf(false)
	/** The last download of this visit ended without the pack. */
	var failed by mutableStateOf(false)
	var isToggle by mutableStateOf(false)
	/** The list row's short status: percent and size, "Importing", "Downloaded" or "Failed". */
	var playText by mutableStateOf("")
	var percent by mutableStateOf(0)
	var receivedBytes by mutableLongStateOf(0L)
	/** 0 while the server has not said how large the pack is. */
	var totalBytes by mutableLongStateOf(0L)
	/** The pack's folder in the library once it is there; "Play now" opens it. */
	var packPath by mutableStateOf<String?>(null)
	var flagColorOverride by mutableStateOf<Color?>(null)

	val status: StorePackStatus
		get() = when {
			downloading && unpacking -> StorePackStatus.Unpacking
			downloading -> StorePackStatus.Downloading(
				percent = percent.takeIf { totalBytes > 0 },
				fraction = UniPackDownloader.fraction(receivedBytes, totalBytes),
				received = FileManager.byteToMB(receivedBytes),
				total = if (totalBytes > 0) FileManager.byteToMB(totalBytes) else null,
			)
			downloaded -> StorePackStatus.Downloaded(canPlay = packPath != null)
			failed -> StorePackStatus.Failed
			else -> StorePackStatus.NotDownloaded
		}
}

class FBStoreActivity : BaseActivity() {
	companion object {
		private const val DOWNLOAD_BASE_URL = "https://us-central1-unipad-e41ab.cloudfunctions.net/downloadUniPackLegacy"

		/** The visit comes from the empty pack list's "get a pack" button, which the first-play guide leads to. */
		const val EXTRA_FROM_GUIDE = "fromGuide"

		/** Asks the pack list that opened the Store to open its file picker: the Store's "Open a file". */
		const val RESULT_OPEN_FILE = Activity.RESULT_FIRST_USER

		private const val STATE_GUIDE_TIP = "guideTip"

		/** How long the list may take to arrive before the Store says it could not load it. */
		private const val LIST_WAIT_MS = 10_000L

		fun intent(context: Context, fromGuide: Boolean): Intent =
			Intent(context, FBStoreActivity::class.java).putExtra(EXTRA_FROM_GUIDE, fromGuide)
	}

	private val catalog: StoreCatalog by inject()
	private val accounting: StoreDownloadAccounting by inject()
	private val downloadSource by lazy { StoreDownloadSource() }
	private val storeItems = mutableStateListOf<StoreItemState>()
	private var downloadList: List<UniPackItem> = emptyList()
	private var requestingNotificationPermission = false
	private lateinit var guideVisit: StoreGuideVisit
	private var listFailed by mutableStateOf(false)
	private var listWait: Job? = null

	// Downloads run whatever the answer; the permission only lets their progress notification show.
	private val notificationPermissionLauncher = registerForActivityResult(
		ActivityResultContracts.RequestPermission()
	) { requestingNotificationPermission = false }

	private val catalogListener = object : StoreCatalog.Listener {
		override fun onAdded(pack: StoreVO, key: String) {
			if (storeItems.any { it.key == key }) return
			val library = libraryPack(pack.code)
			storeItems.add(0, StoreItemState(pack, library != null, key).apply { packPath = library?.unipack?.getPathString() })
		}

		override fun onChanged(pack: StoreVO) {
			val code = pack.code ?: return
			val item = storeItems.firstOrNull { it.storeVO.code == code } ?: return
			item.storeVO = pack
		}

		override fun onCount(count: Long) {
			p.prevStoreCount = count
		}
	}

	// Recreating the screen would cancel the downloads.
	override fun fontScaleRecreateBlocked() = storeItems.any { it.downloading }

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		// StoreScreen keeps itself clear of the system bars from the insets, so the window must be
		// edge-to-edge on every device instead of relying on API 35 enforcing it. The store is always
		// dark, so the navigation bar stays transparent over it instead of taking the light system scrim.
		enableEdgeToEdge(navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))

		guideVisit = StoreGuideVisit(
			guide = firstPlayGuide,
			fromGuide = intent.getBooleanExtra(EXTRA_FROM_GUIDE, false),
			restoredTip = savedInstanceState?.takeIf { it.containsKey(STATE_GUIDE_TIP) }?.getBoolean(STATE_GUIDE_TIP),
		)

		lifecycleScope.launch(Dispatchers.IO) {
			val list = ws.getUnipacks()
			// Store entries that arrived before this finished were flagged "not downloaded" for good.
			withContext(Dispatchers.Main) {
				downloadList = list
				for (item in storeItems) {
					val library = libraryPack(item.storeVO.code) ?: continue
					item.downloaded = true
					item.packPath = item.packPath ?: library.unipack.getPathString()
				}
			}
		}

		setContent {
			UniPadTheme {
				val selectedItem = storeItems.firstOrNull { it.isToggle }

				// The top arrow and system Back both close the detail first.
				val onBack = {
					if (selectedItem != null) togglePlay(null) else leave()
				}
				BackHandler(onBack = onBack)

				StoreScreen(
					storeItems = storeItems,
					selectedItem = selectedItem,
					guideVisit = guideVisit,
					listFailed = listFailed,
					onBackClick = onBack,
					storeCount = storeItems.size,
					downloadedCount = storeItems.count { it.downloaded },
					onItemClick = { item -> togglePlay(item) },
					onPlayClick = { item ->
						if (!item.downloaded && !item.downloading) {
							startDownload(item)
						}
					},
					packActions = { item ->
						StorePackActions(
							onDownload = { if (!item.downloaded && !item.downloading) startDownload(item) },
							onPlayNow = { item.packPath?.let(::playNow) },
							onMyPacks = { leave() },
							onOpenFile = ::openFileInPackList,
							onYoutube = {
								browse("https://www.youtube.com/results?search_query=" + android.net.Uri.encode("UniPad ${item.storeVO.title} ${item.storeVO.producerName}"))
							},
						)
					},
					onRetryList = { loadList(retry = true) },
					onOpenFile = ::openFileInPackList,
				)
			}
		}

		loadList()
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putBoolean(STATE_GUIDE_TIP, guideVisit.tipVisible)
	}

	private fun libraryPack(code: String?): UniPackItem? =
		code?.let { downloadList.firstOrNull { item -> item.unipack.id == it } }

	/** Subscribes to the list, again on "Try again"; with no network at all it says so at once. */
	private fun loadList(retry: Boolean = false) {
		listFailed = false
		listWait?.cancel()
		catalog.attach(catalogListener)
		if (!retry && !isOnline()) {
			listFailed = true
			return
		}
		listWait = lifecycleScope.launch {
			delay(LIST_WAIT_MS)
			listFailed = true
		}
	}

	private fun isOnline(): Boolean = hasInternet(getSystemService(ConnectivityManager::class.java))

	private fun togglePlay(target: StoreItemState?) {
		if (target != null) guideVisit.onPackPicked()
		for (item in storeItems) {
			if (target != null && item.storeVO.code == target.storeVO.code)
				item.isToggle = !item.isToggle
			else
				item.isToggle = false
		}
	}

	/**
	 * Every way out of the Store. Downloads run in this screen's scope and would be cancelled, so the
	 * Store is not left while one runs; [then] runs only when it is.
	 */
	private fun leave(then: () -> Unit = {}) {
		if (storeItems.any { it.downloading }) {
			Snackbar.make(findViewById(android.R.id.content), R.string.canNotQuitWhileDownloading, Snackbar.LENGTH_SHORT).show()
			return
		}
		then()
		finish()
	}

	/** Opens the downloaded pack, as the pack list's import result does; Back from playing returns to the pack list. */
	private fun playNow(path: String) = leave {
		startActivity(Intent(this, PlayActivity::class.java).putExtra("path", path))
	}

	/** The pack list owns the file picker and its import result, so it opens the picker once the Store closes. */
	private fun openFileInPackList() = leave {
		setResult(RESULT_OPEN_FILE)
	}

	private fun startDownload(item: StoreItemState) {
		val itemCode = item.storeVO.code ?: return
		item.flagColorOverride = Gray1
		item.playText = "0%"
		item.percent = 0
		item.receivedBytes = 0L
		item.totalBytes = 0L
		item.unpacking = false
		item.failed = false
		item.downloading = true

		val attempt = accounting.begin(itemCode)
		UniPackDownloader(
			context = this,
			title = item.storeVO.title ?: "",
			// iOS/web prefer the entry's own URL and only fall back to the legacy Cloud Function.
			url = item.storeVO.URL?.takeIf { it.startsWith("http") } ?: "$DOWNLOAD_BASE_URL?code=${android.net.Uri.encode(itemCode)}",
			workspace = { ws.downloadWorkspace.file },
			folderName = item.storeVO.code ?: "",
			listener = object : UniPackDownloader.Listener {
				override fun onInstallStart() {}

				override fun onGetFileSize(
					fileSize: Long,
					contentLength: Long,
					preKnownFileSize: Long,
				) {
					showProgress(item, 0, 0, fileSize)
				}

				override fun onDownloadProgress(
					percent: Int,
					downloadedSize: Long,
					fileSize: Long,
				) {
					showProgress(item, percent, downloadedSize, fileSize)
				}

				override fun onDownloadProgressPercent(
					percent: Int,
					downloadedSize: Long,
					fileSize: Long,
				) {}

				override fun onImportStart(zip: File) {
					item.playText = getString(R.string.importing)
					item.unpacking = true
					item.flagColorOverride = Orange
				}

				override fun onInstallComplete(folder: File, unipack: UniPack) {
					item.playText = getString(R.string.downloaded)
					item.flagColorOverride = Green
					item.packPath = folder.path
					item.downloading = false
					item.unpacking = false
					item.downloaded = true
					attempt.installed()
				}

				override fun onException(throwable: Throwable) {
					attempt.cancelled()
					Log.err("Store download failed", throwable)
					item.playText = getString(R.string.failed)
					item.flagColorOverride = Red
					item.failed = true
					item.downloading = false
					item.unpacking = false
				}
			},
			usage = usageAnalytics.packImport(PackImportSource.STORE),
			scope = lifecycleScope,
			resolveUrl = downloadSource::resolve,
		)
		requestNotificationPermissionIfUnanswered()
	}

	private fun showProgress(item: StoreItemState, percent: Int, downloadedSize: Long, fileSize: Long) {
		val downloadedMB = FileManager.byteToMB(downloadedSize)
		item.percent = percent
		item.receivedBytes = downloadedSize
		item.totalBytes = fileSize
		item.playText = if (fileSize > 0) {
			getString(R.string.download_progress_format, percent, downloadedMB, FileManager.byteToMB(fileSize))
		} else {
			"$downloadedMB MB"
		}
	}

	private fun requestNotificationPermissionIfUnanswered() {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || requestingNotificationPermission) return
		if (ContextCompat.checkSelfPermission(this, permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
		// Once denied, the system would still show the dialog one more time; skip it so a user who said no is not asked again.
		if (shouldShowRequestPermissionRationale(permission.POST_NOTIFICATIONS)) return
		requestingNotificationPermission = true
		notificationPermissionLauncher.launch(permission.POST_NOTIFICATIONS)
	}

	override fun onDestroy() {
		catalog.detach()
		super.onDestroy()
	}
}

private const val FLAG_ANIMATION_MS = 500

/** What the Store's left panel shows. */
private enum class LeftPanel { PACK, GUIDE_TIP, SUMMARY }

@Composable
private fun StoreScreen(
	storeItems: List<StoreItemState>,
	selectedItem: StoreItemState?,
	guideVisit: StoreGuideVisit,
	listFailed: Boolean,
	onBackClick: () -> Unit,
	storeCount: Int,
	downloadedCount: Int,
	onItemClick: (StoreItemState) -> Unit,
	onPlayClick: (StoreItemState) -> Unit,
	packActions: (StoreItemState) -> StorePackActions,
	onRetryList: () -> Unit,
	onOpenFile: () -> Unit,
) {
	// The window is edge-to-edge (see onCreate) on every API level.
	val barsAndCutout = WindowInsets.barsAndCutout
	val safeBottom = barsAndCutout.only(WindowInsetsSides.Bottom)
	Row(
		modifier = Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.background)
			.windowInsetsPadding(barsAndCutout.only(WindowInsetsSides.Horizontal)),
	) {
		// Left panel (weight 2)
		Box(
			modifier = Modifier
				.weight(2f)
				.fillMaxHeight()
				.windowInsetsPadding(safeBottom)
				.padding(start = 16.dp, top = 16.dp, bottom = 16.dp),
		) {
			val panel = when {
				selectedItem != null -> LeftPanel.PACK
				guideVisit.tipVisible -> LeftPanel.GUIDE_TIP
				else -> LeftPanel.SUMMARY
			}
			Crossfade(targetState = panel, label = "panel") { shown ->
				when (shown) {
					LeftPanel.PACK -> {
						val item = storeItems.firstOrNull { it.isToggle }
						if (item != null) {
							val status = item.status
							StorePackPanelContent(
								title = item.storeVO.title ?: "",
								subtitle = item.storeVO.producerName ?: "",
								downloadCount = NumberFormat.getInstance()
									.format(item.storeVO.downloadCount.toLong()),
								isLED = item.storeVO.isLED,
								isAutoPlay = item.storeVO.isAutoPlay,
								status = status,
								guideStep = if (!guideVisit.stepsVisible) null
								else if (status is StorePackStatus.Downloaded) FirstPlayStep.OPEN
								else FirstPlayStep.GET,
								actions = packActions(item),
								modifier = Modifier.testTag("store_detail"),
							)
						}
					}
					LeftPanel.GUIDE_TIP -> StoreGuideTipContent(
						showSteps = guideVisit.stepsVisible,
						onHide = guideVisit::hide,
						modifier = Modifier.testTag("store_guide_tip"),
					)
					LeftPanel.SUMMARY -> StoreTotalPanelContent(
						version = BuildConfig.VERSION_NAME,
						storeCount = storeCount,
						downloadedCount = downloadedCount,
					)
				}
			}
		}

		// Right panel (weight 3)
		Column(
			modifier = Modifier
				.weight(3f)
				.fillMaxHeight(),
		) {
			// Store header
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(start = 4.dp, top = 8.dp, end = 16.dp, bottom = 4.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				IconButton(onClick = onBackClick, modifier = Modifier.testTag("store_back")) {
					Icon(
						imageVector = Icons.AutoMirrored.Filled.ArrowBack,
						contentDescription = null,
						tint = Color.White,
					)
				}
				Icon(
					painter = painterResource(R.drawable.baseline_shopping_basket_white_24),
					contentDescription = null,
					modifier = Modifier.size(20.dp),
					tint = SkyBlue,
				)
				Spacer(Modifier.width(8.dp))
				Text(
					text = stringResource(R.string.store),
					fontSize = 16.sp,
					fontWeight = FontWeight.Bold,
					color = Color.White,
				)
				Spacer(Modifier.width(8.dp))
				Text(
					text = storeItems.size.toString(),
					fontSize = 12.sp,
					color = Gray1,
				)
			}

			if (storeItems.isEmpty()) {
				val listModifier = Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(safeBottom)
				if (listFailed) StoreListFailure(onRetry = onRetryList, onOpenFile = onOpenFile, modifier = listModifier)
				else StoreListLoading(listModifier)
			} else {
				LazyColumn(
					state = rememberResizeLazyListState(),
					modifier = Modifier.weight(1f).testTag("store_list"),
					// The list scrolls behind the bottom bar but its last row stops above it.
					contentPadding = PaddingValues(
						top = 8.dp,
						bottom = 6.dp + safeBottom.asPaddingValues().calculateBottomPadding(),
					),
					verticalArrangement = Arrangement.spacedBy(8.dp),
				) {
					itemsIndexed(
						storeItems,
						// Two entries sharing a code (or two null codes) crashed the list with duplicate keys.
						key = { _, item -> item.key },
					) { _, item ->
						StorePackListItem(
							item = item,
							onItemClick = { onItemClick(item) },
							onPlayClick = { onPlayClick(item) },
						)
					}
				}
			}
		}
	}
}

@Composable
private fun StorePackListItem(
	item: StoreItemState,
	onItemClick: () -> Unit,
	onPlayClick: () -> Unit,
) {
	val defaultColor = if (item.downloaded) Green else Red
	val flagWidth by animateDpAsState(
		targetValue = if (item.isToggle) 100.dp else 10.dp,
		animationSpec = tween(FLAG_ANIMATION_MS),
		label = "flagWidth",
	)
	val animatedFlagColor by animateColorAsState(
		targetValue = item.flagColorOverride ?: defaultColor,
		animationSpec = tween(FLAG_ANIMATION_MS),
		label = "flagColor",
	)

	UnipackListItem(
		title = item.storeVO.title ?: "",
		subtitle = item.storeVO.producerName ?: "",
		hasLed = item.storeVO.isLED,
		hasAutoPlay = item.storeVO.isAutoPlay,
		indicatorFontSize = 12.sp,
		flagColor = animatedFlagColor,
		flagWidth = flagWidth,
		contentStartPadding = flagWidth,
		flagClickable = item.isToggle,
		onFlagClick = onPlayClick,
		flagContent = {
			if (item.isToggle) {
				Text(
					text = item.playText.ifEmpty {
						stringResource(if (item.downloaded) R.string.downloaded else R.string.download)
					},
					fontSize = 12.sp,
					textAlign = TextAlign.Center,
					maxLines = 1,
				)
			}
		},
		onClick = onItemClick,
		modifier = Modifier.testTag("store_pack_${item.key}"),
	)
}

/** Whether the active network reaches the internet; when it cannot be read, true, so the list timeout decides. */
internal fun hasInternet(connectivity: ConnectivityManager?): Boolean = try {
	if (connectivity == null) true else {
		val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
		capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
	}
} catch (_: SecurityException) {
	// Some devices deny network-state reads despite ACCESS_NETWORK_STATE.
	true
}
