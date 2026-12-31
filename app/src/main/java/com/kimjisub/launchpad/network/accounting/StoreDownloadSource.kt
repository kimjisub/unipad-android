package com.kimjisub.launchpad.network.accounting

import com.kimjisub.launchpad.tool.UniPackDownloader.HttpStatusException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** The legacy GET counts a started transfer. Resolve its uncounted HEAD instead. */
internal class StoreDownloadSource(
    private val legacyHost: String = "us-central1-unipad-e41ab.cloudfunctions.net",
    /** Scheme, host and port of the store's own pack files. */
    private val packOrigin: String = "https://unipack.unipad.io/",
) {

    companion object {
        private val sharedClient by lazy {
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
        }
    }

    /** Throws [HttpStatusException] when the server answers without a usable location. */
    suspend fun resolve(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        if (parsed.host != legacyHost ||
            parsed.pathSegments.firstOrNull() != "downloadUniPackLegacy") return url
        return sharedClient.newCall(Request.Builder().url(parsed).head().build()).awaitResponse().use { response ->
            val destination = response.header("Location")?.let(parsed::resolve)
            if (response.code !in 300..399 || destination == null || destination.scheme != "https" ||
                (destination.host == legacyHost && destination.pathSegments.firstOrNull() in
                    setOf("downloadUniPackLegacy", "increaseDownloadCount")))
                throw HttpStatusException(response.code, "Pack download location unavailable (HTTP ${response.code})")
            destination.toString()
        }
    }

    /**
     * Where the smaller MP3 edition of the store pack at [resolved] lives, or null for a pack file
     * that is not one of the store's own. The edition sits beside the originals under the same name;
     * a pack without one answers 404 there and is received from [resolved] as before. The original
     * files and their addresses never change, so an app that does not know editions is unaffected.
     */
    fun smallerEdition(resolved: String): String? {
        val parsed = resolved.toHttpUrlOrNull() ?: return null
        val origin = packOrigin.toHttpUrlOrNull() ?: return null
        val segments = parsed.pathSegments
        if (parsed.scheme != origin.scheme || parsed.host != origin.host || parsed.port != origin.port || segments.size != 2 ||
            segments[0] != "store" || !segments[1].endsWith(".zip") || segments[1].length <= ".zip".length) return null
        return parsed.newBuilder().encodedPath("/").addPathSegments(EDITION_PATH).addPathSegment(segments[1])
            .query(null).fragment(null).build().toString()
    }
}

private const val EDITION_PATH = "variants/mp3-192k"
