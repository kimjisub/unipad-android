package com.kimjisub.launchpad.api.file

import com.kimjisub.launchpad.api.BaseApiService
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import org.koin.core.component.KoinComponent
import retrofit2.Call
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.Streaming
import retrofit2.http.Tag
import retrofit2.http.Url

object FileApi : KoinComponent {
	private const val API_BASE_URL = "https://api.unipad.io"

	private val productionService: FileService by lazy {
		BaseApiService.createRetrofitService(API_BASE_URL, FileService::class.java)
	}

	// Scoped instrumentation services leave the normal shared client unchanged.
	val service: FileService
		get() = getKoin().getOrNull<FileService>() ?: productionService

	/** The address of one file, kept up to date by [RedirectInterceptor]. */
	class Source(var url: String)

	/**
	 * Remembers in the request's [Source] where a server sent it, even when that place then does not
	 * answer, so that the next attempt goes there directly: an address may count every request.
	 */
	object RedirectInterceptor : Interceptor {
		override fun intercept(chain: Interceptor.Chain): Response {
			val response = chain.proceed(chain.request())
			val source = response.request.tag(Source::class.java)
			if (source != null && response.isRedirect) {
				response.header("Location")?.let(response.request.url::resolve)?.let { source.url = it.toString() }
			}
			return response
		}
	}

	interface FileService {
		/**
		 * [range] and [ifRange] continue an interrupted download. Never a compressed body: byte
		 * positions are those of the stored file.
		 */
		@GET
		@Streaming
		@Headers("Accept-Encoding: identity")
		fun download(
			@Url url: String,
			@Header("Range") range: String? = null,
			@Header("If-Range") ifRange: String? = null,
			@Tag source: Source = Source(url),
		): Call<ResponseBody>
	}
}
