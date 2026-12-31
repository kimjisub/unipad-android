package com.kimjisub.launchpad.tool

import android.content.ContentResolver
import androidx.core.net.toUri
import com.kimjisub.launchpad.analytics.FailureStage
import com.kimjisub.launchpad.api.file.FileApi
import com.kimjisub.launchpad.tool.UniPackDownloader.HttpStatusException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Headers
import okhttp3.ResponseBody
import retrofit2.Call
import retrofit2.Response
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ProtocolException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Receives one pack archive into [archive]. A broken connection is tried again after a short wait, from
 * the byte it stopped at when the server supports it and the file there is still the same one, otherwise
 * from the start. It is given up once [RETRY_WINDOW_MS] have passed since it broke without the archive
 * getting any further. An answer from the server is never asked for again. Same rules as iOS.
 *
 * Runs on an IO thread; cancelling it closes the socket or ends the wait at once.
 */
internal class PackDownload(
	url: String,
	private val archive: File,
	private val contentResolver: ContentResolver,
	private val waitBeforeRetry: suspend (Long) -> Unit,
	private val nanoTime: () -> Long,
	private val listener: Listener,
) {
	interface Listener {
		/** What the download does from now on; an error thrown until the next call belongs to it. */
		fun onStage(newStage: FailureStage)

		/** The whole archive is about to be received, [contentLength] bytes or -1 when the server did not say. */
		suspend fun onStart(contentLength: Long)

		/** [received] counts from the start of the archive, also after resuming. */
		suspend fun onReceived(received: Long, contentLength: Long)
	}

	/** Where requests go: a redirect replaces it, so it is followed only once. */
	private val source = FileApi.Source(url)
	private var received = 0L
	private var contentLength = UNKNOWN_LENGTH

	/** Identifies the version of the file [received] bytes came from; null when it cannot be resumed. */
	private var validator: String? = null

	private var stage = FailureStage.FILE
	private var receivingBody = false

	/** Whether [receive] failed because the connection did not come back, which says nothing about the file. */
	var connectionLost = false
		private set

	suspend fun receive() {
		var retries = 0
		var brokenAt = 0L
		// The furthest any try got: receiving the same part again after starting over is no progress.
		var furthest = 0L
		var resume = false
		while (true) {
			try {
				if (receiveOnce(resume)) return
				resume = false
			} catch (e: IOException) {
				currentCoroutineContext().ensureActive()
				if (stage != FailureStage.NETWORK || !isConnectionFailure(e)) throw e
				if (received > furthest) {
					furthest = received
					retries = 0
				}
				// Counted from the first failure, not the last byte: a silent connection takes as long to be noticed.
				if (retries == 0) brokenAt = nanoTime()
				val left = RETRY_WINDOW_MS - TimeUnit.NANOSECONDS.toMillis(nanoTime() - brokenAt)
				if (left <= 0) {
					connectionLost = true
					throw e
				}
				val wait = RETRY_WAITS_MS[retries++.coerceAtMost(RETRY_WAITS_MS.lastIndex)].coerceAtMost(left)
				Log.err("Download interrupted at $received of $contentLength bytes, retry $retries in $wait ms", e)
				waitBeforeRetry(wait)
				resume = canResume()
			}
		}
	}

	/** Returns false when the server cannot continue the received part, which must then be asked for from the start. */
	private suspend fun receiveOnce(resume: Boolean): Boolean = coroutineScope {
		receivingBody = false
		enter(FailureStage.NETWORK)
		val call = FileApi.service.download(source.url, "bytes=$received-".takeIf { resume }, validator.takeIf { resume }, source)
		// Run cancellation on the cancelling thread, even while this IO thread is
		// blocked in execute/read. Cancelling the call closes its socket immediately.
		val cancellationWatcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
			try {
				awaitCancellation()
			} finally {
				call.cancel()
			}
		}
		try {
			receiveResponse(call, resume)
		} finally {
			cancellationWatcher.cancel()
		}
	}

	private suspend fun receiveResponse(call: Call<ResponseBody>, resume: Boolean): Boolean {
		val response = call.execute()
		if (resume && response.code() == HTTP_RANGE_NOT_SATISFIABLE) return startOver()
		val responseBody = response.body()
			?: throw HttpStatusException(response.code(), "Empty response body (HTTP ${response.code()})")
		responseBody.use { body ->
			val partial = response.code() == HTTP_PARTIAL
			if (!response.isSuccessful || partial && !resume) throw HttpStatusException(response.code(), "HTTP ${response.code()}")
			currentCoroutineContext().ensureActive()
			if (partial) {
				contentLength = continuedLength(response, body) ?: return startOver()
				Log.download("Download resumed at $received of $contentLength bytes")
			} else {
				received = 0
				contentLength = body.contentLength()
				validator = resumeValidator(response.headers())
				listener.onStart(contentLength)
			}
			write(body, append = partial)
		}
		return true
	}

	private suspend fun write(body: ResponseBody, append: Boolean) {
		enter(FailureStage.FILE)
		// Since Android 10 only "t" empties a file that already holds an earlier attempt.
		// A failed openFileDescriptor must throw instead of silently skipping the whole body.
		val pfd = contentResolver.openFileDescriptor(archive.toUri(), if (append) "wa" else "wt")
			?: throw IOException("Could not open ${archive.path} for writing")
		pfd.use {
			FileOutputStream(it.fileDescriptor).use { output ->
				body.byteStream().use { input ->
					val buf = ByteArray(BUFFER_SIZE)
					while (true) {
						currentCoroutineContext().ensureActive()
						enter(FailureStage.NETWORK)
						receivingBody = true
						val n = input.read(buf)
						currentCoroutineContext().ensureActive()
						enter(FailureStage.FILE)
						if (n == -1) break
						output.write(buf, 0, n)
						received += n
						listener.onReceived(received, contentLength)
					}
				}
			}
		}
		// HTTP/2 may end a response before its announced length without an error, and a part without
		// a length of its own may be longer than the rest it was asked for.
		if (contentLength >= 0 && received != contentLength) {
			enter(FailureStage.NETWORK)
			throw EOFException("Received $received of $contentLength bytes")
		}
	}

	private fun enter(stage: FailureStage) {
		this.stage = stage
		listener.onStage(stage)
	}

	private fun startOver(): Boolean {
		validator = null
		return false
	}

	private fun canResume(): Boolean =
		validator != null && received > 0 && (contentLength < 0 || received < contentLength) && archive.length() == received

	/** The whole archive's length when [response] holds exactly the rest of the received file, otherwise null. */
	private fun continuedLength(response: Response<ResponseBody>, body: ResponseBody): Long? {
		val headers = response.headers()
		val range = headers["Content-Range"]?.let(CONTENT_RANGE::matchEntire) ?: return null
		val (start, end, total) = range.groupValues.drop(1).map { it.toLongOrNull() ?: return null }
		val sameFile = if (validator?.startsWith('"') == true) {
			headers["ETag"].let { it == null || it == validator }
		} else {
			headers["Last-Modified"].let { it == null || it == validator }
		}
		val exactRest = start == received && end == total - 1 && start <= end &&
			(contentLength < 0 || total == contentLength) &&
			body.contentLength().let { it < 0 || it == total - start }
		return total.takeIf { sameFile && exactRest && isUnencoded(headers) }
	}

	private fun resumeValidator(headers: Headers): String? {
		if (!headers["Accept-Ranges"].equals("bytes", ignoreCase = true) || !isUnencoded(headers)) return null
		val tag = headers["ETag"]
		// A weak tag (W/"…") does not promise the same bytes.
		if (tag != null && tag.length > 1 && tag.startsWith('"') && tag.endsWith('"')) return tag
		return headers["Last-Modified"]?.takeIf { it.isNotEmpty() }
	}

	private fun isUnencoded(headers: Headers): Boolean =
		headers["Content-Encoding"].let { it == null || it.equals("identity", ignoreCase = true) }

	/** Whether the connection failed, as opposed to a server that answered or is not the one asked for. */
	private fun isConnectionFailure(error: IOException): Boolean = when (error) {
		is HttpStatusException, is SSLPeerUnverifiedException, is UnknownServiceException -> false
		// Before the body this is an answer that makes no sense, such as too many redirects; in the body it is cut short.
		is ProtocolException -> receivingBody
		else -> generateSequence<Throwable>(error) { it.cause }.take(MAX_CAUSE_DEPTH).none { it is CertificateException }
	}

	private companion object {
		const val BUFFER_SIZE = 1024
		const val RETRY_WINDOW_MS = 60_000L
		/** The last one repeats. */
		val RETRY_WAITS_MS = longArrayOf(1_000, 2_000, 4_000, 5_000)
		const val UNKNOWN_LENGTH = -1L
		const val HTTP_PARTIAL = 206
		const val HTTP_RANGE_NOT_SATISFIABLE = 416
		const val MAX_CAUSE_DEPTH = 5
		val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""")
	}
}
