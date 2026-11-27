package com.example.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.*
import com.example.data.api.QuotaState
import com.example.data.api.UnsplashPhoto
import com.example.data.api.UnsplashTopicDto
import com.example.data.db.AppDatabase
import com.example.data.db.FavoriteCategory
import com.example.data.db.FavoriteImage
import com.example.data.db.Settings
import com.example.data.repository.CURATED_TOPICS
import com.example.data.repository.CategoryRef
import com.example.data.repository.MediaType
import com.example.data.repository.UnsplashFeed
import com.example.data.repository.UnsplashKeyMissingException
import com.example.data.repository.UnsplashRateLimitedException
import com.example.data.repository.UnsplashRateLimiter
import com.example.data.repository.WallpaperRepository
import com.example.data.repository.buildBackupJson
import com.example.data.repository.parseBackupJson
import com.example.data.repository.toFavorite
import com.example.data.repository.toPhoto
import com.example.data.repository.toRef
import com.example.data.worker.WallpaperWorker
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    object Idle : UiState<Nothing>
    object Loading : UiState<Nothing>
    data class Success<out T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

/** Friendly text for Unsplash failures; the hourly limit gets a "resets in N min" hint. */
fun unsplashErrorMessage(e: Throwable, fallback: String): String = when (e) {
    is UnsplashKeyMissingException -> e.message ?: fallback
    is UnsplashRateLimitedException ->
        "Unsplash hourly limit reached. Resets in ${((e.retryAfterSeconds + 59) / 60).coerceAtLeast(1)} min."
    else -> e.message ?: fallback
}

class WallpaperViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val feed = UnsplashFeed.shared
    private val repository = WallpaperRepository(
        feed,
        database.categoryDao(),
        database.imageDao(),
        database.settingsDao()
    )

    // --- State Streams ---

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    // Latest-wins loaders (see Browsers.kt): no stale responses, no retry loops.
    private val explore = ExploreBrowser(viewModelScope, { settings.value.allowLandscape }) { ref, landscape ->
        feed.loadPage(ref, 1, "latest", landscape)
    }
    private val detail = DetailBrowser(
        viewModelScope,
        { settings.value.allowLandscape },
        { ref, page, order, landscape -> feed.loadPage(ref, page, order, landscape) },
        { _uiMessage.value = it }
    )

    /** Photos currently shown on Explore for [exploreCategory]. */
    val searchState: StateFlow<UiState<List<UnsplashPhoto>>> = explore.state
    val exploreCategory: StateFlow<CategoryRef> = explore.category

    private val _topics = MutableStateFlow<List<UnsplashTopicDto>>(CURATED_TOPICS)
    val topics: StateFlow<List<UnsplashTopicDto>> = _topics.asStateFlow()

    /** Hourly request quota (N/50) as reported by Unsplash, for the indicator in the UI. */
    val quota: StateFlow<QuotaState> = UnsplashRateLimiter.quota

    private val _quotaChecking = MutableStateFlow(false)
    val quotaChecking: StateFlow<Boolean> = _quotaChecking.asStateFlow()

    /** Settings "Check now": one request to read the current limit. Never runs on its own. */
    fun checkQuota() {
        if (_quotaChecking.value) return
        _quotaChecking.value = true
        viewModelScope.launch {
            try {
                feed.probeQuota()
            } catch (e: Exception) {
                _uiMessage.value = unsplashErrorMessage(e, "Could not check the limit. Check your connection.")
            } finally {
                _quotaChecking.value = false
            }
        }
    }

    // Category Detail Screen States
    val detailCategory: StateFlow<CategoryRef?> = detail.category
    val detailOrder: StateFlow<String> = detail.order
    val detailPhotos: StateFlow<List<UnsplashPhoto>> = detail.photos
    val detailLoading: StateFlow<Boolean> = detail.isLoading
    val detailError: StateFlow<String?> = detail.error
    val detailCooldown: StateFlow<Int> = detail.cooldownSeconds

    val favoriteCategories: StateFlow<List<FavoriteCategory>> = repository.getFavoriteCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteImages: StateFlow<List<FavoriteImage>> = repository.getFavoriteImages()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<Settings> = repository.getSettingsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Settings())

    private val _isRotating = MutableStateFlow(false)
    val isRotating: StateFlow<Boolean> = _isRotating.asStateFlow()

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    init {
        viewModelScope.launch { _topics.value = feed.loadTopics() }
        viewModelScope.launch {
            // `settings` still holds its default until the DB emits; wait for the saved rule before the first load.
            repository.getSettingsFlow().first()
            explore.browse(explore.category.value)
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    /** Explore: load the first page of a topic or keyword. */
    fun browse(category: CategoryRef) = explore.browse(category)

    fun search(keyword: String) {
        val q = keyword.trim()
        if (q.isEmpty()) return
        explore.browse(CategoryRef("search", q, explore.category.value.media))
    }

    fun setExploreMedia(media: MediaType) {
        val current = explore.category.value
        if (current.media == media) return
        explore.browse(current.copy(media = media))
    }

    fun toggleCategoryFavorite(ref: CategoryRef, isFav: Boolean) {
        viewModelScope.launch {
            if (isFav) {
                repository.removeFavoriteCategory(ref.slug)
                _uiMessage.value = "Removed ${ref.label} from favorites."
            } else {
                repository.addFavoriteCategory(ref)
                _uiMessage.value = "Added ${ref.label} to favorites."
            }
        }
    }

    fun toggleImageFavorite(photo: UnsplashPhoto, isFav: Boolean) {
        viewModelScope.launch {
            if (isFav) {
                repository.removeFavoriteImage(photo.id)
                _uiMessage.value = "Image removed from favorites."
            } else {
                repository.addFavoriteImage(photo.toFavorite())
                _uiMessage.value = "Saved image to favorites!"
            }
        }
    }

    fun toggleFavImageFavorite(image: FavoriteImage, isFav: Boolean) {
        viewModelScope.launch {
            if (isFav) {
                repository.removeFavoriteImage(image.id)
                _uiMessage.value = "Image removed from favorites."
            } else {
                repository.addFavoriteImage(image)
                _uiMessage.value = "Saved image to favorites!"
            }
        }
    }

    fun toggleCurrentWallpaperFavorite(url: String, isCurrentlyFav: Boolean) {
        viewModelScope.launch {
            if (isCurrentlyFav) {
                // Determine ID by looking for the matching URL
                val existing = favoriteImages.value.find { it.url == url }
                if (existing != null) {
                    repository.removeFavoriteImage(existing.id)
                    _uiMessage.value = "Image removed from favorites."
                }
            } else {
                repository.addFavoriteImage(
                    FavoriteImage(
                        id = "auto_${url.hashCode()}",
                        title = "Auto-Rotated Wallpaper",
                        subreddit = settings.value.currentWallpaperSubreddit.ifBlank { "auto" },
                        url = url,
                        thumbnailUrl = url
                    )
                )
                _uiMessage.value = "Saved image to favorites!"
            }
        }
    }

    fun updateSettings(newSettings: Settings) {
        val oldSettings = settings.value
        val needsReset = newSettings.preferredScheduleHour != oldSettings.preferredScheduleHour ||
                newSettings.preferredScheduleMinute != oldSettings.preferredScheduleMinute ||
                newSettings.intervalHours != oldSettings.intervalHours ||
                newSettings.isRotationEnabled != oldSettings.isRotationEnabled ||
                newSettings.onlyWifi != oldSettings.onlyWifi
        viewModelScope.launch {
            repository.saveSettings(newSettings)
            if (newSettings.allowLandscape != oldSettings.allowLandscape) {
                // Cached pages and what is on screen were filtered with the old rule. The new value is
                // already stored (and settings.value follows), so reload only now.
                feed.clearCache()
                explore.reload()
                if (detail.category.value != null) detail.refresh()
            }
            WallpaperWorker.scheduleWallpaperWorker(getApplication(), newSettings, resetSchedule = needsReset)
        }
    }

    fun triggerImmediateRotation() {
        viewModelScope.launch {
            _isRotating.value = true
            _uiMessage.value = "Rotating wallpaper..."
            val success = repository.rotateWallpaper(getApplication())
            _isRotating.value = false
            if (success) {
                _uiMessage.value = "Wallpaper updated successfully!"
                // Reschedule background rotation worker so that the next execution is pushed exactly one interval (e.g., 24h) from now.
                WallpaperWorker.scheduleWallpaperWorker(getApplication(), settings.value, resetSchedule = true)
            } else if (UnsplashRateLimiter.secondsRemaining() > 0) {
                val mins = ((UnsplashRateLimiter.secondsRemaining() + 59) / 60).coerceAtLeast(1)
                _uiMessage.value = "Unsplash hourly limit reached. Resets in $mins min."
            } else if (!com.example.data.api.UnsplashService.isConfigured(com.example.BuildConfig.UNSPLASH_ACCESS_KEY) &&
                settings.value.wallpaperSource != 1) {
                _uiMessage.value = "Unsplash key not configured. Add UNSPLASH_ACCESS_KEY to local.properties and rebuild."
            } else {
                _uiMessage.value = "Could not update. Verify your internet status & wallpapers source!"
            }
        }
    }

    fun blockCurrentWallpaper() {
        val currentUrl = settings.value.currentWallpaperUrl
        if (currentUrl.isEmpty()) return
        
        val blockedList = settings.value.blockedUrls.split(",").filter { it.isNotBlank() }.toMutableList()
        if (!blockedList.contains(currentUrl)) {
            blockedList.add(currentUrl)
        }
        val newBlockedString = blockedList.joinToString(",")
        
        viewModelScope.launch {
            repository.saveSettings(settings.value.copy(blockedUrls = newBlockedString))
            _uiMessage.value = "Wallpaper skipped and added to bin."
            triggerImmediateRotation()
        }
    }

    fun enterCategoryDetail(ref: CategoryRef) = detail.open(ref)

    fun exitCategoryDetail() = detail.close()

    fun setDetailOrder(order: String) = detail.setOrder(order)

    /** Photos <-> Illustrations switch inside the detail view. */
    fun setDetailMedia(media: MediaType) = detail.setMedia(media)

    /** User-initiated hard refresh: drops cached pages and re-fetches the first page. */
    fun refreshDetail() {
        feed.clearCache()
        detail.refresh()
    }

    fun loadMoreDetailPhotos() = detail.loadMore()

    fun clearUiMessage() {
        _uiMessage.value = null
    }

    /**
     * Records a manually-set wallpaper so the Scheduler screen shows it as the current
     * wallpaper, matching what automatic rotation records, prepends it to history (capped
     * at 10) and sends Unsplash's required download ping.
     */
    fun setCurrentWallpaper(photo: UnsplashPhoto) {
        if (photo.fullUrl.isBlank()) return
        feed.trackDownload(photo)
        viewModelScope.launch {
            val current = settings.value
            val newHistory = (listOf(photo.fullUrl) + current.historyUrls.split(",").filter { it.isNotBlank() })
                .distinct()
                .take(10)
                .joinToString(",")
            repository.saveSettings(
                current.copy(
                    currentWallpaperUrl = photo.fullUrl,
                    currentWallpaperSubreddit = photo.category,
                    lastUpdateTime = System.currentTimeMillis(),
                    historyUrls = newHistory
                )
            )
        }
    }

    private fun scheduleWallpaperWorker(settings: Settings, resetSchedule: Boolean = false) {
        WallpaperWorker.scheduleWallpaperWorker(getApplication(), settings, resetSchedule)
    }

    // --- Config Backup & Restore ---

    suspend fun exportConfigJson(): String = buildBackupJson(
        database.settingsDao().getSettings() ?: Settings(),
        database.categoryDao().getFavoriteCategoriesList(),
        database.imageDao().getFavoriteImagesList()
    )

    suspend fun importConfigJson(jsonString: String): Boolean {
        return try {
            val current = database.settingsDao().getSettings() ?: Settings()
            val parsed = parseBackupJson(jsonString, current) ?: return false
            parsed.settings?.let { database.settingsDao().saveSettings(it) }
            parsed.categories.forEach { database.categoryDao().insertCategory(it) }
            parsed.images.forEach { database.imageDao().insertImage(it) }
            true
        } catch (e: Exception) {
            Log.e("BackupRestore", "Failed to import JSON config: ${e.message}", e)
            false
        }
    }

    fun exportBackup(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val json = exportConfigJson()
                onResult(json)
            } catch (e: Exception) {
                Log.e("BackupRestore", "Failed to export JSON: ${e.message}")
                onResult(null)
            }
        }
    }

    fun importBackup(jsonString: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            val success = importConfigJson(jsonString)
            if (success) {
                val newSettings = database.settingsDao().getSettings() ?: Settings()
                WallpaperWorker.scheduleWallpaperWorker(getApplication(), newSettings, resetSchedule = true)
                onSuccess()
            } else {
                onError("Invalid or corrupted backup file format.")
            }
        }
    }
}
