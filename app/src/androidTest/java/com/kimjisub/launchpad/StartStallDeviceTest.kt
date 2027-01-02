package com.kimjisub.launchpad

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kimjisub.launchpad.activity.SplashActivity
import com.kimjisub.launchpad.activity.UsbMidiHandlerActivity
import com.kimjisub.launchpad.diagnostics.StartStallRecorder
import com.kimjisub.launchpad.tool.CrashContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class StartStallDeviceTest {
	private val instrumentation = InstrumentationRegistry.getInstrumentation()
	private val app = instrumentation.targetContext.applicationContext as Application
	private val logs = CopyOnWriteArrayList<String>()
	private val ended = CountDownLatch(1)
	private val passedOn = CountDownLatch(1)
	private val recorder = StartStallRecorder(object : CrashContext {
		override fun setKey(key: String, value: String) {}
		override fun log(message: String) {
			logs += message
			if (message.startsWith("Start stall ended")) ended.countDown()
		}
	})

	/** Registered after the recorder, so the first screen is held up while it is being created. */
	private val slowSplash = object : Application.ActivityLifecycleCallbacks {
		override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
			if (activity is SplashActivity) holdUpTheMainThread()
		}
		override fun onActivityDestroyed(activity: Activity) {
			if (activity is UsbMidiHandlerActivity) passedOn.countDown()
		}
		override fun onActivityStarted(activity: Activity) {}
		override fun onActivityResumed(activity: Activity) {}
		override fun onActivityPaused(activity: Activity) {}
		override fun onActivityStopped(activity: Activity) {}
		override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
	}

	@Before
	fun register() {
		app.registerActivityLifecycleCallbacks(recorder)
		app.registerActivityLifecycleCallbacks(slowSplash)
	}

	@After
	fun unregister() {
		app.unregisterActivityLifecycleCallbacks(slowSplash)
		app.unregisterActivityLifecycleCallbacks(recorder)
	}

	@Test
	fun theFirstScreenIsWatchedFromItsCreationAndAnActivityThatNeverShowsIsNot() {
		// What a plugged-in Launchpad opens. It can start the app without any screen.
		open(UsbMidiHandlerActivity::class.java)
		assertTrue("The activity did not finish", passedOn.await(20, TimeUnit.SECONDS))
		instrumentation.runOnMainSync(::holdUpTheMainThread)
		Thread.sleep(1_000)
		assertEquals("Recorded although no screen was open", emptyList<String>(), logs)

		open(SplashActivity::class.java)

		assertTrue("The stall's end was not recorded: $logs", ended.await(20, TimeUnit.SECONDS))
		assertTrue("$logs", logs.first().startsWith("Start stall at SplashActivity created, recorder stood still "))
		assertTrue("The stack does not name the work: $logs", logs.any { "holdUpTheMainThread" in it })
		val end = logs.first { it.startsWith("Start stall ended") }
		val ms = Regex(", (\\d+) ms").find(end)!!.groupValues[1].toLong()
		assertTrue("Wrong length: $end", ms in 2_500..8_000)
	}

	private fun open(activity: Class<out Activity>) {
		val output = instrumentation.uiAutomation.executeShellCommand("am start -n ${app.packageName}/${activity.name}")
		ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
	}

	private fun holdUpTheMainThread() = Thread.sleep(4_000)
}
