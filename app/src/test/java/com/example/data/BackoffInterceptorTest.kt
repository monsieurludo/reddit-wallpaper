package com.example.data

import com.example.data.api.RedditService
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Verifies the shared client's retry/backoff behavior on Reddit's throttling codes.
 * Uses `Retry-After: 0` so retries are effectively instant and the test stays fast.
 *
 * Runs under Robolectric because the backoff interceptor logs via android.util.Log,
 * which is unmocked (and throws) under plain JUnit.
 */
@RunWith(RobolectricTestRunner::class)
class BackoffInterceptorTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun get(): okhttp3.Response {
        val client = RedditService.buildOkHttpClient()
        val request = Request.Builder().url(server.url("/r/wallpaper/new.rss")).build()
        return client.newCall(request).execute()
    }

    @Test
    fun failsFastOn429WithoutRetrying() {
        // Rate-limit responses must NOT be retried — retrying within the window only
        // makes throttling worse. Exactly ONE request should reach the server.
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0"))

        get().use { response ->
            assertEquals(429, response.code)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun retriesOnceOn503() {
        // 503 is a genuine transient server error, so a single retry is worthwhile.
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<feed/>"))

        get().use { response ->
            assertEquals(200, response.code)
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun sendsSharedUserAgent() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        get().use { /* consume */ }

        val recorded = server.takeRequest()
        assertEquals(RedditService.USER_AGENT, recorded.getHeader("User-Agent"))
    }
}
