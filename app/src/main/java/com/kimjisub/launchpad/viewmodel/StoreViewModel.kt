package com.kimjisub.launchpad.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.activity.StoreItemState
import com.kimjisub.launchpad.adapter.UniPackItem
import com.kimjisub.launchpad.analytics.PackImportSource
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.network.accounting.StoreDownloadSource
import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.UniPackDownloader
import com.kimjisub.launchpad.unipack.UniPack
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The store's packs and downloads, kept by the screen that shows the store rather than by the store
 * itself, so a download goes on while the person looks at another tab or plays a pack. Downloads run
 * until the screen holding this is closed for good.
 */
class StoreViewModel(
	application: Application,
	private val catalog: StoreCatalog,
	private val accounting: StoreDownloadAccounting,
	private val ws: WorkspaceManager,
	private val p: PreferenceManager,
	private val usageAnalytics: UsageAnalytics,
) : AndroidViewModel(application) {
	companion object {
		private const val DOWNLOAD_BASE_URL = "https://us-central1-unipad-e41ab.cloudfunctions.net/downloadUniPackLegacy"

		/** With no pack after this long, the catalogue is treated as unreachable and offered again. */
		private const val CATALOG_TIMEOUT_MS = 15_000L
	}

	enum class CatalogState { LOADING, LOADED, FAILED }

	private val downloadSource by lazy { StoreDownloadSource() }
	val storeItems = mutableStateListOf<StoreItemState>()
	private var downloadList: List<UniPackItem> = emptyList()
	private var libraryReadRequest = 0
	private var opened = false
	private var timeout: Job? = null

	/** The row offered in a library without packs: receives [FirstPlayPack] the way the store's own button does. */
	val playNow = PlayNow()
	private var playNowTimeout: Job? = null

	/** What a running download needs to be stopped, by its entry's key. */
	private class Running(val job: CompletableJob, val attempt: StoreDownloadAccounting.Attempt)
	private val running = mutableMapOf<String, Running>()

	/** Whether the catalogue is still being read, has arrived, or could not be read. */
	var catalogState by mutableStateOf(CatalogState.LOADING)
		private set

	/** Counts packs this store finished installing, so the library can read its folders again. */
	var installedCount by mutableIntStateOf(0)
		private set

	/**
	 * Whether the store is on screen; a download that fails while it is not is shown on the tab bar.
	 * Shown again, it reads the library afresh: a pack deleted there meanwhile can be downloaded again.
	 */
	var visible = false
		set(value) {
			field = value
			if (value) {
				failedWhileAway = false
				if (opened) readLibrary()
			}
		}

	var failedWhileAway by mutableStateOf(false)
		private set

	val selectedItem: StoreItemState? get() = storeItems.firstOrNull { it.isToggle }
	val downloading: Boolean get() = storeItems.any { it.downloading }

	/** Starts reading the catalogue the first time the store is shown; later calls do nothing. */
	fun open() {
		if (opened) return
		opened = true
		catalogState = CatalogState.LOADING
		timeout = viewModelScope.launch {
			delay(CATALOG_TIMEOUT_MS)
			if (storeItems.isEmpty()) catalogState = CatalogState.FAILED
		}
		// Store entries that arrive before this finishes are marked again once it has.
		readLibrary()
		catalog.attach(catalogListener)
	}

	/** A file import or deletion changed the library; an unopened store needs no scan yet. */
	fun onLibraryChanged() {
		if (opened) readLibrary()
	}

	private val catalogListener = object : StoreCatalog.Listener {
		override fun onAdded(pack: StoreVO, key: String) {
			catalogState = CatalogState.LOADED
			val isDownloaded = downloadList.any { it.unipack.id == pack.code }
			if (storeItems.any { it.key == key }) return
			storeItems.add(0, StoreItemState(pack, isDownloaded, key))
			if (pack.code == FirstPlayPack.code) receivePlayNow()
		}

		override fun onChanged(pack: StoreVO) {
			val code = pack.code ?: return
			val item = storeItems.firstOrNull { it.storeVO.code == code } ?: return
			item.storeVO = pack
		}

		override fun onCount(count: Long) {
			p.prevStoreCount = count
		}

		override fun onFailed() {
			if (storeItems.isEmpty()) {
				catalogState = CatalogState.FAILED
				playNow.failed()
			}
		}
	}

	/** Receives [FirstPlayPack]; the catalogue is read first when it has not arrived yet. */
	fun startPlayNow(online: Boolean) {
		if (!playNow.start(online)) return
		playNowTimeout?.cancel()
		playNowTimeout = viewModelScope.launch {
			delay(CATALOG_TIMEOUT_MS)
			playNow.failed()
		}
		if (!opened) open() else if (catalogState == CatalogState.FAILED) retry()
		receivePlayNow()
	}

	private fun receivePlayNow() {
		if (!playNow.receiving) return
		val item = starterItem ?: return
		playNowTimeout?.cancel()
		if (item.downloading) playNow.progress(item.downloadFraction)
		else if (!download(item)) {
			// Marked as received although the library is empty: read the folders again for the next try.
			readLibrary()
			playNow.failed()
		}
	}

	/** What the offered row shows: also a download of the same pack that was started in the store. */
	val starterState: PlayNow.State
		get() = starterItem?.takeIf { it.downloading && !playNow.receiving }?.let { PlayNow.State.Receiving(it.downloadFraction) } ?: playNow.state

	private val starterItem: StoreItemState? get() = storeItems.firstOrNull { it.storeVO.code == FirstPlayPack.code }

	fun cancelPlayNow() {
		playNow.cancel()
		playNowTimeout?.cancel()
		starterItem?.let(::cancel)
	}

	/** Stops receiving [item]; the downloader removes what had arrived. */
	private fun cancel(item: StoreItemState) {
		val download = running.remove(item.key) ?: return
		download.attempt.cancelled()
		download.job.cancel()
		item.downloading = false
		item.downloadFraction = 0f
		item.playText = ""
	}

	/**
	 * Reads which store packs are in the library and marks each entry downloaded or not. A pack
	 * installed while the folders were being read is read again rather than marked from the old list.
	 * Only the latest requested scan can update the entries and the cached library list.
	 */
	private fun readLibrary() {
		val request = ++libraryReadRequest
		val installs = installedCount
		viewModelScope.launch(Dispatchers.IO) {
			val list = ws.getUnipacks()
			withContext(Dispatchers.Main) {
				if (request != libraryReadRequest) return@withContext
				if (installedCount != installs) return@withContext readLibrary()
				downloadList = list
				for (item in storeItems) {
					if (item.downloading) continue
					val inLibrary = list.any { it.unipack.id == item.storeVO.code }
					// "Downloaded" stays only on a pack still in the library.
					if (item.downloaded && !inLibrary) item.playText = ""
					item.downloaded = inLibrary
				}
			}
		}
	}

	/** Reads the catalogue again after it could not be read. */
	fun retry() {
		if (!opened) return open()
		timeout?.cancel()
		catalogState = CatalogState.LOADING
		readLibrary()
		catalog.attach(catalogListener)
		timeout = viewModelScope.launch {
			delay(CATALOG_TIMEOUT_MS)
			if (storeItems.isEmpty()) catalogState = CatalogState.FAILED
		}
	}

	/** Chooses [target], or clears the choice when it is already chosen or null. */
	fun toggle(target: StoreItemState?) {
		for (item in storeItems) {
			item.isToggle = target != null && item.key == target.key && !item.isToggle
		}
	}

	/** Starts receiving [item] unless it is already received or on its way; true when it started. */
	fun download(item: StoreItemState): Boolean {
		if (item.downloaded || item.downloading) return false
		val itemCode = item.storeVO.code ?: return false
		val context = getApplication<Application>()
		item.failed = false
		item.playText = "0%"
		item.downloadFraction = 0f
		item.downloading = true

		val attempt = accounting.begin(itemCode)
		// A scope of its own under this one, so one download can be stopped without the others.
		val job = SupervisorJob(viewModelScope.coroutineContext[Job])
		running[item.key] = Running(job, attempt)
		val forPlayNow = itemCode == FirstPlayPack.code
		UniPackDownloader(
			context = context,
			title = item.storeVO.title ?: "",
			// iOS/web prefer the entry's own URL and only fall back to the legacy Cloud Function.
			url = item.storeVO.URL?.takeIf { it.startsWith("http") } ?: "$DOWNLOAD_BASE_URL?code=${android.net.Uri.encode(itemCode)}",
			workspace = { ws.downloadWorkspace.file },
			folderName = itemCode,
			listener = object : UniPackDownloader.Listener {
				override fun onInstallStart() {}

				override fun onGetFileSize(fileSize: Long, contentLength: Long, preKnownFileSize: Long) {
					showProgress(item, 0, 0, fileSize)
				}

				override fun onDownloadProgress(percent: Int, downloadedSize: Long, fileSize: Long) {
					showProgress(item, percent, downloadedSize, fileSize)
				}

				override fun onDownloadProgressPercent(percent: Int, downloadedSize: Long, fileSize: Long) {}

				override fun onImportStart(zip: File) {
					item.playText = context.getString(R.string.importing)
					item.downloadFraction = null
					if (forPlayNow) playNow.progress(null)
				}

				override fun onInstallComplete(folder: File, unipack: UniPack) {
					item.playText = context.getString(R.string.downloaded)
					item.downloading = false
					item.downloaded = true
					running.remove(item.key)?.job?.complete()
					attempt.installed()
					if (forPlayNow) playNow.installed(folder.path)
					installedCount++
				}

				override fun onException(throwable: Throwable) {
					running.remove(item.key)?.job?.complete()
					attempt.cancelled()
					Log.err("Store download failed", throwable)
					item.playText = context.getString(R.string.failed)
					item.failed = true
					item.downloading = false
					// "Play now" says it where it was pressed.
					if (forPlayNow && playNow.receiving) playNow.failed()
					else if (!visible) failedWhileAway = true
				}
			},
			usage = usageAnalytics.packImport(PackImportSource.STORE),
			scope = CoroutineScope(viewModelScope.coroutineContext + job),
			resolveUrl = downloadSource::resolve,
			onPlaced = { ws.packFolders.installed(it) },
		)
		return true
	}

	private fun showProgress(item: StoreItemState, percent: Int, downloadedSize: Long, fileSize: Long) {
		val downloadedMB = FileManager.byteToMB(downloadedSize)
		item.downloadFraction = UniPackDownloader.fraction(downloadedSize, fileSize)
		if (item.storeVO.code == FirstPlayPack.code) playNow.progress(item.downloadFraction)
		item.playText = if (fileSize > 0) {
			getApplication<Application>().getString(
				R.string.download_progress_format, percent, downloadedMB, FileManager.byteToMB(fileSize),
			)
		} else {
			"$downloadedMB MB"
		}
	}

	override fun onCleared() {
		if (opened) catalog.detach()
	}

	class Factory(
		private val application: Application,
		private val catalog: StoreCatalog,
		private val accounting: StoreDownloadAccounting,
		private val ws: WorkspaceManager,
		private val p: PreferenceManager,
		private val usageAnalytics: UsageAnalytics,
	) : ViewModelProvider.Factory {
		@Suppress("UNCHECKED_CAST")
		override fun <T : ViewModel> create(modelClass: Class<T>): T =
			StoreViewModel(application, catalog, accounting, ws, p, usageAnalytics) as T
	}
}
