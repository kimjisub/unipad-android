package com.kimjisub.launchpad.service

import android.app.Notification
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** One download's job, as the system starts, stops and restarts it. */
class PackDownloadJobTest {
	private val scheduler = mockk<JobScheduler>(relaxed = true) { every { schedule(any()) } returns JobScheduler.RESULT_SUCCESS }
	private val service = mockk<JobService>(relaxed = true)
	private val notification = mockk<Notification>()

	@Before fun setUp() {
		mockkConstructor(JobInfo.Builder::class)
		every { anyConstructed<JobInfo.Builder>().build() } returns mockk()
	}

	@After fun tearDown() = unmockkAll()

	private fun begun(id: Int = NOTIFICATION) = PackDownloadJob(scheduler, mockk()).apply { begin(id) { notification } }

	/** What the system passes for [job]. */
	private fun params(job: PackDownloadJob) = mockk<JobParameters>(relaxed = true) { every { jobId } returns job.id }

	private fun assertNotFinished(params: JobParameters) = verify(exactly = 0) { service.jobFinished(params, any()) }

	@Test fun itIsStartedByTheUserAndTakesAnyConnection() {
		begun().end()
		verify { anyConstructed<JobInfo.Builder>().setUserInitiated(true) }
		verify { anyConstructed<JobInfo.Builder>().setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY) }
	}

	@Test fun aStartedJobShowsTheNotificationAndEndsWithItsDownload() {
		val job = begun()
		val params = params(job)
		assertFalse(job.running.value)

		assertTrue(PackDownloadJob.started(service, params))
		assertTrue(job.running.value)
		verify(exactly = 1) { service.setNotification(params, NOTIFICATION, notification, JobService.JOB_END_NOTIFICATION_POLICY_REMOVE) }

		job.end()
		assertFalse(job.running.value)
		verify(exactly = 1) { service.jobFinished(params, false) }
		job.end()
		verify(exactly = 1) { service.jobFinished(any(), any()) }
	}

	@Test fun aDownloadThatEndsBeforeItsJobStartsLeavesNoJobAndNoNotification() {
		val job = begun()
		val params = params(job)
		job.end()
		verify(exactly = 1) { scheduler.cancel(job.id) }
		// The start may already have been on its way.
		assertFalse(PackDownloadJob.started(service, params))
		verify(exactly = 0) { service.setNotification(any(), any(), any(), any()) }
	}

	@Test fun aStoppedJobIsAskedForAgainUntilItsDownloadEnds() {
		val job = begun()
		val params = params(job)
		PackDownloadJob.started(service, params)

		assertTrue(PackDownloadJob.stopped(params))
		assertFalse(job.running.value)
		PackDownloadJob.started(service, params)
		assertTrue(job.running.value)
		verify(exactly = 2) { service.setNotification(params, NOTIFICATION, notification, any()) }

		PackDownloadJob.stopped(params)
		job.end()
		assertNotFinished(params)
		verify(exactly = 1) { scheduler.cancel(job.id) }
		assertFalse("asked for again after the end", PackDownloadJob.stopped(params))
	}

	@Test fun oneDownloadThatEndsLeavesTheOtherRunning() {
		val first = begun(1)
		val second = begun(2)
		val (firstParams, secondParams) = params(first) to params(second)
		PackDownloadJob.started(service, firstParams)
		PackDownloadJob.started(service, secondParams)

		first.end()

		verify(exactly = 1) { service.jobFinished(firstParams, false) }
		assertNotFinished(secondParams)
		assertTrue(second.running.value)
		second.end()
	}

	@Test fun aRefusedJobLeavesTheDownloadAlone() {
		every { scheduler.schedule(any()) } returns JobScheduler.RESULT_FAILURE andThenThrows SecurityException("no permission")
		repeat(2) {
			val job = begun()
			assertFalse(job.running.value)
			job.end()
		}
		verify(exactly = 2) { scheduler.schedule(any()) }
	}

	@Test fun aJobWhoseProcessWasKilledEndsAtOnce() {
		val params = mockk<JobParameters>(relaxed = true) { every { jobId } returns Int.MAX_VALUE }
		assertFalse(PackDownloadJob.started(service, params))
		assertFalse(PackDownloadJob.stopped(params))
		verify(exactly = 0) { service.setNotification(any(), any(), any(), any()) }
	}

	private companion object {
		const val NOTIFICATION = 7
	}
}
