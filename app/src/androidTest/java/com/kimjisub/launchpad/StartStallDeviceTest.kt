package com.kimjisub.launchpad

import android.app.Activity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kimjisub.launchpad.diagnostics.StartStallRecorder
import com.kimjisub.launchpad.tool.CrashContext
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class StartStallDeviceTest {
	private class FirstScreen : Activity()

	@Test
	fun aMainThreadHeldUpAfterTheFirstScreenIsRecordedWithWhatItWasDoing() {
		val logs = CopyOnWriteArrayList<String>()
		val ended = CountDownLatch(1)
		val recorder = StartStallRecorder(object : CrashContext {
			override fun setKey(key: String, value: String) {}
			override fun log(message: String) {
				logs += message
				if (message.startsWith("Start stall ended")) ended.countDown()
			}
		})

		InstrumentationRegistry.getInstrumentation().runOnMainSync {
			recorder.onActivityCreated(FirstScreen(), null)
			holdUpTheMainThread()
		}

		assertTrue("The stall's end was not recorded: $logs", ended.await(10, TimeUnit.SECONDS))
		assertTrue("$logs", logs.first().startsWith("Start stall at FirstScreen created, woke "))
		assertTrue("The stack does not name the work: $logs", logs.any { "holdUpTheMainThread" in it })
		val ms = Regex(", (\\d+) ms").find(logs.last { it.startsWith("Start stall ended") })!!.groupValues[1].toLong()
		assertTrue("Wrong length: $ms", ms in 2_500..6_000)
	}

	private fun holdUpTheMainThread() = Thread.sleep(3_500)
}
