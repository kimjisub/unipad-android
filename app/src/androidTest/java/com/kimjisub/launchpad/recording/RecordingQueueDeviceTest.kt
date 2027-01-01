package com.kimjisub.launchpad.recording

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.datatransport.Encoding
import com.google.android.datatransport.Event
import com.google.android.datatransport.cct.CCTDestination
import com.google.android.datatransport.runtime.TransportRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * [FirebaseRecordingServices.deleteQueuedRecords] deletes from a database of the transport SDK. If an SDK
 * update moves or renames it, records would silently go out after recording was turned off, so this checks
 * it against the SDK itself. The record is for an address that cannot exist, so it is never sent.
 */
@RunWith(AndroidJUnit4::class)
class RecordingQueueDeviceTest {
	private val context = ApplicationProvider.getApplicationContext<Context>()
	private val services = FirebaseRecordingServices(context)

	private fun queueRecord() {
		TransportRuntime.initialize(context)
		val queued = CompletableFuture<Exception?>()
		TransportRuntime.getInstance().newFactory(CCTDestination("https://queue-test.invalid/", null))
			// Above 80 KB the SDK keeps a payload in a table of its own.
			.getTransport(SOURCE, ByteArray::class.java, Encoding.of("proto")) { it }
			.schedule(Event.ofData(ByteArray(200_000))) { queued.complete(it) }
		assertNull(queued.get(10, TimeUnit.SECONDS))
	}

	private fun count(rows: String): Int {
		val file = context.getDatabasePath(FirebaseRecordingServices.QUEUE_DATABASE)
		assertTrue("The SDK keeps its queue elsewhere: ${context.databaseList().toList()}", file.exists())
		return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { database ->
			database.rawQuery("SELECT COUNT(*) FROM $rows", null).use { it.moveToFirst(); it.getInt(0) }
		}
	}

	@Test
	fun aQueuedRecordIsDeletedWithItsPayloadAndTheQueueStillWorks() = runBlocking {
		repeat(2) {
			queueRecord()
			assertEquals(1, count("events WHERE transport_name = '$SOURCE'"))
			assertTrue(count("event_payloads") > 0)

			services.deleteQueuedRecords()
			assertEquals(0, count("events"))
			assertEquals(0, count("event_payloads"))
		}
	}

	private companion object {
		const val SOURCE = "recording-queue-test"
	}
}
