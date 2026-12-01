package com.kimjisub.launchpad.activity

import com.kimjisub.launchpad.network.fb.StoreVO
import com.kimjisub.launchpad.ui.compose.StorePackStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Store pack card's state follows the download as the screen records it. */
class StoreItemStateTest {

	private fun item() = StoreItemState(StoreVO(code = "pack", title = "Pack"))

	private val mb = 1024L * 1024L

	@Test fun aPackNotInTheLibraryOffersTheDownload() {
		assertEquals(StorePackStatus.NotDownloaded, item().status)
	}

	@Test fun aDownloadOfKnownSizeShowsItsPercentShareAndMegabytes() {
		val item = item().apply {
			downloading = true
			percent = 42
			receivedBytes = 3 * mb
			totalBytes = 7 * mb
		}
		assertEquals(StorePackStatus.Downloading(42, 3f / 7f, "3.00", "7.00"), item.status)
	}

	@Test fun aDownloadOfUnknownSizeShowsOnlyTheAmountReceived() {
		val item = item().apply {
			downloading = true
			percent = 0
			receivedBytes = 2 * mb
		}
		assertEquals(StorePackStatus.Downloading(null, null, "2.00", null), item.status)
	}

	@Test fun unpackingReplacesTheDownloadFigures() {
		val item = item().apply {
			downloading = true
			unpacking = true
			totalBytes = 7 * mb
		}
		assertEquals(StorePackStatus.Unpacking, item.status)
	}

	@Test fun aDownloadedPackCanBePlayedOnceItsFolderIsKnown() {
		val item = item().apply { downloaded = true }
		assertEquals(StorePackStatus.Downloaded(canPlay = false), item.status)
		item.packPath = "/library/pack"
		assertEquals(StorePackStatus.Downloaded(canPlay = true), item.status)
	}

	@Test fun aFailedDownloadOffersTryingAgainUntilTheNextOneStarts() {
		val item = item().apply { failed = true }
		assertEquals(StorePackStatus.Failed, item.status)
		item.downloading = true
		assertEquals(StorePackStatus.Downloading(null, null, "0.00", null), item.status)
	}
}
