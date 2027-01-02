package com.kimjisub.launchpad.tool

import android.os.SystemClock
import android.content.Context
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.analytics.FailureStage
import com.kimjisub.launchpad.analytics.PackEdition
import com.kimjisub.launchpad.analytics.PackImportReport
import com.kimjisub.launchpad.diagnostics.StoreDownloadRecorder
import com.kimjisub.launchpad.manager.AppVisibility
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PackArchive
import com.kimjisub.launchpad.manager.PackStaging
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.UniPackFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

class UniPackDownloader(
	private val context: Context,
	private val title: String,
	private val url: String,
	/** Resolved on the download's IO thread: listing workspaces creates folders. */
	workspace: () -> File,
	private val folderName: String,
	preKnownFileSize: Long = 0,
	private var listener: Listener,
	private val usage: PackImportReport,
	scope: CoroutineScope,
	/** Waits before a broken connection is tried again; tests replace it. */
	waitBeforeRetry: suspend (Long) -> Unit = { delay(it) },
	resolveUrl: suspend (String) -> String = { it },
	/**
	 * The address of the pack's smaller edition beside the resolved original, or null when it has
	 * none. That edition is tried first, over a broken connection as often as the original would be; if it
	 * is not there or cannot be received, unpacked, [expandEdition]ed or read as a pack, everything it
	 * left is removed and the original is received as before.
	 */
	smallerEdition: (String) -> String? = { null },
	/**
	 * Restores the unpacked smaller edition to the original pack's form; throws when it cannot. Polls the
	 * second argument to stop, and tells the third how many sounds are done and how many there are.
	 */
	expandEdition: (File, () -> Boolean, (Int, Int) -> Unit) -> Unit = { _, _, _ -> },
	/** Told of the new pack's folder as soon as it is in place, on the download's IO thread. */
	onPlaced: (File) -> Unit = {},
	private val nanoTime: () -> Long = System::nanoTime,
	downloads: StoreDownloadRecorder? = null,
	private val appVisible: StateFlow<Boolean> = AppVisibility.process.visible,
	/** Null where the system never cuts an app in the background off the network. */
	private val backgroundTransfer: BackgroundTransfer? = null,
) {
	companion object {
		private const val PROGRESS_UPDATE_INTERVAL_MS = 20L

		/**
		 * How often a download works while no screen of the app shows. Android ends an app that keeps using
		 * more than 2% of a CPU core some 15 minutes after it left the screen, and the download with it; what
		 * costs is not the bytes but waking up for each piece of them.
		 */
		private const val HIDDEN_INTERVAL_MS = 1_000L

		/**
		 * How long a download goes on at full speed after the app left the screen. Pausing between reads
		 * limits it to one receive buffer a second, 4 MB on some phones, which a fast connection exceeds.
		 * The limit is still 25% for the first ten minutes and looks back five, so a slow download has
		 * calmed down long before the limit gets low.
		 */
		private const val HIDDEN_FULL_SPEED_MS = 3 * 60_000L

		/**
		 * How long a download in the background waits, after its connection broke, for word that the system
		 * no longer lets it use the network: the two happen at about the same time, in either order.
		 */
		private const val CUT_OFF_NOTICE_MS = 2_000L

		/** Each update costs the phone work it needs for decoding: four a second made a 10 s import 2 s longer on a Galaxy S8+. */
		private const val DECODE_NOTIFICATION_INTERVAL_MS = 1_000L
		private const val PERCENT_MULTIPLIER = 100
		private const val HTTP_NOT_FOUND = 404
		private const val ARCHIVE_NAME = "download.zip"

		/** Share of [fileSize] received, or null when the server did not say how large the file is. */
		fun fraction(downloadedSize: Long, fileSize: Long): Float? =
			if (fileSize > 0) (downloadedSize.toFloat() / fileSize).coerceIn(0f, 1f) else null
	}

	interface Listener {
		fun onInstallStart()
		fun onGetFileSize(fileSize: Long, contentLength: Long, preKnownFileSize: Long)
		fun onDownloadProgress(percent: Int, downloadedSize: Long, fileSize: Long)
		fun onDownloadProgressPercent(percent: Int, downloadedSize: Long, fileSize: Long)
		fun onImportStart(zip: File)

		/** [done] of [total] sounds of the smaller edition are decoded; between import start and the end. */
		fun onDecodeProgress(done: Int, total: Int) {}
		fun onInstallComplete(folder: File, unipack: UniPack)

		fun onException(throwable: Throwable)
	}

	private val notification = PackInstallNotification(context)
	private var decodeNotifiedAt = 0L

	/** When the download noticed that no screen of the app shows; kept when it starts over with the original. */
	@Volatile private var hiddenSince: Long? = null

	val contentResolver: android.content.ContentResolver = context.contentResolver


	init {
		scope.launch(Dispatchers.IO) {
			// Another download of the same name may run at the same time, so only paths claimed here
			// are written to or deleted. The archive is received and the pack unpacked and checked in
			// staging folders of their own, which the next start clears if the app is killed meanwhile,
			// and the pack appears in the list only once complete.
			var download: File? = null
			var staged: File? = null
			var claimedFolder: File? = null
			// What the download was doing when it failed: the same I/O error is a broken connection while
			// the response is read and a storage problem while the file is written.
			var stage = FailureStage.FILE
			var receiveNanos = 0L
			var decodeNanos: Long? = null
			var returns: Job? = null
			downloads?.started()
			try {
				withContext(Dispatchers.Main) { onInstallStart() }
				beginBackgroundTransfer()
				returns = launch(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) { watchReturns() }

				val workspace = workspace()

				// Receives [source] and unpacks it into a staging folder checked as a pack; [expand]
				// runs on the unpacked folder before that check.
				suspend fun receiveAndUnpack(source: String, expand: (suspend (File) -> Unit)?): File {
					stage = FailureStage.FILE
					val downloadFolder = PackStaging.create(workspace)
					download = downloadFolder
					val unipackFile = File(downloadFolder, ARCHIVE_NAME)

					stage = FailureStage.NETWORK
					val progress = object : PackDownload.Listener {
						@Volatile private var prevPercent = -1
						private var prevMillis = 0L
						@Volatile private var received = 0L
						@Volatile private var fileSize = 0L

						override fun onStage(newStage: FailureStage) {
							stage = newStage
						}

						override suspend fun onStart(contentLength: Long) {
							received = 0
							fileSize = fileSize(contentLength)
							withContext(Dispatchers.Main) { onGetFileSize(fileSize, contentLength, preKnownFileSize) }
							prevMillis = SystemClock.elapsedRealtime()
						}

						override suspend fun onReceived(received: Long, contentLength: Long) {
							this.received = received
							fileSize = fileSize(contentLength)
							// While hidden only the notification shows progress, and only a new percent.
							if (!appVisible.value && percent() == prevPercent) return
							val millis = SystemClock.elapsedRealtime()
							if (millis - prevMillis <= if (appVisible.value) PROGRESS_UPDATE_INTERVAL_MS else HIDDEN_INTERVAL_MS) return
							prevMillis = millis
							withContext(Dispatchers.Main) { show() }
						}

						override suspend fun onCaughtUp() {
							if (appVisible.value) {
								hiddenSince = null
								return
							}
							val now = SystemClock.elapsedRealtime()
							val since = hiddenSince ?: now.also { hiddenSince = it }
							if (now - since < HIDDEN_FULL_SPEED_MS) return
							withTimeoutOrNull(HIDDEN_INTERVAL_MS) { appVisible.first { it } }
						}

						/** Shows what has arrived by now. On the main thread. */
						fun show() {
							val received = received
							if (received == 0L) return
							val percent = percent()
							if (appVisible.value) onDownloadProgress(percent, received, fileSize)
							if (prevPercent != percent) {
								onDownloadProgressPercent(percent, received, fileSize)
								prevPercent = percent
							}
						}

						private fun percent() = fraction(received, fileSize)?.let { (it * PERCENT_MULTIPLIER).toInt() } ?: -1

						// -1 (chunked) or 0 with no pre-known size gave Infinity%
						private fun fileSize(contentLength: Long) =
							contentLength.coerceAtLeast(preKnownFileSize).coerceAtLeast(0L)
					}
					val receiveStart = nanoTime()
					var cutOffNanos = 0L
					try {
						// A scope of its own, so a screen that fails to show the progress fails the download.
						coroutineScope {
							// Back on screen, the progress is current at once, also while no more bytes arrive.
							// Listens before the first byte is asked for, so no return is missed; until then show() does nothing.
							val returning = launch(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) {
								appVisible.drop(1).collect { visible ->
									if (visible) progress.show()
								}
							}
							PackDownload(source, unipackFile, contentResolver, waitBeforeRetry, {
								val start = nanoTime()
								waitWhileCutOff().also { if (it) cutOffNanos += nanoTime() - start }
							}, progress).receive()
							returning.cancel()
						}
					} finally {
						receiveNanos += nanoTime() - receiveStart - cutOffNanos
					}

					withContext(Dispatchers.Main) { onImportStart(unipackFile) }

					val stagedFolder = PackStaging.create(workspace)
					staged = stagedFolder
					PackArchive.extract(unipackFile, stagedFolder)
					FileManager.removeDoubleFolder(stagedFolder.path)
					// The archive is no longer needed; freeing its space first leaves room for decoding.
					download = null
					PackStaging.discard(downloadFolder)
					expand?.invoke(stagedFolder)
					// load() runs checkFile + info; without it every parser returned early and criticalError
					// was always false, so any archive installed as a pack.
					val checked = try {
						UniPackFolder(stagedFolder).load().loadDetail()
					} catch (e: OutOfMemoryError) {
						// A very large pack can exhaust the heap while parsing. Use the normal failure
						// path so the screen is notified and staging is discarded in finally.
						throw UniPackCriticalErrorException("Not enough memory to validate this pack", e)
					}
					if (checked.criticalError) {
						val errorMsg = checked.errorDetail ?: "Unknown error"
						Log.err(errorMsg)
						throw UniPackCriticalErrorException(errorMsg)
					}
					return stagedFolder
				}

				// Decoding reports from its own threads. The main thread shows the latest count it has time
				// for, never an earlier one, and the last before the pack is checked.
				suspend fun expandShowingProgress(folder: File) = coroutineScope {
					val progress = MutableStateFlow<Pair<Int, Int>?>(null)
					val shown = launch(Dispatchers.Main) {
						progress.filterNotNull().collect { (done, total) -> onDecodeProgress(done, total) }
					}
					val start = nanoTime()
					expandEdition(folder, { !isActive }) { done, total ->
						progress.update { if (it == null || done > it.first) done to total else it }
					}
					decodeNanos = nanoTime() - start
					shown.cancelAndJoin()
					progress.value?.let { (done, total) -> withContext(Dispatchers.Main) { onDecodeProgress(done, total) } }
					Unit
				}

				suspend fun resolve(): String {
					while (true) {
						try {
							return resolveUrl(url)
						} catch (e: IOException) {
							ensureActive()
							if (!isConnectionFailure(e) || !waitWhileCutOff()) throw e
						}
					}
				}

				val original = resolve()
				var edition = PackEdition.ORIGINAL
				val stagedFolder = smallerEdition(original)?.let { smaller ->
					fun giveUp(e: Throwable): File? {
						// A cancelled download stays cancelled; anything else falls back to the original.
						ensureActive()
						val missing = e is HttpStatusException && e.status == HTTP_NOT_FOUND
						if (missing) Log.download("No smaller edition") else Log.err("Smaller edition failed, receiving the original", e)
						edition = if (missing) PackEdition.ORIGINAL else PackEdition.ORIGINAL_AFTER_MP3
						decodeNanos = null
						staged?.let(PackStaging::discard)
						staged = null
						download?.let(PackStaging::discard)
						download = null
						return null
					}
					try {
						receiveAndUnpack(smaller, ::expandShowingProgress).also { edition = PackEdition.MP3 }
					} catch (e: Exception) {
						giveUp(e)
					} catch (e: OutOfMemoryError) {
						// One long sound decoded whole can exhaust the heap; the original needs no decoding.
						giveUp(e)
					}
				} ?: receiveAndUnpack(original, null)

				ensureActive()
				val folder = FileManager.moveToNextFolder(stagedFolder, workspace, folderName)
				claimedFolder = folder
				onPlaced(folder)
				val unipack = UniPackFolder(folder).load()

				// Whether the pack stays is settled on the main thread, where the hosting screen
				// closes. A screen already gone never runs this block and the download is discarded
				// below; a pack that was announced is released from cleanup and counted, so closing
				// the screen right after cannot delete a pack recorded as imported.
				withContext(Dispatchers.Main) {
					// Transfer ownership before a completion listener can close the screen or throw.
					claimedFolder = null
					usage.succeeded(edition, receiveNanos, decodeNanos)
					onInstallComplete(folder, unipack)
				}

			} catch (e: CancellationException) {
				// The hosting scope was cancelled (activity destroyed): remove what was not announced
				// yet, but do not report it as a failure and do not swallow the cancellation.
				usage.cancelled()
				throw e
			} catch (e: Exception) {
				// Socket cancellation normally surfaces as IOException. Keep it a cancellation,
				// without notifying a screen that has already gone or counting a network failure.
				if (!isActive) usage.cancelled()
				ensureActive()
				Log.err("Download failed", e)
				usage.failed(e, stage)
				withContext(Dispatchers.Main) { onException(e) }
			} finally {
				downloads?.ended()
				// A return must not ask for the background transfer again once it has ended.
				withContext(NonCancellable) { returns?.cancelAndJoin() }
				notification.cancelProgress()
				// The system keeps the progress notification until its job ends.
				backgroundTransfer?.end()
				// No suspending callbacks here: cancellation or a failing listener cannot skip
				// cleanup. Successful installation already released its folder above.
				claimedFolder?.let(FileManager::deleteDirectory)
				staged?.let(PackStaging::discard)
				download?.let(PackStaging::discard)
			}
		}
	}

	/** Whatever the download is doing, a return to the app asks again for a background transfer that was taken away or refused. */
	private suspend fun watchReturns() {
		appVisible.drop(1).collect { visible ->
			if (!visible) return@collect
			// Also when no byte arrives during the visit: leaving again starts the time anew.
			hiddenSince = null
			if (backgroundTransfer?.running?.value == false) beginBackgroundTransfer()
		}
	}

	private fun beginBackgroundTransfer() {
		backgroundTransfer?.begin(notification.progressId) { notification.latestProgress }
	}

	/**
	 * Called when the connection broke. When the system does not let the app use the network, waits until a
	 * screen of the app shows or the background transfer runs again, and returns true; otherwise false.
	 */
	private suspend fun waitWhileCutOff(): Boolean {
		val transfer = backgroundTransfer ?: return false
		if (appVisible.value) return false
		val allowed = combine(appVisible, transfer.running) { visible, running -> visible || running }
		withTimeoutOrNull(CUT_OFF_NOTICE_MS) { allowed.first { !it } } ?: return false
		Log.download("Download waits until it may use the network again")
		allowed.first { it }
		return true
	}

	private fun onInstallStart() {
		notification.showProgress(title, R.string.downloadWaiting, 0, indeterminate = true)

		listener.onInstallStart()
	}

	private fun onGetFileSize(fileSize: Long, contentLength: Long, preKnownFileSize: Long) {
		listener.onGetFileSize(fileSize, contentLength, preKnownFileSize)
	}

	private fun onDownloadProgress(percent: Int, downloadedSize: Long, fileSize: Long) {
		listener.onDownloadProgress(percent, downloadedSize, fileSize)
	}

	private fun onDownloadProgressPercent(percent: Int, downloadedSize: Long, fileSize: Long) {
		notification.showProgress(
			title,
			"${FileManager.byteToMB(downloadedSize)} / ${FileManager.byteToMB(fileSize)} MB",
			percent,
			indeterminate = false
		)

		listener.onDownloadProgressPercent(percent, downloadedSize, fileSize)
	}

	private fun onImportStart(zip: File) {
		notification.showProgress(title, R.string.importing, 0, indeterminate = true)

		listener.onImportStart(zip)
	}

	private fun onDecodeProgress(done: Int, total: Int) {
		val now = SystemClock.elapsedRealtime()
		if (done == 0 || done == total || now - decodeNotifiedAt >= DECODE_NOTIFICATION_INTERVAL_MS) {
			decodeNotifiedAt = now
			val text = "${context.getString(R.string.importing)} $done / $total"
			notification.showProgress(title, text, done * PERCENT_MULTIPLIER / total, indeterminate = false)
		}

		listener.onDecodeProgress(done, total)
	}

	private fun onInstallComplete(folder: File, unipack: UniPack) {
		notification.showResult(title, R.string.success)
		listener.onInstallComplete(folder, unipack)
	}

	private fun onException(throwable: Throwable) {
		Log.err("Download exception", throwable)
		notification.showResult(title, R.string.failed)
		listener.onException(throwable)
	}

	class UniPackCriticalErrorException(message: String, cause: Throwable? = null) : Exception(message, cause)

	/** The server answered, but not with the pack. Keeps the status so usage analytics can tell a missing pack from a server error. */
	class HttpStatusException(val status: Int, message: String) : IOException(message)
}