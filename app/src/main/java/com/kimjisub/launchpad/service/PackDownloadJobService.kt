package com.kimjisub.launchpad.service

import android.app.Notification
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.kimjisub.launchpad.tool.BackgroundTransfer
import com.kimjisub.launchpad.tool.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/** A new download's permission to go on in the background, or null before Android 15, where it needs none. */
fun backgroundTransfer(context: Context): BackgroundTransfer? {
	if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null
	// Apart from the jobs of libraries, which number theirs as they like.
	val scheduler = context.getSystemService(JobScheduler::class.java).forNamespace("pack-downloads")
	return PackDownloadJob(scheduler, ComponentName(context, PackDownloadJobService::class.java))
}

/**
 * Lets pack downloads go on after the app has left the screen: from Android 15 the system cuts such an
 * app off the network within seconds unless a job the user started is running. The download itself stays
 * in [com.kimjisub.launchpad.tool.UniPackDownloader]; see [PackDownloadJob].
 */
@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
class PackDownloadJobService : JobService() {
	override fun onStartJob(params: JobParameters): Boolean = PackDownloadJob.started(this, params)

	override fun onStopJob(params: JobParameters): Boolean = PackDownloadJob.stopped(params)

	/** The download uses the phone's default network rather than the job's, and continues a connection the change broke. */
	override fun onNetworkChanged(params: JobParameters) = Unit
}

/** The user-initiated data transfer job of one download. Each download has its own, so one that ends leaves the others running. */
@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
internal class PackDownloadJob(private val scheduler: JobScheduler, private val service: ComponentName) : BackgroundTransfer {
	private class Start(val service: JobService, val params: JobParameters)

	internal val id = lastId.incrementAndGet()
	private var notificationId = 0
	private lateinit var notification: () -> Notification
	private var start: Start? = null
	private val isRunning = MutableStateFlow(false)
	override val running = isRunning.asStateFlow()

	override fun begin(notificationId: Int, notification: () -> Notification) {
		this.notificationId = notificationId
		this.notification = notification
		synchronized(downloads) { downloads[id] = this }
		val accepted = try {
			val job = JobInfo.Builder(id, service).apply {
				setUserInitiated(true)
				// Metered or not, also through a VPN. The system adds that it must have found the internet through
				// the connection; where its check is blocked, the download goes on while the app is on screen.
				setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
			}.build()
			scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
		} catch (e: RuntimeException) {
			Log.err("Background download job could not be scheduled", e)
			false
		}
		if (!accepted) Log.download("No background download job: the download goes on while the app is on screen")
	}

	override fun end(): Unit = synchronized(downloads) {
		if (downloads.remove(id) == null) return
		val started = start ?: return scheduler.cancel(id)
		start = null
		isRunning.value = false
		started.service.jobFinished(started.params, false)
	}

	companion object {
		private val lastId = AtomicInteger()

		/** The downloads going on in this process, by the id of their job. */
		private val downloads = mutableMapOf<Int, PackDownloadJob>()

		/** False, which ends the job, when its download is over or went with an earlier process. */
		fun started(service: JobService, params: JobParameters): Boolean = synchronized(downloads) {
			val download = downloads[params.jobId] ?: return false
			service.setNotification(params, download.notificationId, download.notification(), JobService.JOB_END_NOTIFICATION_POLICY_REMOVE)
			download.start = Start(service, params)
			download.isRunning.value = true
			true
		}

		/** True asks the system to start the job again once it can. */
		fun stopped(params: JobParameters): Boolean = synchronized(downloads) {
			val download = downloads[params.jobId] ?: return false
			Log.download("Background download job stopped, reason ${params.stopReason}")
			download.start = null
			download.isRunning.value = false
			true
		}
	}
}
