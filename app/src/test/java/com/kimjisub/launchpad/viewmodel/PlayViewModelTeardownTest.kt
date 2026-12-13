package com.kimjisub.launchpad.viewmodel

import androidx.lifecycle.viewModelScope
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.db.repository.UnipackRepository
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A play screen test that cancels its view model while one of its coroutines still waits in an IO
 * block (the section lookup started when a pack opens) must not reset Main before that coroutine
 * returns to Main, or the missing Main fails whichever test runs next.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayViewModelTeardownTest {

	@Test
	fun mainStaysUntilACancelledCoroutineHasLeftItsIoBlock() {
		val scheduler = TestCoroutineScheduler()
		Dispatchers.setMain(StandardTestDispatcher(scheduler))
		val vm = PlayActivityViewModel(mockk<UnipackRepository>(relaxed = true), UsageAnalytics { _, _ -> })
		val entered = CountDownLatch(1)
		val release = CountDownLatch(1)
		val lookup = vm.viewModelScope.launch {
			withContext(Dispatchers.IO) {
				entered.countDown()
				// Not cancellable, like a file read: it ends only when released.
				check(release.await(10, TimeUnit.SECONDS))
			}
		}
		scheduler.runCurrent()
		assertTrue(entered.await(10, TimeUnit.SECONDS))
		var lookupDoneAtRestore = false

		stopPlayViewModels(listOf(vm), drain = { scheduler.runCurrent() }, restore = {
			lookupDoneAtRestore = lookup.isCompleted
			Dispatchers.resetMain()
		}) {
			it.viewModelScope.cancel()
			thread {
				Thread.sleep(200)
				release.countDown()
			}
		}

		assertTrue("Main was reset while the cancelled lookup was still in its IO block", lookupDoneAtRestore)
	}
}
