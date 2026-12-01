package com.kimjisub.launchpad.activity

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import androidx.appcompat.app.AppCompatActivity
import com.kimjisub.launchpad.R.anim
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.diagnostics.PlayCrashKeys
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.PrimaryButtonFilter
import org.koin.android.ext.android.inject
import splitties.activities.start

open class BaseActivity : AppCompatActivity() {

	companion object {
		private val activities = mutableListOf<BaseActivity>()

		private val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
			override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
				if (activity is BaseActivity) {
					activities.add(activity)
					printActivityLog("${activity.getActivityName()} start")
				}
			}

			override fun onActivityDestroyed(activity: Activity) {
				if (activity is BaseActivity) {
					val removed = activities.remove(activity)
					printActivityLog("${activity.getActivityName()} finish${if (removed) "" else " error"}")
				}
			}

			override fun onActivityStarted(activity: Activity) {}
			override fun onActivityResumed(activity: Activity) {}
			override fun onActivityPaused(activity: Activity) {}
			override fun onActivityStopped(activity: Activity) {}
			override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
		}

		private var callbacksRegistered = false

		internal fun registerCallbacks(application: Application) {
			if (!callbacksRegistered) {
				application.registerActivityLifecycleCallbacks(lifecycleCallbacks)
				callbacksRegistered = true
			}
		}

		private fun printActivityLog(log: String) {
			val stack = activities.joinToString(", ") { it.getActivityName() }
			Log.activity("ACTIVITY STACK - $log[$stack]")
		}

		fun restartApp(activity: BaseActivity) {
			printActivityLog("${activity.getActivityName()} requestRestart")
			for (a in activities.asReversed()) {
				a.finish()
			}
			activities.clear()
			// A plain start followed by killProcess left the launcher with a dead task and no app.
			// makeRestartActivityTask clears the task and the system relaunches the process for it.
			val intent = Intent.makeRestartActivityTask(
				android.content.ComponentName(activity, MainActivity::class.java)
			)
			activity.startActivity(intent)
			Runtime.getRuntime().exit(0)
		}
	}

	val p: PreferenceManager by inject()
	val ws: WorkspaceManager by inject()
	val unipackRepo: UnipackRepository by inject()
	val usageAnalytics: UsageAnalytics by inject()
	val playCrashKeys: PlayCrashKeys by inject()
	val firstPlayGuide: FirstPlayGuide by inject()
	private val midiBannerController by lazy {
		MidiBannerController(
			activity = this,
			onAction = { onMidiBannerAction() }
		)
	}

	private val primaryButtonFilter = PrimaryButtonFilter()

	fun getActivityName(): String {
		return localClassName.split('.').last()
	}

	override fun startActivity(intent: Intent) {
		super.startActivity(intent)
		applyOpenTransition()
	}

	/** The app's own slide for a screen this one opened; call it after launching one through an activity result. */
	protected fun applyOpenTransition() {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
			overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, anim.activity_in, anim.activity_out)
		} else {
			@Suppress("DEPRECATION")
			overridePendingTransition(anim.activity_in, anim.activity_out)
		}
	}

	override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
		if (primaryButtonFilter.shouldDrop(ev)) return true
		return super.dispatchTouchEvent(ev)
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		Log.activity("onCreate ${getActivityName()}")
		super.onCreate(savedInstanceState)

		registerCallbacks(application)
	}

	override fun onStart() {
		Log.activity("onStart ${getActivityName()}")
		super.onStart()
	}

	override fun onResume() {
		Log.activity("onResume ${getActivityName()}")
		super.onResume()
		volumeControlStream = AudioManager.STREAM_MUSIC
		midiBannerController.onResume()
	}

	override fun onPause() {
		Log.activity("onPause ${getActivityName()}")
		midiBannerController.onPause()
		super.onPause()
	}

	override fun onStop() {
		Log.activity("onStop ${getActivityName()}")
		super.onStop()
	}

	override fun onRestart() {
		Log.activity("onRestart ${getActivityName()}")
		super.onRestart()
	}

	override fun onDestroy() {
		Log.activity("onDestroy ${getActivityName()}")
		midiBannerController.onDestroy()
		super.onDestroy()
	}

	protected open fun onMidiBannerAction() {
		startActivity(android.content.Intent(this, MidiSelectActivity::class.java))
	}
}
