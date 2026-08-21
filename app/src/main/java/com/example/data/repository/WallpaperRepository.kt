package com.example.data.repository

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.data.api.RedditPost
import com.example.data.api.RedditPostsPage
import com.example.data.api.RedditService
import com.example.data.api.parseIso8601ToUtc
import com.example.data.db.*
import com.example.utils.scaleAndCenterCropBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.Request
import kotlin.random.Random

/**
 * Thrown when Reddit rate-limits us (HTTP 429) or blocks the request (403), as opposed
 * to the subreddit genuinely not existing (404). Lets the UI show an honest
 * "try again in a moment" message instead of a false "does not exist".
 *
 * [retryAfterSeconds] comes from Reddit's own `x-ratelimit-reset` header when available,
 * so the UI can show an accurate countdown and auto-retry when the window resets.
 */
class RedditRateLimitedException(
    message: String,
    val retryAfterSeconds: Int = RedditRateLimiter.DEFAULT_COOLDOWN_SECONDS
) : Exception(message)

/**
 * Records how long Reddit told us to wait, read from response headers by an OkHttp
 * interceptor (see RedditService). Shared process-wide because the limit is per-IP:
 * every endpoint draws from the same bucket, so one 429 informs all callers.
 */
object RedditRateLimiter {
    const val DEFAULT_COOLDOWN_SECONDS = 30

    @Volatile
    private var cooldownUntilMs: Long = 0L

    /** Called by the interceptor on a 429, with the parsed x-ratelimit-reset seconds. */
    fun noteRateLimited(resetSeconds: Int) {
        val secs = if (resetSeconds > 0) resetSeconds else DEFAULT_COOLDOWN_SECONDS
        cooldownUntilMs = System.currentTimeMillis() + secs * 1000L
    }

    /** Seconds remaining before Reddit's limit resets; 0 if we're clear to request. */
    fun secondsRemaining(): Int {
        val remainingMs = cooldownUntilMs - System.currentTimeMillis()
        return if (remainingMs <= 0) 0 else ((remainingMs + 999) / 1000).toInt()
    }
}

/** HTTP 429 (Too Many Requests) or 403 (Forbidden) — Reddit throttling/blocking us. */
private fun isRateLimit(e: Throwable): Boolean {
    val code = (e as? retrofit2.HttpException)?.code()
    return code == 429 || code == 403
}

private fun rateLimitException(cleanSub: String) = RedditRateLimitedException(
    "Reddit is rate-limiting requests for r/$cleanSub.",
    retryAfterSeconds = RedditRateLimiter.secondsRemaining().coerceAtLeast(1)
)

/**
 * True when [url] points at an image we can use as a wallpaper. Handles Reddit
 * preview URLs that carry a query string (e.g. ".jpeg?width=640&s=..."), so the
 * extension is checked against the path only, and allows Reddit/Imgur image hosts.
 */
fun isImageUrl(url: String?): Boolean {
    if (url == null) return false
    val path = url.substringBefore('?').lowercase()
    val hasImageExtension = path.endsWith(".jpg") ||
        path.endsWith(".png") ||
        path.endsWith(".jpeg") ||
        path.endsWith(".webp")
    val isImageHost = url.contains("i.redd.it") ||
        url.contains("preview.redd.it") ||
        url.contains("imgur.com")
    return hasImageExtension || isImageHost
}

/**
 * Upgrades a Reddit thumbnail/preview URL to the full-resolution original.
 *
 * A cropped preview like
 *   https://preview.redd.it/ID.png?width=640&crop=smart&auto=webp&s=...
 * shares its image ID with the full-res original
 *   https://i.redd.it/ID.png
 * so we just swap the host to i.redd.it and strip the query string. External previews
 * (external-preview.redd.it) are third-party thumbnails with no i.redd.it original, so
 * we leave those untouched. Non-preview URLs pass through unchanged.
 */
fun toFullResRedditUrl(url: String?): String? {
    if (url == null) return null
    if (!url.contains("preview.redd.it")) return url
    if (url.contains("external-preview.redd.it")) return url
    return url
        .replace("preview.redd.it", "i.redd.it")
        .substringBefore('?')
}

fun parseRedditRss(xml: String, subreddit: String): List<RedditPost> {
    val entries = xml.split("<entry>").drop(1)
    val posts = mutableListOf<RedditPost>()
    
    for (entry in entries) {
        val title = Regex("<title>([^<]+)</title>").find(entry)?.groupValues?.get(1)?.replace("&amp;", "&") ?: ""
        val link = Regex("<link href=\"([^\"]+)\"").find(entry)?.groupValues?.get(1) ?: ""
        val id = Regex("<id>([^<]+)</id>").find(entry)?.groupValues?.get(1) ?: link.hashCode().toString()
        val author = Regex("<name>([^<]+)</name>").find(entry)?.groupValues?.get(1) ?: ""
        
        val contentMatch = Regex("<content type=\"html\">([^<]+)</content>").find(entry)
        val htmlContent = contentMatch?.groupValues?.get(1)?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&quot;", "\"")?.replace("&amp;", "&") ?: ""
        
        // The <img src> is a CROPPED preview.redd.it URL with a query string (~640px),
        // while the [link] is the clean full-resolution direct image (i.redd.it/...).
        // Prefer the full-res [link] for the wallpaper itself; fall back to the preview.
        val srcRegex = """src="([^"]+)"""".toRegex()
        val previewUrl = srcRegex.find(htmlContent)?.groupValues?.get(1)?.replace("&amp;", "&")

        val linkRegex = """<span><a href="([^"]+)">\[link\]</a></span>""".toRegex()
        val outLinkUrl = linkRegex.find(htmlContent)?.groupValues?.get(1)?.replace("&amp;", "&")

        // Choose the best full-image URL, then the smaller preview as thumbnail.
        // If we fall back to the cropped preview, upgrade it to the full-res i.redd.it
        // original (same image ID) so wallpapers are never the low-res 640px crop.
        val finalImageUrl = (outLinkUrl?.takeIf { isImageUrl(it) } ?: previewUrl)
            ?.let { toFullResRedditUrl(it) }
        val thumbnailUrl = previewUrl ?: finalImageUrl

        val published = Regex("<published>([^<]+)</published>").find(entry)?.groupValues?.get(1)
            ?: Regex("<updated>([^<]+)</updated>").find(entry)?.groupValues?.get(1)
        // Real timestamp only. If Reddit didn't give us one, leave it null — never
        // fabricate a date, because that is exactly what made "sort by newest" lie.
        val createdUtcVal = parseIso8601ToUtc(published)

        if (finalImageUrl != null) {
            posts.add(
                RedditPost(
                    id = id,
                    title = title,
                    subreddit = subreddit,
                    url = finalImageUrl,
                    thumbnail = thumbnailUrl,
                    is_self = false,
                    over_18 = false,
                    permalink = link,
                    created_utc = createdUtcVal,
                    author = author,
                    score = 10,
                    preview = null
                )
            )
        }
    }
    return posts
}

class WallpaperRepository(
    private val redditService: RedditService,
    private val subredditDao: SubredditDao,
    private val imageDao: ImageDao,
    private val settingsDao: SettingsDao
) {
    // Reuse the same client (shared User-Agent + backoff) that the Reddit service uses,
    // so image downloads are throttled/identified consistently with API calls.
    private val okHttpClient = RedditService.buildOkHttpClient()

    // --- Subreddit Posts Fetching ---

    suspend fun getSubredditPosts(subreddit: String, after: String? = null): List<RedditPost> {
        return withContext(Dispatchers.IO) {
            val cleanSub = subreddit.trim().replace("r/", "").replace("/", "").replace(" ", "")
            if (cleanSub.isEmpty()) return@withContext emptyList()

            // RSS-first: /new.rss returns the genuinely newest posts with real <published>
            // timestamps, and is throttled less aggressively than the .json endpoint.
            // Throws RedditRateLimitedException on 429/403 so the caller can tell
            // "throttled" apart from "genuinely empty / doesn't exist".
            val posts = fetchNewestPosts(cleanSub)

            if (posts.isEmpty()) {
                throw Exception("Subreddit r/$cleanSub does not exist or has no posts.")
            }

            val validPosts = posts.filter { !(it.is_self ?: false) && isImageUrl(it.url) }
            if (validPosts.isEmpty()) return@withContext emptyList()

            validPosts.sortedByDescending { it.created_utc ?: 0.0 }
        }
    }

    /**
     * Fetches the newest posts for a subreddit via RSS only. The unauthenticated .json
     * endpoint returns 403 for us every time, so it was never a working fallback — it
     * only added a request against the per-IP limit. RSS carries real timestamps.
     *
     * - Returns an empty list when the endpoint responded but had no image posts.
     * - Throws [RedditRateLimitedException] (with a real retry-after) on 429/403, so the
     *   UI never mislabels throttling as "subreddit does not exist".
     */
    private suspend fun fetchNewestPosts(cleanSub: String): List<RedditPost> {
        try {
            val rssUrl = "https://www.reddit.com/r/$cleanSub/new.rss?limit=100"
            val responseXml = redditService.getSubredditRss(url = rssUrl).string()
            return parseRedditRss(responseXml, cleanSub)
        } catch (e: Exception) {
            Log.w("WallpaperRepository", "Reddit RSS failed for r/$cleanSub: ${e.message}")
            if (e is retrofit2.HttpException && e.code() == 404) {
                throw Exception("Subreddit r/$cleanSub does not exist or is private.")
            }
            if (isRateLimit(e)) throw rateLimitException(cleanSub)
            return emptyList()
        }
    }

    suspend fun getSubredditPostsSorted(
        subreddit: String,
        sort: String = "hot",
        limit: Int = 30,
        after: String? = null
    ): RedditPostsPage {
        return withContext(Dispatchers.IO) {
            val cleanSub = subreddit.trim().replace("r/", "").replace("/", "").replace(" ", "")
            if (cleanSub.isEmpty()) return@withContext RedditPostsPage(emptyList(), null)

            var posts: List<RedditPost> = emptyList()
            var nextAfter: String? = null

            // RSS ONLY for browsing. The unauthenticated .json endpoint returns 403 for
            // us every time, so it was never a working fallback — it only doubled the
            // request count and made rate-limiting worse. RSS supports cursor pagination
            // via &after=<fullname>&count=<n> and carries real timestamps + true ordering.
            try {
                // Base path per sort, plus any sort-specific query param (top needs a time window).
                val (feed, sortQuery) = when (sort) {
                    "top" -> "top.rss" to "t=week&"
                    "hot" -> "hot.rss" to ""
                    else -> "new.rss" to ""
                }
                val cursor = if (after != null) "&after=$after&count=$limit" else ""
                val rssUrl = "https://www.reddit.com/r/$cleanSub/$feed?${sortQuery}limit=$limit$cursor"
                val responseXml = redditService.getSubredditRss(url = rssUrl).string()
                posts = parseRedditRss(responseXml, cleanSub)
                // The next cursor is the fullname of the last entry; null when the page
                // came back empty (no more pages), so the ViewModel stops paging.
                nextAfter = posts.lastOrNull()?.id
            } catch (e: Exception) {
                Log.w("WallpaperRepository", "Reddit sorted RSS failed for r/$cleanSub ($sort): ${e.message}")
                if (e is retrofit2.HttpException && e.code() == 404) {
                    throw Exception("Subreddit r/$cleanSub does not exist or is private.")
                }
                // Distinguish throttling from a genuine miss so the UI can say
                // "try again in a moment" rather than a false "does not exist".
                if (isRateLimit(e)) {
                    throw rateLimitException(cleanSub)
                }
                // Honest failure: no fresh posts, no cursor. Never substitute stale data.
                return@withContext RedditPostsPage(emptyList(), null)
            }

            val validPosts = posts.filter { !(it.is_self ?: false) && isImageUrl(it.url) }

            if (validPosts.isEmpty()) {
                // Keep the cursor so the caller can page past a run of non-image posts,
                // but only if we actually have more pages to fetch.
                return@withContext RedditPostsPage(emptyList(), nextAfter)
            }

            val sortedResult = when (sort) {
                "new" -> validPosts.sortedByDescending { it.created_utc ?: 0.0 }
                "old" -> validPosts.sortedBy { it.created_utc ?: 0.0 }
                else -> validPosts // Preserve natural feed/API sequence for hot, top, etc.
            }
            RedditPostsPage(sortedResult, nextAfter)
        }
    }

    // --- Database Favorites ---

    fun getFavoriteSubreddits(): Flow<List<FavoriteSubreddit>> = subredditDao.getFavoriteSubreddits()

    suspend fun addFavoriteSubreddit(name: String, displayName: String) {
        subredditDao.insertSubreddit(
            FavoriteSubreddit(name = name.lowercase().trim(), displayName = displayName.trim())
        )
    }

    suspend fun removeFavoriteSubreddit(name: String) {
        subredditDao.deleteSubreddit(
            FavoriteSubreddit(name = name.lowercase().trim(), displayName = "")
        )
    }

    fun isSubredditFavorite(name: String): Flow<Boolean> = subredditDao.isSubredditFavorite(name.lowercase().trim())

    fun getFavoriteImages(): Flow<List<FavoriteImage>> = imageDao.getFavoriteImages()

    suspend fun addFavoriteImage(image: FavoriteImage) {
        imageDao.insertImage(image)
    }

    suspend fun removeFavoriteImage(id: String) {
        imageDao.deleteImage(
            FavoriteImage(id = id, title = "", subreddit = "", url = "", thumbnailUrl = "")
        )
    }

    fun isImageFavorite(id: String): Flow<Boolean> = imageDao.isImageFavorite(id)

    // --- Settings Engine ---

    fun getSettingsFlow(): Flow<Settings> {
        return settingsDao.getSettingsFlow().map { settings ->
            settings ?: Settings() // Fallback to default state if database row empty
        }
    }

    suspend fun saveSettings(settings: Settings) {
        settingsDao.saveSettings(settings)
    }

    // --- Light Background Analyzer ---

    /**
     * Checks if a downscaled 16x16 grid has low general relative luminance.
     * Returns true if the image is determined to be light (avoids black/grey AMOLED backgrounds).
     */
    fun isLightImage(bitmap: Bitmap): Boolean {
        // We crop or scale the image to a tiny 16x16 grid for instant processing
        val scaled = Bitmap.createScaledBitmap(bitmap, 16, 16, true)
        var darkCount = 0
        var totalLuma = 0.0

        for (x in 0 until 16) {
            for (y in 0 until 16) {
                val color = scaled.getPixel(x, y)
                val r = ((color shr 16) and 0xFF) / 255.0
                val g = ((color shr 8) and 0xFF) / 255.0
                val b = (color and 0xFF) / 255.0

                // W3C standard relative luma formula
                val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                totalLuma += luma

                if (luma < 0.45) { // Dark pixel cutoff
                    darkCount++
                }
            }
        }

        val avgLuma = totalLuma / 256.0
        // It qualifies as "light background" if avg luma is above threshold and dark pixels don't dominate
        val isLight = avgLuma >= 0.45 && darkCount < 140
        Log.d("LightBgAnalyzer", "Analyzed image. Avg Luma: $avgLuma, Dark Pixels: $darkCount/256. Result isLight: $isLight")
        return isLight
    }

    // --- Wallpaper Rotation Engine ---

    /**
     * Fetches wallpaper candidates from ONE randomly-chosen subreddit (1 request).
     * Setting a wallpaper only needs one good fetch, so we spend just one request to
     * stay well within Reddit's ~1-req/30s per-IP limit. If that request is rate-limited,
     * we wait for the window Reddit reported and retry ONCE.
     *
     * Returns (url, subredditName) candidate pairs, or empty if it ultimately failed.
     */
    private suspend fun fetchRotationCandidates(
        context: Context,
        subName: String
    ): List<Pair<String, String>> {
        repeat(2) { attempt ->
            try {
                val posts = getSubredditPosts(subName)
                val valid = posts.mapNotNull { if (it.url != null) it.url to subName else null }
                com.example.utils.SchedulerLogger.log(context, "Fetched ${valid.size} candidates from r/$subName.")
                return valid
            } catch (e: RedditRateLimitedException) {
                if (attempt == 0) {
                    val wait = e.retryAfterSeconds.coerceIn(1, 60)
                    com.example.utils.SchedulerLogger.log(context, "Rate-limited on r/$subName; waiting ${wait}s then retrying once.")
                    kotlinx.coroutines.delay(wait * 1000L)
                } else {
                    com.example.utils.SchedulerLogger.log(context, "Still rate-limited on r/$subName after retry. Keeping current wallpaper.")
                }
            } catch (e: Exception) {
                com.example.utils.SchedulerLogger.log(context, "Failed fetching r/$subName: ${e.message}")
                return emptyList()
            }
        }
        return emptyList()
    }

    /**
     * core rotation function called by background Worker or directly by VM.
     * Finds candidates, optionally filters for light backgrounds, downloads, sets target wallpaper, and returns results.
     */
    suspend fun rotateWallpaper(context: Context): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val currentSettings = settingsDao.getSettings() ?: Settings()
                
                // 1. Gather all candidates
                val favoriteSubreddits = subredditDao.getFavoriteSubredditsList()
                val favoriteImages = imageDao.getFavoriteImagesList()

                val candidateUrls = mutableListOf<Pair<String, String>>()

                // Compile options:
                // We pick according to currentSettings.wallpaperSource:
                // 0 = Favorite subreddits only
                // 1 = Saved pictures (favorite images) only
                // 2 = Both (Favorites & Subreddits)
                val source = currentSettings.wallpaperSource

                if (source == 1) {
                    // Strictly Saved Pictures (Favorite Images)
                    if (favoriteImages.isNotEmpty()) {
                        candidateUrls.addAll(favoriteImages.map { it.url to "Saved Pictures" })
                        candidateUrls.shuffle()
                        com.example.utils.SchedulerLogger.log(context, "Fetched ${favoriteImages.size} saved pictures.")
                    } else {
                        com.example.utils.SchedulerLogger.log(context, "No saved pictures available.")
                    }
                } else if (source == 0) {
                    // Strictly Favorite Subreddits — pick ONE random sub (1 request).
                    val sub = favoriteSubreddits.shuffled().firstOrNull()?.name ?: "wallpaper"
                    candidateUrls.addAll(fetchRotationCandidates(context, sub))
                    candidateUrls.shuffle()
                } else {
                    // Both (source == 2)
                    // Blend favorite images and favorite subreddits
                    if (favoriteImages.isNotEmpty() && (favoriteSubreddits.isEmpty() || Random.nextBoolean())) {
                        candidateUrls.addAll(favoriteImages.map { it.url to "Saved Pictures" })
                        candidateUrls.shuffle()
                        com.example.utils.SchedulerLogger.log(context, "Using Saved Pictures (blended). Fetched ${favoriteImages.size} candidates.")
                    } else {
                        // No saved pictures chosen this time → pick ONE random favorite
                        // sub (or default), 1 request, retry-aware.
                        val sub = favoriteSubreddits.shuffled().firstOrNull()?.name ?: "wallpaper"
                        candidateUrls.addAll(fetchRotationCandidates(context, sub))
                        candidateUrls.shuffle()
                    }
                }

                if (candidateUrls.isEmpty()) {
                    Log.e("WallpaperRepository", "No wallpaper candidates found.")
                    com.example.utils.SchedulerLogger.log(
                        context,
                        "No fresh posts available (Reddit throttled or empty). Kept current wallpaper; will retry next interval."
                    )
                    return@withContext false
                }

                val historyList = currentSettings.historyUrls.split(",").filter { it.isNotBlank() }
                val blockedList = currentSettings.blockedUrls.split(",").filter { it.isNotBlank() }
                
                val filteredCandidates = candidateUrls.filter { it.first !in historyList && it.first !in blockedList }
                val fallbackCandidates = candidateUrls.filter { it.first !in blockedList } // skip history if needed, but NEVER skip blocked list
                
                val finalCandidates = if (filteredCandidates.isNotEmpty()) filteredCandidates else fallbackCandidates

                if (finalCandidates.isEmpty()) {
                    Log.e("WallpaperRepository", "All candidates are blocked or none left.")
                    return@withContext false
                }

                // 2. Iterate candidates to find one compiling to requirements
                var selectedBitmap: Bitmap? = null
                var finalUrl = ""
                var finalSubreddit = ""

                // Limit checks to 10 attempts to avoid massive network draining in case of failures or strict light filter
                val maxAttempts = if (currentSettings.onlyLightBackgrounds) 15 else 10
                var attempts = 0

                for (candidate in finalCandidates) {
                    val (rawUrl, sourceName) = candidate
                    // Defense-in-depth: upgrade any preview.redd.it URL (e.g. from an
                    // older favorite/history entry) to full-res before downloading.
                    val url = toFullResRedditUrl(rawUrl) ?: rawUrl
                    attempts++
                    if (attempts > maxAttempts) break

                    val bitmap = downloadBitmap(url)
                    if (bitmap != null) {
                        if (currentSettings.onlyLightBackgrounds) {
                            if (isLightImage(bitmap)) {
                                selectedBitmap = bitmap
                                finalUrl = url
                                finalSubreddit = sourceName
                                break
                            } else {
                                Log.d("WallpaperRepository", "Skipping dark candidate image: $url")
                                bitmap.recycle() // Clean up right away
                            }
                        } else {
                            selectedBitmap = bitmap
                            finalUrl = url
                            finalSubreddit = sourceName
                            break
                        }
                    }
                }

                if (selectedBitmap == null) {
                    // If everything failed to match the light filter but we have some bitmap decoded on the last try,
                    // we can either fail or use the last decoded image. Let's try downloading the first candidate without filter to ensure a working wallpaper.
                    Log.w("WallpaperRepository", "No candidate matched light filter. Falling back to first available.")
                    for (candidate in finalCandidates.take(3)) {
                        val (url, sourceName) = candidate
                        val bitmap = downloadBitmap(url)
                        if (bitmap != null) {
                            selectedBitmap = bitmap
                            finalUrl = url
                            finalSubreddit = sourceName
                            break
                        }
                    }
                }

                val bitmapToSet = selectedBitmap
                if (bitmapToSet == null) {
                    com.example.utils.SchedulerLogger.log(context, "Failed: No candidate image could be downloaded.")
                    return@withContext false
                }

                // 3. Set the wallpaper target
                val wallpaperManager = WallpaperManager.getInstance(context)
                val target = currentSettings.wallpaperTarget

                val finalCroppedBitmap = com.example.utils.scaleAndCenterCropBitmap(context, bitmapToSet)

                if (target == 1 || target == 3) {
                    wallpaperManager.setBitmap(finalCroppedBitmap, null, true, WallpaperManager.FLAG_SYSTEM)
                    Log.d("WallpaperRepository", "System (Home) wallpaper set successfully.")
                }
                if (target == 2 || target == 3) {
                    wallpaperManager.setBitmap(finalCroppedBitmap, null, true, WallpaperManager.FLAG_LOCK)
                    Log.d("WallpaperRepository", "Keyguard (Lock screen) wallpaper set successfully.")
                }

                // Recycle bitmap to release memory efficiently
                if (finalCroppedBitmap != bitmapToSet) {
                    finalCroppedBitmap.recycle()
                }
                bitmapToSet.recycle()

                // 4. Update settings metrics
                val newHistoryList = (listOf(finalUrl) + historyList).take(10)
                val newHistoryString = newHistoryList.joinToString(",")
                
                val updatedSettings = currentSettings.copy(
                    lastUpdateTime = System.currentTimeMillis(),
                    currentWallpaperUrl = finalUrl,
                    currentWallpaperSubreddit = finalSubreddit,
                    historyUrls = newHistoryString
                )
                settingsDao.saveSettings(updatedSettings)

                com.example.utils.SchedulerLogger.log(
                    context, 
                    "Success! Set wallpaper from r/$finalSubreddit: $finalUrl"
                )
                true
            } catch (e: Exception) {
                val errMsg = "Failed to rotate wallpaper: ${e.message}"
                Log.e("WallpaperRepository", errMsg, e)
                com.example.utils.SchedulerLogger.log(context, errMsg)
                false
            }
        }
    }

    private suspend fun downloadBitmap(url: String): Bitmap? {
        return withContext(Dispatchers.IO) {
            try {
                // User-Agent is injected by the shared client's interceptor, so it stays
                // consistent with the API calls (see RedditService.buildOkHttpClient).
                val request = Request.Builder()
                    .url(url)
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body
                        if (body != null) {
                            val inputStream = body.byteStream()
                            BitmapFactory.decodeStream(inputStream)
                        } else null
                    } else {
                        Log.e("WallpaperRepository", "Failed to download image. Code: ${response.code}")
                        null
                    }
                }
            } catch (e: Exception) {
                Log.e("WallpaperRepository", "Error downloading image from $url: ${e.message}")
                null
            }
        }
    }

    // Remove returnFallback entirely
}
