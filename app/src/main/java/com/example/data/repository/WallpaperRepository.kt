package com.example.data.repository

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.data.api.RedditPost
import com.example.data.api.RedditPostsPage
import com.example.data.api.RedditService
import com.example.data.api.toRedditPost
import com.example.data.api.getUtcFromRedditId
import com.example.data.api.parseIso8601ToUtc
import com.example.data.db.*
import com.example.utils.scaleAndCenterCropBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import kotlin.random.Random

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
        
        val srcRegex = """src="([^"]+)"""".toRegex()
        val imageUrlMatch = srcRegex.find(htmlContent)
        val imageUrl = imageUrlMatch?.groupValues?.get(1)?.replace("&amp;", "&")
        
        val linkRegex = """<span><a href="([^"]+)">\[link\]</a></span>""".toRegex()
        val linkMatchObj = linkRegex.find(htmlContent)
        val outLinkUrl = linkMatchObj?.groupValues?.get(1)?.replace("&amp;", "&")
        
        val finalImageUrl = imageUrl ?: outLinkUrl
        
        val published = Regex("<published>([^<]+)</published>").find(entry)?.groupValues?.get(1)
            ?: Regex("<updated>([^<]+)</updated>").find(entry)?.groupValues?.get(1)
        val createdUtcVal = parseIso8601ToUtc(published) ?: getUtcFromRedditId(id)

        if (finalImageUrl != null) {
            posts.add(
                RedditPost(
                    id = id,
                    title = title,
                    subreddit = subreddit,
                    url = finalImageUrl,
                    thumbnail = finalImageUrl,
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
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    companion object {
        private val RELATED_SUBREDDITS = mapOf(
            "illustration" to listOf("DigitalArt", "drawing", "sketches", "painting", "Art"),
            "digitalart" to listOf("illustration", "drawing", "characterdesign", "conceptart", "Art"),
            "wallpaper" to listOf("wallpapers", "backgrounds", "Amoledbackgrounds", "iWallpaper", "VerticalWallpapers"),
            "amoledbackgrounds" to listOf("OledGaming", "wallpaper", "Amoled", "DarkBackgrounds"),
            "space" to listOf("astrophotography", "SpaceWallpapers", "Astronomy", "Nebula"),
            "earthporn" to listOf("NatureIsFuckingLit", "LandscapePhotography", "IncredibleIndia", "WildernessBackpacking", "travel"),
            "phonewallpapers" to listOf("iWallpaper", "VerticalWallpapers", "Amoledbackgrounds", "wallpaper", "backgrounds"),
            "phonewallpaper" to listOf("iWallpaper", "VerticalWallpapers", "Amoledbackgrounds", "wallpaper", "backgrounds"),
            "iwallpaper" to listOf("phonewallpapers", "VerticalWallpapers", "Amoledbackgrounds", "wallpaper", "backgrounds"),
            "verticalwallpapers" to listOf("phonewallpapers", "iWallpaper", "Amoledbackgrounds", "wallpaper", "backgrounds"),
            "verticalwallpaper" to listOf("phonewallpapers", "iWallpaper", "Amoledbackgrounds", "wallpaper", "backgrounds")
        )
    }

    // --- Subreddit Posts Fetching ---

    suspend fun getSubredditPosts(subreddit: String, after: String? = null): List<RedditPost> {
        return withContext(Dispatchers.IO) {
            val cleanSub = subreddit.trim().replace("r/", "").replace("/", "").replace(" ", "")
            if (cleanSub.isEmpty()) return@withContext emptyList()
            var posts: List<RedditPost> = emptyList()
            try {
                // Try JSON first if available
                val responseJson = redditService.getSubredditJson(
                    subreddit = cleanSub,
                    sort = "new",
                    limit = 100,
                    after = after
                )
                posts = responseJson.data?.children?.mapNotNull { it.data } ?: emptyList()
                if (posts.isEmpty()) throw Exception("Empty JSON response")
            } catch (jsonEx: Exception) {
                Log.w("WallpaperRepository", "Reddit JSON failed for r/$cleanSub, falling back to RSS: ${jsonEx.message}")
                try {
                    // Fetch raw RSS XML
                    val rssUrl = "https://www.reddit.com/r/$cleanSub/new.rss?limit=100"
                    val responseXml = redditService.getSubredditRss(url = rssUrl).string()
                    posts = parseRedditRss(responseXml, cleanSub)
                    if (posts.isEmpty()) throw Exception("Empty RSS response data")
                } catch (e: Exception) {
                    Log.w("WallpaperRepository", "Reddit RSS failed for r/$cleanSub, falling back to Meme API: ${e.message}")
                    try {
                        val fallbackUrl = "https://meme-api.com/gimme/$cleanSub/100"
                        val memeResponse = redditService.getMemeSubmissions(fallbackUrl)
                        posts = memeResponse.memes?.map { it.toRedditPost() } ?: emptyList()
                    } catch (e2: Exception) {
                        Log.e("WallpaperRepository", "Meme API fallback failed for r/$cleanSub", e2)
                        if (e is retrofit2.HttpException && e.code() == 404) {
                            throw Exception("Subreddit r/$cleanSub does not exist or is private.")
                        } else {
                            throw Exception("Failed to load posts for r/$cleanSub: ${e.localizedMessage}")
                        }
                    }
                }
            }

            if (posts.isEmpty()) {
                throw Exception("Subreddit r/$cleanSub does not exist or has no posts.")
            }

            val validPosts = kotlinx.coroutines.coroutineScope {
                posts.map { post ->
                    async {
                        val url = post.url
                        val isSelf = post.is_self ?: false
                        val isImage = !isSelf && url != null && (
                            url.endsWith(".jpg", ignoreCase = true) || 
                            url.endsWith(".png", ignoreCase = true) || 
                            url.endsWith(".jpeg", ignoreCase = true) || 
                            url.endsWith(".webp", ignoreCase = true) ||
                            url.contains("i.redd.it") ||
                            url.contains("imgur.com")
                        )

                        if (isImage) post else null
                    }
                }.awaitAll().filterNotNull()
            }

            if (validPosts.isEmpty()) {
                return@withContext emptyList()
            }
            validPosts.sortedByDescending { it.created_utc ?: 0.0 }
        }
    }

    suspend fun searchRelatedSubreddits(query: String): List<String> {
        return withContext(Dispatchers.IO) {
            try {
                if (query.isBlank()) return@withContext emptyList()
                val rssUrl = "https://www.reddit.com/search.rss?q=$query"
                val responseXml = redditService.getSubredditRss(url = rssUrl).string()
                val posts = parseRedditRss(responseXml, "")
                
                // Extract and distinct subreddits from posts
                val subreddits = posts.mapNotNull { 
                    val link = it.permalink.orEmpty()
                    val match = Regex("/r/([^/&]+)(/|$)").find(link)
                    match?.groupValues?.get(1)
                }.filter { it.isNotBlank() }
                 .distinct()
                 .filter { !it.equals(query, ignoreCase = true) }
                 .take(5)
                
                subreddits
            } catch (e: Exception) {
                Log.e("WallpaperRepository", "Error searching subreddits", e)
                emptyList()
            }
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
            try {
                // Try JSON first if available (supports native cursor-based pagination!)
                val responseJson = redditService.getSubredditJson(
                    subreddit = cleanSub,
                    sort = sort,
                    limit = limit,
                    after = after
                )
                posts = responseJson.data?.children?.mapNotNull { it.data } ?: emptyList()
                nextAfter = responseJson.data?.after
                if (posts.isEmpty()) throw Exception("Empty JSON response")
            } catch (jsonEx: Exception) {
                Log.w("WallpaperRepository", "Reddit sorted JSON failed for r/$cleanSub ($sort), trying RSS: ${jsonEx.message}")
                try {
                    val sortParam = when(sort) {
                        "top" -> "top.rss?t=all"
                        "hot" -> "hot.rss"
                        else -> "new.rss"
                    }
                    val rssUrl = "https://www.reddit.com/r/$cleanSub/$sortParam?limit=100"
                    val responseXml = redditService.getSubredditRss(url = rssUrl).string()
                    posts = parseRedditRss(responseXml, cleanSub)
                    if (posts.isEmpty()) throw Exception("Empty RSS response")
                } catch (e: Exception) {
                    Log.w("WallpaperRepository", "Reddit sorted RSS failed, falling back to Meme API with intelligent pagination: ${e.message}")
                    try {
                        val pageIndex = when {
                            after == null -> 0
                            after.startsWith("fallback_page_") -> after.substringAfter("fallback_page_").toIntOrNull() ?: 0
                            else -> 0
                        }
                        
                        val relatedSubs = RELATED_SUBREDDITS[cleanSub.lowercase()] ?: emptyList()
                        val targetSub = if (pageIndex == 0 || relatedSubs.isEmpty()) {
                            cleanSub
                        } else {
                            relatedSubs.getOrNull((pageIndex - 1) % relatedSubs.size) ?: cleanSub
                        }

                        // Fetch up to 50 from the target subreddit
                        val fallbackUrl = "https://meme-api.com/gimme/$targetSub/50"
                        val memeResponse = redditService.getMemeSubmissions(fallbackUrl)
                        var fetched = memeResponse.memes?.map { it.toRedditPost() } ?: emptyList()

                        // If it's the very first page and we got very few items, proactively supplement with the first related subreddit!
                        if (pageIndex == 0 && fetched.size < 12 && relatedSubs.isNotEmpty()) {
                            try {
                                val supSub = relatedSubs.first()
                                val supUrl = "https://meme-api.com/gimme/$supSub/50"
                                val supResponse = redditService.getMemeSubmissions(supUrl)
                                val supPosts = supResponse.memes?.map { it.toRedditPost() } ?: emptyList()
                                fetched = (fetched + supPosts).distinctBy { it.id }
                            } catch (supEx: Exception) {
                                Log.w("WallpaperRepository", "Could not fetch supplementary sub: ${supEx.message}")
                            }
                        }

                        posts = fetched

                        // Determine the next cursor to allow unlimited scrolling
                        nextAfter = if (relatedSubs.isNotEmpty()) {
                            val nextIdx = pageIndex + 1
                            "fallback_page_$nextIdx"
                        } else {
                            // Custom subreddit with no related list: simulate pages
                            if (pageIndex < 5) {
                                "fallback_page_${pageIndex + 1}"
                            } else {
                                "fallback_page_1" // loop back
                            }
                        }
                    } catch (e2: Exception) {
                        Log.e("WallpaperRepository", "Meme API sorted fallback failed for r/$cleanSub", e2)
                        if (e is retrofit2.HttpException && e.code() == 404) {
                            throw Exception("Subreddit r/$cleanSub does not exist or is private.")
                        } else {
                            throw Exception("Failed to load posts for r/$cleanSub: ${e.localizedMessage}")
                        }
                    }
                }
            }

            if (posts.isEmpty()) {
                throw Exception("Subreddit r/$cleanSub does not exist or has no posts.")
            }

            val validPosts = kotlinx.coroutines.coroutineScope {
                posts.map { post ->
                    async {
                        val url = post.url
                        val isSelf = post.is_self ?: false
                        val isImage = !isSelf && url != null && (
                            url.endsWith(".jpg", ignoreCase = true) ||
                            url.endsWith(".png", ignoreCase = true) ||
                            url.endsWith(".jpeg", ignoreCase = true) ||
                            url.endsWith(".webp", ignoreCase = true) ||
                            url.contains("i.redd.it") ||
                            url.contains("imgur.com")
                        )

                        if (isImage) post else null
                    }
                }.awaitAll().filterNotNull()
            }

            val nextAfterForPage = nextAfter
            
            if (validPosts.isEmpty()) {
                // Return empty list but keep pagination cursor to fetch more
                return@withContext RedditPostsPage(emptyList(), nextAfterForPage)
            }

            val sortedResult = when (sort) {
                "new" -> validPosts.sortedByDescending { it.created_utc ?: 0.0 }
                "old" -> validPosts.sortedBy { it.created_utc ?: 0.0 }
                else -> validPosts // Preserve natural feed/API sequence for hot, top, etc.
            }
            RedditPostsPage(sortedResult, nextAfterForPage)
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
                    // Strictly Favorite Subreddits
                    if (favoriteSubreddits.isNotEmpty()) {
                        val selectedSubs = favoriteSubreddits.shuffled().take(2)
                        for (sub in selectedSubs) {
                            try {
                                val posts = getSubredditPosts(sub.name)
                                val validPosts = posts.mapNotNull { if (it.url != null) it.url to sub.name else null }
                                candidateUrls.addAll(validPosts)
                                com.example.utils.SchedulerLogger.log(context, "Fetched ${validPosts.size} candidates from r/${sub.name}.")
                            } catch (e: Exception) {
                                val errMsg = "Failed fetching r/${sub.name}: ${e.message}"
                                Log.e("WallpaperRepository", errMsg)
                                com.example.utils.SchedulerLogger.log(context, errMsg)
                            }
                        }
                        candidateUrls.shuffle()
                    } else {
                        // Fallback to default wallpaper sub if none favorited
                        try {
                            val posts = getSubredditPosts("wallpaper")
                            val validPosts = posts.mapNotNull { if (it.url != null) it.url to "r/wallpaper" else null }
                            candidateUrls.addAll(validPosts)
                            candidateUrls.shuffle()
                            com.example.utils.SchedulerLogger.log(context, "Fetched ${validPosts.size} default candidates from r/wallpaper.")
                        } catch (e: Exception) {
                            val errMsg = "Failed fetching r/wallpaper fallback: ${e.message}"
                            Log.e("WallpaperRepository", errMsg)
                            com.example.utils.SchedulerLogger.log(context, errMsg)
                        }
                    }
                } else {
                    // Both (source == 2)
                    // Blend favorite images and favorite subreddits
                    if (favoriteImages.isNotEmpty() && (favoriteSubreddits.isEmpty() || Random.nextBoolean())) {
                        candidateUrls.addAll(favoriteImages.map { it.url to "Saved Pictures" })
                        candidateUrls.shuffle()
                        com.example.utils.SchedulerLogger.log(context, "Using Saved Pictures (blended). Fetched ${favoriteImages.size} candidates.")
                    } else if (favoriteSubreddits.isNotEmpty()) {
                        val selectedSubs = favoriteSubreddits.shuffled().take(2)
                        for (sub in selectedSubs) {
                            try {
                                val posts = getSubredditPosts(sub.name)
                                val validPosts = posts.mapNotNull { if (it.url != null) it.url to sub.name else null }
                                candidateUrls.addAll(validPosts)
                                com.example.utils.SchedulerLogger.log(context, "Fetched ${validPosts.size} candidates from r/${sub.name} (blended).")
                            } catch (e: Exception) {
                                val errMsg = "Failed fetching r/${sub.name} (blended): ${e.message}"
                                Log.e("WallpaperRepository", errMsg)
                                com.example.utils.SchedulerLogger.log(context, errMsg)
                            }
                        }
                        candidateUrls.shuffle()
                    } else {
                        try {
                            val posts = getSubredditPosts("wallpaper")
                            val validPosts = posts.mapNotNull { if (it.url != null) it.url to "r/wallpaper" else null }
                            candidateUrls.addAll(validPosts)
                            candidateUrls.shuffle()
                            com.example.utils.SchedulerLogger.log(context, "Fetched ${validPosts.size} default candidates from r/wallpaper (blended fallback).")
                        } catch (e: Exception) {
                            val errMsg = "Failed fetching r/wallpaper (blended fallback): ${e.message}"
                            Log.e("WallpaperRepository", errMsg)
                            com.example.utils.SchedulerLogger.log(context, errMsg)
                        }
                    }
                }

                if (candidateUrls.isEmpty()) {
                    Log.e("WallpaperRepository", "No wallpaper candidates found.")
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
                    val (url, sourceName) = candidate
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
                // Ensure a safe direct format or use standard connection
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "android:com.aistudio.redditwallpapers.qvkpzx:v1.0 (by u/reddit_wallpaper_changer)")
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
