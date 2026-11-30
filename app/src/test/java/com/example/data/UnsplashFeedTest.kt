package com.example.data

import com.example.data.api.UnsplashPhotoDto
import com.example.data.api.UnsplashSearchDto
import com.example.data.api.UnsplashService
import com.example.data.api.UnsplashTopicDto
import com.example.data.api.toPhoto
import com.example.data.api.UnsplashLinksDto
import com.example.data.repository.CategoryRef
import com.example.data.repository.MediaType
import com.example.data.repository.UnsplashFeed
import com.example.data.repository.UnsplashKeyMissingException
import com.example.data.repository.UnsplashRateLimitedException
import com.example.data.repository.UnsplashRateLimiter
import com.example.data.repository.toRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.Response

private class FakeService : UnsplashService {
    val calls = mutableListOf<String>()
    var photoPages: MutableList<List<UnsplashPhotoDto>> = mutableListOf()
    var searchTotalPages = 1
    var error: Throwable? = null
    var downloads = mutableListOf<String>()
    var downloadFails = false

    private fun next(): List<UnsplashPhotoDto> {
        error?.let { throw it }
        return if (photoPages.isEmpty()) emptyList() else photoPages.removeAt(0)
    }

    override suspend fun topics(per_page: Int, order_by: String): List<UnsplashTopicDto> {
        calls += "topics($per_page)"
        error?.let { throw it }
        return listOf(UnsplashTopicDto("1", "nature", "Nature"))
    }
    override suspend fun topicPhotos(slug: String, page: Int, per_page: Int, order_by: String, orientation: String?): List<UnsplashPhotoDto> {
        calls += "topicPhotos($slug,p$page,$order_by,$orientation)"; return next()
    }
    override suspend fun searchPhotos(query: String, page: Int, per_page: Int, order_by: String, orientation: String?): UnsplashSearchDto {
        calls += "searchPhotos($query,p$page,$order_by,$orientation)"
        return UnsplashSearchDto(total = 1, total_pages = searchTotalPages, results = next())
    }
    override suspend fun illustrations(page: Int, per_page: Int, order_by: String, orientation: String?): List<UnsplashPhotoDto> {
        calls += "illustrations(p$page,$order_by,$orientation)"; return next()
    }
    override suspend fun searchIllustrations(query: String, page: Int, per_page: Int, order_by: String, orientation: String?): UnsplashSearchDto {
        calls += "searchIllustrations($query,p$page,$order_by,$orientation)"
        return UnsplashSearchDto(total = 1, total_pages = searchTotalPages, results = next())
    }
    override suspend fun randomPhotos(count: Int): List<UnsplashPhotoDto> {
        calls += "random($count)"
        error?.let { throw it }
        return emptyList()
    }
    override suspend fun trackDownload(url: String): ResponseBody {
        downloads += url
        if (downloadFails) throw RuntimeException("boom")
        return "".toResponseBody("text/plain".toMediaType())
    }
}

@RunWith(RobolectricTestRunner::class)
class UnsplashFeedTest {
    private lateinit var service: FakeService
    private var now = 1_000_000_000_000L
    private fun feed(key: String = "KEY") =
        UnsplashFeed(service, key, clock = { now }, scope = CoroutineScope(Dispatchers.Unconfined))

    private fun good(id: String, created: String? = null, w: Int = 1080, h: Int = 2424) =
        UnsplashPhotoDto(id = id, width = w, height = h, created_at = created, links = UnsplashLinksDto("dl-$id"))

    private val topic = CategoryRef("topic", "nature", MediaType.PHOTOS)

    @Before fun setUp() {
        service = FakeService()
        UnsplashRateLimiter.reset()
        UnsplashRateLimiter.clock = { now }
    }

    @After fun tearDown() {
        UnsplashRateLimiter.reset()
        UnsplashRateLimiter.clock = System::currentTimeMillis
    }

    private fun httpError(code: Int) =
        HttpException(Response.error<Any>(code, "".toResponseBody("text/plain".toMediaType())))

    @Test fun `topic photos route to topicPhotos with portrait orientation only when landscape disallowed`() = runBlocking {
        service.photoPages = mutableListOf(listOf(good("a")), listOf(good("b")))
        feed().loadPage(topic, 1, "latest", allowLandscape = true)
        feed().loadPage(topic, 2, "latest", allowLandscape = false)
        assertEquals(listOf("topicPhotos(nature,p1,latest,null)", "topicPhotos(nature,p2,latest,portrait)"), service.calls)
    }

    @Test fun `illustrations route by topic`() = runBlocking {
        service.photoPages = MutableList(3) { listOf(good("a")) }
        val f = feed()
        f.loadPage(CategoryRef("topic", "wallpapers", MediaType.ILLUSTRATIONS), 1)
        f.loadPage(CategoryRef("topic", "3d-renders", MediaType.ILLUSTRATIONS), 1)
        f.loadPage(CategoryRef("search", "red fox", MediaType.ILLUSTRATIONS), 1)
        assertEquals(
            listOf("illustrations(p1,latest,null)", "searchIllustrations(3d renders,p1,latest,null)", "searchIllustrations(red fox,p1,latest,null)"),
            service.calls
        )
    }

    @Test fun `search photos route to searchPhotos and popular maps to relevant`() = runBlocking {
        service.photoPages = mutableListOf(listOf(good("a")))
        feed().loadPage(CategoryRef("search", "red fox", MediaType.PHOTOS), 1, order = "popular")
        assertEquals(listOf("searchPhotos(red fox,p1,relevant,null)"), service.calls)
    }

    @Test fun `quality filter drops small photos and second page is tried once when page one is empty`() = runBlocking {
        service.photoPages = mutableListOf(
            List(30) { good("s$it", w = 500, h = 500) },
            listOf(good("ok"))
        )
        val page = feed().loadPage(topic, 1)
        assertEquals(listOf("ok"), page.photos.map { it.id })
        assertEquals(2, page.page)
        assertEquals(2, service.calls.size)
    }

    @Test fun `never fetches a third page when everything keeps being filtered out`() = runBlocking {
        service.photoPages = MutableList(5) { List(30) { i -> good("s$i", w = 10, h = 10) } }
        val page = feed().loadPage(topic, 1)
        assertTrue(page.photos.isEmpty())
        assertEquals(2, service.calls.size)
    }

    @Test fun `hasMore is size based for lists and total_pages based for search`() = runBlocking {
        service.photoPages = mutableListOf(List(30) { good("p$it") }, List(5) { good("q$it") })
        val f = feed()
        assertTrue(f.loadPage(topic, 1).hasMore)
        assertEquals(false, f.loadPage(topic, 2).hasMore)

        service.searchTotalPages = 3
        service.photoPages = mutableListOf(listOf(good("s1")), listOf(good("s2")))
        val search = CategoryRef("search", "fox", MediaType.PHOTOS)
        assertTrue(f.loadPage(search, 2).hasMore)
        assertEquals(false, f.loadPage(search, 3).hasMore)
    }

    @Test fun `latest order sorts newest first with unknown timestamps last`() = runBlocking {
        service.photoPages = mutableListOf(
            listOf(good("old", "2026-01-01T00:00:00Z"), good("none"), good("new", "2026-06-01T00:00:00Z"))
        )
        assertEquals(listOf("new", "old", "none"), feed().loadPage(topic, 1).photos.map { it.id })
    }

    @Test fun `results are cached for twenty minutes per argument set`() = runBlocking {
        service.photoPages = MutableList(6) { listOf(good("a$it")) }
        val f = feed()
        f.loadPage(topic, 1)
        f.loadPage(topic, 1)
        assertEquals(1, service.calls.size)

        f.loadPage(topic, 1, allowLandscape = false)
        f.loadPage(topic, 2)
        f.loadPage(topic.copy(media = MediaType.ILLUSTRATIONS), 1)
        assertEquals(4, service.calls.size)

        now += 20 * 60 * 1000L - 1
        f.loadPage(topic, 1)
        assertEquals(4, service.calls.size)
        now += 2
        f.loadPage(topic, 1)
        assertEquals(5, service.calls.size)
    }

    @Test fun `clearCache forces a refetch`() = runBlocking {
        service.photoPages = MutableList(2) { listOf(good("a$it")) }
        val f = feed()
        f.loadPage(topic, 1); f.clearCache(); f.loadPage(topic, 1)
        assertEquals(2, service.calls.size)
    }

    @Test fun `blank key fails before any network call`() {
        try {
            runBlocking { feed("  ").loadPage(topic, 1) }
            fail("expected UnsplashKeyMissingException")
        } catch (e: UnsplashKeyMissingException) {
            assertTrue(service.calls.isEmpty())
        }
    }

    @Test fun `403 and 429 become a rate limited exception with a retry time`() {
        for (code in listOf(403, 429)) {
            service.error = httpError(code)
            UnsplashRateLimiter.noteRateLimited()
            val f = feed()
            val e = runCatching { runBlocking { f.loadPage(CategoryRef("topic", "t$code", MediaType.PHOTOS), 1) } }.exceptionOrNull()
            assertTrue("code $code gave $e", e is UnsplashRateLimitedException)
            assertTrue((e as UnsplashRateLimitedException).retryAfterSeconds >= 1)
        }
    }

    @Test fun `an active cooldown skips the network but cached pages still load`() = runBlocking {
        service.photoPages = mutableListOf(listOf(good("a")))
        val f = feed()
        f.loadPage(topic, 1)
        UnsplashRateLimiter.noteRateLimited()
        assertEquals(listOf("a"), f.loadPage(topic, 1).photos.map { it.id })
        val e = runCatching { f.loadPage(topic, 2) }.exceptionOrNull()
        assertTrue(e is UnsplashRateLimitedException)
        assertEquals(1, service.calls.size)
    }

    @Test fun `404 says the topic was not found`() {
        service.error = httpError(404)
        val e = runCatching { runBlocking { feed().loadPage(topic, 1) } }.exceptionOrNull()
        assertEquals("Topic \"nature\" was not found on Unsplash.", e!!.message)
    }

    @Test fun `topics fall back to the curated list on failure`() = runBlocking {
        service.error = RuntimeException("offline")
        val topics = feed().loadTopics()
        assertEquals(
            listOf("wallpapers", "3d-renders", "nature", "architecture-interior", "textures-patterns", "minimalism", "space"),
            topics.map { it.slug }
        )
    }

    @Test fun `topics come from the api when available`() = runBlocking {
        assertEquals(listOf("nature"), feed().loadTopics().map { it.slug })
    }

    @Test fun `trackDownload pings the download location and ignores failures and blanks`() = runBlocking {
        val f = feed()
        val photo = good("a").toPhoto("c")
        f.trackDownload(photo)
        service.downloadFails = true
        f.trackDownload(photo)
        f.trackDownload(photo.copy(downloadLocationUrl = ""))
        assertEquals(listOf("dl-a", "dl-a"), service.downloads)
    }

    @Test fun `category slug and label are stable`() {
        val topic = CategoryRef("topic", "architecture-interior", MediaType.ILLUSTRATIONS)
        assertEquals("topic:illustrations:architecture-interior", topic.slug)
        assertEquals("Architecture Interior", topic.label)
        val search = CategoryRef("search", " Red Fox ", MediaType.PHOTOS)
        assertEquals("search:photos:red fox", search.slug)
        assertEquals("\"Red Fox\"", search.label)
    }

    @Test fun `favorite category round trips to a ref even when the key contains colons`() {
        val ref = CategoryRef("search", "a:b c", MediaType.ILLUSTRATIONS)
        val fav = com.example.data.db.FavoriteCategory(ref.slug, "x", ref.type, ref.media.apiName)
        assertEquals(CategoryRef("search", "a:b c", MediaType.ILLUSTRATIONS), fav.toRef())
    }

    @Test fun `probeQuota spends exactly one cheap request and bypasses the cache`() = runBlocking {
        val f = feed()
        f.probeQuota()
        f.probeQuota()
        assertEquals("uses the uncached endpoint", listOf("random(1)", "random(1)"), service.calls)
    }

    @Test fun `probeQuota without a key fails before any network call`() {
        try {
            runBlocking { feed("").probeQuota() }
            fail("expected UnsplashKeyMissingException")
        } catch (e: UnsplashKeyMissingException) {
            assertTrue(service.calls.isEmpty())
        }
    }

    @Test fun `probeQuota skips the network while the limit is known to be used up`() = runBlocking {
        UnsplashRateLimiter.noteRateLimited()
        feed().probeQuota()
        assertTrue(service.calls.isEmpty())
    }

    @Test fun `probeQuota treats 403 and 429 as an answer not an error`() = runBlocking {
        for (code in listOf(403, 429)) {
            UnsplashRateLimiter.reset()
            service.error = httpError(code)
            feed().probeQuota()
            assertTrue("code $code", UnsplashRateLimiter.secondsRemaining() > 0)
            assertEquals(0, UnsplashRateLimiter.quota.value.remaining)
        }
    }

    @Test fun `probeQuota lets other failures through so the UI can say it could not check`() {
        service.error = RuntimeException("offline")
        val e = runCatching { runBlocking { feed().probeQuota() } }.exceptionOrNull()
        assertEquals("offline", e?.message)
    }
}
