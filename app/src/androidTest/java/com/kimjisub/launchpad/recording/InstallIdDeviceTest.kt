package com.kimjisub.launchpad.recording

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.installations.FirebaseInstallations
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * [FirebaseRecordingServices.hasInstallId] reads a file of the Installations SDK. If an SDK update moves
 * or renames it, the ID would silently stop being deleted, so this checks it against the SDK itself.
 */
@RunWith(AndroidJUnit4::class)
class InstallIdDeviceTest {
	private val context = ApplicationProvider.getApplicationContext<Context>()
	private val services = FirebaseRecordingServices(context)

	private fun idFiles() = context.noBackupFilesDir.listFiles().orEmpty().filter { it.name.startsWith("PersistedInstallation") }

	private fun newId(): String = Tasks.await(FirebaseInstallations.getInstance().id, 30, TimeUnit.SECONDS)

	@Test
	fun anInstallIdIsSeenThenDeletedAndNotAskedForAgain() = runBlocking {
		val id = newId()
		assertTrue("The SDK keeps its ID elsewhere: ${idFiles()}", FirebaseRecordingServices.hasInstallId(context))

		services.deletePushToken()
		services.deleteInstallId()
		assertFalse(FirebaseRecordingServices.hasInstallId(context))
		assertFalse(idFiles().any { id in it.readText() })

		// With nothing to delete, no file is written: the SDK's own deletion would write one.
		idFiles().forEach { it.delete() }
		services.deleteInstallId()
		assertEquals(emptyList<File>(), idFiles())

		// The SDK still works with what the deletion left, and starts a different ID.
		assertNotEquals(id, newId())
		services.deleteInstallId()
		assertNotEquals(id, newId())
	}
}
