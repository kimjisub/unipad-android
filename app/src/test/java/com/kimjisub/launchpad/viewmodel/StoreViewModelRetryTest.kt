package com.kimjisub.launchpad.viewmodel

import android.app.Application
import androidx.lifecycle.ViewModelStore
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Retry starts the loading state again without losing a slow, pending catalogue. */
@OptIn(ExperimentalCoroutinesApi::class)
class StoreViewModelRetryTest {
    private val scheduler = TestCoroutineScheduler()
    private val owner = ViewModelStore()
    private val catalog = Feed()
    private lateinit var vm: StoreViewModel

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        val workspace = mockk<WorkspaceManager>(relaxed = true)
        coEvery { workspace.getUnipacks() } returns emptyList()
        vm = StoreViewModel(mockk<Application>(relaxed = true), catalog, mockk(relaxed = true),
            workspace, mockk(relaxed = true), mockk(relaxed = true))
        owner.put("store", vm)
    }

    @After fun close() {
        owner.clear()
        scheduler.runCurrent()
        Dispatchers.resetMain()
    }

    @Test fun retryKeepsTheSubscriptionAndShowsLoading() {
        vm.open()
        scheduler.runCurrent()
        scheduler.advanceTimeBy(15001)
        assertEquals(StoreViewModel.CatalogState.FAILED, vm.catalogState)
        vm.retry()
        assertEquals(StoreViewModel.CatalogState.LOADING, vm.catalogState)
        assertEquals(2, catalog.attached)
        assertEquals("retry dropped the pending feed", 0, catalog.detached)
        catalog.listener.onAdded(StoreVO(code = "slow", title = "Slow arrival"), "slow")
        assertEquals(StoreViewModel.CatalogState.LOADED, vm.catalogState)
        assertEquals(listOf("slow"), vm.storeItems.map { it.key })
    }

    @Test fun retryingAnOfflineFeedReturnsToLoadingEveryTime() {
        vm.open()
        catalog.listener.onFailed()
        assertEquals(StoreViewModel.CatalogState.FAILED, vm.catalogState)
        vm.retry()
        assertEquals(StoreViewModel.CatalogState.LOADING, vm.catalogState)
        catalog.listener.onFailed()
        vm.retry()
        assertEquals(StoreViewModel.CatalogState.LOADING, vm.catalogState)
        assertEquals(3, catalog.attached)
        assertEquals(0, catalog.detached)
    }

    private class Feed : StoreCatalog {
        var attached = 0
        var detached = 0
        lateinit var listener: StoreCatalog.Listener
        override fun attach(listener: StoreCatalog.Listener) { attached++; this.listener = listener }
        override fun detach() { detached++ }
    }
}
