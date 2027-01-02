package com.kimjisub.launchpad.tool

import android.os.SystemClock
import com.kimjisub.launchpad.diagnostics.StoreDownloadRecorder
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packFiles
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packZip
import com.kimjisub.launchpad.tool.PackInstallTestEnv.FakeBackgroundTransfer
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Recorder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import okio.Buffer
import okio.Source
import okio.Timeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** What a download does while no screen of the app shows. */
class UniPackDownloadHiddenProgressTest {
	private val env = PackInstallTestEnv()
	private val downloads = mockk<StoreDownloadRecorder>(relaxed = true)
	private val visible = MutableStateFlow(true)

	/** The device's clock: every reading is [step] ms after the one before. */
	private val clock = AtomicLong()
	private var step = 0L

	private class Progress : Recorder() {
		val sizes = LinkedBlockingQueue<Long>()
		val percents: MutableList<Int> = Collections.synchronizedList(mutableListOf())
		override fun onDownloadProgress(percent: Int, downloadedSize: Long, fileSize: Long) {
			sizes += downloadedSize
		}

		override fun onDownloadProgressPercent(percent: Int, downloadedSize: Long, fileSize: Long) {
			percents += percent
		}
	}

	@Before fun setUp() {
		env.setUp()
		mockkStatic(SystemClock::class)
		every { SystemClock.elapsedRealtime() } answers { clock.addAndGet(step) }
	}

	@After fun tearDown() = env.tearDown()

	/** Installs a pack read in some hundred pieces that each take [step] ms. */
	private fun install(): Progress {
		val zip = packZip("Big", files = packFiles("Big") + ("extra.bin" to ByteArray(1024 * 1024).also { Random(1).nextBytes(it) }), stored = true)
		val listener = Progress()
		env.gate(URL).open(zip)
		env.finish(env.download(URL, listener, appVisible = visible))
		assertNull("${listener.error}", listener.error)
		assertNotNull(listener.installedFolder)
		assertEquals("the same percent was shown twice", listener.percents.distinct(), listener.percents)
		return listener
	}

	@Test fun onScreenEveryPieceIsShown() {
		step = 25
		val shown = install().sizes.size
		assertTrue("$shown updates", shown >= 100)
	}

	@Test fun whileHiddenOnlyTheNotificationIsUpdatedAndOnceASecond() {
		step = 25
		visible.value = false
		// 128 or so pieces of 25 ms last a little over three seconds.
		val listener = install()
		assertEquals("screen updates while hidden", 0, listener.sizes.size)
		val percents = listener.percents
		assertTrue("notified at $percents", percents.size in 1..4)
		assertEquals(percents.size, env.notifyLog.count { (_, shown) -> shown.text.orEmpty().endsWith(" MB") })
	}

	/** A connection that delivers [pieces] pieces, each a moment after it was asked for. */
	private class SlowSource(private val pieces: Int) : Source {
		val asked = LinkedBlockingQueue<Long>()
		private var sent = 0
		override fun read(sink: Buffer, byteCount: Long): Long {
			if (sent == pieces) return -1
			asked += System.nanoTime()
			Thread.sleep(PIECE_MS)
			sent++
			sink.write(ByteArray(PIECE_BYTES))
			return PIECE_BYTES.toLong()
		}

		override fun timeout() = Timeout.NONE
		override fun close() {}
		fun nextAsked(): Long = checkNotNull(asked.poll(10, TimeUnit.SECONDS)) { "the download stopped reading" }
	}

	/** Reads [pieces] pieces, which would take a second each if the download paused after every one. */
	private fun SlowSource.assertReadWithoutPauses(pieces: Int) {
		val start = System.nanoTime()
		repeat(pieces) { nextAsked() }
		val took = (System.nanoTime() - start) / 1_000_000
		assertTrue("$pieces pieces were read in $took ms", took < pieces * 500L)
	}

	private fun SlowSource.assertPausesBetweenReads() {
		// The piece asked for when the time passed may still follow at once.
		nextAsked()
		val first = nextAsked()
		val waited = (nextAsked() - first) / 1_000_000
		assertTrue("read again after $waited ms", waited >= 900)
	}

	@Test fun readsPauseOnlyWhenTheAppHasBeenHiddenForMinutesAndUntilItIsBack() {
		visible.value = false
		val source = SlowSource(pieces = 100)
		env.gate(URL).openFrom(source, 100L * PIECE_BYTES)
		val scope = env.download(URL, Recorder(), appVisible = visible)
		source.assertReadWithoutPauses(20)
		clock.addAndGet(TWO_MINUTES_MS)
		source.assertReadWithoutPauses(20)
		clock.addAndGet(TWO_MINUTES_MS)
		source.assertPausesBetweenReads()

		visible.value = true
		source.assertReadWithoutPauses(20)
		// Leaving again starts the time anew.
		visible.value = false
		source.assertReadWithoutPauses(20)
		clock.addAndGet(2 * TWO_MINUTES_MS)
		source.assertPausesBetweenReads()
		visible.value = true
		env.finish(scope)
	}

	@Test fun aVisitDuringWhichNothingArrivesAlsoStartsTheTimeAnew() {
		visible.value = false
		val source = SlowSource(pieces = 60)
		val stalled = CountDownLatch(1)
		val goOn = CountDownLatch(1)
		var reads = 0
		env.gate(URL).openFrom(object : Source by source {
			override fun read(sink: Buffer, byteCount: Long): Long {
				if (reads++ == 20) {
					stalled.countDown()
					goOn.await(10, TimeUnit.SECONDS)
				}
				return source.read(sink, byteCount)
			}
		}, 60L * PIECE_BYTES)
		val transfer = FakeBackgroundTransfer(running = false)
		val scope = env.download(URL, Recorder(), appVisible = visible, backgroundTransfer = transfer)
		assertTrue(stalled.await(10, TimeUnit.SECONDS))
		assertEquals(listOf("begin"), transfer.calls)
		clock.addAndGet(2 * TWO_MINUTES_MS)
		visible.value = true
		// The download asks for the transfer again right after it starts the hidden time anew. The
		// progress on screen is updated separately, maybe earlier, so it does not show that.
		transfer.awaitCalls(2)
		assertEquals("the visit was not noticed", listOf("begin", "begin"), transfer.calls)
		visible.value = false
		goOn.countDown()
		repeat(20) { source.nextAsked() }
		try {
			source.assertReadWithoutPauses(20)
		} finally {
			visible.value = true
			env.finish(scope)
		}
	}

	private class FailingScreen : Recorder() {
		override fun onDownloadProgress(percent: Int, downloadedSize: Long, fileSize: Long): Unit = error("screen failed")
	}

	@Test fun aScreenThatFailsToShowProgressFailsTheDownload() {
		step = 25
		val listener = FailingScreen()
		env.gate(URL).open(packZip("Big", files = packFiles("Big") + ("extra.bin" to ByteArray(1024 * 1024)), stored = true))
		env.finish(env.download(URL, listener, appVisible = visible))
		assertEquals("screen failed", listener.error?.message)
	}

	@Test fun aScreenThatFailsWhenTheAppIsBackFailsTheDownloadAndNotTheApp() {
		visible.value = false
		val uncaught = LinkedBlockingQueue<Throwable>()
		val handler = Thread.getDefaultUncaughtExceptionHandler()
		Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
		try {
			val listener = FailingScreen()
			// Failing must also end the read that is waiting for the network.
			val (reading, _) = env.gate(URL).openBlockedBody(ByteArray(3_000), cancelBreaksRead = true)
			val scope = env.download(URL, listener, appVisible = visible)
			assertTrue(reading.await(10, TimeUnit.SECONDS))
			visible.value = true
			env.finish(scope)
			assertEquals("screen failed", listener.error?.message)
			assertNull("reached the process handler", uncaught.poll())
		} finally {
			Thread.setDefaultUncaughtExceptionHandler(handler)
		}
	}

	private fun assertComingBackShowsWhatHasArrived(url: String, message: String? = null) {
		visible.value = false
		val listener = Progress()
		val received = ByteArray(3_000)
		val (reading, fail) = env.gate(url).openBlockedBody(received, cancelBreaksRead = false)
		val scope = env.download(url, listener, appVisible = visible)
		assertTrue(reading.await(10, TimeUnit.SECONDS))
		assertEquals("shown while hidden", 0, listener.sizes.size)

		visible.value = true
		val shown: Long? = listener.sizes.poll(10, TimeUnit.SECONDS)
		scope.cancel()
		fail.countDown()
		env.finish(scope)
		assertEquals(message, received.size.toLong(), shown)
	}

	@Test fun comingBackShowsWhatHasArrivedWithoutWaitingForMore() = assertComingBackShowsWhatHasArrived(URL)

	@Test fun comingBackIsNoticedWhicheverWorkOnTheMainThreadStartsLate() {
		for (late in 1..4) {
			env.startLateOnMain(late)
			assertComingBackShowsWhatHasArrived("$URL/$late", "work $late started late")
		}
	}

	@Test fun aDownloadIsCountedUntilItWasInstalledFailedOrCancelled() {
		env.gate("$URL/installed").open(packZip("Installed"))
		env.finish(env.download("$URL/installed", Recorder(), downloads = downloads))
		assertCounted(1)

		env.gate("$URL/failed").fail()
		env.finish(env.download("$URL/failed", Recorder(), downloads = downloads))
		assertCounted(2)

		val scope = env.download("$URL/cancelled", Recorder(), downloads = downloads)
		env.gate("$URL/cancelled").awaitRequest()
		verify(exactly = 3) { downloads.started() }
		verify(exactly = 2) { downloads.ended() }
		scope.cancel()
		env.finish(scope)
		assertCounted(3)
	}

	private fun assertCounted(times: Int) {
		verify(exactly = times) { downloads.started() }
		verify(exactly = times) { downloads.ended() }
	}

	private companion object {
		const val PIECE_MS = 20L
		const val PIECE_BYTES = 100
		const val TWO_MINUTES_MS = 120_000L
		const val URL = "https://packs.test/pack"
	}
}
