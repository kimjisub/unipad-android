package com.kimjisub.launchpad.activity

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.kimjisub.launchpad.BuildConfig
import com.kimjisub.launchpad.ui.compose.resizeVerticalScroll
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.compose.subScreenTransition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.google.android.gms.oss.licenses.v2.OssLicensesMenuActivity
import com.google.firebase.messaging.FirebaseMessaging
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.manager.BackupFolderAccess
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.manager.putClipboard
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.SafMigrationHelper
import com.kimjisub.launchpad.tool.splitties.browse
import com.kimjisub.launchpad.tool.splitties.openAppLanguageSettings
import com.kimjisub.launchpad.tool.tryLaunch
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import org.koin.android.ext.android.inject
import splitties.activities.start
import com.google.android.material.snackbar.Snackbar

class SettingsActivity : FontCappedActivity() {
	companion object {
		const val EXTRA_INITIAL_CATEGORY = "initial_category"
		const val EXTRA_HIGHLIGHT_BACKUP = "highlight_backup"
		const val CATEGORY_STORAGE = "STORAGE"
	}

	private val prefManager: PreferenceManager by inject()
	private val workspaceManager: WorkspaceManager by inject()
	private val firstPlayGuide: FirstPlayGuide by inject()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		val initialCategory = when (intent.getStringExtra(EXTRA_INITIAL_CATEGORY)) {
			CATEGORY_STORAGE -> SettingsCategory.STORAGE
			else -> SettingsCategory.INFO
		}
		val highlightBackup = intent.getBooleanExtra(EXTRA_HIGHLIGHT_BACKUP, false)

		setContent {
			UniPadTheme {
				SettingsContent(
					activity = this,
					prefManager = prefManager,
					workspaceManager = workspaceManager,
					firstPlayGuide = firstPlayGuide,
					openStorage = initialCategory == SettingsCategory.STORAGE,
					highlightBackup = highlightBackup,
					onBackClick = { finish() },
				)
			}
		}
	}
}

/**
 * The settings: the categories and the chosen one's content. [onBackClick] puts a back arrow and the
 * title above the categories; the main screen's settings tab has neither, since the tab bar beside it
 * names it and leads away. A new [requestKey] opens the category asked for again.
 */
@Composable
internal fun SettingsContent(
	activity: ComponentActivity,
	prefManager: PreferenceManager,
	workspaceManager: WorkspaceManager,
	firstPlayGuide: FirstPlayGuide,
	openStorage: Boolean,
	highlightBackup: Boolean,
	onBackClick: (() -> Unit)?,
	modifier: Modifier = Modifier,
	requestKey: Int = 0,
	topKey: Int = 0,
	onBackupHighlightShown: () -> Unit = {},
	onThemeImportCount: (Int) -> Unit = {},
	onTransferScreen: (running: Boolean?) -> Unit = {},
) {
	val appVersionInfo = remember { activity.appVersionInfo() }
	// Themes, the Launchpad connection and moving, backing up or restoring packs open in place of the
	// categories and close back to them, the rail staying where it is. Asked for again by the library's
	// restore button, or by choosing the settings tab again.
	var subScreen by rememberSaveable(requestKey, topKey) { mutableStateOf<SettingsSubScreen?>(null) }
	// The storage location a move starts from.
	var moveSource by rememberSaveable(requestKey, topKey) { mutableStateOf<String?>(null) }
	BackHandler(enabled = subScreen != null) { subScreen = null }
	val density = LocalDensity.current
	// The categories keep the one chosen while a screen inside them is open.
	val categoriesState = rememberSaveableStateHolder()
	AnimatedContent(
		targetState = subScreen,
		transitionSpec = { subScreenTransition(goingIn = targetState != null, density = density) },
		label = "settingsSubScreen",
		modifier = modifier,
	) { open ->
		when (open) {
			SettingsSubScreen.THEME -> ThemeContent(
				activity = activity,
				prefManager = prefManager,
				onBackClick = { subScreen = null },
				onImportCount = onThemeImportCount,
			)
			SettingsSubScreen.MIDI -> MidiConnectContent(onClose = { subScreen = null })
			SettingsSubScreen.MOVE, SettingsSubScreen.BACKUP, SettingsSubScreen.RESTORE -> {
				val request = when (open) {
					SettingsSubScreen.BACKUP -> TransferRequest.backup(stringResource(R.string.backup_title))
					SettingsSubScreen.RESTORE -> TransferRequest.restore(stringResource(R.string.restore_title))
					else -> TransferRequest.moveFrom(moveSource.orEmpty())
				}
				// The transfer is cancelled if the screen goes, as it was with a screen of its own; while it
				// runs, Back and the rail are held so it cannot be left.
				val scope = rememberCoroutineScope()
				val session = remember(request) { TransferSession(activity, workspaceManager, prefManager, request, scope) }
				val running = session.executing
				DisposableEffect(running) {
					onTransferScreen(running)
					onDispose { onTransferScreen(null) }
				}
				TransferContent(session = session, onClose = { subScreen = null })
			}
			null -> categoriesState.SaveableStateProvider("categories") {
				SettingsScreen(
					appVersionInfo = appVersionInfo,
					prefManager = prefManager,
					workspaceManager = workspaceManager,
					initialCategory = if (openStorage) SettingsCategory.STORAGE else SettingsCategory.DEVICE,
					requestKey = requestKey,
					highlightBackup = highlightBackup,
					onBackupHighlightShown = onBackupHighlightShown,
					onBackClick = onBackClick,
					onThemeClick = { subScreen = SettingsSubScreen.THEME },
					onShowFirstPlayTipsAgain = firstPlayGuide::showAgain,
					onGithubClick = { activity.browse("https://github.com/kimjisub/unipad-android") },
					onOssLicenseClick = { activity.start<OssLicensesMenuActivity>() },
					onLanguageClick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
						{ activity.openAppLanguageSettings() }
					} else null,
					// A developer's tool: UniPad sends no push, so players have nothing to copy it for.
					onFcmTokenCopy = if (BuildConfig.DEBUG) {
						{ activity.copyFcmToken() }
					} else null,
					onCommunityItemClick = { action, url ->
						activity.browse(url, action)
					},
					onReconnectClick = { subScreen = SettingsSubScreen.MIDI },
					onComputerPadClick = if (BuildConfig.COMPUTER_PAD_ENTRY) {
						{ activity.start<ComputerPadActivity>() }
					} else null,
					onTransferClick = { sourcePath ->
						moveSource = sourcePath
						subScreen = SettingsSubScreen.MOVE
					},
					onBackupClick = { subScreen = SettingsSubScreen.BACKUP },
					onRestoreClick = { subScreen = SettingsSubScreen.RESTORE },
				)
			}
		}
	}
}

private fun ComponentActivity.appVersionInfo(): String {
	val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
		packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
	} else {
		@Suppress("DEPRECATION")
		packageManager.getPackageInfo(packageName, 0)
	}
	val appName = getString(R.string.app_name)
	val versionName = packageInfo.versionName
	val versionCode = PackageInfoCompat.getLongVersionCode(packageInfo)
	return "$appName $versionName ($versionCode)"
}

private fun ComponentActivity.copyFcmToken() {
	try {
		// Token registration is deprecated in firebase-messaging 25.1 in favour of installation-ID
		// registration, which turns tokens off for every install; that move is a separate change.
		@Suppress("DEPRECATION")
		val token = FirebaseMessaging.getInstance().token
		token.addOnCompleteListener { task ->
			// task.result throws when the token fetch failed (Crashlytics 2f4ba056:
			// IOException TOO_MANY_REGISTRATIONS on 4.1.4), so check first.
			if (task.isSuccessful) {
				putClipboard(task.result)
				Snackbar.make(findViewById(android.R.id.content), R.string.copied, Snackbar.LENGTH_SHORT).show()
			} else {
				val e = task.exception
				Log.err("FCM token fetch failed", e ?: IllegalStateException("no exception"))
				Snackbar.make(findViewById(android.R.id.content), e?.message ?: "FCM token unavailable", Snackbar.LENGTH_SHORT).show()
			}
		}
	} catch (e: IllegalStateException) {
		Log.err("FCM token copy failed", e)
		Snackbar.make(findViewById(android.R.id.content), e.toString(), Snackbar.LENGTH_SHORT).show()
	}
}

// -- Data --

/** A screen that opens inside the settings, in place of the categories. */
private enum class SettingsSubScreen { THEME, MIDI, MOVE, BACKUP, RESTORE }

private enum class SettingsCategory { DEVICE, PLAY, STORAGE, COMMUNITY, INFO }

private data class CategoryItemData(
	val category: SettingsCategory?,
	val titleResId: Int,
	val iconResId: Int,
)

private val categoryItems = listOf(
	CategoryItemData(SettingsCategory.DEVICE, R.string.settings_device, R.drawable.ic_pad_24dp),
	CategoryItemData(SettingsCategory.PLAY, R.string.settings_play, R.drawable.sym_play_arrow),
	CategoryItemData(SettingsCategory.STORAGE, R.string.settings_storage, R.drawable.ic_storage),
	CategoryItemData(null, R.string.settings_theme, R.drawable.ic_palette),
	CategoryItemData(SettingsCategory.COMMUNITY, R.string.community, R.drawable.sym_group),
	CategoryItemData(SettingsCategory.INFO, R.string.settings_info, R.drawable.ic_info),
)

// -- Colors --

private val NavBg = Color(0xFF111825)
private val NavItemSelected = Color(0xFF1E2E44)
private val ContentBg = Color(0xFF161E2B)
private val CardBg = Color(0xFF1E2736)
private val TextPrimary = Color(0xFFE8ECF2)
private val TextSecondary = Color(0xFF8A96A8)
// Selected and switched-on marks use the main screen's cyan, as on the rail.
private val Accent = PadCyan
private val Danger = Color(0xFFFF6B4E)
private val DividerColor = Color(0xFF2A3648)

// -- Root --

@Composable
private fun SettingsScreen(
	appVersionInfo: String,
	prefManager: PreferenceManager,
	workspaceManager: WorkspaceManager,
	modifier: Modifier = Modifier,
	initialCategory: SettingsCategory = SettingsCategory.DEVICE,
	requestKey: Int = 0,
	highlightBackup: Boolean = false,
	onBackupHighlightShown: () -> Unit = {},
	onBackClick: (() -> Unit)?,
	onThemeClick: () -> Unit,
	onGithubClick: () -> Unit,
	onOssLicenseClick: () -> Unit,
	onFcmTokenCopy: (() -> Unit)?,
	onCommunityItemClick: (action: String, url: String) -> Unit,
	onLanguageClick: (() -> Unit)? = null,
	onReconnectClick: () -> Unit = {},
	onComputerPadClick: (() -> Unit)? = null,
	onTransferClick: (sourcePath: String) -> Unit = {},
	onBackupClick: () -> Unit = {},
	onRestoreClick: () -> Unit = {},
	onShowFirstPlayTipsAgain: () -> Unit = {},
) {
	// Kept while another tab is open, and asked for again when the library's restore button opens it.
	var selectedCategory by rememberSaveable(requestKey) { mutableStateOf(initialCategory) }
	var traceLogClassic by remember { mutableStateOf(prefManager.traceLogClassic) }
	var slideMode by remember { mutableStateOf(prefManager.slideMode) }

	BoxWithConstraints(
		modifier = modifier
			.fillMaxSize()
			.background(ContentBg)
			.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Horizontal)),
	) {
		// In a narrow window (split screen) the named list would leave the content a sliver.
		val compactNav = maxWidth < COMPACT_SETTINGS_WIDTH
		CompositionLocalProvider(
			LocalSettingsPadding provides if (compactNav) 12.dp else 24.dp,
			LocalCompactSettings provides compactNav,
		) {
			Row(modifier = Modifier.fillMaxSize()) {
				// Left navigation rail
				CategoryNav(
					selectedCategory = selectedCategory,
					onCategorySelect = { selectedCategory = it },
					onBackClick = onBackClick,
					onThemeClick = onThemeClick,
					iconsOnly = compactNav,
					modifier = Modifier
						.width(if (compactNav) 72.dp else 220.dp)
						.fillMaxHeight(),
				)

				// Right content area
				Box(
					modifier = Modifier
						.weight(1f)
						.fillMaxHeight(),
				) {
					when (selectedCategory) {
						SettingsCategory.DEVICE -> DeviceContent(
							onReconnectClick = onReconnectClick,
							onComputerPadClick = onComputerPadClick,
						)

						SettingsCategory.PLAY -> PlayContent(
							onShowFirstPlayTipsAgain = onShowFirstPlayTipsAgain,
							traceLogClassic = traceLogClassic,
							onTraceLogClassicChange = {
								prefManager.traceLogClassic = it
								traceLogClassic = it
							},
							slideMode = slideMode,
							onSlideModeChange = {
								prefManager.slideMode = it
								slideMode = it
							},
						)

						SettingsCategory.COMMUNITY -> CommunityContent(onItemClick = onCommunityItemClick)

						SettingsCategory.INFO -> InfoContent(
							appVersionInfo = appVersionInfo,
							onGithubClick = onGithubClick,
							onOssLicenseClick = onOssLicenseClick,
							onFcmTokenCopy = onFcmTokenCopy,
							onLanguageClick = onLanguageClick,
						)

						SettingsCategory.STORAGE -> StorageContent(
							prefManager = prefManager,
							workspaceManager = workspaceManager,
							highlightBackup = highlightBackup,
							onBackupHighlightShown = onBackupHighlightShown,
							onTransferClick = onTransferClick,
							onBackupClick = onBackupClick,
							onRestoreClick = onRestoreClick,
						)
					}
				}
			}
		}
	}
}

/** A storage place's Transfer button, its touch area at least 48 dp. */
@Composable
private fun TransferButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
	TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) {
		Text(
			text = stringResource(R.string.transfer_button),
			color = Accent,
			fontSize = 12.sp,
		)
	}
}

// -- Left navigation --

/** Below this width the categories show their icons only, named for screen readers. */
private val COMPACT_SETTINGS_WIDTH = 480.dp

/** Space around a category's content: halved in a narrow window, where every dp goes to the rows. */
private val LocalSettingsPadding = compositionLocalOf { 24.dp }

/** Whether the settings sit in a narrow window, where a row's text takes the row's whole width. */
private val LocalCompactSettings = compositionLocalOf { false }

@Composable
private fun CategoryNav(
	selectedCategory: SettingsCategory,
	onCategorySelect: (SettingsCategory) -> Unit,
	onBackClick: (() -> Unit)?,
	onThemeClick: () -> Unit,
	iconsOnly: Boolean,
	modifier: Modifier = Modifier,
) {
	Column(
		modifier = modifier
			.background(NavBg)
			.resizeVerticalScroll()
			.padding(vertical = 24.dp, horizontal = if (iconsOnly) 8.dp else 12.dp),
	) {
		if (onBackClick != null) Row(
			verticalAlignment = Alignment.CenterVertically,
			modifier = Modifier.padding(bottom = 24.dp),
		) {
			IconButton(onClick = onBackClick) {
				Icon(
					imageVector = Icons.AutoMirrored.Filled.ArrowBack,
					contentDescription = stringResource(R.string.menu_back),
					tint = TextPrimary,
				)
			}
			Text(
				text = stringResource(R.string.setting),
				fontSize = 20.sp,
				fontWeight = FontWeight.Bold,
				color = TextPrimary,
			)
		}

		categoryItems.forEach { item ->
			val isSelected = item.category != null && item.category == selectedCategory
			val bgColor by animateColorAsState(
				targetValue = if (isSelected) NavItemSelected else Color.Transparent,
				label = "navBg",
			)
			val iconTint by animateColorAsState(
				targetValue = if (isSelected) Accent else TextSecondary,
				label = "navIcon",
			)
			val textColor by animateColorAsState(
				targetValue = if (isSelected) TextPrimary else TextSecondary,
				label = "navText",
			)

			Row(
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(10.dp))
					.background(bgColor)
					.clickable {
						if (item.category != null) onCategorySelect(item.category)
						else onThemeClick()
					}
					.semantics { selected = isSelected }
					.padding(horizontal = if (iconsOnly) 0.dp else 12.dp, vertical = 14.dp),
				horizontalArrangement = if (iconsOnly) Arrangement.Center else Arrangement.Start,
			) {
				Icon(
					painter = painterResource(item.iconResId),
					contentDescription = if (iconsOnly) stringResource(item.titleResId) else null,
					tint = iconTint,
					modifier = Modifier.size(22.dp),
				)
				if (iconsOnly) return@Row
				Spacer(Modifier.width(12.dp))
				Text(
					text = stringResource(item.titleResId),
					fontSize = 14.sp,
					fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
					color = textColor,
				)
				if (item.category == null) {
					Spacer(Modifier.weight(1f))
					Icon(
						imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
						contentDescription = null,
						tint = TextSecondary,
						modifier = Modifier.size(18.dp),
					)
				}
			}

			Spacer(Modifier.height(4.dp))
		}
	}
}

// -- Reusable row / card composables --

@Composable
private fun SettingsCard(
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit,
) {
	Surface(
		modifier = modifier.fillMaxWidth(),
		shape = RoundedCornerShape(12.dp),
		color = CardBg,
	) {
		Column { content() }
	}
}

@Composable
private fun SettingsRow(
	title: String,
	subtitle: String? = null,
	titleColor: Color = TextPrimary,
	onClick: (() -> Unit)? = null,
	trailing: @Composable (() -> Unit)? = null,
) {
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.fillMaxWidth()
			.then(
				if (onClick != null) Modifier.clickable(onClick = onClick)
				else Modifier
			)
			.padding(horizontal = 16.dp, vertical = 14.dp),
	) {
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = title,
				fontSize = 14.sp,
				color = titleColor,
			)
			if (subtitle != null) {
				Text(
					text = subtitle,
					fontSize = 12.sp,
					color = TextSecondary,
					modifier = Modifier.padding(top = 2.dp),
				)
			}
		}
		if (trailing != null) {
			Spacer(Modifier.width(12.dp))
			trailing()
		} else if (onClick != null) {
			Spacer(Modifier.width(12.dp))
			Icon(
				imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
				contentDescription = null,
				tint = TextSecondary,
				modifier = Modifier.size(20.dp),
			)
		}
	}
}

@Composable
private fun CardDivider() {
	Box(
		Modifier
			.fillMaxWidth()
			.padding(horizontal = 16.dp)
			.height(1.dp)
			.background(DividerColor),
	)
}

@Composable
private fun SectionLabel(text: String) {
	Text(
		text = text,
		fontSize = 12.sp,
		fontWeight = FontWeight.SemiBold,
		color = TextSecondary,
		letterSpacing = 0.5.sp,
		modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
	)
}

// -- Category contents --

/** One category's content: its cards in a column that scrolls when they do not fit. */
@Composable
private fun CategoryColumn(content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier = Modifier
			.fillMaxSize()
			.resizeVerticalScroll()
			.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom))
			.padding(LocalSettingsPadding.current),
		content = content,
	)
}

@Composable
private fun DeviceContent(
	onReconnectClick: () -> Unit,
	onComputerPadClick: (() -> Unit)?,
) = CategoryColumn {
	SettingsCard {
		SettingsRow(
			title = stringResource(R.string.midi_connect_title),
			onClick = onReconnectClick,
		)
		if (onComputerPadClick != null) {
			CardDivider()
			SettingsRow(
				title = stringResource(R.string.computer_pad_title),
				subtitle = stringResource(R.string.computer_pad_entry_desc),
				onClick = onComputerPadClick,
			)
		}
	}
}

@Composable
private fun PlayContent(
	onShowFirstPlayTipsAgain: () -> Unit,
	traceLogClassic: Boolean,
	onTraceLogClassicChange: (Boolean) -> Unit,
	slideMode: Boolean,
	onSlideModeChange: (Boolean) -> Unit,
) = CategoryColumn {
	SettingsCard {
		// Turns both first-play tips back on for their next chance; opens nothing now.
		if (FirstPlayGuide.offered) {
			SettingsRow(
				title = stringResource(R.string.first_play_set_title),
				onClick = onShowFirstPlayTipsAgain,
			)
			CardDivider()
		}
		SettingsRow(
			title = stringResource(R.string.trace_log_classic),
			onClick = { onTraceLogClassicChange(!traceLogClassic) },
			trailing = {
				Switch(
					checked = traceLogClassic,
					onCheckedChange = onTraceLogClassicChange,
					colors = SwitchDefaults.colors(checkedTrackColor = Accent),
				)
			},
		)
		CardDivider()
		SettingsRow(
			title = stringResource(R.string.slide_mode),
			onClick = { onSlideModeChange(!slideMode) },
			trailing = {
				Switch(
					checked = slideMode,
					onCheckedChange = onSlideModeChange,
					colors = SwitchDefaults.colors(checkedTrackColor = Accent),
				)
			},
		)
	}
}

/** The app itself: version, language, and what developers look for. */
@Composable
private fun InfoContent(
	appVersionInfo: String,
	onGithubClick: () -> Unit,
	onOssLicenseClick: () -> Unit,
	onFcmTokenCopy: (() -> Unit)?,
	onLanguageClick: (() -> Unit)?,
) = CategoryColumn {
	SettingsCard {
		SettingsRow(
			title = appVersionInfo,
			subtitle = stringResource(R.string.copyright),
		)
		CardDivider()
		SettingsRow(
			title = stringResource(R.string.language),
			onClick = onLanguageClick,
		)
	}

	Spacer(Modifier.height(24.dp))

	SettingsCard {
		SettingsRow(
			title = stringResource(R.string.github),
			onClick = onGithubClick,
		)
		CardDivider()
		SettingsRow(
			title = stringResource(R.string.openSourceLicense),
			onClick = onOssLicenseClick,
		)
		if (onFcmTokenCopy != null) {
			CardDivider()
			SettingsRow(
				title = stringResource(R.string.FCMToken),
				subtitle = stringResource(R.string.tap_to_copy),
				onClick = onFcmTokenCopy,
			)
		}
	}
}

// -- Community --

private data class CommunityItemData(
	val titleResId: Int,
	/** What tells two places apart (language, kind of help); none where it would repeat the name. */
	val subtitleResId: Int?,
	val iconResId: Int,
	val url: String,
	val action: String,
)

private val communityItems = listOf(
	CommunityItemData(
		R.string.officialHomepage, null,
		R.drawable.community_web, "https://unipad.io", Intent.ACTION_VIEW
	),
	CommunityItemData(
		R.string.officialFacebook, R.string.officialFacebook_,
		R.drawable.community_facebook, "https://www.facebook.com/playunipad", Intent.ACTION_VIEW
	),
	CommunityItemData(
		R.string.facebookCommunity, R.string.facebookCommunity_,
		R.drawable.community_facebook_group, "https://www.facebook.com/groups/playunipad",
		Intent.ACTION_VIEW
	),
	CommunityItemData(
		R.string.naverCafe, R.string.naverCafe_,
		R.drawable.community_cafe, "https://cafe.naver.com/unipad", Intent.ACTION_VIEW
	),
	CommunityItemData(
		R.string.discord, null,
		R.drawable.community_discord, "https://discord.gg/ESDgyNs", Intent.ACTION_VIEW
	),
	CommunityItemData(
		R.string.kakaotalk, R.string.kakaotalk_,
		R.drawable.community_kakaotalk,
		"https://qr.kakao.com/talk/R4p8KwFLXRZsqEjA1FrAnACDyfc-", Intent.ACTION_VIEW
	),
	CommunityItemData(
		R.string.email, R.string.email_,
		R.drawable.community_mail, "mailto:0226unipad@gmail.com", Intent.ACTION_SENDTO
	),
)

/** The places to meet other players, listed in the category itself rather than in a dialog. */
@Composable
private fun CommunityContent(
	onItemClick: (action: String, url: String) -> Unit,
) = CategoryColumn {
	SettingsCard {
		communityItems.forEachIndexed { index, item ->
			if (index > 0) CardDivider()
			Row(
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier
					.fillMaxWidth()
					.heightIn(min = 48.dp)
					.clickable { onItemClick(item.action, item.url) }
					.padding(horizontal = 16.dp, vertical = 10.dp),
			) {
				Image(
					painter = painterResource(item.iconResId),
					contentDescription = null,
					modifier = Modifier
						.size(36.dp)
						.clip(CircleShape),
				)
				Spacer(Modifier.width(12.dp))
				Column {
					Text(
						text = stringResource(item.titleResId),
						fontSize = 15.sp,
						color = TextPrimary,
					)
					if (item.subtitleResId != null) {
						Text(
							text = stringResource(item.subtitleResId),
							fontSize = 12.sp,
							color = TextSecondary,
						)
					}
				}
			}
		}
	}
}

// -- Storage content --

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StorageContent(
	prefManager: PreferenceManager,
	workspaceManager: WorkspaceManager,
	highlightBackup: Boolean = false,
	onBackupHighlightShown: () -> Unit = {},
	onTransferClick: (sourcePath: String) -> Unit = {},
	onBackupClick: () -> Unit = {},
	onRestoreClick: () -> Unit = {},
) {
	var workspaces by remember { mutableStateOf(emptyList<WorkspaceManager.Workspace>()) }
	var unipackCounts by remember { mutableStateOf(emptyMap<String, Int>()) }
	var downloadPath by remember { mutableStateOf<String?>(null) }
	val snackbarHostState = remember { SnackbarHostState() }
	val scope = rememberCoroutineScope()
	var refreshKey by remember { mutableIntStateOf(0) }

	LifecycleResumeEffect(Unit) {
		refreshKey++
		onPauseOrDispose {}
	}

	// Listing workspaces creates folders and counting packs reads every entry; on a slow card,
	// doing either while drawing froze the screen. The download target is read only once the
	// listing is back, so a choice made while counting is not overwritten.
	LaunchedEffect(refreshKey) {
		val (list, counts) = withContext(Dispatchers.IO) {
			val list = workspaceManager.availableWorkspaces.toList()
			list to list.associate { it.file.path to workspaceManager.getUnipackCount(it) }
		}
		workspaces = list
		unipackCounts = counts
		downloadPath = workspaceManager.downloadWorkspaceIn(list).file.path
	}

	Box(modifier = Modifier.fillMaxSize()) {
		Column(
			modifier = Modifier
				.fillMaxSize()
				.resizeVerticalScroll()
				.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom))
				.padding(LocalSettingsPadding.current),
		) {
			// -- Workspaces: radio (download target) --
			SectionLabel(stringResource(R.string.settings_storage))

			val compact = LocalCompactSettings.current
			SettingsCard {
				workspaces.forEachIndexed { index, workspace ->
					val isDownloadTarget = workspace.file.path == downloadPath
					val isAppStorage = workspace.removedWithApp
					val unipackCount = unipackCounts[workspace.file.path] ?: 0

					if (index > 0) CardDivider()

					Row(
						verticalAlignment = Alignment.CenterVertically,
						modifier = Modifier
							.fillMaxWidth()
							.combinedClickable(
								onClick = {
									prefManager.downloadStoragePath = workspace.file.path
									downloadPath = workspace.file.path
								},
								onLongClick = {
									scope.launch {
										snackbarHostState.showSnackbar(workspace.file.path)
									}
								},
							)
							.padding(horizontal = 16.dp, vertical = 12.dp),
					) {
						Column(modifier = Modifier.weight(1f)) {
							Text(
								text = workspace.name,
								fontSize = 14.sp,
								color = TextPrimary,
							)
							Row(
								verticalAlignment = Alignment.CenterVertically,
								modifier = Modifier.padding(top = 2.dp),
							) {
								// The count gives way first, so the mark beside it always keeps its room.
								Text(
									text = stringResource(R.string.workspace_unipack_count, unipackCount),
									fontSize = 12.sp,
									color = TextSecondary,
									modifier = Modifier.weight(1f, fill = false),
								)
								// Packs here go when UniPad is uninstalled: one mark on that place
								// alone, its meaning read out by screen readers.
								if (isAppStorage) {
									Spacer(Modifier.width(6.dp))
									Icon(
										imageVector = Icons.Outlined.WarningAmber,
										contentDescription = stringResource(R.string.workspace_desc_app_storage),
										tint = TextSecondary,
										modifier = Modifier.size(14.dp),
									)
								}
							}
							// In a narrow window Transfer goes under the count, lined up with the
							// text, and the name and count take the row's width.
							if (compact) {
								TransferButton(Modifier.offset(x = (-12).dp)) { onTransferClick(workspace.file.path) }
							}
						}
						if (!compact) {
							Spacer(Modifier.width(8.dp))
							TransferButton { onTransferClick(workspace.file.path) }
						}
						Spacer(Modifier.width(4.dp))
						RadioButton(
							selected = isDownloadTarget,
							onClick = {
								prefManager.downloadStoragePath = workspace.file.path
								downloadPath = workspace.file.path
							},
							colors = RadioButtonDefaults.colors(
								selectedColor = Accent,
								unselectedColor = TextSecondary,
							),
						)
					}
				}
			}

			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
				Spacer(Modifier.height(24.dp))

				BackupSection(
					prefManager = prefManager,
					snackbarHostState = snackbarHostState,
					highlightBackup = highlightBackup,
					onBackupHighlightShown = onBackupHighlightShown,
					onBackupClick = onBackupClick,
					onRestoreClick = onRestoreClick,
				)
			}
		}

		SnackbarHost(
			hostState = snackbarHostState,
			modifier = Modifier
				.align(Alignment.BottomCenter)
				.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom)),
		)
	}
}

// -- Backup section --

@Composable
private fun BackupSection(
	prefManager: PreferenceManager,
	snackbarHostState: SnackbarHostState,
	highlightBackup: Boolean = false,
	onBackupHighlightShown: () -> Unit = {},
	onBackupClick: () -> Unit = {},
	onRestoreClick: () -> Unit = {},
) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	// Resolved in composition so the snackbar text follows configuration changes (lint LocalContextGetResourceValueCall)
	val invalidFolderMessage = stringResource(R.string.backup_invalid_folder)
	val permissionRefusedMessage = stringResource(R.string.backup_permission_refused)
	val pickerUnavailableMessage = stringResource(R.string.picker_unavailable)

	val backupFolder = remember { BackupFolderAccess(context.contentResolver, prefManager) }
	var backupUri by remember { mutableStateOf(backupFolder.usableUri) }
	var unipackCount by remember { mutableIntStateOf(0) }
	var isHighlighted by remember { mutableStateOf(highlightBackup) }
	// The highlight answers one request: shown, it is handed back, so opening the storage again
	// later does not light it once more.
	LaunchedEffect(Unit) {
		if (highlightBackup) onBackupHighlightShown()
	}
	var showRecoveryDialog by remember { mutableStateOf(false) }
	var refreshKey by remember { mutableIntStateOf(0) }

	LifecycleResumeEffect(Unit) {
		refreshKey++
		onPauseOrDispose {}
	}

	LaunchedEffect(backupUri, refreshKey) {
		// The permission can be taken away while UniPad is in the background.
		val uri = backupFolder.usableUri
		backupUri = uri
		if (uri != null) {
			unipackCount = withContext(Dispatchers.IO) { countBackupPacks(context, uri.toUri()) }
		}
	}

	val launcher = rememberLauncherForActivityResult(
		contract = ActivityResultContracts.OpenDocumentTree()
	) { uri ->
		if (uri != null) {
			val folderName = DocumentFile.fromTreeUri(context, uri)?.name
			val result = backupFolder.connect(uri, folderName)
			if (result == BackupFolderAccess.ConnectResult.CONNECTED) {
				backupUri = uri.toString()
				// After successful connection, count packs and show recovery dialog
				scope.launch {
					val count = withContext(Dispatchers.IO) { countBackupPacks(context, uri) }
					unipackCount = count
					if (count > 0) {
						showRecoveryDialog = true
					}
				}
			} else {
				val message = when (result) {
					BackupFolderAccess.ConnectResult.PERMISSION_REFUSED -> permissionRefusedMessage
					else -> invalidFolderMessage
				}
				scope.launch {
					snackbarHostState.showSnackbar(message)
				}
			}
		}
	}

	fun launchPicker() {
		scope.launch {
			withContext(Dispatchers.IO) { BackupFolderAccess.prepareFolder() }
			if (!launcher.tryLaunch(BackupFolderAccess.pickerStartUri())) {
				snackbarHostState.showSnackbar(pickerUnavailableMessage)
			}
		}
	}

	// Pulse animation for highlight
	val highlightAlpha = if (isHighlighted) {
		val transition = rememberInfiniteTransition(label = "backupHighlight")
		val alpha by transition.animateFloat(
			initialValue = 0.3f,
			targetValue = 1f,
			animationSpec = infiniteRepeatable(
				animation = tween(800),
				repeatMode = RepeatMode.Reverse,
			),
			label = "pulseAlpha",
		)
		alpha
	} else {
		0f
	}

	val highlightModifier = if (isHighlighted) {
		Modifier
			.border(
				width = 2.dp,
				color = Accent.copy(alpha = highlightAlpha),
				shape = RoundedCornerShape(12.dp),
			)
			.testTag("settings_backup_highlighted")
	} else {
		Modifier
	}

	SectionLabel(stringResource(R.string.backup_section))

	SettingsCard(modifier = highlightModifier) {
		if (backupUri != null) {
			SettingsRow(
				title = BACKUP_FOLDER_LABEL,
				subtitle = stringResource(R.string.workspace_unipack_count, unipackCount),
			)
			CardDivider()
			SettingsRow(
				title = stringResource(R.string.backup_backup_button),
				onClick = onBackupClick,
			)
			CardDivider()
			SettingsRow(
				title = stringResource(R.string.backup_restore_button),
				onClick = {
					isHighlighted = false
					onRestoreClick()
				},
			)
			CardDivider()
			SettingsRow(
				title = stringResource(R.string.backup_revoke),
				titleColor = Danger,
				onClick = {
					isHighlighted = false
					backupFolder.disconnect()
					backupUri = null
					unipackCount = 0
				},
			)
		} else {
			SettingsRow(
				title = stringResource(R.string.backup_grant_access),
				// The folder to choose in the picker: it must be named Unipad (BackupFolderAccess).
				subtitle = BACKUP_FOLDER_LABEL,
				onClick = {
					isHighlighted = false
					launchPicker()
				},
			)
		}
	}

	// Recovery dialog — shown after successful SAF connection with packs found
	if (showRecoveryDialog) {
		RecoveryDialog(
			unipackCount = unipackCount,
			onRestore = {
				showRecoveryDialog = false
				isHighlighted = false
				onRestoreClick()
			},
			onDismiss = {
				showRecoveryDialog = false
				isHighlighted = false
			},
		)
	}
}

@Composable
private fun RecoveryDialog(
	unipackCount: Int,
	onRestore: () -> Unit,
	onDismiss: () -> Unit,
) {
	AppAlertDialog(
		onDismissRequest = onDismiss,
		containerColor = CardBg,
		titleContentColor = TextPrimary,
		title = {
			Text(
				text = stringResource(R.string.backup_recovery_title),
				fontWeight = FontWeight.Bold,
			)
		},
		text = {
			Text(
				text = stringResource(R.string.workspace_unipack_count, unipackCount),
				fontSize = 14.sp,
				color = TextSecondary,
			)
		},
		confirmButton = {
			TextButton(onClick = onRestore) {
				Text(
					text = stringResource(R.string.backup_recovery_restore),
					color = Accent,
				)
			}
		},
		dismissButton = {
			TextButton(onClick = onDismiss) {
				Text(
					text = stringResource(R.string.backup_recovery_later),
					color = TextSecondary,
				)
			}
		},
	)
}

/** The backup folder as players find it in the system folder picker. */
private const val BACKUP_FOLDER_LABEL = "Documents/${BackupFolderAccess.FOLDER_NAME}"

/** The packs the backup folder at [uri] holds, counted as the restore list shows them. */
private fun countBackupPacks(context: Context, uri: Uri): Int =
	DocumentFile.fromTreeUri(context, uri)?.let { SafMigrationHelper.backupPacks(it).size } ?: 0
