package com.kimjisub.launchpad.activity

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.diagnostics.TransferProgressRecorder
import com.kimjisub.launchpad.manager.BackupFolderAccess
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.tool.SafMigrationHelper
import com.kimjisub.launchpad.tool.ScreenHold
import com.kimjisub.launchpad.tool.tryLaunch
import com.kimjisub.launchpad.ui.compose.SearchField
import com.kimjisub.launchpad.ui.compose.barsAndCutout
import com.kimjisub.launchpad.ui.compose.configureSearchWindowInsets
import com.kimjisub.launchpad.ui.theme.BrandOrange
import com.kimjisub.launchpad.ui.theme.Green
import com.kimjisub.launchpad.ui.theme.OnBrandOrange
import com.kimjisub.launchpad.ui.theme.Orange
import com.kimjisub.launchpad.ui.theme.PadCyan
import com.kimjisub.launchpad.ui.theme.Red
import com.kimjisub.launchpad.ui.theme.UniPadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.io.File

class TransferActivity : FontCappedActivity() {

	companion object {
		const val EXTRA_SOURCE_TYPE = "source_type"
		const val EXTRA_SOURCE_PATH = "source_path"
		const val EXTRA_TARGET_TYPE = "target_type"
		const val EXTRA_TARGET_PATH = "target_path"
		const val EXTRA_MODE = "transfer_mode"
		const val EXTRA_TITLE = "title"
	}

	private val workspaceManager: WorkspaceManager by inject()
	private val prefManager: PreferenceManager by inject()

	// Loading, the user's preparation choices, the running transfer and its result all belong to
	// this screen. Keep them until it closes; the next screen applies the cap.
	override fun fontScaleRecreateBlocked() = true

	private lateinit var session: TransferSession

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		configureSearchWindowInsets(window)

		val request = TransferRequest(
			sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE),
			sourcePath = intent.getStringExtra(EXTRA_SOURCE_PATH),
			targetType = intent.getStringExtra(EXTRA_TARGET_TYPE),
			targetPath = intent.getStringExtra(EXTRA_TARGET_PATH),
			move = intent.getStringExtra(EXTRA_MODE) == "move",
			title = intent.getStringExtra(EXTRA_TITLE),
		)
		session = TransferSession(this, workspaceManager, prefManager, request, lifecycleScope)
		setContent {
			UniPadTheme {
				TransferContent(session = session, onClose = { finish() })
			}
		}
	}
}

/** What a transfer screen opens on: the source, the target and the mode it starts from. */
internal data class TransferRequest(
	val sourceType: String? = null,
	val sourcePath: String? = null,
	val targetType: String? = null,
	val targetPath: String? = null,
	val move: Boolean = false,
	val title: String? = null,
) {
	companion object {
		fun moveFrom(sourcePath: String) = TransferRequest(sourceType = "workspace", sourcePath = sourcePath)
		fun backup(title: String) = TransferRequest(targetType = "backup", title = title)
		fun restore(title: String) = TransferRequest(sourceType = "backup", title = title)
	}
}

/**
 * Moving, backing up or restoring packs, from choosing them to the result. It lives as long as the
 * screen showing it: a transfer runs in [scope] and is cancelled with it, and it pauses at its next
 * safe point while that screen is hidden ([hold]), since Android kills a hidden app that keeps a CPU
 * busy.
 */
internal class TransferSession(
	private val context: Context,
	private val workspaceManager: WorkspaceManager,
	prefManager: PreferenceManager,
	val request: TransferRequest,
	private val scope: CoroutineScope,
) {
	private val backupFolder = BackupFolderAccess(context.contentResolver, prefManager)
	private val screenHold = ScreenHold()

	var state by mutableStateOf<TransferState>(TransferState.Loading)
		private set
	var pausedWhileAway by mutableStateOf(false)
		private set

	val executing get() = state is TransferState.Executing

	init {
		load()
	}

	fun hold() {
		screenHold.hold()
		val executing = state as? TransferState.Executing ?: return
		pausedWhileAway = true
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			// The pack in progress is not done yet.
			TransferProgressRecorder(context.applicationContext).left((executing.current - 1).coerceAtLeast(0), executing.total)
		}
	}

	/** Also called when the screen goes away for good: a worker held at a checkpoint must wake to stop. */
	fun release() = screenHold.release()

	/** The folder the backup picker returned. */
	fun connectBackupFolder(uri: Uri) {
		when (backupFolder.connect(uri, DocumentFile.fromTreeUri(context, uri)?.name)) {
			// Re-scan to pick up the new SAF uri
			BackupFolderAccess.ConnectResult.CONNECTED -> load()
			BackupFolderAccess.ConnectResult.WRONG_FOLDER -> toast(R.string.backup_invalid_folder)
			BackupFolderAccess.ConnectResult.PERMISSION_REFUSED -> toast(R.string.backup_permission_refused)
		}
	}

	fun toast(@StringRes message: Int) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

	private fun configuration() = state as? TransferState.Configuration

	fun toggleItem(index: Int) {
		val current = configuration() ?: return
		current.items[index] = current.items[index].copy(selected = !current.items[index].selected)
	}

	fun selectAll(selectAll: Boolean) {
		val current = configuration() ?: return
		current.items.forEachIndexed { i, item -> current.items[i] = item.copy(selected = selectAll) }
	}

	fun selectFiltered(filteredIndices: List<Int>, selectAll: Boolean) {
		val current = configuration() ?: return
		filteredIndices.forEach { i -> current.items[i] = current.items[i].copy(selected = selectAll) }
	}

	fun selectTarget(targetId: String) {
		val current = configuration() ?: return
		state = current.copy(selectedTargetId = targetId, showFormatSelector = targetId == "backup")
	}

	fun selectMode(mode: TransferMode) {
		state = configuration()?.copy(mode = mode) ?: return
	}

	fun selectFormat(format: TransferFormat) {
		state = configuration()?.copy(format = format) ?: return
	}

	private fun load() {
		state = TransferState.Loading
		scope.launch {
			val sourceType = request.sourceType
			val sourcePath = request.sourcePath
			val targetType = request.targetType
			val targetPath = request.targetPath
			val mode = if (request.move) TransferMode.MOVE else TransferMode.COPY

			val workspaces = loadWorkspaces()
			val backupSafUri = backupFolder.usableUri
			val targets = buildAllTargets(workspaces, backupSafUri)

			// Determine source and items
			when {
				sourceType == "workspace" && sourcePath != null -> {
					val items = withContext(Dispatchers.IO) { scanWorkspaceItems(File(sourcePath)) }
					val ws = workspaces.firstOrNull { it.file.path == sourcePath }
					val selectedTarget = when {
						targetType == "backup" -> "backup"
						targetPath != null -> targets.firstOrNull { it.file?.path == targetPath }?.id
						else -> null
					}
					state = TransferState.Configuration(
						sourceName = ws?.name ?: File(sourcePath).name,
						sourceId = "ws:$sourcePath",
						sourceSelectable = false,
						items = mutableStateListOf(*items.toTypedArray()),
						targets = targets.filter { it.id != "ws:$sourcePath" },
						selectedTargetId = selectedTarget,
						mode = mode,
						showFormatSelector = selectedTarget == "backup",
					)
				}

				sourceType == "backup" -> {
					if (backupSafUri != null) {
						val items = withContext(Dispatchers.IO) { scanBackupItems(backupSafUri) }
						state = TransferState.Configuration(
							sourceName = "Documents/Unipad",
							sourceId = "backup",
							sourceSelectable = false,
							items = mutableStateListOf(*items.toTypedArray()),
							targets = targets.filter { it.id != "backup" },
							selectedTargetId = targetPath?.let { p -> targets.firstOrNull { it.file?.path == p }?.id },
							mode = mode,
						)
					} else {
						// Need SAF permission first
						state = TransferState.Configuration(
							sourceName = "Documents/Unipad",
							sourceId = "backup",
							sourceSelectable = false,
							items = mutableStateListOf(),
							targets = targets.filter { it.id != "backup" },
							selectedTargetId = null,
							mode = mode,
							needsSourceSaf = true,
						)
					}
				}

				targetType == "backup" -> {
					// Source not specified, let user pick from workspaces
					// Target is fixed to backup folder
					val backupTarget = targets.firstOrNull { it.id == "backup" }
					state = TransferState.Configuration(
						sourceName = "",
						sourceId = null,
						sourceSelectable = true,
						items = mutableStateListOf(),
						targets = if (backupTarget != null) listOf(backupTarget) else emptyList(),
						selectedTargetId = "backup",
						mode = mode,
						format = TransferFormat.ZIP,
						showFormatSelector = true,
						sourceOptions = targets.filter { it.id != "backup" && it.file != null },
						fixedTargetName = backupTarget?.name ?: context.getString(R.string.workspace_backup_documents),
					)
				}

				else -> {
					// Generic: let user pick source workspace
					state = TransferState.Configuration(
						sourceName = "",
						sourceId = null,
						sourceSelectable = true,
						items = mutableStateListOf(),
						targets = targets,
						selectedTargetId = null,
						mode = mode,
						sourceOptions = targets.filter { it.file != null },
					)
				}
			}
		}
	}

	fun selectSource(sourceId: String) {
		if (configuration()?.sourceSelectable != true) return
		scope.launch {
			val current = configuration() ?: return@launch
			val sourceTarget = (current.sourceOptions ?: emptyList()).firstOrNull { it.id == sourceId }
				?: return@launch

			val items = if (sourceTarget.file != null) {
				withContext(Dispatchers.IO) { scanWorkspaceItems(sourceTarget.file) }
			} else if (sourceTarget.safUri != null) {
				withContext(Dispatchers.IO) { scanBackupItems(sourceTarget.safUri) }
			} else emptyList()

			val newTargets = if (current.fixedTargetName != null) {
				// Target is fixed (e.g. backup mode) - keep existing targets
				current.targets
			} else {
				buildAllTargets(loadWorkspaces()).filter { it.id != sourceId }
			}
			state = current.copy(
				sourceName = sourceTarget.name,
				sourceId = sourceId,
				items = mutableStateListOf(*items.toTypedArray()),
				targets = newTargets,
			)
		}
	}

	// Listing workspaces creates folders, which froze the screen on a slow card.
	private suspend fun loadWorkspaces(): List<WorkspaceManager.Workspace> =
		withContext(Dispatchers.IO) { workspaceManager.availableWorkspaces.toList() }

	private fun buildAllTargets(
		workspaces: List<WorkspaceManager.Workspace>,
		backupSafUri: String? = backupFolder.usableUri,
	): List<TransferTarget> {
		val targets = mutableListOf<TransferTarget>()
		workspaces.forEach { ws ->
			targets.add(
				TransferTarget(
					id = "ws:${ws.file.path}",
					name = ws.name,
					description = getWorkspaceDescription(ws),
					file = ws.file,
				)
			)
		}
		if (backupSafUri != null) {
			targets.add(
				TransferTarget(
					id = "backup",
					name = context.getString(R.string.workspace_backup_documents),
					description = context.getString(R.string.backup_backup_description),
					safUri = backupSafUri,
				)
			)
		} else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			targets.add(
				TransferTarget(
					id = "backup",
					name = context.getString(R.string.workspace_backup_documents),
					description = context.getString(R.string.backup_backup_description),
					needsSaf = true,
				)
			)
		}
		return targets
	}

	private fun scanWorkspaceItems(dir: File): List<TransferItem> {
		if (!dir.exists() || !dir.canRead()) return emptyList()
		return WorkspaceManager.packFolders(dir).map { TransferItem(name = it.name, file = it) }
	}

	private fun scanBackupItems(safUri: String): List<TransferItem> {
		val treeDoc = DocumentFile.fromTreeUri(context, safUri.toUri()) ?: return emptyList()
		return SafMigrationHelper.backupPacks(treeDoc).mapNotNull { doc ->
			val name = doc.name ?: return@mapNotNull null
			if (doc.isDirectory) TransferItem(name = name, documentFile = doc)
			else TransferItem(name = name.removeSuffix(".zip"), documentFile = doc, isZip = true)
		}
	}

	fun startTransfer() {
		val config = configuration() ?: return
		val selectedItems = config.items.filter { it.selected }
		if (selectedItems.isEmpty()) return
		val targetId = config.selectedTargetId ?: return
		val target = config.targets.firstOrNull { it.id == targetId } ?: return
		val deleteSource = config.mode == TransferMode.MOVE

		state = TransferState.Executing(0, selectedItems.size, "")
		pausedWhileAway = false

		scope.launch {
			val helper = SafMigrationHelper(context, screenHold::awaitRelease)
			val result: SafMigrationHelper.TransferResult

			val sourceFiles = selectedItems.mapNotNull { it.file }

			result = when {
				// File → File
				sourceFiles.isNotEmpty() && target.file != null -> {
					helper.transferFileToFile(sourceFiles, target.file, deleteSource) { cur, total, name ->
						state = TransferState.Executing(cur, total, name)
					}
				}
				// File → SAF (ZIP format)
				sourceFiles.isNotEmpty() && target.safUri != null && config.format == TransferFormat.ZIP -> {
					val treeDoc = DocumentFile.fromTreeUri(context, target.safUri.toUri())
					if (treeDoc != null) {
						helper.transferFileToSafZip(sourceFiles, treeDoc, deleteSource) { cur, total, name ->
							state = TransferState.Executing(cur, total, name)
						}
					} else {
						SafMigrationHelper.TransferResult(selectedItems.size, 0, 0, selectedItems.size, listOf("Cannot access backup folder"))
					}
				}
				// File → SAF (folder format)
				sourceFiles.isNotEmpty() && target.safUri != null -> {
					val treeDoc = DocumentFile.fromTreeUri(context, target.safUri.toUri())
					if (treeDoc != null) {
						helper.transferFileToSaf(sourceFiles, treeDoc, deleteSource) { cur, total, name ->
							state = TransferState.Executing(cur, total, name)
						}
					} else {
						SafMigrationHelper.TransferResult(selectedItems.size, 0, 0, selectedItems.size, listOf("Cannot access backup folder"))
					}
				}
				// SAF → File (mixed: folders + ZIPs)
				target.file != null -> {
					val folderItems = selectedItems.filter { !it.isZip && it.documentFile != null }
					val zipItems = selectedItems.filter { it.isZip && it.documentFile != null }

					var totalTransferred = 0
					var totalSkipped = 0
					var totalFailed = 0
					val totalErrors = mutableListOf<String>()
					var progressOffset = 0

					if (folderItems.isNotEmpty()) {
						val folderResult = helper.transferSafToFile(
							folderItems.map { it.documentFile!! },
							target.file,
							deleteSource,
						) { cur, total, name ->
							state = TransferState.Executing(cur, selectedItems.size, name)
						}
						totalTransferred += folderResult.transferred
						totalSkipped += folderResult.skipped
						totalFailed += folderResult.failed
						totalErrors.addAll(folderResult.errors)
						progressOffset = folderItems.size
					}

					if (zipItems.isNotEmpty()) {
						val zipResult = helper.transferSafZipToFile(
							zipItems.map { it.documentFile!! },
							target.file,
							deleteSource,
						) { cur, total, name ->
							state = TransferState.Executing(progressOffset + cur, selectedItems.size, name)
						}
						totalTransferred += zipResult.transferred
						totalSkipped += zipResult.skipped
						totalFailed += zipResult.failed
						totalErrors.addAll(zipResult.errors)
					}

					SafMigrationHelper.TransferResult(
						selectedItems.size, totalTransferred, totalSkipped, totalFailed, totalErrors,
					)
				}
				else -> SafMigrationHelper.TransferResult(selectedItems.size, 0, 0, selectedItems.size, listOf("Invalid source/target combination"))
			}

			state = TransferState.Complete(result)
		}.invokeOnCompletion {
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) TransferProgressRecorder(context.applicationContext).finished()
		}
	}

	private fun getWorkspaceDescription(workspace: WorkspaceManager.Workspace): String {
		val name = workspace.name
		return when {
			name == context.getString(R.string.workspace_app_storage) ->
				context.getString(R.string.workspace_desc_app_storage)
			name == context.getString(R.string.workspace_documents_android10) ->
				context.getString(R.string.workspace_desc_documents_android10)
			name.contains("SD") ->
				context.getString(R.string.workspace_desc_external_sd)
			else -> ""
		}
	}
}

/**
 * The transfer screen for [session]: [onClose] leaves it from its back arrow and once done. While a
 * transfer runs, Back does nothing and the screen stays on, since a transfer pauses while it is off.
 */
@Composable
internal fun TransferContent(session: TransferSession, onClose: () -> Unit, modifier: Modifier = Modifier) {
	val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
		if (uri != null) session.connectBackupFolder(uri)
	}
	val lifecycleOwner = LocalLifecycleOwner.current
	DisposableEffect(session, lifecycleOwner) {
		val observer = LifecycleEventObserver { _, event ->
			when (event) {
				Lifecycle.Event.ON_START -> session.release()
				Lifecycle.Event.ON_STOP -> session.hold()
				else -> Unit
			}
		}
		lifecycleOwner.lifecycle.addObserver(observer)
		onDispose {
			lifecycleOwner.lifecycle.removeObserver(observer)
			session.release()
		}
	}
	val executing = session.executing
	val window = LocalActivity.current?.window
	DisposableEffect(executing, window) {
		// A transfer pauses while the screen is off, so the screen stays on while one runs.
		if (executing) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
		onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
	}
	TransferScreen(
		state = session.state,
		customTitle = session.request.title,
		pausedWhileAway = session.pausedWhileAway,
		onItemToggle = session::toggleItem,
		onSelectAll = session::selectAll,
		onSelectFiltered = session::selectFiltered,
		onTargetSelect = session::selectTarget,
		onModeSelect = session::selectMode,
		onFormatSelect = session::selectFormat,
		onSourceSelect = session::selectSource,
		onGrantBackupAccess = {
			if (!picker.tryLaunch(BackupFolderAccess.pickerStartUri())) session.toast(R.string.picker_unavailable)
		},
		onStartTransfer = session::startTransfer,
		onCancel = onClose,
		onDone = onClose,
		modifier = modifier,
	)
}

// -- Data --

internal data class TransferItem(
	val name: String,
	val file: File? = null,
	val documentFile: DocumentFile? = null,
	val selected: Boolean = true,
	val isZip: Boolean = false,
)

internal data class TransferTarget(
	val id: String,
	val name: String,
	val description: String = "",
	val file: File? = null,
	val safUri: String? = null,
	val needsSaf: Boolean = false,
)

internal enum class TransferMode { COPY, MOVE }
internal enum class TransferFormat { FOLDER, ZIP }

// -- State --

internal sealed class TransferState {
	data object Loading : TransferState()
	data class Configuration(
		val sourceName: String,
		val sourceId: String?,
		val sourceSelectable: Boolean,
		val items: MutableList<TransferItem>,
		val targets: List<TransferTarget>,
		val selectedTargetId: String?,
		val mode: TransferMode = TransferMode.COPY,
		val format: TransferFormat = TransferFormat.FOLDER,
		val showFormatSelector: Boolean = false,
		val sourceOptions: List<TransferTarget>? = null,
		val needsSourceSaf: Boolean = false,
		val fixedTargetName: String? = null,
	) : TransferState()

	data class Executing(val current: Int, val total: Int, val currentName: String) : TransferState()
	data class Complete(val result: SafMigrationHelper.TransferResult) : TransferState()
}

// -- Colors (matching SettingsActivity) --

private val ContentBg = Color(0xFF161E2B)
private val CardBg = Color(0xFF1E2736)
private val TextPrimary = Color(0xFFE8ECF2)
private val TextSecondary = Color(0xFF8A96A8)
// Selection (checked packs, the chosen target and mode) and progress are the main screen's cyan; the
// one action to take is its orange button.
private val Accent = PadCyan
private val DividerColor = Color(0xFF2A3648)
private val DisabledAlpha = 0.38f

// -- Root --

@Composable
private fun TransferScreen(
	state: TransferState,
	customTitle: String? = null,
	pausedWhileAway: Boolean,
	onItemToggle: (Int) -> Unit,
	onSelectAll: (Boolean) -> Unit,
	onSelectFiltered: (List<Int>, Boolean) -> Unit,
	onTargetSelect: (String) -> Unit,
	onModeSelect: (TransferMode) -> Unit,
	onFormatSelect: (TransferFormat) -> Unit,
	onSourceSelect: (String) -> Unit,
	onGrantBackupAccess: () -> Unit,
	onStartTransfer: () -> Unit,
	onCancel: () -> Unit,
	onDone: () -> Unit,
	modifier: Modifier = Modifier,
) {
	BackHandler(enabled = state is TransferState.Executing) { /* no-op during transfer */ }

	Column(
		modifier = modifier
			.fillMaxSize()
			.background(ContentBg)
			.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Horizontal)),
	) {
		TopBar(
			state = state,
			title = customTitle,
			onStartTransfer = onStartTransfer,
			onCancel = onCancel,
		)

		Box(
			modifier = Modifier
				.fillMaxSize()
				.padding(horizontal = 24.dp),
			contentAlignment = Alignment.TopCenter,
		) {
			when (state) {
				is TransferState.Loading -> LoadingContent()
				is TransferState.Configuration -> ConfigurationContent(
					state = state,
					onItemToggle = onItemToggle,
					onSelectAll = onSelectAll,
					onSelectFiltered = onSelectFiltered,
					onTargetSelect = onTargetSelect,
					onModeSelect = onModeSelect,
					onFormatSelect = onFormatSelect,
					onSourceSelect = onSourceSelect,
					onGrantBackupAccess = onGrantBackupAccess,
				)
				is TransferState.Executing -> ExecutingContent(state, pausedWhileAway)
				is TransferState.Complete -> CompleteContent(
					result = state.result,
					onDone = onDone,
				)
			}
		}
	}
}

// -- Top Bar --

@Composable
private fun TopBar(
	state: TransferState,
	title: String? = null,
	onStartTransfer: () -> Unit,
	onCancel: () -> Unit,
) {
	val startEnabled = if (state is TransferState.Configuration) {
		val hasSelection = state.items.any { it.selected }
		val hasTarget = state.selectedTargetId != null
		val targetAccessible = state.targets.firstOrNull { it.id == state.selectedTargetId }?.needsSaf != true
		hasSelection && hasTarget && targetAccessible && state.sourceId != null
	} else false

	Row(
		verticalAlignment = Alignment.CenterVertically,
		modifier = Modifier
			.fillMaxWidth()
			.background(ContentBg)
			.padding(horizontal = 8.dp, vertical = 12.dp),
	) {
		IconButton(
			onClick = {
				if (state !is TransferState.Executing) onCancel()
			},
		) {
			Icon(
				imageVector = Icons.AutoMirrored.Filled.ArrowBack,
				contentDescription = null,
				tint = TextPrimary,
			)
		}
		Text(
			text = title ?: stringResource(R.string.transfer_title),
			fontSize = 20.sp,
			fontWeight = FontWeight.Bold,
			color = TextPrimary,
		)
		Spacer(Modifier.weight(1f))
		if (state is TransferState.Configuration) {
			Button(
				onClick = onStartTransfer,
				enabled = startEnabled,
				colors = ButtonDefaults.buttonColors(
					containerColor = BrandOrange,
					contentColor = OnBrandOrange,
					disabledContainerColor = BrandOrange.copy(alpha = DisabledAlpha),
					disabledContentColor = OnBrandOrange.copy(alpha = DisabledAlpha),
				),
			) {
				Text(stringResource(R.string.transfer_start))
			}
		}
	}
}

// -- Loading --

@Composable
private fun LoadingContent() {
	Box(
		modifier = Modifier.fillMaxSize(),
		contentAlignment = Alignment.Center,
	) {
		CircularProgressIndicator(color = Accent, modifier = Modifier.size(32.dp))
	}
}

// -- Configuration --

@Composable
private fun ConfigurationContent(
	state: TransferState.Configuration,
	onItemToggle: (Int) -> Unit,
	onSelectAll: (Boolean) -> Unit,
	onSelectFiltered: (List<Int>, Boolean) -> Unit,
	onTargetSelect: (String) -> Unit,
	onModeSelect: (TransferMode) -> Unit,
	onFormatSelect: (TransferFormat) -> Unit,
	onSourceSelect: (String) -> Unit,
	onGrantBackupAccess: () -> Unit,
) {
	var searchQuery by remember { mutableStateOf("") }
	// The lists draw under a bottom navigation bar and the keyboard but end above both, so their last
	// rows can still be scrolled into view; the right column, which the keyboard covers, ends above the bar.
	val listBottom = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues()
	Row(
		modifier = Modifier.fillMaxSize(),
		horizontalArrangement = Arrangement.spacedBy(16.dp),
	) {
		// Left: Source items / source selection
		Column(
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight(),
		) {
			if (state.sourceSelectable && state.sourceId == null) {
				// Source selection mode
				SectionLabel(stringResource(R.string.transfer_select_source))
				LazyColumn(modifier = Modifier.weight(1f), contentPadding = listBottom) {
					itemsIndexed(state.sourceOptions ?: emptyList()) { _, source ->
						TransferCard(
							modifier = Modifier
								.fillMaxWidth()
								.padding(bottom = 8.dp)
								.clickable { onSourceSelect(source.id) },
						) {
							Row(
								modifier = Modifier.padding(12.dp),
								verticalAlignment = Alignment.CenterVertically,
							) {
								Column(modifier = Modifier.weight(1f)) {
									Text(
										text = source.name,
										color = TextPrimary,
										fontSize = 14.sp,
										fontWeight = FontWeight.SemiBold,
									)
									if (source.description.isNotEmpty()) {
										Text(
											text = source.description,
											color = TextSecondary,
											fontSize = 11.sp,
											modifier = Modifier.padding(top = 2.dp),
										)
									}
								}
							}
						}
					}
				}
			} else if (state.needsSourceSaf) {
				SectionLabel(stringResource(R.string.transfer_source) + ": " + state.sourceName)
				Spacer(Modifier.height(8.dp))
				Text(
					text = stringResource(R.string.migration_source_status_no_access),
					color = Orange,
					fontSize = 12.sp,
				)
				Spacer(Modifier.height(8.dp))
				Button(
					onClick = onGrantBackupAccess,
					colors = mainActionColors(),
				) {
					Text(stringResource(R.string.migration_grant_access))
				}
			} else {
				// Item checklist
				SectionLabel(stringResource(R.string.transfer_source) + ": " + state.sourceName)

				if (state.items.isNotEmpty()) {
					// Search bar
					SearchField(
						query = searchQuery,
						onQueryChange = { searchQuery = it },
						modifier = Modifier
							.fillMaxWidth()
							.padding(bottom = 8.dp),
					)

					// Build filtered list with original indices
					val filteredItems = state.items.mapIndexedNotNull { index, item ->
						if (searchQuery.isBlank() || item.name.contains(searchQuery, ignoreCase = true)) {
							index to item
						} else null
					}

					// Select all row (operates on filtered items)
					val filteredIndices = filteredItems.map { it.first }
					val allFilteredSelected = filteredItems.all { it.second.selected }
					Row(
						verticalAlignment = Alignment.CenterVertically,
						modifier = Modifier
							.clickable {
								if (searchQuery.isBlank()) onSelectAll(!allFilteredSelected)
								else onSelectFiltered(filteredIndices, !allFilteredSelected)
							}
							.padding(vertical = 4.dp),
					) {
						Checkbox(
							checked = allFilteredSelected && filteredItems.isNotEmpty(),
							onCheckedChange = {
								if (searchQuery.isBlank()) onSelectAll(it)
								else onSelectFiltered(filteredIndices, it)
							},
							colors = CheckboxDefaults.colors(
								checkedColor = Accent,
								uncheckedColor = TextSecondary,
							),
						)
						Text(
							text = if (allFilteredSelected && filteredItems.isNotEmpty()) stringResource(R.string.transfer_deselect_all)
							else stringResource(R.string.transfer_select_all),
							color = TextPrimary,
							fontSize = 13.sp,
						)
						Spacer(Modifier.weight(1f))
						Text(
							text = stringResource(R.string.transfer_selected_count, state.items.count { it.selected }),
							color = TextSecondary,
							fontSize = 12.sp,
						)
					}

					LazyColumn(modifier = Modifier.weight(1f), contentPadding = listBottom) {
						itemsIndexed(filteredItems) { _, (originalIndex, item) ->
							// Read selected state directly from snapshot state list
							// to ensure LazyColumn items recompose on changes
							val isSelected = state.items[originalIndex].selected
							Row(
								verticalAlignment = Alignment.CenterVertically,
								modifier = Modifier
									.fillMaxWidth()
									.clickable { onItemToggle(originalIndex) }
									.padding(vertical = 2.dp),
							) {
								Checkbox(
									checked = isSelected,
									onCheckedChange = { onItemToggle(originalIndex) },
									colors = CheckboxDefaults.colors(
										checkedColor = Accent,
										uncheckedColor = TextSecondary,
									),
								)
								// Folder/ZIP indicator
								if (item.isZip) {
									Text(
										text = "ZIP",
										color = Color.White,
										fontSize = 10.sp,
										fontWeight = FontWeight.Bold,
										modifier = Modifier
											.background(DividerColor, RoundedCornerShape(4.dp))
											.padding(horizontal = 5.dp, vertical = 1.dp),
									)
								} else {
									Icon(
										painter = painterResource(R.drawable.baseline_folder_open_white_24),
										contentDescription = null,
										tint = TextSecondary,
										modifier = Modifier.size(18.dp),
									)
								}
								Spacer(Modifier.width(6.dp))
								Text(
									text = item.name,
									color = if (isSelected) TextPrimary else TextSecondary,
									fontSize = 13.sp,
								)
							}
						}
					}
				} else {
					Text(
						text = stringResource(R.string.transfer_no_items),
						color = TextSecondary,
						fontSize = 13.sp,
						modifier = Modifier.padding(top = 8.dp),
					)
				}
			}
		}

		// Right: Target selection + mode
		Column(
			modifier = Modifier
				.weight(1f)
				.fillMaxHeight()
				.verticalScroll(rememberScrollState())
				.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom)),
		) {
			SectionLabel(stringResource(R.string.transfer_target))

			if (state.fixedTargetName != null) {
				// Fixed target (e.g. backup mode)
				TransferCard(
					modifier = Modifier
						.fillMaxWidth()
						.padding(bottom = 8.dp),
				) {
					Column(modifier = Modifier.padding(16.dp)) {
						Text(
							text = state.fixedTargetName,
							color = TextPrimary,
							fontSize = 14.sp,
							fontWeight = FontWeight.SemiBold,
						)
						val backupTarget = state.targets.firstOrNull { it.id == state.selectedTargetId }
						if (backupTarget != null) {
							if (backupTarget.needsSaf) {
								Spacer(Modifier.height(4.dp))
								Text(
									text = stringResource(R.string.migration_source_status_no_access),
									color = Orange,
									fontSize = 12.sp,
								)
								Spacer(Modifier.height(8.dp))
								Button(
									onClick = onGrantBackupAccess,
									colors = mainActionColors(),
								) {
									Text(stringResource(R.string.migration_grant_access))
								}
							} else if (backupTarget.description.isNotEmpty()) {
								Text(
									text = backupTarget.description,
									color = TextSecondary,
									fontSize = 11.sp,
									modifier = Modifier.padding(top = 2.dp),
								)
							}
						}
					}
				}
			} else {
				state.targets.forEach { target ->
					val isSameAsSource = target.id == state.sourceId
					val enabled = !isSameAsSource && !target.needsSaf
					val isSelected = target.id == state.selectedTargetId

					TransferCard(
						modifier = Modifier
							.fillMaxWidth()
							.padding(bottom = 8.dp)
							.then(
								if (enabled) Modifier.clickable { onTargetSelect(target.id) }
								else Modifier
							),
					) {
						Row(
							modifier = Modifier.padding(12.dp),
							verticalAlignment = Alignment.Top,
						) {
							RadioButton(
								selected = isSelected,
								onClick = { if (enabled) onTargetSelect(target.id) },
								enabled = enabled,
								colors = RadioButtonDefaults.colors(
									selectedColor = Accent,
									unselectedColor = TextSecondary,
									disabledSelectedColor = Accent.copy(alpha = DisabledAlpha),
									disabledUnselectedColor = TextSecondary.copy(alpha = DisabledAlpha),
								),
							)
							Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
								Text(
									text = target.name,
									color = if (enabled) TextPrimary else TextPrimary.copy(alpha = DisabledAlpha),
									fontSize = 14.sp,
									fontWeight = FontWeight.SemiBold,
								)
								if (target.description.isNotEmpty()) {
									Text(
										text = target.description,
										color = if (enabled) TextSecondary else TextSecondary.copy(alpha = DisabledAlpha),
										fontSize = 11.sp,
										modifier = Modifier.padding(top = 2.dp),
									)
								}
								if (target.needsSaf) {
									Spacer(Modifier.height(4.dp))
									Text(
										text = stringResource(R.string.migration_source_status_no_access),
										color = Orange,
										fontSize = 12.sp,
									)
									Spacer(Modifier.height(8.dp))
									Button(
										onClick = onGrantBackupAccess,
										colors = mainActionColors(),
									) {
										Text(stringResource(R.string.migration_grant_access))
									}
								}
								if (isSameAsSource) {
									Spacer(Modifier.height(4.dp))
									Text(
										text = stringResource(R.string.migration_same_as_source),
										color = Orange.copy(alpha = 0.7f),
										fontSize = 12.sp,
									)
								}
							}
						}
					}
				}
			}

			Spacer(Modifier.height(16.dp))

			// Mode selection
			SectionLabel(stringResource(R.string.transfer_mode_label))

			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				ModeButton(
					text = stringResource(R.string.transfer_mode_copy),
					selected = state.mode == TransferMode.COPY,
					onClick = { onModeSelect(TransferMode.COPY) },
				)
				ModeButton(
					text = stringResource(R.string.transfer_mode_move),
					selected = state.mode == TransferMode.MOVE,
					onClick = { onModeSelect(TransferMode.MOVE) },
				)
			}

			if (state.showFormatSelector) {
				Spacer(Modifier.height(16.dp))

				// Format selection
				SectionLabel(stringResource(R.string.transfer_format_label))

				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					ModeButton(
						text = stringResource(R.string.transfer_format_folder),
						selected = state.format == TransferFormat.FOLDER,
						onClick = { onFormatSelect(TransferFormat.FOLDER) },
					)
					ModeButton(
						text = stringResource(R.string.transfer_format_zip),
						selected = state.format == TransferFormat.ZIP,
						onClick = { onFormatSelect(TransferFormat.ZIP) },
					)
				}
			}
		}
	}
}

@Composable
private fun ModeButton(
	text: String,
	selected: Boolean,
	onClick: () -> Unit,
) {
	val bg = if (selected) Accent.copy(alpha = 0.16f) else Color.Transparent
	val border = if (selected) Accent else TextSecondary.copy(alpha = 0.5f)
	val textColor = if (selected) Accent else TextSecondary

	Text(
		text = text,
		color = textColor,
		fontSize = 13.sp,
		fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
		modifier = Modifier
			.border(1.dp, border, RoundedCornerShape(8.dp))
			.background(bg, RoundedCornerShape(8.dp))
			.clickable { onClick() }
			.padding(horizontal = 16.dp, vertical = 8.dp),
	)
}

// -- Executing --

@Composable
private fun ExecutingContent(state: TransferState.Executing, pausedWhileAway: Boolean) {
	Box(
		modifier = Modifier.fillMaxSize(),
		contentAlignment = Alignment.Center,
	) {
		Column(
			modifier = Modifier.fillMaxWidth(),
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			LinearProgressIndicator(
				progress = { if (state.total > 0) state.current.toFloat() / state.total else 0f },
				modifier = Modifier.fillMaxWidth(),
				color = Accent,
				trackColor = CardBg,
			drawStopIndicator = {},
			)
			Spacer(Modifier.height(16.dp))
			Text(
				text = "${state.current} / ${state.total}",
				color = TextPrimary,
				fontSize = 16.sp,
				fontWeight = FontWeight.SemiBold,
			)
			if (state.currentName.isNotEmpty()) {
				Spacer(Modifier.height(8.dp))
				Text(
					text = stringResource(R.string.transfer_copying, state.currentName),
					color = TextSecondary,
					fontSize = 14.sp,
				)
			}
			Spacer(Modifier.height(16.dp))
			Text(
				text = stringResource(
					if (pausedWhileAway) R.string.transfer_resumed_after_away else R.string.transfer_pauses_when_away
				),
				color = TextSecondary,
				fontSize = 12.sp,
				textAlign = TextAlign.Center,
			)
		}
	}
}

// -- Complete --

@Composable
private fun CompleteContent(
	result: SafMigrationHelper.TransferResult,
	onDone: () -> Unit,
) {
	Column(
		modifier = Modifier
			.fillMaxSize()
			.verticalScroll(rememberScrollState())
			.windowInsetsPadding(WindowInsets.barsAndCutout.only(WindowInsetsSides.Bottom)),
	) {
		SectionLabel(stringResource(R.string.migration_result))
		TransferCard {
			Column(modifier = Modifier.padding(16.dp)) {
				ResultRow(
					label = stringResource(R.string.transfer_result_transferred),
					count = result.transferred,
					color = Green,
				)
				if (result.skipped > 0) {
					CardDivider()
					ResultRow(
						label = stringResource(R.string.transfer_result_skipped),
						count = result.skipped,
						color = Orange,
					)
				}
				if (result.failed > 0) {
					CardDivider()
					ResultRow(
						label = stringResource(R.string.transfer_result_failed),
						count = result.failed,
						color = Red,
					)
				}
			}
		}

		if (result.errors.isNotEmpty()) {
			Spacer(Modifier.height(16.dp))
			SectionLabel(stringResource(R.string.error))
			TransferCard {
				Column(modifier = Modifier.padding(16.dp)) {
					result.errors.forEach { error ->
						Text(
							text = error,
							color = Red,
							fontSize = 12.sp,
							modifier = Modifier.padding(vertical = 2.dp),
						)
					}
				}
			}
		}

		Spacer(Modifier.weight(1f))

		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(bottom = 16.dp),
			horizontalArrangement = Arrangement.End,
		) {
			Button(
				onClick = onDone,
				colors = mainActionColors(),
			) {
				Text(stringResource(R.string.transfer_done))
			}
		}
	}
}

@Composable
private fun ResultRow(label: String, count: Int, color: Color) {
	Row(
		modifier = Modifier
			.fillMaxWidth()
			.padding(vertical = 4.dp),
		horizontalArrangement = Arrangement.SpaceBetween,
		verticalAlignment = Alignment.CenterVertically,
	) {
		Text(text = label, color = TextPrimary, fontSize = 14.sp)
		Text(text = count.toString(), color = color, fontSize = 16.sp, fontWeight = FontWeight.Bold)
	}
}

// -- Reusable composables --

@Composable
private fun TransferCard(
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit,
) {
	Surface(
		modifier = modifier.fillMaxWidth(),
		shape = RoundedCornerShape(12.dp),
		color = CardBg,
	) {
		content()
	}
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

@Composable
private fun CardDivider() {
	Box(
		Modifier
			.fillMaxWidth()
			.height(1.dp)
			.background(DividerColor),
	)
}
