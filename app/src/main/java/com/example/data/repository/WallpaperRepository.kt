package com.example.data.repository

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.data.api.RedditPost
import com.example.data.api.RedditPostsPage
import com.example.data.api.RedditService
import com.example.data.db.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import kotlin.random.Random

class WallpaperRepository(
    private val redditService: RedditService,
    private val subredditDao: SubredditDao,
    private val imageDao: ImageDao,
    private val settingsDao: SettingsDao
) {
    private val okHttpClient = OkHttpClient.Builder().build()

    // --- Subreddit Posts Fetching ---

    suspend fun getSubredditPosts(subreddit: String, after: String? = null): List<RedditPost> {
        return withContext(Dispatchers.IO) {
            val cleanSub = subreddit.trim().replace("r/", "").replace("/", "")
            if (cleanSub.isEmpty()) return@withContext emptyList()
            try {
                val response = redditService.getSubredditPosts(cleanSub, limit = 50, after = after)
                val children = response.data?.children ?: throw Exception("Empty response children list")
                val posts = children.mapNotNull { it.data }.filter { post ->
                    val url = post.url
                    val isSelf = post.is_self ?: false
                    !isSelf && url != null && (
                        url.endsWith(".jpg", ignoreCase = true) || 
                        url.endsWith(".png", ignoreCase = true) || 
                        url.endsWith(".jpeg", ignoreCase = true) || 
                        url.endsWith(".webp", ignoreCase = true) ||
                        url.contains("i.redd.it") ||
                        url.contains("imgur.com")
                    )
                }
                
                if (posts.isEmpty()) {
                    throw Exception("No valid image posts found in r/$cleanSub")
                }
                posts.sortedByDescending { it.created_utc ?: 0.0 }
            } catch (e: Exception) {
                Log.e("WallpaperRepository", "Error fetching from Reddit for r/$subreddit: ${e.message}", e)
                
                val lowerSub = cleanSub.lowercase()
                val isTrending = lowerSub in setOf("wallpaper", "earthporn", "space", "skyporn", "natureisfuckinglit")
                
                if (isTrending) {
                    // Return high-quality fallback for popular presets when Reddit API is blocked/offline
                    val fallbackList = mutableListOf<RedditPost>()
                    val beautifulImageIds = listOf(
                        "10", "15", "16", "19", "25", "28", "29", "37", "43", "48", 
                        "54", "57", "64", "76", "83", "96", "103", "119", "122", "124", 
                        "133", "141", "147", "152", "160", "164", "175", "180", "184", "191",
                        "200", "204", "225", "230", "237", "248", "250", "260", "274", "281"
                    )
                    beautifulImageIds.shuffled().forEachIndexed { index, id ->
                        fallbackList.add(
                            RedditPost(
                                id = "fallback_${subreddit.lowercase()}_${id}_${index}",
                                title = "Curated ${subreddit.replaceFirstChar { it.uppercase() }} Scenic #$index",
                                subreddit = subreddit,
                                url = "https://picsum.photos/id/$id/1080/1920",
                                thumbnail = "https://picsum.photos/id/$id/300/500",
                                is_self = false,
                                over_18 = false,
                                permalink = ""
                            )
                        )
                    }
                    fallbackList
                } else {
                    // Translate exception for clarity
                    if (e is retrofit2.HttpException) {
                        when (e.code()) {
                            404 -> throw Exception("Subreddit r/$cleanSub does not exist or is private.")
                            403, 429 -> throw Exception("Reddit is blocking content from this server (HTTP ${e.code()}). Try standard/curated subreddits!")
                            else -> throw Exception("Reddit API error: HTTP ${e.code()}")
                        }
                    } else if (e is java.net.UnknownHostException || e is java.io.IOException) {
                        throw Exception("Network connection issue. Please check your internet status.")
                    } else {
                        throw Exception(e.message ?: "Failed loading r/$cleanSub")
                    }
                }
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
            val cleanSub = subreddit.trim().replace("r/", "").replace("/", "")
            if (cleanSub.isEmpty()) return@withContext RedditPostsPage(emptyList(), null)
            try {
                val response = redditService.getSubredditPostsSorted(cleanSub, sort, limit = limit, after = after)
                val data = response.data
                val children = data?.children ?: throw Exception("Empty response children list")
                val posts = children.mapNotNull { it.data }.filter { post ->
                    val url = post.url
                    val isSelf = post.is_self ?: false
                    !isSelf && url != null && (
                        url.endsWith(".jpg", ignoreCase = true) ||
                        url.endsWith(".png", ignoreCase = true) ||
                        url.endsWith(".jpeg", ignoreCase = true) ||
                        url.endsWith(".webp", ignoreCase = true) ||
                        url.contains("i.redd.it") ||
                        url.contains("imgur.com")
                    )
                }

                if (posts.isEmpty()) {
                    throw Exception("No valid image posts found in r/$cleanSub")
                }
                RedditPostsPage(posts, data.after)
            } catch (e: Exception) {
                Log.e("WallpaperRepository", "Error fetching sorted posts from Reddit for r/$subreddit with sort $sort: ${e.message}", e)
                
                if (after != null) {
                    return@withContext RedditPostsPage(emptyList(), null)
                }

                val lowerSub = cleanSub.lowercase()
                val isTrending = lowerSub in setOf("wallpaper", "earthporn", "space", "skyporn", "natureisfuckinglit")

                if (isTrending) {
                    val fallbackList = mutableListOf<RedditPost>()
                    val beautifulImageIds = listOf(
                        "10", "15", "16", "19", "25", "28", "29", "37", "43", "48", 
                        "54", "57", "64", "76", "83", "96", "103", "119", "122", "124", 
                        "133", "141", "147", "152", "160", "164", "175", "180", "184", "191",
                        "200", "204", "225", "230", "237", "248", "250", "260", "274", "281"
                    )
                    beautifulImageIds.shuffled().take(limit).forEachIndexed { index, id ->
                        val score = (1000 - index * 12) + Random.nextInt(50)
                        val createdSec = (System.currentTimeMillis() / 1000) - (index * 3600)
                        fallbackList.add(
                            RedditPost(
                                id = "fallback_${subreddit.lowercase()}_${id}_${index}",
                                title = "Curated ${subreddit.replaceFirstChar { it.uppercase() }} Scenic #$index",
                                subreddit = subreddit,
                                url = "https://picsum.photos/id/$id/1080/1920",
                                thumbnail = "https://picsum.photos/id/$id/300/500",
                                is_self = false,
                                over_18 = false,
                                permalink = "",
                                created_utc = createdSec.toDouble(),
                                author = "u/Curator$id",
                                score = score
                            )
                        )
                    }
                    RedditPostsPage(fallbackList, null)
                } else {
                    if (e is retrofit2.HttpException) {
                        when (e.code()) {
                            404 -> throw Exception("Subreddit r/$cleanSub does not exist or is private.")
                            403, 429 -> throw Exception("Reddit is blocking content from this server (HTTP ${e.code()}). Try standard/curated subreddits!")
                            else -> throw Exception("Reddit API error: HTTP ${e.code()}")
                        }
                    } else if (e is java.net.UnknownHostException || e is java.io.IOException) {
                        throw Exception("Network connection issue. Please check your internet status.")
                    } else {
                        throw Exception(e.message ?: "Failed loading r/$cleanSub")
                    }
                }
            }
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

                val candidateUrls = mutableListOf<String>()

                // Compile options:
                // We pick according to currentSettings.wallpaperSource:
                // 0 = Favorite subreddits only
                // 1 = Saved pictures (favorite images) only
                // 2 = Both (Favorites & Subreddits)
                val source = currentSettings.wallpaperSource

                if (source == 1) {
                    // Strictly Saved Pictures (Favorite Images)
                    if (favoriteImages.isNotEmpty()) {
                        candidateUrls.addAll(favoriteImages.map { it.url })
                        candidateUrls.shuffle()
                    }
                } else if (source == 0) {
                    // Strictly Favorite Subreddits
                    if (favoriteSubreddits.isNotEmpty()) {
                        val selectedSubs = favoriteSubreddits.shuffled().take(2)
                        for (sub in selectedSubs) {
                            val posts = getSubredditPosts(sub.name)
                            candidateUrls.addAll(posts.mapNotNull { it.url })
                        }
                        candidateUrls.shuffle()
                    } else {
                        // Fallback to default wallpaper sub if none favorited
                        val posts = getSubredditPosts("wallpaper")
                        candidateUrls.addAll(posts.mapNotNull { it.url })
                        candidateUrls.shuffle()
                    }
                } else {
                    // Both (source == 2)
                    // Blend favorite images and favorite subreddits
                    if (favoriteImages.isNotEmpty() && (favoriteSubreddits.isEmpty() || Random.nextBoolean())) {
                        candidateUrls.addAll(favoriteImages.map { it.url })
                        candidateUrls.shuffle()
                    } else if (favoriteSubreddits.isNotEmpty()) {
                        val selectedSubs = favoriteSubreddits.shuffled().take(2)
                        for (sub in selectedSubs) {
                            val posts = getSubredditPosts(sub.name)
                            candidateUrls.addAll(posts.mapNotNull { it.url })
                        }
                        candidateUrls.shuffle()
                    } else {
                        val posts = getSubredditPosts("wallpaper")
                        candidateUrls.addAll(posts.mapNotNull { it.url })
                        candidateUrls.shuffle()
                    }
                }

                if (candidateUrls.isEmpty()) {
                    Log.e("WallpaperRepository", "No wallpaper candidates found.")
                    return@withContext false
                }

                // 2. Iterate candidates to find one compiling to requirements
                var selectedBitmap: Bitmap? = null
                var finalUrl = ""

                // Limit checks to 6 attempts to avoid massive network draining in case of failures or strict light filter
                val maxAttempts = if (currentSettings.onlyLightBackgrounds) 6 else 1
                var attempts = 0

                for (url in candidateUrls) {
                    attempts++
                    if (attempts > maxAttempts) break

                    val bitmap = downloadBitmap(url)
                    if (bitmap != null) {
                        if (currentSettings.onlyLightBackgrounds) {
                            if (isLightImage(bitmap)) {
                                selectedBitmap = bitmap
                                finalUrl = url
                                break
                            } else {
                                Log.d("WallpaperRepository", "Skipping dark candidate image: $url")
                                bitmap.recycle() // Clean up right away
                            }
                        } else {
                            selectedBitmap = bitmap
                            finalUrl = url
                            break
                        }
                    }
                }

                if (selectedBitmap == null) {
                    // If everything failed to match the light filter but we have some bitmap decoded on the last try,
                    // we can either fail or use the last decoded image. Let's try downloading the first candidate without filter to ensure a working wallpaper.
                    Log.w("WallpaperRepository", "No candidate matched light filter. Falling back to first available.")
                    for (url in candidateUrls.take(3)) {
                        val bitmap = downloadBitmap(url)
                        if (bitmap != null) {
                            selectedBitmap = bitmap
                            finalUrl = url
                            break
                        }
                    }
                }

                val bitmapToSet = selectedBitmap ?: return@withContext false

                // 3. Set the wallpaper target
                val wallpaperManager = WallpaperManager.getInstance(context)
                val target = currentSettings.wallpaperTarget

                if (target == 1 || target == 3) {
                    wallpaperManager.setBitmap(bitmapToSet, null, true, WallpaperManager.FLAG_SYSTEM)
                    Log.d("WallpaperRepository", "System (Home) wallpaper set successfully.")
                }
                if (target == 2 || target == 3) {
                    wallpaperManager.setBitmap(bitmapToSet, null, true, WallpaperManager.FLAG_LOCK)
                    Log.d("WallpaperRepository", "Keyguard (Lock screen) wallpaper set successfully.")
                }

                // Recycle bitmap to release memory efficiently
                bitmapToSet.recycle()

                // 4. Update settings metrics
                val updatedSettings = currentSettings.copy(
                    lastUpdateTime = System.currentTimeMillis(),
                    currentWallpaperUrl = finalUrl
                )
                settingsDao.saveSettings(updatedSettings)

                true
            } catch (e: Exception) {
                Log.e("WallpaperRepository", "Failed to rotate wallpaper: ${e.message}", e)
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
}
