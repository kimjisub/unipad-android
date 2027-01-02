package com.kimjisub.launchpad

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.StrictMode
import com.google.android.gms.oss.licenses.v2.OssLicensesMenuActivity
import com.kimjisub.launchpad.activity.PlayActivity
import com.kimjisub.launchpad.di.appModule
import com.kimjisub.launchpad.diagnostics.BackgroundScreenRecorder
import com.kimjisub.launchpad.diagnostics.ForegroundScreenRecorder
import com.kimjisub.launchpad.diagnostics.InstallSource
import com.kimjisub.launchpad.diagnostics.ProcessStartRecorder
import com.kimjisub.launchpad.diagnostics.StartStallRecorder
import com.kimjisub.launchpad.diagnostics.StoreDownloadRecorder
import com.kimjisub.launchpad.diagnostics.SystemExitReporter
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.manager.FileManager
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.manager.AppVisibility
import com.kimjisub.launchpad.manager.NotificationManager
import com.kimjisub.launchpad.manager.resolveBundledThemeId
import com.kimjisub.launchpad.manager.PackStaging
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.recording.FirebaseRecordingServices
import com.kimjisub.launchpad.recording.PreferenceRecordingStore
import com.kimjisub.launchpad.recording.RecordingGate
import com.kimjisub.launchpad.recording.RecordingSwitch
import com.kimjisub.launchpad.recording.ageRangeSourceForThisBuild
import com.kimjisub.launchpad.tool.FirebaseCrashContext
import com.kimjisub.launchpad.tool.Log
import com.kimjisub.launchpad.tool.SafMigrationHelper
import com.kimjisub.launchpad.tool.ScreenCrashTrail
import com.kimjisub.launchpad.ui.theme.UniPadColorScheme
import com.kimjisub.launchpad.ui.theme.UniPadTypography
import com.orhanobut.logger.AndroidLogAdapter
import com.orhanobut.logger.Logger
import com.orhanobut.logger.PrettyFormatStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.GlobalContext.startKoin
import java.io.File

class BaseApplication : Application() {
	companion object {
		private const val PREF_NAME = "data"
		private const val KEY_SELECTED_THEME = "SelectedTheme"
		private const val CRASH_KEY_INSTALL_SPLITS = "install_splits"
		private const val CRASH_KEY_INSTALL_SOURCE = "install_source"
	}

	private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

	override fun onCreate() {
		super.onCreate()
		// Before any other startup work creates the pack folder or database it looks for.
		FirstPlayGuide(PreferenceFirstPlayGuideStore(this)).recordLaunch { FirstPlayGuide.hasEarlierLaunchRecord(this) }
		registerActivityLifecycleCallbacks(AppVisibility.process)

		setupStrictMode()
		startRecording()
		recordInstallSplits()
		recordInstallSource()
		registerActivityLifecycleCallbacks(ScreenCrashTrail(FirebaseCrashContext))
		registerActivityLifecycleCallbacks(StartStallRecorder(FirebaseCrashContext))
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
			ioScope.launch { ProcessStartRecorder.save(this@BaseApplication) }
		}
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			registerActivityLifecycleCallbacks(BackgroundScreenRecorder(this, PlayActivity::class.java))
			val foreground = ForegroundScreenRecorder(this, PlayActivity::class.java)
			registerActivityLifecycleCallbacks(foreground)
			foreground.start(ioScope) {
				RecordingGate.process.awaitDecision()
				try {
					SystemExitReporter.collect(this@BaseApplication)
				} catch (e: Exception) {
					// Diagnostics must not prevent launch when the system history is unavailable.
					Log.err("Could not read system exit history", e)
				}
			}
		}
		setupNotification()
		setupLogger()
		setupBundledThemes()
		setupOssLicensesTheme()

		startKoin {
			androidContext(applicationContext)
			modules(appModule)
		}
		// Resume completed-store receipts when a screen opens, including after process death.
		GlobalContext.get().get<StoreDownloadAccounting>()
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) recordDownloadsLeftRunning()
		clearPackStagingLeftovers()
	}

	/** Crash, performance and usage records start switched off in the manifest. Before the first of them is made. */
	private fun startRecording() {
		RecordingSwitch(
			store = PreferenceRecordingStore(this),
			services = FirebaseRecordingServices(this),
			ages = ageRangeSourceForThisBuild(),
			gate = RecordingGate.process,
			scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
		).start()
	}

	/** Android reports why a process ended from Android 11 on. */
	private fun recordDownloadsLeftRunning() {
		val downloads = GlobalContext.get().get<StoreDownloadRecorder>()
		ioScope.launch { AppVisibility.process.foreground.collect { if (!it) downloads.left() } }
	}

	/**
	 * Removes what an install, a move or a transfer's temporary archive left when the app was last
	 * killed. Runs once per process on IO; new installs and moves await only the rename through [PackStaging.create].
	 */
	private fun clearPackStagingLeftovers() {
		PackStaging.startCleanup(
			scope = ioScope,
			setAside = {
				val packs = try {
					GlobalContext.get().get<WorkspaceManager>().setAsideStagingLeftovers()
				} catch (e: Exception) {
					Log.err("Pack staging cleanup failed", e)
					emptyList()
				}
				val archives = try {
					SafMigrationHelper.setAsideTempArchives(cacheDir)
				} catch (e: Exception) {
					Log.err("Temporary archive cleanup failed", e)
					emptyList()
				}
				packs + archives
			},
			deleteLeftovers = { leftovers ->
				try {
					if (leftovers.isNotEmpty()) {
						Log.log("Clearing ${leftovers.size} unfinished pack folders")
						leftovers.forEach(FileManager::deleteDirectory)
					}
				} catch (e: Exception) {
					Log.err("Pack staging deletion failed", e)
				}
			},
		)
	}

	/**
	 * Records which Play split APKs are installed, so a resource crash can be matched to an
	 * install that lacks a split (e.g. base APK only, without the screen-density split).
	 * Before API 26 only the split file names (`split_config.xxhdpi.apk`) are available.
	 */
	private fun recordInstallSplits() {
		val names = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) applicationInfo.splitNames
		else applicationInfo.splitSourceDirs?.map { File(it).name }?.toTypedArray()
		val splits = names?.joinToString(",") ?: "none"
		FirebaseCrashContext.setKey(CRASH_KEY_INSTALL_SPLITS, splits)
		Log.log("Install splits: $splits")
	}

	@Suppress("DEPRECATION") // API 24–29 have no InstallSourceInfo.
	private fun recordInstallSource() {
		val source = InstallSource.read {
			// Use the installer of record on both API paths. The initiating app can instead be
			// the shell or a system installer, and need not identify the current store.
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
				packageManager.getInstallSourceInfo(packageName).installingPackageName
			} else {
				packageManager.getInstallerPackageName(packageName)
			}
		}
		FirebaseCrashContext.setKey(CRASH_KEY_INSTALL_SOURCE, source)
	}

	// Debug builds log file access on the main thread (`adb logcat -s StrictMode`), where a slow
	// storage turns it into a frozen screen or an ANR. Logging only: platform and library reads
	// are reported too, so stopping the app would break every test run.
	private fun setupStrictMode() {
		if (!BuildConfig.DEBUG) return
		StrictMode.setThreadPolicy(
			StrictMode.ThreadPolicy.Builder()
				.detectDiskReads()
				.detectDiskWrites()
				.penaltyLog()
				.build()
		)
	}

	private fun setupNotification() {
		// createChannel skips devices below API 26, where notification channels do not exist
		NotificationManager.createChannel(this)
		NotificationManager.cancelLeftoverDownloadProgress(this)
	}

	private fun setupLogger() {
		val formatStrategy = PrettyFormatStrategy.newBuilder()
			.showThreadInfo(true)
			.methodCount(2)
			.methodOffset(5)
			.tag("com.kimjisub._")
			.build()
		Logger.addLogAdapter(AndroidLogAdapter(formatStrategy))
		Logger.d("Logger Ready")
	}

	/**
	 * The license screen follows the system light/dark setting unless told otherwise; UniPad is
	 * always dark. Set here rather than when the screen is opened, because a process restored
	 * onto the license screen never passes through the screen that opened it.
	 */
	private fun setupOssLicensesTheme() {
		OssLicensesMenuActivity.setTheme(UniPadColorScheme, UniPadColorScheme, UniPadTypography)
	}

	private fun setupBundledThemes() {
		// Neither preference loading nor asset enumeration may hold up Application.onCreate.
		ioScope.launch {
			val bundledNames = getBundledAssetThemeNames()
			if (migrateBundledThemePreference(bundledNames)) {
				cleanupLegacyExtractedThemes(bundledNames)
			}
		}
	}

	private fun migrateBundledThemePreference(bundledNames: Set<String>): Boolean {
		return try {
			val pref = getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
			// Read after asset enumeration so a choice made during that slow work stays current.
			val selectedTheme = pref.getString(KEY_SELECTED_THEME, null) ?: return true
			val migratedTheme = resolveBundledThemeId(selectedTheme) { it in bundledNames }
			if (migratedTheme == selectedTheme) return true

			// apply() can still be writing when deletion starts. Keep the files on a failed write.
			val saved = pref.edit().putString(KEY_SELECTED_THEME, migratedTheme).commit()
			if (saved) Log.log("Migrated theme preference: $selectedTheme → $migratedTheme")
			else Log.err("Could not persist bundled theme selection; keeping legacy files")
			saved
		} catch (e: Exception) {
			Log.err("Theme preference migration failed", e)
			false
		}
	}

	private fun cleanupLegacyExtractedThemes(bundledNames: Set<String>) {
		try {
			val themesDir = getExternalFilesDir(null)?.let { File(it, "themes") } ?: return
			if (!themesDir.exists()) return

			for (name in bundledNames) {
				val legacyDir = File(themesDir, name)
				if (legacyDir.exists() && legacyDir.isDirectory) {
					FileManager.deleteDirectory(legacyDir)
					Log.log("Cleaned up legacy extracted theme: $name")
				}
			}
		} catch (e: Exception) {
			Log.err("Legacy theme cleanup failed", e)
		}
	}

	private fun getBundledAssetThemeNames(): Set<String> {
		return try {
			val dirs = assets.list("themes") ?: return emptySet()
			dirs.filter { dirName ->
				val files = assets.list("themes/$dirName") ?: return@filter false
				"theme.json" in files
			}.toSet()
		} catch (_: Exception) {
			emptySet()
		}
	}
}
