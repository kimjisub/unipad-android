package com.kimjisub.launchpad.activity

import android.Manifest.permission
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.platform.LocalContext
import com.kimjisub.launchpad.viewmodel.StoreViewModel
import com.kimjisub.launchpad.tool.splitties.browse
import android.content.pm.PackageManager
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
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kimjisub.launchpad.ui.compose.rememberResizeLazyListState
import com.kimjisub.launchpad.BuildConfig
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.ui.compose.StorePackPanelContent
import com.kimjisub.launchpad.ui.compose.StoreTotalPanelContent
import com.kimjisub.launchpad.ui.compose.UnipackListItem
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.theme.Gray1
import com.kimjisub.launchpad.ui.theme.Green
import com.kimjisub.launchpad.ui.theme.Red
import com.kimjisub.launchpad.ui.theme.SkyBlue
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import com.google.android.material.snackbar.Snackbar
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
	var flagColorOverride by mutableStateOf<Color?>(null)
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
				StoreContent(store, onBackClick = onBack, onDownloadStarted = notificationPermission::askIfUnanswered)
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
 * The store: its packs, the chosen pack's details and its download. [onBackClick] puts a back arrow in
 * the header; the main screen's store tab has none, since the tab bar beside it leads away.
 */
@Composable
internal fun StoreContent(
	store: StoreViewModel,
	onBackClick: (() -> Unit)?,
	onDownloadStarted: () -> Unit,
	modifier: Modifier = Modifier,
	/** A new value scrolls the list back to its top. */
	scrollTopKey: Any? = null,
) {
	val context = LocalContext.current
	val selectedItem = store.selectedItem
	val download = { item: StoreItemState -> if (store.download(item)) onDownloadStarted() }
	StoreScreen(
		storeItems = store.storeItems,
		selectedItem = selectedItem,
		onBackClick = onBackClick,
		storeCount = store.storeItems.size,
		downloadedCount = store.storeItems.count { it.downloaded },
		onItemClick = { item -> store.toggle(item) },
		onPlayClick = download,
		onDownloadClick = download,
		onYoutubeClick = {
			val item = store.selectedItem
			if (item != null) {
				context.browse("https://www.youtube.com/results?search_query=" + android.net.Uri.encode("UniPad ${item.storeVO.title} ${item.storeVO.producerName}"))
			}
		},
		scrollTopKey = scrollTopKey,
		modifier = modifier,
	)
}

private const val FLAG_ANIMATION_MS = 500

@Composable
private fun StoreScreen(
	storeItems: List<StoreItemState>,
	selectedItem: StoreItemState?,
	onBackClick: (() -> Unit)?,
	storeCount: Int,
	downloadedCount: Int,
	onItemClick: (StoreItemState) -> Unit,
	onPlayClick: (StoreItemState) -> Unit,
	onDownloadClick: (StoreItemState) -> Unit,
	onYoutubeClick: () -> Unit,
	scrollTopKey: Any?,
	modifier: Modifier = Modifier,
) {
	// The window is edge-to-edge (see onCreate) on every API level.
	val barsAndCutout = WindowInsets.barsAndCutout
	val safeBottom = barsAndCutout.only(WindowInsetsSides.Bottom)
	Row(
		modifier = modifier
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
			Crossfade(
				targetState = selectedItem != null,
				label = "panel",
			) { showPack ->
				if (showPack) {
					val item = storeItems.firstOrNull { it.isToggle }
					if (item != null) {
						StorePackPanelContent(
							title = item.storeVO.title ?: "",
							subtitle = item.storeVO.producerName ?: "",
							downloadCount = NumberFormat.getInstance()
								.format(item.storeVO.downloadCount.toLong()),
							isLED = item.storeVO.isLED,
							isAutoPlay = item.storeVO.isAutoPlay,
							isDownloaded = item.downloaded,
							isDownloading = item.downloading,
							downloadProgress = item.downloadFraction,
							downloadStatusText = item.playText,
							onDownloadClick = { onDownloadClick(item) },
							onYoutubeClick = onYoutubeClick,
							modifier = Modifier.testTag("store_detail"),
						)
					}
				} else {
					StoreTotalPanelContent(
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
				if (onBackClick != null) IconButton(onClick = onBackClick, modifier = Modifier.testTag("store_back")) {
					Icon(
						imageVector = Icons.AutoMirrored.Filled.ArrowBack,
						contentDescription = null,
						tint = Color.White,
					)
				} else Spacer(Modifier.width(12.dp))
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
				Column(
					modifier = Modifier
						.weight(1f)
						.fillMaxWidth(),
					horizontalAlignment = Alignment.CenterHorizontally,
					verticalArrangement = Arrangement.Center,
				) {
					Icon(
						painter = painterResource(R.drawable.ic_error),
						contentDescription = null,
						modifier = Modifier.size(80.dp),
						tint = Gray1,
					)
					Spacer(Modifier.height(8.dp))
					Text(
						text = stringResource(R.string.UnableToAccessServer),
						color = Gray1,
						fontSize = 13.sp,
					)
				}
			} else {
				LazyColumn(
					state = rememberResizeLazyListState(scrollTopKey),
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
