package com.example.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.*
import com.example.data.api.RedditPost
import com.example.data.api.mediumImageUrl
import com.example.data.api.RedditService
import com.example.data.db.AppDatabase
import com.example.data.db.FavoriteImage
import com.example.data.db.Settings
import com.example.data.repository.WallpaperRepository
import com.example.data.worker.WallpaperWorker
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

sealed interface UiState<out T> {
    object Idle : UiState<Nothing>
    object Loading : UiState<Nothing>
    data class Success<out T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

class WallpaperViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val redditService = RedditService.create()
    private val repository = WallpaperRepository(
        redditService,
        database.subredditDao(),
        database.imageDao(),
        database.settingsDao()
    )

    // --- State Streams ---
    
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchState = MutableStateFlow<UiState<List<RedditPost>>>(UiState.Idle)
    val searchState: StateFlow<UiState<List<RedditPost>>> = _searchState.asStateFlow()

    private val _trendingSubreddits = MutableStateFlow<List<String>>(
        listOf("wallpaper", "Amoledbackgrounds", "Illustration", "DigitalArt", "space")
    )
    val trendingSubreddits: StateFlow<List<String>> = _trendingSubreddits.asStateFlow()

    // Subreddit Detail Screen States
    private val _detailSubreddit = MutableStateFlow<String?>(null)
    val detailSubreddit: StateFlow<String?> = _detailSubreddit.asStateFlow()

    private val _detailSort = MutableStateFlow("newest") // newest, oldest, hot, top
    val detailSort: StateFlow<String> = _detailSort.asStateFlow()

    private val _detailPosts = MutableStateFlow<List<RedditPost>>(emptyList())
    val detailPosts: StateFlow<List<RedditPost>> = _detailPosts.asStateFlow()

    private val _detailLoading = MutableStateFlow(false)
    val detailLoading: StateFlow<Boolean> = _detailLoading.asStateFlow()

    private val _detailError = MutableStateFlow<String?>(null)
    val detailError: StateFlow<String?> = _detailError.asStateFlow()

    private var detailAfterCursor: String? = null
    private var detailHasMore = true

    val favoriteSubreddits: StateFlow<List<com.example.data.db.FavoriteSubreddit>> = repository.getFavoriteSubreddits()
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
        // Initial search for default wallpapers
        searchSubreddit("wallpaper")
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun searchSubreddit(subredditName: String) {
        if (subredditName.isBlank()) return
        
        // Fetch related subreddits dynamically
        viewModelScope.launch {
            try {
                val related = repository.searchRelatedSubreddits(subredditName)
                if (related.isNotEmpty()) {
                    _trendingSubreddits.value = related
                }
            } catch (e: Exception) {
                Log.e("WallpaperViewModel", "Error fetching related subreddits: ${e.message}")
            }
        }

        viewModelScope.launch {
            _searchState.value = UiState.Loading
            try {
                val posts = repository.getSubredditPosts(subredditName)
                if (posts.isEmpty()) {
                    _searchState.value = UiState.Error("No image posts found. Please verify the subreddit's name and spelling.")
                } else {
                    _searchState.value = UiState.Success(posts)
                }
            } catch (e: Exception) {
                Log.e("WallpaperViewModel", "Error searching subreddit: ${e.message}")
                _searchState.value = UiState.Error(e.message ?: "Failed to load r/$subredditName. Please try again.")
            }
        }
    }

    fun toggleSubredditFavorite(name: String, displayName: String, isFav: Boolean) {
        viewModelScope.launch {
            if (isFav) {
                repository.removeFavoriteSubreddit(name)
                _uiMessage.value = "Removed r/$displayName from favorite subreddits."
            } else {
                repository.addFavoriteSubreddit(name, displayName)
                _uiMessage.value = "Added r/$displayName to favorite subreddits."
            }
        }
    }

    fun toggleImageFavorite(post: RedditPost, isFav: Boolean) {
        viewModelScope.launch {
            if (isFav) {
                repository.removeFavoriteImage(post.id)
                _uiMessage.value = "Image removed from favorites."
            } else {
                repository.addFavoriteImage(
                    FavoriteImage(
                        id = post.id,
                        title = post.title.orEmpty(),
                        subreddit = post.subreddit.orEmpty(),
                        url = post.url.orEmpty(),
                        thumbnailUrl = post.mediumImageUrl
                    )
                )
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
                        subreddit = "auto",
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

    fun enterSubredditDetail(subreddit: String) {
        _detailSubreddit.value = subreddit
        _detailSort.value = "newest"
        _detailPosts.value = emptyList()
        _detailError.value = null
        detailAfterCursor = null
        detailHasMore = true
        loadMoreDetailPosts(reset = true)
    }

    fun exitSubredditDetail() {
        _detailSubreddit.value = null
        _detailPosts.value = emptyList()
    }

    fun setDetailSort(sort: String) {
        if (_detailSort.value == sort) return
        _detailSort.value = sort
        _detailPosts.value = emptyList()
        detailAfterCursor = null
        detailHasMore = true
        loadMoreDetailPosts(reset = true)
    }

    fun loadMoreDetailPosts(reset: Boolean = false) {
        val sub = _detailSubreddit.value ?: return
        if (_detailLoading.value) return
        if (!reset && !detailHasMore) return

        _detailLoading.value = true
        _detailError.value = null

        viewModelScope.launch {
            try {
                val redditSort = when (_detailSort.value) {
                    "newest", "oldest" -> "new"
                    "hot" -> "hot"
                    "top" -> "top"
                    else -> "new"
                }

                val limit = 20
                val result = repository.getSubredditPostsSorted(
                    subreddit = sub,
                    sort = redditSort,
                    limit = limit,
                    after = if (reset) null else detailAfterCursor
                )

                val fetchedPosts = result.posts
                detailAfterCursor = result.after
                detailHasMore = result.after != null

                val currentList = if (reset) emptyList() else _detailPosts.value
                val combined = currentList + fetchedPosts
                
                val finalSorted = when (_detailSort.value) {
                    "newest" -> combined.sortedByDescending { it.created_utc ?: 0.0 }
                    "oldest" -> combined.sortedBy { it.created_utc ?: 0.0 }
                    "hot" -> combined.sortedByDescending { it.score ?: 0 }
                    "top" -> combined.sortedByDescending { it.score ?: 0 }
                    else -> combined
                }

                _detailPosts.value = finalSorted.distinctBy { it.id }
            } catch (e: Exception) {
                Log.e("WallpaperViewModel", "Error leading detail posts: ${e.message}")
                if (_detailPosts.value.isEmpty()) {
                    _detailError.value = e.message ?: "Failed loading photos"
                }
            } finally {
                _detailLoading.value = false
            }
        }
    }

    fun clearUiMessage() {
        _uiMessage.value = null
    }

    private fun scheduleWallpaperWorker(settings: Settings, resetSchedule: Boolean = false) {
        WallpaperWorker.scheduleWallpaperWorker(getApplication(), settings, resetSchedule)
    }

    // --- Config Backup & Restore ---

    suspend fun exportConfigJson(): String {
        val settingsObj = database.settingsDao().getSettings() ?: Settings()
        val subreddits = database.subredditDao().getFavoriteSubredditsList()
        val images = database.imageDao().getFavoriteImagesList()

        val root = org.json.JSONObject()

        // Settings
        val settingsJson = org.json.JSONObject().apply {
            put("isRotationEnabled", settingsObj.isRotationEnabled)
            put("intervalHours", settingsObj.intervalHours)
            put("onlyWifi", settingsObj.onlyWifi)
            put("onlyLightBackgrounds", settingsObj.onlyLightBackgrounds)
            put("wallpaperTarget", settingsObj.wallpaperTarget)
            put("themePreference", settingsObj.themePreference)
            put("wallpaperSource", settingsObj.wallpaperSource)
            put("historyUrls", settingsObj.historyUrls)
            put("blockedUrls", settingsObj.blockedUrls)
            put("preferredScheduleHour", settingsObj.preferredScheduleHour)
            put("preferredScheduleMinute", settingsObj.preferredScheduleMinute)
        }
        root.put("settings", settingsJson)

        // Subreddits
        val subredditsArray = org.json.JSONArray()
        for (sub in subreddits) {
            val subJson = org.json.JSONObject().apply {
                put("name", sub.name)
                put("displayName", sub.displayName)
                put("addedAt", sub.addedAt)
            }
            subredditsArray.put(subJson)
        }
        root.put("favoriteSubreddits", subredditsArray)

        // Images
        val imagesArray = org.json.JSONArray()
        for (img in images) {
            val imgJson = org.json.JSONObject().apply {
                put("id", img.id)
                put("title", img.title)
                put("subreddit", img.subreddit)
                put("url", img.url)
                put("thumbnailUrl", img.thumbnailUrl)
                put("addedAt", img.addedAt)
            }
            imagesArray.put(imgJson)
        }
        root.put("favoriteImages", imagesArray)

        return root.toString(4)
    }

    suspend fun importConfigJson(jsonString: String): Boolean {
        return try {
            val root = org.json.JSONObject(jsonString)

            // 1. Parse Settings
            val settingsJson = root.optJSONObject("settings")
            if (settingsJson != null) {
                val currentSettings = database.settingsDao().getSettings() ?: Settings()
                val importedSettings = Settings(
                    id = 1,
                    isRotationEnabled = settingsJson.optBoolean("isRotationEnabled", currentSettings.isRotationEnabled),
                    intervalHours = settingsJson.optInt("intervalHours", currentSettings.intervalHours),
                    onlyWifi = settingsJson.optBoolean("onlyWifi", currentSettings.onlyWifi),
                    onlyLightBackgrounds = settingsJson.optBoolean("onlyLightBackgrounds", currentSettings.onlyLightBackgrounds),
                    wallpaperTarget = settingsJson.optInt("wallpaperTarget", currentSettings.wallpaperTarget),
                    themePreference = settingsJson.optInt("themePreference", currentSettings.themePreference),
                    wallpaperSource = settingsJson.optInt("wallpaperSource", currentSettings.wallpaperSource),
                    historyUrls = settingsJson.optString("historyUrls", currentSettings.historyUrls),
                    blockedUrls = settingsJson.optString("blockedUrls", currentSettings.blockedUrls),
                    preferredScheduleHour = settingsJson.optInt("preferredScheduleHour", currentSettings.preferredScheduleHour),
                    preferredScheduleMinute = settingsJson.optInt("preferredScheduleMinute", currentSettings.preferredScheduleMinute),
                    // Keep current runtimes so we don't disrupt rotation or background state unless needed
                    lastUpdateTime = currentSettings.lastUpdateTime,
                    currentWallpaperUrl = currentSettings.currentWallpaperUrl,
                    currentWallpaperSubreddit = currentSettings.currentWallpaperSubreddit
                )
                database.settingsDao().saveSettings(importedSettings)
            }

            // 2. Parse Subreddits
            val subredditsArray = root.optJSONArray("favoriteSubreddits")
            if (subredditsArray != null) {
                for (i in 0 until subredditsArray.length()) {
                    val subJson = subredditsArray.optJSONObject(i) ?: continue
                    val name = subJson.optString("name")
                    val displayName = subJson.optString("displayName")
                    if (name.isNotEmpty() && displayName.isNotEmpty()) {
                        val addedAt = subJson.optLong("addedAt", System.currentTimeMillis())
                        database.subredditDao().insertSubreddit(
                            com.example.data.db.FavoriteSubreddit(name = name, displayName = displayName, addedAt = addedAt)
                        )
                    }
                }
            }

            // 3. Parse Images
            val imagesArray = root.optJSONArray("favoriteImages")
            if (imagesArray != null) {
                for (i in 0 until imagesArray.length()) {
                    val imgJson = imagesArray.optJSONObject(i) ?: continue
                    val id = imgJson.optString("id")
                    val title = imgJson.optString("title")
                    val subreddit = imgJson.optString("subreddit")
                    val url = imgJson.optString("url")
                    val thumbnailUrl = imgJson.optString("thumbnailUrl")
                    if (id.isNotEmpty() && url.isNotEmpty()) {
                        val addedAt = imgJson.optLong("addedAt", System.currentTimeMillis())
                        database.imageDao().insertImage(
                            FavoriteImage(
                                id = id,
                                title = title,
                                subreddit = subreddit,
                                url = url,
                                thumbnailUrl = thumbnailUrl,
                                addedAt = addedAt
                            )
                        )
                    }
                }
            }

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
