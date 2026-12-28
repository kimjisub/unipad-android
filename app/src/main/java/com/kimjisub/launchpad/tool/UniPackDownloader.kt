package com.kimjisub.launchpad.tool

import android.os.SystemClock
import android.content.Context
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.analytics.FailureStage
import com.kimjisub.launchpad.analytics.PackImportReport
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PackArchive
import com.kimjisub.launchpad.manager.PackStaging
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.UniPackFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
	 * none. That edition is tried first; if it cannot be received, unpacked, [expandEdition]ed or
	 * read as a pack, everything it left is removed and the original is received as before.
	 */
	smallerEdition: (String) -> String? = { null },
	/** Restores the unpacked smaller edition to the original pack's form; throws when it cannot. */
	expandEdition: (File, () -> Boolean) -> Unit = { _, _ -> },
) {
	companion object {
		private const val PROGRESS_UPDATE_INTERVAL_MS = 20
		private const val PERCENT_MULTIPLIER = 100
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
		fun onInstallComplete(folder: File, unipack: UniPack)

		fun onException(throwable: Throwable)
	}

	private val notification = PackInstallNotification(context)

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
			try {
				withContext(Dispatchers.Main) { onInstallStart() }

				val workspace = workspace()

				// Receives [source] and unpacks it into a staging folder checked as a pack; [expand]
				// runs on the unpacked folder before that check.
				suspend fun receiveAndUnpack(source: String, expand: ((File) -> Unit)?): File {
					stage = FailureStage.FILE
					val downloadFolder = PackStaging.create(workspace)
					download = downloadFolder
					val unipackFile = File(downloadFolder, ARCHIVE_NAME)

					stage = FailureStage.NETWORK
					PackDownload(source, unipackFile, contentResolver, waitBeforeRetry, object : PackDownload.Listener {
						private var prevPercent = -1
						private var prevMillis = 0L

						override fun onStage(newStage: FailureStage) {
							stage = newStage
						}

						override suspend fun onStart(contentLength: Long) {
							withContext(Dispatchers.Main) {
								onGetFileSize(fileSize(contentLength), contentLength, preKnownFileSize)
							}
							prevMillis = SystemClock.elapsedRealtime()
						}

						override suspend fun onReceived(received: Long, contentLength: Long) {
							val millis = SystemClock.elapsedRealtime()
							if (millis - prevMillis <= PROGRESS_UPDATE_INTERVAL_MS) return
							val fileSize = fileSize(contentLength)
							val percent = fraction(received, fileSize)?.let { (it * PERCENT_MULTIPLIER).toInt() } ?: -1
							withContext(Dispatchers.Main) { onDownloadProgress(percent, received, fileSize) }
							prevMillis = millis

							if (prevPercent != percent) {
								withContext(Dispatchers.Main) { onDownloadProgressPercent(percent, received, fileSize) }
								prevPercent = percent
							}
						}

						// -1 (chunked) or 0 with no pre-known size gave Infinity%
						private fun fileSize(contentLength: Long) =
							contentLength.coerceAtLeast(preKnownFileSize).coerceAtLeast(0L)
					// The edition is asked for once; the original stands behind any failure of it.
					}, retryConnections = expand == null).receive()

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

				val original = resolveUrl(url)
				val stagedFolder = smallerEdition(original)?.let { edition ->
					fun giveUp(e: Throwable): File? {
						// A cancelled download stays cancelled; anything else falls back to the original.
						ensureActive()
						Log.err("Smaller edition failed, receiving the original: $edition", e)
						staged?.let(PackStaging::discard)
						staged = null
						download?.let(PackStaging::discard)
						download = null
						return null
					}
					try {
						receiveAndUnpack(edition) { folder -> expandEdition(folder) { !isActive } }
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
				val unipack = UniPackFolder(folder).load()

				// Whether the pack stays is settled on the main thread, where the hosting screen
				// closes. A screen already gone never runs this block and the download is discarded
				// below; a pack that was announced is released from cleanup and counted, so closing
				// the screen right after cannot delete a pack recorded as imported.
				withContext(Dispatchers.Main) {
					// Transfer ownership before a completion listener can close the screen or throw.
					claimedFolder = null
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
				notification.cancelProgress()
				// No suspending callbacks here: cancellation or a failing listener cannot skip
				// cleanup. Successful installation already released its folder above.
				claimedFolder?.let(FileManager::deleteDirectory)
				staged?.let(PackStaging::discard)
				download?.let(PackStaging::discard)
			}
		}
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

	private fun onInstallComplete(folder: File, unipack: UniPack) {
		notification.showResult(title, R.string.success)
		usage.succeeded()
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