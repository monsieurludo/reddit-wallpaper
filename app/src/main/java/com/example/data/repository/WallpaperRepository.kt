package com.example.data.repository

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.data.api.UnsplashPhoto
import com.example.data.api.UnsplashService
import com.example.data.db.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.Request
import kotlin.random.Random

class WallpaperRepository(
    val feed: UnsplashFeed,
    private val categoryDao: CategoryDao,
    private val imageDao: ImageDao,
    private val settingsDao: SettingsDao
) {
    // Image bytes come from the Unsplash CDN: no API key, and they don't count against the API quota.
    private val imageClient = UnsplashService.buildImageClient()

    // --- Database Favorites ---

    fun getFavoriteCategories(): Flow<List<FavoriteCategory>> = categoryDao.getFavoriteCategories()

    suspend fun addFavoriteCategory(ref: CategoryRef, title: String = ref.label) {
        categoryDao.insertCategory(ref.toFavorite(title))
    }

    suspend fun removeFavoriteCategory(slug: String) {
        categoryDao.deleteCategory(FavoriteCategory(slug = slug, title = "", type = "", mediaType = ""))
    }

    fun getFavoriteImages(): Flow<List<FavoriteImage>> = imageDao.getFavoriteImages()

    suspend fun addFavoriteImage(image: FavoriteImage) {
        imageDao.insertImage(image)
    }

    suspend fun removeFavoriteImage(id: String) {
        imageDao.deleteImage(
            FavoriteImage(id = id, title = "", subreddit = "", url = "", thumbnailUrl = "")
        )
    }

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
     * Fetches candidates from ONE randomly-chosen favorite category (1 API request; the
     * hourly quota is only 50, so rotation never spends more). If Unsplash is throttling
     * us, returns empty immediately: the limit resets hourly so waiting here is pointless.
     */
    private suspend fun fetchRotationCandidates(
        context: Context,
        category: CategoryRef,
        allowLandscape: Boolean
    ): List<UnsplashPhoto> {
        return try {
            // A random early page adds variety without extra requests.
            val page = Random.nextInt(1, 4)
            val result = feed.loadPage(category, page, "latest", allowLandscape)
            val photos = if (result.photos.isEmpty() && page > 1) {
                feed.loadPage(category, 1, "latest", allowLandscape).photos
            } else result.photos
            com.example.utils.SchedulerLogger.log(context, "Fetched ${photos.size} candidates from ${category.label}.")
            photos
        } catch (e: UnsplashRateLimitedException) {
            com.example.utils.SchedulerLogger.log(context, "Unsplash hourly limit reached; keeping current wallpaper.")
            emptyList()
        } catch (e: Exception) {
            com.example.utils.SchedulerLogger.log(context, "Failed fetching ${category.label}: ${e.message}")
            emptyList()
        }
    }

    private suspend fun pickCategory(favorites: List<FavoriteCategory>): CategoryRef =
        favorites.shuffled().firstOrNull()?.toRef()
            ?: CategoryRef("topic", "wallpapers", MediaType.PHOTOS)

    /**
     * Core rotation function called by the background Worker or directly by the VM.
     * Finds candidates, optionally filters for light backgrounds, downloads, sets the
     * target wallpaper and records history. Returns false (keeping the current wallpaper)
     * when nothing could be set.
     */
    suspend fun rotateWallpaper(context: Context): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val currentSettings = settingsDao.getSettings() ?: Settings()
                val favoriteCategories = categoryDao.getFavoriteCategoriesList()
                val favoriteImages = imageDao.getFavoriteImagesList()

                // 0 = Favorite categories (topics/searches), 1 = Saved pictures, 2 = Both
                val source = currentSettings.wallpaperSource
                val candidates = mutableListOf<UnsplashPhoto>()

                fun addSavedPictures() {
                    candidates.addAll(favoriteImages.map { it.toPhoto() })
                    com.example.utils.SchedulerLogger.log(context, "Using ${favoriteImages.size} saved pictures.")
                }

                suspend fun addFromCategory() {
                    // The default category is only a fallback when none are saved.
                    if (!feedAvailable(context)) return
                    candidates.addAll(
                        fetchRotationCandidates(context, pickCategory(favoriteCategories), currentSettings.allowLandscape)
                    )
                }

                when (source) {
                    1 -> if (favoriteImages.isNotEmpty()) addSavedPictures()
                        else com.example.utils.SchedulerLogger.log(context, "No saved pictures available.")
                    0 -> addFromCategory()
                    else -> {
                        val limited = UnsplashRateLimiter.secondsRemaining() > 0
                        if (favoriteImages.isNotEmpty() && (limited || Random.nextBoolean())) addSavedPictures()
                        else addFromCategory()
                    }
                }
                candidates.shuffle()

                if (candidates.isEmpty()) {
                    Log.e("WallpaperRepository", "No wallpaper candidates found.")
                    com.example.utils.SchedulerLogger.log(
                        context,
                        "No fresh photos available (limit reached or empty). Kept current wallpaper; will retry next interval."
                    )
                    return@withContext false
                }

                val historyList = currentSettings.historyUrls.split(",").filter { it.isNotBlank() }
                val blockedList = currentSettings.blockedUrls.split(",").filter { it.isNotBlank() }
                val finalCandidates = pickRotationCandidates(candidates, historyList, blockedList)

                if (finalCandidates.isEmpty()) {
                    Log.e("WallpaperRepository", "All candidates are blocked or none left.")
                    return@withContext false
                }

                // Find one that downloads (and passes the light filter when enabled).
                var selectedBitmap: Bitmap? = null
                var selectedPhoto: UnsplashPhoto? = null
                val maxAttempts = if (currentSettings.onlyLightBackgrounds) 15 else 10
                var attempts = 0

                for (photo in finalCandidates) {
                    attempts++
                    if (attempts > maxAttempts) break
                    val bitmap = downloadBitmap(photo.fullUrl) ?: continue
                    if (currentSettings.onlyLightBackgrounds && !isLightImage(bitmap)) {
                        Log.d("WallpaperRepository", "Skipping dark candidate image: ${photo.fullUrl}")
                        bitmap.recycle()
                        continue
                    }
                    selectedBitmap = bitmap
                    selectedPhoto = photo
                    break
                }

                if (selectedBitmap == null) {
                    // Nothing matched the light filter: fall back to the first that downloads.
                    Log.w("WallpaperRepository", "No candidate matched filter. Falling back to first available.")
                    for (photo in finalCandidates.take(3)) {
                        val bitmap = downloadBitmap(photo.fullUrl)
                        if (bitmap != null) {
                            selectedBitmap = bitmap
                            selectedPhoto = photo
                            break
                        }
                    }
                }

                val bitmapToSet = selectedBitmap
                val photoToSet = selectedPhoto
                if (bitmapToSet == null || photoToSet == null) {
                    com.example.utils.SchedulerLogger.log(context, "Failed: No candidate image could be downloaded.")
                    return@withContext false
                }

                // Set the wallpaper target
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

                if (finalCroppedBitmap != bitmapToSet) finalCroppedBitmap.recycle()
                bitmapToSet.recycle()

                // Unsplash requires this ping whenever a photo is used.
                feed.trackDownload(photoToSet)

                // Update settings metrics
                val newHistory = (listOf(photoToSet.fullUrl) + historyList).take(10).joinToString(",")
                settingsDao.saveSettings(
                    currentSettings.copy(
                        lastUpdateTime = System.currentTimeMillis(),
                        currentWallpaperUrl = photoToSet.fullUrl,
                        currentWallpaperSubreddit = photoToSet.category,
                        historyUrls = newHistory
                    )
                )

                com.example.utils.SchedulerLogger.log(
                    context,
                    "Success! Set wallpaper (${photoToSet.category}) by ${photoToSet.authorName.ifBlank { "unknown" }}: ${photoToSet.fullUrl}"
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

    /** False (with a log line) when rotation can't use the API right now. */
    private fun feedAvailable(context: Context): Boolean {
        if (UnsplashRateLimiter.secondsRemaining() > 0) {
            com.example.utils.SchedulerLogger.log(context, "Unsplash hourly limit reached; skipping fetch.")
            return false
        }
        return true
    }

    private suspend fun downloadBitmap(url: String): Bitmap? {
        return withContext(Dispatchers.IO) {
            try {
                imageClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.isSuccessful) {
                        response.body?.bytes()?.let { decodeSampled(it) }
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
