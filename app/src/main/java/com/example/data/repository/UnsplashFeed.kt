package com.example.data.repository

import android.util.Log
import com.example.data.api.UnsplashPage
import com.example.data.api.UnsplashPhoto
import com.example.data.api.UnsplashPhotoDto
import com.example.data.api.UnsplashService
import com.example.data.api.UnsplashTopicDto
import com.example.data.api.meetsQuality
import com.example.data.api.toPhoto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.util.concurrent.ConcurrentHashMap

enum class MediaType(val apiName: String) {
    PHOTOS("photos"),
    ILLUSTRATIONS("illustrations");

    companion object {
        fun fromApiName(name: String?): MediaType =
            entries.firstOrNull { it.apiName == name } ?: PHOTOS
    }
}

/** An Unsplash source: [type] is "topic" (editorial topic slug) or "search" (keyword). */
data class CategoryRef(val type: String, val key: String, val media: MediaType) {
    /** Stable id used as the favorites primary key. */
    val slug: String get() = "$type:${media.apiName}:${key.lowercase().trim()}"
    val isTopic: Boolean get() = type == "topic"

    /** Human-readable name for headers and the "Source:" line. */
    val label: String
        get() = if (isTopic) key.replace('-', ' ').split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        else "\"${key.trim()}\""
}

fun com.example.data.db.FavoriteCategory.toRef(): CategoryRef {
    // slug = "$type:$media:$key" and the key itself may contain ':', so only split twice.
    val parts = slug.split(':', limit = 3)
    val key = parts.getOrNull(2) ?: slug
    return CategoryRef(type, key, MediaType.fromApiName(mediaType))
}

fun CategoryRef.toFavorite(title: String = label) =
    com.example.data.db.FavoriteCategory(slug = slug, title = title, type = type, mediaType = media.apiName)

val CURATED_TOPICS = listOf(
    UnsplashTopicDto("topic_wallpapers", "wallpapers", "Wallpapers"),
    UnsplashTopicDto("topic_3d_renders", "3d-renders", "3D Renders"),
    UnsplashTopicDto("topic_nature", "nature", "Nature"),
    UnsplashTopicDto("topic_architecture", "architecture-interior", "Architecture & Interior"),
    UnsplashTopicDto("topic_textures", "textures-patterns", "Textures & Patterns"),
    UnsplashTopicDto("topic_minimalism", "minimalism", "Minimalism"),
    UnsplashTopicDto("topic_space", "space", "Space")
)

/**
 * Fetches, filters and caches Unsplash feeds. Ported from the AI Studio web app's
 * server.ts: strict resolution filter, a second page when page one is fully filtered
 * out, and a 20-minute response cache to protect the 50 requests/hour demo quota.
 */
class UnsplashFeed(
    private val service: UnsplashService,
    private val accessKey: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    companion object {
        /** One feed per process so browsing, rotation and the worker share a cache and the quota. */
        val shared: UnsplashFeed by lazy {
            UnsplashFeed(UnsplashService.create(), com.example.BuildConfig.UNSPLASH_ACCESS_KEY)
        }

        private const val CACHE_TTL_MS = 20 * 60 * 1000L
        private const val PER_PAGE = 30
        private const val TAG = "UnsplashFeed"
    }

    private val pageCache = ConcurrentHashMap<String, Pair<Long, UnsplashPage>>()

    @Volatile
    private var topicsCache: Pair<Long, List<UnsplashTopicDto>>? = null

    fun clearCache() {
        pageCache.clear()
        topicsCache = null
    }

    private fun cacheKey(c: CategoryRef, page: Int, order: String, allowLandscape: Boolean) =
        "${c.slug}:l$allowLandscape:o$order:p$page"

    suspend fun loadPage(
        category: CategoryRef,
        page: Int,
        order: String = "latest",
        allowLandscape: Boolean = true
    ): UnsplashPage {
        if (!UnsplashService.isConfigured(accessKey)) throw UnsplashKeyMissingException()

        val key = cacheKey(category, page, order, allowLandscape)
        pageCache[key]?.let { (storedAt, cached) ->
            if (clock() - storedAt <= CACHE_TTL_MS) return cached
            pageCache.remove(key)
        }

        val cooldown = UnsplashRateLimiter.secondsRemaining()
        if (cooldown > 0) throw rateLimited(cooldown)

        val result = try {
            fetch(category, page, order, allowLandscape)
        } catch (e: HttpException) {
            Log.w(TAG, "Unsplash HTTP ${e.code()} for ${category.slug}")
            when (e.code()) {
                403, 429 -> throw rateLimited(UnsplashRateLimiter.secondsRemaining())
                404 -> throw Exception("Topic \"${category.key}\" was not found on Unsplash.")
                else -> throw Exception("Failed to load \"${category.key}\" from Unsplash (HTTP ${e.code()}).")
            }
        }
        pageCache[key] = clock() to result
        return result
    }

    private fun rateLimited(secondsRemaining: Int) = UnsplashRateLimitedException(
        "Unsplash hourly request limit reached.",
        retryAfterSeconds = secondsRemaining.coerceAtLeast(1)
    )

    private suspend fun fetch(
        category: CategoryRef,
        startPage: Int,
        order: String,
        allowLandscape: Boolean
    ): UnsplashPage {
        val orientation = if (allowLandscape) null else "portrait"
        val searchOrder = if (order == "popular") "relevant" else "latest"
        var currentPage = startPage
        var collected = emptyList<UnsplashPhoto>()
        var hasMore = false

        // Try a second page only if page one is completely filtered out by the quality rules.
        for (attempt in 0 until 2) {
            val raw: List<UnsplashPhotoDto>
            when {
                category.media == MediaType.ILLUSTRATIONS -> {
                    val allFeed = category.isTopic &&
                        (category.key.equals("wallpapers", true) || category.key.equals("illustrations", true))
                    if (allFeed) {
                        raw = service.illustrations(currentPage, PER_PAGE, order, orientation)
                        hasMore = raw.size >= PER_PAGE
                    } else {
                        val query = if (category.isTopic) category.key.replace('-', ' ') else category.key
                        val res = service.searchIllustrations(query, currentPage, PER_PAGE, searchOrder, orientation)
                        raw = res.results.orEmpty()
                        hasMore = currentPage < (res.total_pages ?: 1)
                    }
                }
                category.isTopic -> {
                    raw = service.topicPhotos(category.key, currentPage, PER_PAGE, order, orientation)
                    hasMore = raw.size >= PER_PAGE
                }
                else -> {
                    val res = service.searchPhotos(category.key, currentPage, PER_PAGE, searchOrder, orientation)
                    raw = res.results.orEmpty()
                    hasMore = currentPage < (res.total_pages ?: 1)
                }
            }
            collected = raw.filter { it.meetsQuality(allowLandscape) }.map { it.toPhoto(category.key) }
            if (collected.isNotEmpty() || !hasMore) break
            currentPage += 1
        }

        val ordered = if (order == "latest") {
            // Unknown timestamps sort last; never fabricated.
            collected.sortedByDescending { it.createdAt ?: Double.NEGATIVE_INFINITY }
        } else collected
        return UnsplashPage(ordered, currentPage, hasMore)
    }

    /** Editorial topics, falling back to a curated list when offline, unconfigured or throttled. */
    suspend fun loadTopics(): List<UnsplashTopicDto> {
        topicsCache?.let { (storedAt, topics) ->
            if (clock() - storedAt <= CACHE_TTL_MS) return topics
        }
        if (!UnsplashService.isConfigured(accessKey) || UnsplashRateLimiter.secondsRemaining() > 0) {
            return CURATED_TOPICS
        }
        return try {
            val topics = service.topics()
            topicsCache = clock() to topics
            topics
        } catch (e: Exception) {
            Log.w(TAG, "Topics failed, using curated list: ${e.message}")
            CURATED_TOPICS
        }
    }

    /**
     * Refreshes the hourly quota reading with one request to an endpoint Unsplash never caches (it costs 1 of the 50).
     * The point is the `X-Ratelimit-Remaining` header of a FRESH response; /topics would be replayed from a CDN cache. A 403/429 is itself the
     * answer ("used up"), not an error. When the limit is already known to be used up, no request is made.
     */
    suspend fun probeQuota() {
        if (!UnsplashService.isConfigured(accessKey)) throw UnsplashKeyMissingException()
        if (UnsplashRateLimiter.secondsRemaining() > 0) return
        try {
            service.randomPhotos(1)
        } catch (e: HttpException) {
            if (e.code() == 403 || e.code() == 429) UnsplashRateLimiter.noteRateLimited() else throw e
        }
    }

    /** Unsplash requires this ping whenever a photo is used. Fire-and-forget; failures are ignored. */
    fun trackDownload(photo: UnsplashPhoto) {
        val url = photo.downloadLocationUrl
        if (url.isBlank() || !UnsplashService.isConfigured(accessKey)) return
        scope.launch {
            try {
                service.trackDownload(url).close()
            } catch (e: Exception) {
                Log.w(TAG, "download ping failed: ${e.message}")
            }
        }
    }
}
