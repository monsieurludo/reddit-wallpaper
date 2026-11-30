package com.example.data

import com.example.data.api.QuotaState
import com.example.data.api.UnsplashService
import com.example.data.repository.UnsplashRateLimiter
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException

class UnsplashServiceTest {
    private lateinit var server: MockWebServer
    private lateinit var service: UnsplashService
    private var now = 1_000_000_000_000L

    @Before fun setUp() {
        UnsplashRateLimiter.reset()
        UnsplashRateLimiter.clock = { now }
        server = MockWebServer().also { it.start() }
        service = UnsplashService.create(baseUrl = server.url("/").toString(), accessKey = "KEY")
    }

    @After fun tearDown() {
        server.shutdown()
        UnsplashRateLimiter.reset()
        UnsplashRateLimiter.clock = System::currentTimeMillis
    }

    private fun topicsJson() = """[{"id":"1","slug":"nature","title":"Nature"}]"""

    @Test fun `requests carry client id auth and version headers`() = runBlocking {
        server.enqueue(MockResponse().setBody(topicsJson()))
        service.topics()
        val req = server.takeRequest()
        assertEquals("Client-ID KEY", req.getHeader("Authorization"))
        assertEquals("v1", req.getHeader("Accept-Version"))
        assertEquals("/topics?per_page=20&order_by=featured", req.path)
    }

    @Test fun `topic slug with spaces and slashes is path encoded`() = runBlocking {
        server.enqueue(MockResponse().setBody("[]"))
        service.topicPhotos(slug = "a b/ü", page = 1, order_by = "latest")
        val path = server.takeRequest().requestUrl!!.encodedPath
        assertEquals("/topics/a%20b%2F%C3%BC/photos", path)
    }

    @Test fun `403 records a cooldown until the next hour boundary`() {
        server.enqueue(MockResponse().setResponseCode(403))
        val e = runCatching { runBlocking { service.topics() } }.exceptionOrNull()
        assertEquals(403, (e as HttpException).code())
        val hourMs = 3_600_000L
        val expected = ((((now / hourMs) + 1) * hourMs) - now + 999) / 1000
        assertEquals(expected.toInt(), UnsplashRateLimiter.secondsRemaining())
        assertEquals(0, UnsplashRateLimiter.quota.value.remaining)
    }

    @Test fun `429 records a cooldown`() {
        server.enqueue(MockResponse().setResponseCode(429))
        runCatching { runBlocking { service.topics() } }
        assertTrue(UnsplashRateLimiter.secondsRemaining() > 0)
    }

    @Test fun `remaining header updates quota without a cooldown`() = runBlocking {
        server.enqueue(MockResponse().setBody(topicsJson()).setHeader("X-Ratelimit-Remaining", "12"))
        service.topics()
        assertEquals(12, UnsplashRateLimiter.quota.value.remaining)
        assertEquals(0, UnsplashRateLimiter.secondsRemaining())
    }

    @Test fun `cached responses carry a stale count and are ignored`() = runBlocking {
        server.enqueue(MockResponse().setBody(topicsJson()).setHeader("X-Ratelimit-Remaining", "30").setHeader("X-Cache", "Miss from cloudfront, MISS"))
        service.topics()
        assertEquals(30, UnsplashRateLimiter.quota.value.remaining)

        // A CDN hit replays an old response: its remaining count is from when it was stored.
        server.enqueue(MockResponse().setBody(topicsJson()).setHeader("X-Ratelimit-Remaining", "49").setHeader("X-Cache", "Miss from cloudfront, HIT"))
        service.topics()
        assertEquals(30, UnsplashRateLimiter.quota.value.remaining)

        server.enqueue(MockResponse().setBody(topicsJson()).setHeader("X-Ratelimit-Remaining", "29").setHeader("X-Cache", "Miss from cloudfront, MISS"))
        service.topics()
        assertEquals(29, UnsplashRateLimiter.quota.value.remaining)
    }

    @Test fun `random photo endpoint is requested for the quota probe`() = runBlocking {
        server.enqueue(MockResponse().setBody("[]"))
        service.randomPhotos()
        assertEquals("/photos/random?count=1", server.takeRequest().path)
    }

    @Test fun `remaining zero header sets a cooldown`() = runBlocking {
        server.enqueue(MockResponse().setBody(topicsJson()).setHeader("X-Ratelimit-Remaining", "0"))
        service.topics()
        assertTrue(UnsplashRateLimiter.secondsRemaining() > 0)
    }

    @Test fun `quota returns to unknown after the reset time passes`() {
        UnsplashRateLimiter.noteRemaining(7)
        val reset = UnsplashRateLimiter.quota.value.resetAtMs!!
        assertEquals(QuotaState(remaining = 7, limit = 50, resetAtMs = reset), UnsplashRateLimiter.quota.value)
        now = reset + 1
        UnsplashRateLimiter.expireIfNeeded()
        assertNull(UnsplashRateLimiter.quota.value.remaining)
        assertEquals(0, UnsplashRateLimiter.secondsRemaining())
    }

    @Test fun `image client sends no api key and never trips the api quota`() {
        server.enqueue(MockResponse().setResponseCode(403))
        val client = UnsplashService.buildImageClient()
        val req = okhttp3.Request.Builder().url(server.url("/photo.jpg")).build()
        client.newCall(req).execute().use { assertEquals(403, it.code) }
        assertNull(server.takeRequest().getHeader("Authorization"))
        assertEquals(0, UnsplashRateLimiter.secondsRemaining())
        assertNull(UnsplashRateLimiter.quota.value.remaining)
    }

    @Test fun `blank key is not configured`() {
        assertFalse(UnsplashService.isConfigured(""))
        assertFalse(UnsplashService.isConfigured("   "))
        assertTrue(UnsplashService.isConfigured("abc"))
    }
}
