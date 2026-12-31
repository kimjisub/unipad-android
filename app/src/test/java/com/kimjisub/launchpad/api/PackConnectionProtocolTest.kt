package com.kimjisub.launchpad.api

import okhttp3.ResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Call
import retrofit2.http.GET
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A pack download in the background may only wake up when it chooses to, which an HTTP/2 connection does not allow. */
class PackConnectionProtocolTest {
	private interface PackService {
		@GET("pack")
		fun pack(): Call<ResponseBody>
	}

	@Test fun http2IsNotOffered() {
		ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
			val hello = CompletableFuture<String>()
			thread {
				server.accept().use { socket ->
					val bytes = ByteArray(16 * 1024)
					hello.complete(String(bytes, 0, socket.getInputStream().read(bytes), Charsets.ISO_8859_1))
				}
			}
			val service = BaseApiService.createRetrofitService("https://127.0.0.1:${server.localPort}/", PackService::class.java)
			assertThrows(IOException::class.java) { service.pack().execute() }

			// The protocols a client offers are in its first message, each after its length.
			val offered = hello.get(10, TimeUnit.SECONDS)
			assertTrue("no offer was read", "\u0008http/1.1" in offered)
			assertFalse("HTTP/2 was offered", "\u0002h2" in offered)
		}
	}
}
