package com.kimjisub.launchpad

import android.app.Application
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.tool.BrowserLinks

/**
 * Keep browser visits from this instrumented process out of website analytics, and start every test as a
 * player who knows the app: on a new installation the first-play guide would otherwise light pads in
 * whichever test opens a pack first. The guide's own tests ask for a new player themselves.
 */
class BrowserTestRunner : AndroidJUnitRunner() {
	override fun onCreate(arguments: Bundle?) {
		BrowserLinks.isTestRun = true
		super.onCreate(arguments)
	}

	override fun callApplicationOnCreate(app: Application) {
		PreferenceFirstPlayGuideStore(app).apply {
			install = FirstPlayGuide.INSTALL_EXISTING
			ended = true
		}
		super.callApplicationOnCreate(app)
	}
}
