package com.kimjisub.launchpad.viewmodel

import android.app.Application
import androidx.lifecycle.ViewModelStore
import com.kimjisub.launchpad.adapter.UniPackItem
import com.kimjisub.launchpad.manager.WorkspaceManager
import com.kimjisub.launchpad.network.StoreCatalog
import com.kimjisub.launchpad.network.fb.StoreVO
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** Retry and library changes refresh saved packs without losing the pending catalogue or downloads. */
@OptIn(ExperimentalCoroutinesApi::class)
class StoreViewModelRetryTest {
    private val scheduler = TestCoroutineScheduler()
    private val owner = ViewModelStore()
    private val catalog = Feed()
    private val workspace = mockk<WorkspaceManager>(relaxed = true)
    private lateinit var vm: StoreViewModel

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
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

    @Test fun retryReadsAnImportedPackBeforeTheCatalogArrives() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), emptyList())
        catalog.listener.onFailed()
        vm.retry()
        val refresh = nextRead(reads)
        finishRead(refresh, listOf(importedPack()))
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        assertTrue("retry did not refresh the imported pack", vm.storeItems.single().downloaded)
    }

    @Test fun retryMarksAnEntryThatArrivesBeforeTheLibraryRefresh() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), emptyList())
        catalog.listener.onFailed()
        vm.retry()
        val refresh = nextRead(reads)
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        assertFalse(vm.storeItems.single().downloaded)
        finishRead(refresh, listOf(importedPack()))
        assertTrue("late library result did not mark the entry", vm.storeItems.single().downloaded)
    }

    @Test fun anOlderLibraryReadCannotUndoTheRetryRefresh() {
        val reads = controlledReads()
        vm.open()
        val oldRead = nextRead(reads)
        catalog.listener.onFailed()
        vm.retry()
        finishRead(nextRead(reads), listOf(importedPack()))
        // The old scan finishes last, before even the catalogue arrives.
        finishRead(oldRead, emptyList())
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        assertTrue("the old scan replaced the retry result", vm.storeItems.single().downloaded)
    }

    @Test fun retryPreservesDownloadProgressAndSelection() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), emptyList())
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        val item = vm.storeItems.single()
        vm.toggle(item)
        item.downloading = true
        item.playText = "42%"
        item.downloadFraction = 0.42f
        vm.retry()
        finishRead(nextRead(reads), listOf(importedPack()))
        assertTrue(item.downloading)
        assertFalse(item.downloaded)
        assertTrue(item.isToggle)
        assertEquals("42%", item.playText)
        assertEquals(0.42f, item.downloadFraction)
        assertEquals(1, vm.storeItems.size)
        assertEquals(2, catalog.attached)
        assertEquals(0, catalog.detached)
    }

    @Test fun libraryChangeBeforeOpeningDoesNotReadOrSubscribe() {
        vm.onLibraryChanged()
        scheduler.runCurrent()
        coVerify(exactly = 0) { workspace.getUnipacks() }
        assertEquals(0, catalog.attached)
        vm.open()
        assertEquals(1, catalog.attached)
    }

    @Test fun importMarksAnEntryAlreadyOnScreenWithoutRetry() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), emptyList())
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        val item = vm.storeItems.single()
        vm.toggle(item)
        vm.onLibraryChanged()
        finishRead(nextRead(reads), listOf(importedPack()))
        assertTrue(item.downloaded)
        assertTrue(item.isToggle)
        assertEquals(1, catalog.attached)
    }

    @Test fun importBeforeALateCatalogMarksTheArrivingEntry() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), emptyList())
        scheduler.advanceTimeBy(15001)
        assertEquals(StoreViewModel.CatalogState.FAILED, vm.catalogState)
        vm.onLibraryChanged()
        finishRead(nextRead(reads), listOf(importedPack()))
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        assertTrue(vm.storeItems.single().downloaded)
        assertEquals(StoreViewModel.CatalogState.LOADED, vm.catalogState)
        assertEquals(1, catalog.attached)
    }

    @Test fun catalogArrivingDuringImportRefreshIsMarkedWhenReadFinishes() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), emptyList())
        catalog.listener.onFailed()
        vm.onLibraryChanged()
        val refresh = nextRead(reads)
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        assertFalse(vm.storeItems.single().downloaded)
        finishRead(refresh, listOf(importedPack()))
        assertTrue(vm.storeItems.single().downloaded)
        assertEquals(1, catalog.attached)
    }

    @Test fun anOlderScanCannotUndoAnImportRefresh() {
        val reads = controlledReads()
        vm.open()
        val oldRead = nextRead(reads)
        vm.onLibraryChanged()
        finishRead(nextRead(reads), listOf(importedPack()))
        finishRead(oldRead, emptyList())
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        assertTrue(vm.storeItems.single().downloaded)
    }

    @Test fun importRefreshPreservesAnotherDownloadAndItsSelection() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), emptyList())
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        catalog.listener.onAdded(StoreVO(code = "downloading"), "downloading")
        val item = vm.storeItems.first()
        vm.toggle(item)
        item.downloading = true
        item.playText = "42%"
        item.downloadFraction = 0.42f
        vm.onLibraryChanged()
        finishRead(nextRead(reads), listOf(importedPack()))
        assertTrue(vm.storeItems.last().downloaded)
        assertTrue(item.downloading)
        assertFalse(item.downloaded)
        assertTrue(item.isToggle)
        assertEquals("42%", item.playText)
        assertEquals(0.42f, item.downloadFraction)
        assertEquals(1, catalog.attached)
    }

    @Test fun deletionFinishingAfterTheStoreOpensClearsDownloaded() {
        val reads = controlledReads()
        vm.open()
        finishRead(nextRead(reads), listOf(importedPack()))
        catalog.listener.onAdded(StoreVO(code = "imported"), "imported")
        val item = vm.storeItems.single()
        item.playText = "Downloaded"
        assertTrue(item.downloaded)
        vm.onLibraryChanged()
        finishRead(nextRead(reads), emptyList())
        assertFalse(item.downloaded)
        assertEquals("", item.playText)
        assertEquals(1, catalog.attached)
    }

    @Test fun playNowReadsTheCatalogueAndWaitsForItsPack() {
        vm.startPlayNow(online = true)
        assertEquals(1, catalog.attached)
        catalog.listener.onAdded(StoreVO(code = "another"), "another")
        assertEquals(PlayNow.State.Receiving(null), vm.playNow.state)
        assertFalse("another pack was fetched", vm.downloading)
        scheduler.advanceTimeBy(15001)
        assertEquals("a store without the pack must not wait forever", PlayNow.State.Failed, vm.playNow.state)
    }

    @Test fun playNowOfflineAsksForNothing() {
        vm.startPlayNow(online = false)
        assertEquals(PlayNow.State.Failed, vm.playNow.state)
        assertEquals(0, catalog.attached)
    }

    @Test fun playNowSaysSoWhenTheCatalogueCannotBeReadAndTriesItAgain() {
        vm.startPlayNow(online = true)
        catalog.listener.onFailed()
        assertEquals(PlayNow.State.Failed, vm.playNow.state)
        vm.startPlayNow(online = true)
        assertEquals(2, catalog.attached)
        assertTrue(vm.playNow.receiving)
    }

    @Test fun playNowFollowsADownloadAlreadyOnItsWay() {
        vm.open()
        catalog.listener.onAdded(StoreVO(code = FirstPlayPack.code), "starter")
        val item = vm.storeItems.single()
        item.downloading = true
        item.downloadFraction = 0.42f
        vm.startPlayNow(online = true)
        assertEquals(PlayNow.State.Receiving(0.42f), vm.playNow.state)
        assertEquals(1, catalog.attached)
    }

    @Test fun theOfferedRowShowsTheSamePacksDownloadStartedInTheStore() {
        vm.open()
        catalog.listener.onAdded(StoreVO(code = "another"), "another")
        catalog.listener.onAdded(StoreVO(code = FirstPlayPack.code), "starter")
        vm.storeItems.single { it.key == "another" }.downloading = true
        assertEquals(PlayNow.State.Idle, vm.starterState)
        val item = vm.storeItems.single { it.key == "starter" }
        item.downloading = true
        item.downloadFraction = 0.42f
        assertEquals(PlayNow.State.Receiving(0.42f), vm.starterState)
        assertEquals("nobody asked to play it", PlayNow.State.Idle, vm.playNow.state)
        item.downloading = false
        assertEquals(PlayNow.State.Idle, vm.starterState)
    }

    @Test fun cancellingBeforeThePackArrivesFetchesNothing() {
        vm.startPlayNow(online = true)
        vm.cancelPlayNow()
        catalog.listener.onAdded(StoreVO(code = FirstPlayPack.code), "starter")
        assertEquals(PlayNow.State.Idle, vm.playNow.state)
        assertFalse(vm.downloading)
        scheduler.advanceTimeBy(15001)
        assertEquals(PlayNow.State.Idle, vm.playNow.state)
    }

    private data class Read(val result: CompletableDeferred<List<UniPackItem>>, val job: Job)

    private fun controlledReads(): Channel<Read> = Channel<Read>(Channel.UNLIMITED).also { reads ->
        coEvery { workspace.getUnipacks() } coAnswers {
            val result = CompletableDeferred<List<UniPackItem>>()
            reads.send(Read(result, currentCoroutineContext()[Job]!!))
            result.await()
        }
    }

    private fun nextRead(reads: Channel<Read>): Read = runBlocking {
        withTimeout(5000) { reads.receive() }
    }

    private fun finishRead(read: Read, packs: List<UniPackItem>) {
        read.result.complete(packs)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!read.job.isCompleted && System.nanoTime() < deadline) {
            scheduler.runCurrent()
            Thread.sleep(1)
        }
        assertTrue("library read did not finish", read.job.isCompleted)
    }

    private fun importedPack() = UniPackItem(mockk { io.mockk.every { id } returns "imported" }, mockk())

    private class Feed : StoreCatalog {
        var attached = 0
        var detached = 0
        lateinit var listener: StoreCatalog.Listener
        override fun attach(listener: StoreCatalog.Listener) { attached++; this.listener = listener }
        override fun detach() { detached++ }
    }
}
