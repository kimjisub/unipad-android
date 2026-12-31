package com.kimjisub.launchpad.tool

import android.os.SystemClock
import com.kimjisub.launchpad.diagnostics.StoreDownloadRecorder
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packFiles
import com.kimjisub.launchpad.tool.PackInstallTestEnv.Companion.packZip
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

	@Test fun whileHiddenReadsWaitForMoreToArriveUntilTheAppIsBack() {
		visible.value = false
		val source = SlowSource(pieces = 30)
		env.gate(URL).openFrom(source, 30L * PIECE_BYTES)
		val scope = env.download(URL, Recorder(), appVisible = visible)
		val first = source.nextAsked()
		val waited = (source.nextAsked() - first) / 1_000_000
		assertTrue("read again after $waited ms", waited >= 900)

		// Still paused, 28 more pieces would take half a minute.
		visible.value = true
		repeat(28) { source.nextAsked() }
		val took = (System.nanoTime() - first) / 1_000_000
		assertTrue("the rest was read by $took ms", took < 15_000)
		env.finish(scope)
	}

	@Test fun comingBackShowsWhatHasArrivedWithoutWaitingForMore() {
		visible.value = false
		val listener = Progress()
		val received = ByteArray(3_000)
		val (reading, fail) = env.gate(URL).openBlockedBody(received, cancelBreaksRead = false)
		val scope = env.download(URL, listener, appVisible = visible)
		assertTrue(reading.await(10, TimeUnit.SECONDS))
		assertEquals("shown while hidden", 0, listener.sizes.size)

		visible.value = true
		assertEquals(received.size.toLong(), listener.sizes.poll(10, TimeUnit.SECONDS))
		scope.cancel()
		fail.countDown()
		env.finish(scope)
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
		const val URL = "https://packs.test/pack"
	}
}
