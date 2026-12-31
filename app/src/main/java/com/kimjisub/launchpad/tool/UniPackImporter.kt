package com.kimjisub.launchpad.tool

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.kimjisub.launchpad.R
import com.kimjisub.launchpad.analytics.PackImportReport
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.manager.PackArchive
import com.kimjisub.launchpad.manager.PackStaging
import com.kimjisub.launchpad.unipack.UniPack
import com.kimjisub.launchpad.unipack.UniPackFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class UniPackImporter(
	private var context: Context,
	private var uri: Uri,
	/** Resolved on the import's IO thread: listing workspaces creates folders. */
	workspace: () -> File,
	private var onEventListener: OnEventListener,
	private val usage: PackImportReport,
	scope: CoroutineScope,
	/** Told of the new pack's folder as soon as it is in place, on the import's IO thread. */
	onPlaced: (File) -> Unit = {},
) {
	private var fileName: String? = null

	private val notification = PackInstallNotification(context)

	init {
		scope.launch(Dispatchers.IO) {
			// A download or another import of the same name may run at the same time, so only the
			// folders created here are written to or deleted. The archive is copied and the pack
			// unpacked and checked in staging folders of their own, which the next start clears if the
			// app is killed meanwhile, and the pack appears in the list only once complete.
			var copy: File? = null
			var staged: File? = null
			var claimedFolder: File? = null
			try {
				fileName = DocumentFile.fromSingleUri(context, uri)?.name
				val zipNameWithoutExt = fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "UniPack"
				withContext(Dispatchers.Main) { onImportStart() }

				val targetWorkspace = workspace()
				val copyFolder = PackStaging.create(targetWorkspace)
				copy = copyFolder
				val stagedFolder = PackStaging.create(targetWorkspace)
				staged = stagedFolder

				val zipCopy = File(copyFolder, ARCHIVE_NAME)
				openPicked().use { inputStream ->
					zipCopy.outputStream().use { output ->
						copyPicked(inputStream, output)
					}
				}
				PackArchive.extract(zipCopy, stagedFolder)
				FileManager.removeDoubleFolder(stagedFolder.path)

				val candidate = UniPackFolder(stagedFolder)
				val checked = try {
					candidate.load()
				} catch (e: OutOfMemoryError) {
					// Treat memory exhaustion while reading metadata as a validation failure so
					// the screen is notified and staging is discarded in finally.
					throw UniPackCriticalErrorException("Not enough memory to validate this pack", e)
				}
				if (checked.criticalError) {
					val errorMsg = checked.errorDetail ?: "Unknown error"
					Log.err(errorMsg)
					throw UniPackCriticalErrorException(errorMsg, notAPack = candidate.coreFilesMissing)
				}

				val targetFolder = FileManager.moveToNextFolder(stagedFolder, targetWorkspace, zipNameWithoutExt)
				claimedFolder = targetFolder
				onPlaced(targetFolder)
				val unipack = UniPackFolder(targetFolder).load()

				val byteSize = if (unipack.errorDetail == null) unipack.getByteSize() else 0L

				usage.succeeded()
				withContext(Dispatchers.Main) { onImportComplete(targetFolder, unipack, byteSize) }
			} catch (e: Exception) {
				Log.err("Import failed", e)
				usage.failed(e)
				withContext(Dispatchers.Main) { onException(e) }
				claimedFolder?.let(FileManager::deleteDirectory)
			} finally {
				copy?.let(PackStaging::discard)
				staged?.let(PackStaging::discard)
			}
		}
	}

	private fun openPicked(): InputStream = try {
		context.contentResolver.openInputStream(uri)
	} catch (e: IOException) {
		throw PickedFileUnreadableException(e)
	} catch (e: SecurityException) {
		throw PickedFileUnreadableException(e)
	} ?: throw PickedFileUnreadableException(null)

	/** Copies the picked file, telling a failed read of it apart from a failed write of the copy. */
	private fun copyPicked(source: InputStream, target: OutputStream) {
		val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
		while (true) {
			val count = try {
				source.read(buffer)
			} catch (e: IOException) {
				throw PickedFileUnreadableException(e)
			}
			if (count < 0) return
			target.write(buffer, 0, count)
		}
	}

	private fun onImportStart() {
		notification.showProgress(fileName, R.string.importing, 0, indeterminate = false)

		onEventListener.onImportStart()
	}

	private fun onImportComplete(folder: File, unipack: UniPack, byteSize: Long) {
		notification.showResult(fileName, R.string.success)

		onEventListener.onImportComplete(folder, unipack, byteSize)
	}

	private fun onException(throwable: Throwable) {
		notification.showResult(fileName, R.string.failed)

		onEventListener.onException(throwable)
	}

	interface OnEventListener {
		fun onImportStart()

		fun onImportComplete(folder: File, unipack: UniPack, byteSize: Long)

		fun onException(throwable: Throwable)
	}

	/** The pack failed validation; [notAPack] when it lacks info or keySound altogether. */
	class UniPackCriticalErrorException(
		message: String,
		cause: Throwable? = null,
		val notAPack: Boolean = false,
	) : Exception(message, cause)

	/** The picked file could not be opened or read: no permission, gone, or its provider failed. */
	class PickedFileUnreadableException(cause: Throwable?) : IOException("The picked file could not be read", cause)

	private companion object {
		const val ARCHIVE_NAME = "import.zip"
	}
}