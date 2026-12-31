package com.kimjisub.launchpad.di

import com.kimjisub.launchpad.analytics.FirebaseUsageEventSink
import com.kimjisub.launchpad.analytics.UsageAnalytics
import com.kimjisub.launchpad.analytics.UsageEventRouting
import com.kimjisub.launchpad.analytics.UsageEventSink
import com.kimjisub.launchpad.db.AppDatabase
import com.kimjisub.launchpad.db.repository.UnipackRepository
import com.kimjisub.launchpad.diagnostics.PlayCrashKeys
import com.kimjisub.launchpad.diagnostics.StoreDownloadRecorder
import com.kimjisub.launchpad.folders.PackFolderStore
import com.kimjisub.launchpad.folders.StoragePackIdentity
import com.kimjisub.launchpad.manager.FirstPlayGuide
import com.kimjisub.launchpad.manager.PreferenceFirstPlayGuideStore
import com.kimjisub.launchpad.manager.PreferenceManager
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.network.FirebaseStoreCatalog
import com.kimjisub.launchpad.network.accounting.StoreDownloadAccounting
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.tool.CrashContext
import com.kimjisub.launchpad.tool.FirebaseCrashContext
import org.koin.dsl.module
import java.io.File

val appModule = module {
	factory<StoreCatalog> { FirebaseStoreCatalog() }
	single { StoreDownloadAccounting(get<android.content.Context>()) }
	single { StoreDownloadRecorder(get()) }

	single {
		val db = AppDatabase.getInstance(get())
		UnipackRepository(db.unipackDAO())
	}

	single {
		PreferenceManager(get())
	}

	single {
		WorkspaceManager(get())
	}

	single {
		val context = get<android.content.Context>()
		PackFolderStore({ File(context.filesDir, "pack-folders/organization.json") }, StoragePackIdentity)
	}

	single<FirstPlayGuide.Store> {
		PreferenceFirstPlayGuideStore(get())
	}

	single {
		FirstPlayGuide(get())
	}

	single<UsageEventSink> {
		UsageEventRouting.sinkForThisBuild { FirebaseUsageEventSink(get()) }
	}

	single {
		UsageAnalytics(get())
	}

	single<CrashContext> {
		FirebaseCrashContext
	}

	single {
		PlayCrashKeys(get())
	}
}
