package com.kimjisub.launchpad.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import com.kimjisub.launchpad.activity.SettingsActivity
import com.kimjisub.launchpad.analytics.PackImportSource
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.tool.BackgroundTransfer
import com.kimjisub.launchpad.tool.UniPackDownloader
import com.kimjisub.launchpad.unipack.UniPack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The job that lets a download use the network in the background, as the system really runs, stops and
 * restarts it. The server is on the device, which the system never cuts off, so what this cannot show
 * is the network itself.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.VANILLA_ICE_CREAM)
class PackDownloadJobDeviceTest {
	@get:Rule
	val notificationPermission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val context = instrumentation.targetContext
	private val device = UiDevice.getInstance(instrumentation)
	private val notifications = context.getSystemService(NotificationManager::class.java)
	private val jobs = context.getSystemService(JobScheduler::class.java).forNamespace("pack-downloads")
	private val server = StalledServer()
	private val downloads = mutableListOf<Download>()
	private lateinit var root: File
	private lateinit var screen: ActivityScenario<SettingsActivity>

	@Before fun setUp() {
		root = File.createTempFile("download-job-test", "", context.cacheDir).apply { check(delete()); check(mkdir()) }
		// The system takes such a job only from an app on screen.
		screen = ActivityScenario.launch(SettingsActivity::class.java)
	}

	@After fun tearDown() {
		downloads.forEach { it.cancel() }
		screen.close()
		server.close()
		check(root.deleteRecursively())
	}

	@Test fun aStoppedJobLeavesTheDownloadGoingAndRunsAgain() {
		val download = Download("Job test one")
		await("job did not start") { download.transfer.running.value }
		val id = jobs.allPendingJobs.single().id
		await("progress is not shown once") { shown(download).size == 1 }

		device.executeShellCommand("cmd jobscheduler timeout -n pack-downloads ${context.packageName} $id")
		await("job was not stopped") { !download.transfer.running.value }
		await("the stopped job left its notification") { shown(download).isEmpty() }
		assertNull(download.error)
		assertEquals("not asked for again", listOf(id), jobs.allPendingJobs.map { it.id })

		device.executeShellCommand("cmd jobscheduler run -f -n pack-downloads ${context.packageName} $id")
		await("job did not run again") { download.transfer.running.value }
		await("progress is not shown once again") { shown(download).size == 1 }

		download.cancel()
		assertOver(download)
		assertTrue("${jobs.allPendingJobs}", jobs.allPendingJobs.isEmpty())
	}

	@Test fun aDownloadThatEndsLeavesTheOthersJobRunning() {
		val first = Download("Job test one")
		val second = Download("Job test two")
		await("both jobs did not start") { first.transfer.running.value && second.transfer.running.value }
		await("progress is not shown once for each") { shown(first).size == 1 && shown(second).size == 1 }

		first.cancel()

		assertOver(first)
		// Longer than the system took to end the first one.
		SystemClock.sleep(1_000)
		assertTrue("the other job ended too", second.transfer.running.value)
		assertEquals(1, shown(second).size)
		assertNull(second.error)
		second.cancel()
		assertOver(second)
	}

	private fun assertOver(download: Download) {
		await("job still runs") { !download.transfer.running.value }
		await("progress notification remained") { shown(download).isEmpty() }
	}

	private fun shown(download: Download) = notifications.activeNotifications.filter {
		it.notification.extras.getString(Notification.EXTRA_TITLE) == download.title
	}

	private fun await(message: String, condition: () -> Boolean) {
		val until = SystemClock.elapsedRealtime() + TIMEOUT_MS
		while (!condition() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50)
		assertTrue(message, condition())
	}

	/** A download that never gets past its first bytes. */
	private inner class Download(val title: String) : UniPackDownloader.Listener {
		val transfer: BackgroundTransfer = requireNotNull(backgroundTransfer(context))
		@Volatile var error: Throwable? = null
		private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

		init {
			downloads += this
			UniPackDownloader(context, title, server.url, { root }, title, listener = this,
				usage = UsageAnalytics { _, _ -> }.packImport(PackImportSource.STORE), scope = scope, backgroundTransfer = transfer)
		}

		fun cancel() {
			val children = scope.coroutineContext.job.children.toList()
			scope.cancel()
			runBlocking { withTimeout(TIMEOUT_MS) { children.joinAll() } }
		}

		override fun onInstallStart() {}
		override fun onGetFileSize(fileSize: Long, contentLength: Long, preKnownFileSize: Long) {}
		override fun onDownloadProgress(percent: Int, downloadedSize: Long, fileSize: Long) {}
		override fun onDownloadProgressPercent(percent: Int, downloadedSize: Long, fileSize: Long) {}
		override fun onImportStart(zip: File) {}
		override fun onInstallComplete(folder: File, unipack: UniPack) {}
		override fun onException(throwable: Throwable) {
			error = throwable
		}
	}

	/** Answers every request with the start of a file and keeps the connection open. */
	private class StalledServer : AutoCloseable {
		private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
		private val connections = CopyOnWriteArrayList<Socket>()
		val url = "http://127.0.0.1:${server.localPort}/pack.zip"

		init {
			thread {
				while (true) {
					val connection = runCatching { server.accept() }.getOrNull() ?: break
					connections += connection
					val input = connection.getInputStream().bufferedReader()
					while (!input.readLine().isNullOrEmpty()) { /* Read the HTTP request. */ }
					connection.getOutputStream().apply {
						write("HTTP/1.1 200 OK\r\nContent-Length: 1000000\r\n\r\n".toByteArray() + ByteArray(20_000))
						flush()
					}
				}
			}
		}

		override fun close() {
			server.close()
			connections.forEach(Socket::close)
		}
	}

	private companion object {
		const val TIMEOUT_MS = 10_000L
	}
}
