package com.kimjisub.launchpad.activity

import android.content.Context
import com.kimjisub.launchpad.R
import android.widget.Toast
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.kimjisub.launchpad.viewmodel.PlayActivityViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Failed starts keep recovery on the play screen without a toast or an automatic exit. */
class PlayActivityLoadFailureTest {
	private val appContext = mockk<Context>(relaxed = true)
	private val toast = mockk<Toast>(relaxed = true)
	private val vm = mockk<PlayActivityViewModel>(relaxed = true)
	private lateinit var activity: PlayActivity

	@Before
	fun setUp() {
		ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
			override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
			override fun postToMainThread(runnable: Runnable) = runnable.run()
			override fun isMainThread() = true
		})
		mockkStatic(Toast::class)
		every { Toast.makeText(any<Context>(), any<CharSequence>(), any()) } returns toast
		activity = PlayActivity()
		mockkObject(activity)
		every { activity.applicationContext } returns appContext
		every { activity.finish() } just Runs
		PlayActivity::class.java.getDeclaredField("vm").apply { isAccessible = true }.set(activity, vm)
	}

	@After
	fun tearDown() {
		unmockkObject(activity)
		unmockkStatic(Toast::class)
		ArchTaskExecutor.getInstance().setDelegate(null)
	}

	@Test
	fun startFailureStaysOnThePlayScreenWithoutAToast() {
		val callback = PlayActivity::class.java.getDeclaredField("uiCallback")
			.apply { isAccessible = true }.get(activity) as PlayActivityViewModel.UiCallback
		callback.showStartFailure(R.string.pack_problem_audio)
		verify(exactly = 0) { activity.finish() }
		verify(exactly = 0) { Toast.makeText(any<Context>(), any<CharSequence>(), any()) }
		verify { vm.unipackLoading = false; vm.packFailureTitle = R.string.pack_problem_audio }
	}
}
