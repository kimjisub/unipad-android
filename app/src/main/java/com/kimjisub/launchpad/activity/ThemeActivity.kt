package com.kimjisub.launchpad.activity

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.adapter.ThemeItem
import com.kimjisub.launchpad.adapter.ThemeTool
import com.kimjisub.launchpad.adapter.ThemeType
import com.kimjisub.launchpad.manager.resolveBundledThemeId
import com.kimjisub.launchpad.manager.loadTheme
import com.kimjisub.launchpad.tool.PlayLayout
import com.kimjisub.launchpad.tool.ZipThemeImporter
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.tool.splitties.browse
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.compose.AppAlertDialog
import com.kimjisub.launchpad.ui.compose.ZipFolderDialog
import com.kimjisub.launchpad.ui.compose.rememberZipPicker
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.PadCyan
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.kimjisub.launchpad.tool.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ThemeActivity : BaseActivity() {

	// Imports run in the screen's composition scope, which recreating the screen would cancel.
	private var themeImports by mutableIntStateOf(0)

	override fun fontScaleRecreateBlocked() = themeImports > 0

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		turnWithDeviceOnCoverScreen()

		setContent {
			ThemeContent(
				activity = this,
				prefManager = p,
				onBackClick = { finish() },
				onImportCount = { themeImports += it },
				modifier = Modifier.belowCoverScreenCamera(),
			)
		}
	}
}

/** Shared with the iOS app; the site picks English or Korean from the browser language. */
private const val THEME_GUIDE_URL = "https://unipad.io/docs/theme"

/**
 * The themes: the list, the chosen one's preview, applying, adding from a ZIP and deleting. Shown on a
 * screen of its own and inside the settings tab. [onImportCount] gets +1 when an import starts and -1
 * when it ends, so the screen holding it can wait before it is recreated.
 */

/** The narrowest the theme list gets while the window allows it. */
private val THEME_LIST_MIN_WIDTH = 240.dp

@Composable
internal fun ThemeContent(
	activity: ComponentActivity,
	prefManager: PreferenceManager,
	onBackClick: () -> Unit,
	onImportCount: (Int) -> Unit,
	modifier: Modifier = Modifier,
) {
	// getThemePackList enumerates assets and external storage and decodes every icon; it
	// ran inside composition on the main thread.
	var themes by remember { mutableStateOf<List<ThemeItem>>(emptyList()) }
	var appliedIndex by remember(themes) { mutableIntStateOf(savedThemeIndex(prefManager, themes)) }
	val scope = rememberCoroutineScope()
	suspend fun reloadThemes() {
		themes = withContext(Dispatchers.IO) { ThemeTool.getThemePackList(activity.applicationContext) }
	}
	LaunchedEffect(Unit) { reloadThemes() }

	ThemeScreen(
		themes = themes,
		appliedIndex = appliedIndex,
		onBackClick = onBackClick,
		onApply = { index ->
			if (index < themes.size) {
				prefManager.selectedTheme = themes[index].id
				appliedIndex = index
			}
		},
		onCreateGuide = {
			activity.browse(THEME_GUIDE_URL)
		},
		onImport = { uri ->
			// Copying and extracting the ZIP used to run inside the click handler on main.
			onImportCount(1)
			scope.launch {
				try {
					withContext(Dispatchers.IO) { ZipThemeImporter.import(activity, uri) }
					reloadThemes()
					Toast.makeText(activity, activity.getString(R.string.theme_import_success), Toast.LENGTH_SHORT).show()
				} catch (e: ZipThemeImporter.InvalidThemeException) {
					Toast.makeText(activity, "${activity.getString(R.string.theme_import_invalid)}\n${e.message}", Toast.LENGTH_SHORT).show()
				} catch (e: Exception) {
					Toast.makeText(activity, "${activity.getString(R.string.theme_import_failed)}\n${e.message}", Toast.LENGTH_SHORT).show()
				} finally {
					onImportCount(-1)
				}
			}
		},
		onDelete = { themeItem ->
			val folderName = themeItem.id.removePrefix("zip://")
			scope.launch {
				val deleted = withContext(Dispatchers.IO) { ZipThemeImporter.delete(activity, folderName) }
				if (deleted) {
					if (prefManager.selectedTheme == themeItem.id) {
						prefManager.selectedTheme = activity.packageName
					}
					reloadThemes()
				}
			}
		},
		modifier = modifier,
	)
}

private fun savedThemeIndex(prefManager: PreferenceManager, themes: List<ThemeItem>): Int {
	val selectedThemeId = resolveBundledThemeId(prefManager.selectedTheme) { name ->
		themes.any { it.id == "asset://$name" }
	}
	val index = themes.indexOfFirst { it.id == selectedThemeId }
	return if (index >= 0) index else 0
}

internal data class PreviewBitmaps(
	val playbg: ImageBitmap?,
	val btn: ImageBitmap?,
	val phantom: ImageBitmap?,
	val phantomVariant: ImageBitmap?,
	val chainDrawable: ImageBitmap?,
	val isChainLed: Boolean,
	val customLogo: ImageBitmap?,
)

@Composable
private fun ThemeScreen(
	themes: List<ThemeItem>,
	appliedIndex: Int,
	onBackClick: () -> Unit,
	onApply: (Int) -> Unit,
	onCreateGuide: () -> Unit,
	onImport: (Uri) -> Unit,
	onDelete: (ThemeItem) -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	// Resolved in composition so the message follows configuration changes (lint LocalContextGetResourceValueCall)
	val pickerUnavailableMessage = stringResource(R.string.picker_unavailable)
	var selectedIndex by remember(themes) { mutableIntStateOf(appliedIndex) }
	var previewBitmaps by remember { mutableStateOf<PreviewBitmaps?>(null) }
	var deleteTarget by remember { mutableStateOf<ThemeItem?>(null) }
	var isFullscreen by remember { mutableStateOf(false) }

	BackHandler(enabled = isFullscreen) {
		isFullscreen = false
	}

	val themePicker = rememberZipPicker(ActivityResultContracts.GetContent(), "application/zip", onImport)
	ZipFolderDialog(themePicker)

	LaunchedEffect(selectedIndex, themes) {
		if (selectedIndex < themes.size) {
			val themeId = themes[selectedIndex].id
			val bitmaps = withContext(Dispatchers.IO) {
				try {
					val res = loadTheme(context, themeId, fullLoad = true)
					PreviewBitmaps(
						playbg = res.playbg?.toBitmap()?.asImageBitmap(),
						btn = res.btn?.toBitmap()?.asImageBitmap(),
						phantom = res.phantom?.toBitmap()?.asImageBitmap(),
						phantomVariant = res.phantomVariant?.toBitmap()?.asImageBitmap(),
						chainDrawable = if (res.isChainLed) {
							res.chainled?.toBitmap()?.asImageBitmap()
						} else {
							res.chain?.toBitmap()?.asImageBitmap()
						},
						isChainLed = res.isChainLed,
						customLogo = res.customLogo?.toBitmap()?.asImageBitmap(),
					)
				} catch (_: OutOfMemoryError) {
					null
				} catch (e: Exception) {
					// A theme whose theme.json was removed under us throws IllegalArgumentException;
					// only OOM was caught and the activity crashed.
					Log.err("theme preview failed: $themeId", e)
					null
				}
			}
			previewBitmaps = bitmaps
		} else {
			previewBitmaps = null
		}
	}

	// Delete confirmation dialog
	deleteTarget?.let { theme ->
		AppAlertDialog(
			onDismissRequest = { deleteTarget = null },
			title = { Text(stringResource(R.string.theme_delete_title)) },
			text = { Text(stringResource(R.string.theme_delete_confirm, theme.name)) },
			confirmButton = {
				TextButton(onClick = {
					onDelete(theme)
					deleteTarget = null
					selectedIndex = 0
				}) {
					Text(stringResource(R.string.delete))
				}
			},
			dismissButton = {
				TextButton(onClick = { deleteTarget = null }) {
					Text(stringResource(R.string.cancel))
				}
			},
		)
	}

	BoxWithConstraints(
		modifier = modifier
			.fillMaxSize()
			.background(Color(0xFF161E2B)),
	) {
		// A third of a narrow window (split screen) cut the theme names to a letter; there the list
		// takes up to 240 dp, leaving the preview at least three tenths.
		val leftPanelWidth = (maxWidth * 0.35f).coerceAtLeast(minOf(THEME_LIST_MIN_WIDTH, maxWidth * 0.7f))
		// Upright on a cover screen a list beside the preview cuts the theme names, so the preview goes under it.
		val stacked = onUprightCoverScreen()
		val listSize = if (stacked) maxHeight * 0.5f else leftPanelWidth
		val animatedListSize by key(stacked) {
			animateDpAsState(
				targetValue = if (isFullscreen) 0.dp else listSize,
				animationSpec = tween(300),
				label = "listSize",
			)
		}

		// The list draws under a bottom navigation bar but ends above it; the preview stays above it.
		val safeBottom = WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom)
		// Theme list (animated slide)
		val listPanel: @Composable (Modifier) -> Unit = { panelModifier ->
			Column(
				modifier = panelModifier
					.clipToBounds()
					.offset {
						val slide = (animatedListSize - listSize).roundToPx()
						if (stacked) IntOffset(0, slide) else IntOffset(slide, 0)
					}
					.background(Color(0xFF111825)),
			) {
				Row(
					verticalAlignment = Alignment.CenterVertically,
					modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
				) {
					IconButton(onClick = onBackClick) {
						Icon(
							imageVector = Icons.AutoMirrored.Filled.ArrowBack,
							contentDescription = stringResource(R.string.menu_back),
							tint = Color.White,
						)
					}
					Text(
						text = stringResource(R.string.theme),
						color = Color.White,
						fontSize = 24.sp,
						modifier = Modifier.weight(1f),
					)
					IconButton(onClick = { selectedIndex = themes.size }) {
						Icon(
							imageVector = Icons.Default.Add,
							contentDescription = stringResource(R.string.theme_add_title),
							tint = Color.White,
						)
					}
				}

				// The one main action, Apply, sits under the list and only while the chosen theme is not
				// the applied one; the applied theme carries the check instead.
				val canApply = selectedIndex < themes.size && selectedIndex != appliedIndex
				val bottomInset = if (stacked) 0.dp else safeBottom.asPaddingValues().calculateBottomPadding()
				LazyColumn(
					modifier = Modifier.weight(1f),
					contentPadding = PaddingValues(
						start = 12.dp,
						top = 4.dp,
						end = 12.dp,
						bottom = 4.dp + if (canApply) 0.dp else bottomInset,
					),
				) {
					itemsIndexed(themes) { index, theme ->
						ThemeListItem(
							theme = theme,
							isSelected = index == selectedIndex,
							isApplied = index == appliedIndex,
							onClick = { selectedIndex = index },
							onLongClick = if (theme.isDeletable) {
								{ deleteTarget = theme }
							} else null,
						)
					}

					item {
						AddThemeGuideItem(
							isSelected = selectedIndex == themes.size,
							onClick = { selectedIndex = themes.size },
						)
					}
				}
				if (canApply) {
					Button(
						onClick = { onApply(selectedIndex) },
						colors = ButtonDefaults.buttonColors(containerColor = BrandOrange, contentColor = OnBrandOrange),
						shape = RoundedCornerShape(24.dp),
						contentPadding = PaddingValues(horizontal = 16.dp),
						modifier = Modifier
							.fillMaxWidth()
							.padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 12.dp + bottomInset)
							.height(48.dp),
					) {
						Icon(
							imageVector = Icons.Default.Check,
							contentDescription = null,
							modifier = Modifier.size(20.dp),
						)
						Spacer(modifier = Modifier.width(8.dp))
						Text(
							text = stringResource(R.string.apply),
							fontSize = 15.sp,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
				}
			}
		}

		val previewPanel: @Composable (Modifier) -> Unit = { panelModifier ->
			Box(
				modifier = panelModifier
					.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Vertical)),
			) {
				if (selectedIndex == themes.size) {
					AddThemePanel(
						onCreateGuide = onCreateGuide,
						onImportZip = {
							if (!themePicker.launch()) {
								Toast.makeText(context, pickerUnavailableMessage, Toast.LENGTH_LONG).show()
							}
						},
					)
				} else {
					Box(modifier = Modifier.fillMaxSize().clickable { isFullscreen = !isFullscreen }) {
						Crossfade(
							targetState = previewBitmaps,
							animationSpec = tween(400),
							label = "themePreview",
						) { bitmaps ->
							ThemePreview(bitmaps)
						}
					}
				}
			}
		}

		val panels = Modifier
			.fillMaxSize()
			.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Horizontal))
		if (stacked) Column(panels) {
			listPanel(Modifier.fillMaxWidth().height(animatedListSize))
			previewPanel(Modifier.weight(1f).fillMaxWidth())
		} else Row(panels) {
			listPanel(Modifier.width(animatedListSize).fillMaxHeight())
			previewPanel(Modifier.weight(1f).fillMaxHeight())
		}
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeListItem(
	theme: ThemeItem,
	isSelected: Boolean,
	isApplied: Boolean,
	onClick: () -> Unit,
	onLongClick: (() -> Unit)? = null,
) {
	val bitmap = remember(theme.id) {
		theme.icon.toBitmap().asImageBitmap()
	}
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.fillMaxWidth()
			.padding(vertical = 3.dp)
			.selectedRowMark(isSelected)
			.then(
				if (onLongClick != null) {
					Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
				} else {
					Modifier.clickable(onClick = onClick)
				}
			)
			.padding(horizontal = 12.dp, vertical = 10.dp),
	) {
		Image(
			bitmap = bitmap,
			contentDescription = theme.name,
			modifier = Modifier
				.size(44.dp)
				.clip(RoundedCornerShape(8.dp)),
		)
		Spacer(modifier = Modifier.width(12.dp))
		Column(modifier = Modifier.weight(1f)) {
			Text(
				text = theme.name,
				color = Color.White,
				fontSize = 14.sp,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			// The kind (built-in or ZIP) leads the secondary line in the same quiet colour as the author.
			val secondary = Color.White.copy(alpha = 0.6f)
			Row(
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(
					text = stringResource(
						when (theme.type) {
							ThemeType.BUILTIN -> R.string.theme_type_builtin
							ThemeType.ZIP -> R.string.theme_type_zip
						}
					),
					color = secondary,
					fontSize = 11.sp,
					maxLines = 1,
				)
				val byline = listOfNotNull(theme.author.takeIf { it.isNotBlank() }, theme.version?.takeIf { it.isNotBlank() })
				if (byline.isNotEmpty()) {
					Text(
						text = byline.joinToString(" ", prefix = " · "),
						color = secondary,
						fontSize = 11.sp,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
			}
		}
		if (isApplied) {
			Icon(
				imageVector = Icons.Default.Check,
				contentDescription = null,
				tint = Color.White.copy(alpha = 0.8f),
				modifier = Modifier.size(22.dp),
			)
		}
	}
}

/** The chosen row, marked as the chosen tab is on the rail: a lighter plate and a cyan bar at its left edge. */
private fun Modifier.selectedRowMark(isSelected: Boolean): Modifier = this
	.clip(RoundedCornerShape(10.dp))
	.background(if (isSelected) Color.White.copy(alpha = 0.12f) else Color.Transparent)
	.drawBehind {
		if (isSelected) {
			val barHeight = 20.dp.toPx()
			drawRect(
				color = PadCyan,
				topLeft = Offset(0f, (size.height - barHeight) / 2),
				size = Size(3.dp.toPx(), barHeight),
			)
		}
	}

@Composable
private fun AddThemeGuideItem(
	isSelected: Boolean,
	onClick: () -> Unit,
) {
	// Marked like a chosen theme when it is the one chosen.
	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.fillMaxWidth()
			.padding(vertical = 3.dp)
			.selectedRowMark(isSelected)
			.clickable(onClick = onClick)
			.padding(horizontal = 12.dp, vertical = 10.dp),
	) {
		Icon(
			imageVector = Icons.Default.Add,
			contentDescription = null,
			tint = Color.White,
			modifier = Modifier.size(24.dp),
		)
		Spacer(modifier = Modifier.width(10.dp))
		Text(
			text = stringResource(R.string.theme_add_title),
			color = Color.White,
			fontSize = 15.sp,
		)
	}
}

@Composable
private fun AddThemePanel(
	onCreateGuide: () -> Unit,
	onImportZip: () -> Unit,
) {
	Box(
		modifier = Modifier
			.fillMaxSize()
			.background(Color(0xFF161E2B)),
		contentAlignment = Alignment.Center,
	) {
		Column(
			modifier = Modifier
				.width(320.dp)
				.padding(24.dp),
		) {
			Text(
				text = stringResource(R.string.theme_add_title),
				color = Color.White,
				fontSize = 20.sp,
			)
			Spacer(modifier = Modifier.height(20.dp))

			// ZIP import option
			Row(
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(12.dp))
					.background(Color.White.copy(alpha = 0.08f))
					.clickable(onClick = onImportZip)
					.padding(16.dp),
			) {
				Icon(
					imageVector = Icons.Outlined.FolderOpen,
					contentDescription = null,
					tint = Color.White.copy(alpha = 0.8f),
					modifier = Modifier.size(28.dp),
				)
				Spacer(modifier = Modifier.width(14.dp))
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = stringResource(R.string.theme_add_zip),
						color = Color.White,
						fontSize = 15.sp,
					)
				}
			}

			Spacer(modifier = Modifier.height(12.dp))

			// Create theme guide option
			Row(
				verticalAlignment = Alignment.CenterVertically,
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(12.dp))
					.background(Color.White.copy(alpha = 0.08f))
					.clickable(onClick = onCreateGuide)
					.padding(16.dp),
			) {
				Icon(
					imageVector = Icons.Outlined.Edit,
					contentDescription = null,
					tint = Color.White.copy(alpha = 0.8f),
					modifier = Modifier.size(28.dp),
				)
				Spacer(modifier = Modifier.width(14.dp))
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = stringResource(R.string.theme_add_create),
						color = Color.White,
						fontSize = 15.sp,
					)
				}
			}
		}
	}
}

// region Preview composables

@Composable
internal fun ThemePreview(bitmaps: PreviewBitmaps?) {
	if (bitmaps == null) {
		Box(
			modifier = Modifier
				.fillMaxSize()
				.background(Color(0xFF161E2B)),
		)
		return
	}

	BoxWithConstraints(modifier = Modifier.fillMaxSize().testTag("theme_preview")) {
		val logoMaxWidth = (maxWidth - 32.dp).coerceAtLeast(0.dp)
		val logoMaxHeight = maxHeight / 4
		// Background - 검정 바탕 위에 높이 기준 스케일링 (좌우 잘림 허용, 상하는 정확히 표시)
		Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
			bitmaps.playbg?.let { bg ->
				Image(
					bitmap = bg,
					contentDescription = null,
					contentScale = ContentScale.FillHeight,
					modifier = Modifier.fillMaxSize(),
				)
			}
		}

		Column(Modifier.fillMaxSize()) {
			// Give the logo its own height so the grid cannot draw over it on a short window.
			bitmaps.customLogo?.let { logo ->
				Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
					val aspect = logo.width.toFloat() / logo.height
					val logoWidth = minOf(90.dp, logoMaxWidth, logoMaxHeight * aspect)
					Image(
						bitmap = logo,
						contentDescription = null,
						contentScale = ContentScale.Fit,
						modifier = Modifier
							.padding(top = 16.dp, end = 16.dp, bottom = 8.dp)
							.size(logoWidth, logoWidth / aspect)
							.testTag("theme_preview_logo"),
					)
				}
			}

			BoxWithConstraints(
				modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
			) {
				with(LocalDensity.current) {
					val width = maxWidth.roundToPx()
					val height = maxHeight.roundToPx()
					// Use the play screen's reserved chain strips, keeping all preview cells square
					// and equally sized so the chain artwork stays visible in narrow windows too.
					val cell = PlayLayout.buttonSize(
						PlayLayout.Area(width, height, 0), 8, 8,
						square = false, sides = PlayLayout.chainSides(false, 8),
					).chain
					Row(
						verticalAlignment = Alignment.Top,
						modifier = Modifier.offset(
							x = PlayLayout.padLeft(width, cell * 8).toDp(),
							y = ((height - cell * 8) / 2).toDp(),
						),
					) {
						PadGridPreview(bitmaps, cell.toDp())
						ChainColumnPreview(bitmaps, cell.toDp())
					}
				}
			}
		}
	}
}

@Composable
private fun PadGridPreview(bitmaps: PreviewBitmaps, cellSize: Dp) {
	val cols = 8
	val rows = 8

	val litCells = remember {
		setOf(
			1 to 2, 2 to 2, 3 to 2,
			1 to 3, 3 to 3,
			1 to 4, 2 to 4, 3 to 4,
			5 to 2, 6 to 2,
			5 to 3, 6 to 3, 7 to 3,
			5 to 4, 6 to 4,
		)
	}

	val litColors = remember {
		listOf(
			Color(0x8800FF00),
			Color(0x88FF0000),
			Color(0x880088FF),
			Color(0x88FFAA00),
		)
	}

	// No spacing between cells - matching PlayActivity (cells are adjacent)
	Column(Modifier.testTag("theme_preview_pads")) {
		for (y in 0 until rows) {
			Row {
				for (x in 0 until cols) {
					Box(modifier = Modifier.size(cellSize)) {
						// Layer 1: btn background
						bitmaps.btn?.let { btnBitmap ->
							Image(
								bitmap = btnBitmap,
								contentDescription = null,
								contentScale = ContentScale.FillBounds,
								modifier = Modifier.fillMaxSize(),
							)
						}
						// Layer 2: LED color
						if ((x to y) in litCells) {
							val color = litColors[(x + y) % litColors.size]
							Box(
								modifier = Modifier
									.fillMaxSize()
									.background(color),
							)
						}
						// Layer 3: phantom on top
						val cx = cols / 2 - 1
						val cy = rows / 2 - 1
						val variantRotation = when {
							bitmaps.phantomVariant == null -> null
							x == cx && y == cy -> 0f
							x == cx + 1 && y == cy -> 90f
							x == cx && y == cy + 1 -> 270f
							x == cx + 1 && y == cy + 1 -> 180f
							else -> null
						}
						val phantomBitmap = if (variantRotation != null) {
							bitmaps.phantomVariant
						} else {
							bitmaps.phantom
						}
						phantomBitmap?.let {
							Image(
								bitmap = it,
								contentDescription = null,
								contentScale = ContentScale.FillBounds,
								modifier = Modifier
									.fillMaxSize()
									.graphicsLayer {
										rotationZ = variantRotation ?: 0f
									},
							)
						}
					}
				}
			}
		}
	}
}

@Composable
private fun ChainColumnPreview(bitmaps: PreviewBitmaps, cellSize: Dp) {
	val chainCount = 8
	val selectedChainColor = Color(0x8800FF00)

	// No spacing between cells - matching PlayActivity
	Column(Modifier.testTag("theme_preview_chains")) {
		for (i in 0 until chainCount) {
			Box(modifier = Modifier.size(cellSize)) {
				if (bitmaps.isChainLed) {
					// LED mode: btn(background) → led color(middle) → chainled(top)
					bitmaps.btn?.let { btnBitmap ->
						Image(
							bitmap = btnBitmap,
							contentDescription = null,
							contentScale = ContentScale.FillBounds,
							modifier = Modifier.fillMaxSize(),
						)
					}
					if (i == 0) {
						Box(
							modifier = Modifier
								.fillMaxSize()
								.background(selectedChainColor),
						)
					}
					bitmaps.chainDrawable?.let { chainledBitmap ->
						Image(
							bitmap = chainledBitmap,
							contentDescription = null,
							contentScale = ContentScale.FillBounds,
							modifier = Modifier.fillMaxSize(),
						)
					}
				} else {
					// Drawable mode: chain drawable only
					bitmaps.chainDrawable?.let { chainBitmap ->
						Image(
							bitmap = chainBitmap,
							contentDescription = null,
							contentScale = ContentScale.FillBounds,
							modifier = Modifier
								.fillMaxSize()
								.alpha(if (i == 0) 1f else 0.5f),
						)
					}
				}
			}
		}
	}
}

// endregion
