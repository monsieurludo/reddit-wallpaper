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

    // Seconds remaining on Reddit's rate-limit cooldown; 0 when clear. Drives the
    // live "retry in Ns" countdown on the detail screen and an auto-retry at zero.
    private val _detailCooldown = MutableStateFlow(0)
    val detailCooldown: StateFlow<Int> = _detailCooldown.asStateFlow()
    private var cooldownJob: kotlinx.coroutines.Job? = null

    private var detailAfterCursor: String? = null
    private var detailHasMore = true

    // In-memory browse cache so flipping filters / re-opening a subreddit reuses
    // already-fetched posts instead of hammering Reddit (the source of the 429s).
    // Keyed by "subreddit|sort". This ONLY affects browsing — the wallpaper rotation
    // path (rotateWallpaper) never touches this cache and always fetches fresh.
    // Cleared by refreshDetail() when the user explicitly wants the latest.
    private data class CachedPage(val posts: List<RedditPost>, val after: String?, val hasMore: Boolean)
    private val detailCache = mutableMapOf<String, CachedPage>()
    private fun cacheKey(sub: String, sort: String) = "$sub|$sort"

    val favoriteSubreddits: StateFlow<List<com.example.data.db.FavoriteSubreddit>> = repository.getFavoriteSubreddits()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteImages: StateFlow<List<FavoriteImage>> = repository.getFavoriteImages()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<Settings> = repository.getSettingsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Settings())

    private val _isRotating = MutableStateFlow(false)
    val isRotating: StateFlow<Boolean> = _isRotating.asStateFlow()

    // Seconds remaining on a MANUAL rotation's rate-limit wait (Scheduler button).
    // Rendered as a persistent, in-place banner (no per-second Toast flicker); 0 = hidden.
    // The user can also swipe it away, which sets [rotationCountdownDismissed].
    private val _rotationCountdown = MutableStateFlow(0)
    val rotationCountdown: StateFlow<Int> = _rotationCountdown.asStateFlow()
    private val _rotationCountdownDismissed = MutableStateFlow(false)
    val rotationCountdownDismissed: StateFlow<Boolean> = _rotationCountdownDismissed.asStateFlow()

    fun dismissRotationCountdown() {
        _rotationCountdownDismissed.value = true
    }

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

        // NOTE: We deliberately do NOT fetch "related subreddits" via search.rss here.
        // That extra call fired on every search, retried on 429, and burned most of
        // Reddit's ~10 req/min unauthenticated quota — starving the real fetch below
        // and causing the intermittent "No pictures found". The static trending list
        // is used instead.

        viewModelScope.launch {
            _searchState.value = UiState.Loading
            try {
                val posts = repository.getSubredditPosts(subredditName)
                if (posts.isEmpty()) {
                    _searchState.value = UiState.Error("No image posts found. Please verify the subreddit's name and spelling.")
                } else {
                    _searchState.value = UiState.Success(posts)
                }
            } catch (e: com.example.data.repository.RedditRateLimitedException) {
                Log.w("WallpaperViewModel", "Rate limited searching r/$subredditName")
                _searchState.value = UiState.Error("Reddit is busy right now (rate limit). Wait a moment and tap search again.")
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
            _rotationCountdownDismissed.value = false

            // If Reddit's per-IP window is already closed, count down via a PERSISTENT
            // in-place banner (rotationCountdown) rather than re-firing a Toast every
            // second (which caused the flicker). The user can swipe the banner away.
            // "Saved Pics" (wallpaperSource == 1) never touches Reddit, so it must not
            // wait on Reddit's rate-limit window: update immediately from a random favourite.
            val usesReddit = settings.value.wallpaperSource != 1
            var wait = if (usesReddit) com.example.data.repository.RedditRateLimiter.secondsRemaining() else 0
            while (wait > 0 && !_rotationCountdownDismissed.value) {
                _rotationCountdown.value = wait
                kotlinx.coroutines.delay(1000)
                wait--
            }
            _rotationCountdown.value = 0

            _uiMessage.value = "Rotating wallpaper..."
            val success = repository.rotateWallpaper(getApplication())
            _isRotating.value = false
            if (success) {
                _uiMessage.value = "Wallpaper updated successfully!"
                // Reschedule background rotation worker so that the next execution is pushed exactly one interval (e.g., 24h) from now.
                WallpaperWorker.scheduleWallpaperWorker(getApplication(), settings.value, resetSchedule = true)
            } else if (com.example.data.repository.RedditRateLimiter.secondsRemaining() > 0) {
                _uiMessage.value = "Reddit is rate-limiting right now. Try again in a minute."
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
        _detailError.value = null

        // Reuse the posts Explore ALREADY fetched for this subreddit instead of
        // re-fetching from scratch (which caused a fresh 429 storm). Explore's
        // results are sorted-by-newest image posts, so they seed "newest" directly.
        val searchData = (_searchState.value as? UiState.Success)?.data
        if (!searchData.isNullOrEmpty() &&
            _searchQuery.value.trim().equals(subreddit.trim(), ignoreCase = true)
        ) {
            val sorted = searchData.sortedByDescending { it.created_utc ?: 0.0 }.distinctBy { it.id }
            detailCache[cacheKey(subreddit, "newest")] =
                CachedPage(sorted, after = sorted.lastOrNull()?.id, hasMore = true)
        }

        loadDetailForCurrentSort()
    }

    fun exitSubredditDetail() {
        _detailSubreddit.value = null
        _detailPosts.value = emptyList()
    }

    fun setDetailSort(sort: String) {
        if (_detailSort.value == sort) return
        _detailSort.value = sort
        _detailError.value = null
        loadDetailForCurrentSort()
    }

    /**
     * User-initiated hard refresh: drops the cached page for this subreddit+sort and
     * re-fetches from Reddit. This is the "give me the latest" button.
     */
    fun refreshDetail() {
        val sub = _detailSubreddit.value ?: return
        detailCache.remove(cacheKey(sub, _detailSort.value))
        _detailError.value = null
        loadDetailForCurrentSort()
    }

    /**
     * Loads the current subreddit+sort from cache if present (no network), otherwise
     * fetches fresh. Keeps filter-flipping and re-entry from re-hitting Reddit.
     */
    private fun loadDetailForCurrentSort() {
        val sub = _detailSubreddit.value ?: return
        val cached = detailCache[cacheKey(sub, _detailSort.value)]
        if (cached != null) {
            _detailPosts.value = cached.posts
            detailAfterCursor = cached.after
            detailHasMore = cached.hasMore
            return
        }
        _detailPosts.value = emptyList()
        detailAfterCursor = null
        detailHasMore = true
        loadMoreDetailPosts(reset = true)
    }

    fun loadMoreDetailPosts(reset: Boolean = false) {
        val sub = _detailSubreddit.value ?: return
        if (_detailLoading.value) return
        if (!reset && !detailHasMore) return

        // Proactive throttle: if Reddit already told us the per-IP window is closed,
        // don't fire a request we KNOW will 429 (which only extends the penalty).
        // Show the countdown and auto-retry when it clears.
        val cooldown = com.example.data.repository.RedditRateLimiter.secondsRemaining()
        if (cooldown > 0 && _detailPosts.value.isEmpty()) {
            _detailError.value = "Reddit is busy (rate limit). Retrying automatically…"
            startCooldownThenRetry(cooldown)
            return
        }

        _detailLoading.value = true
        _detailError.value = null

        viewModelScope.launch {
            try {
                val redditSort = when (_detailSort.value) {
                    "newest" -> "new"
                    "hot" -> "hot"
                    else -> "new"
                }

                // Fetch a big page in ONE request rather than many small paged requests —
                // far friendlier to Reddit's ~1-req/30s per-IP limit.
                val limit = 50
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
                    // Real timestamps → true newest-first.
                    "newest" -> combined.sortedByDescending { it.created_utc ?: 0.0 }
                    // Hottest: preserve Reddit's native /hot ranking (the order the
                    // feed arrived in). RSS has no score, so we must NOT re-sort.
                    else -> combined
                }

                val deduped = finalSorted.distinctBy { it.id }
                _detailPosts.value = deduped

                // Cache this page so re-opening / flipping back to this sort avoids Reddit.
                if (deduped.isNotEmpty()) {
                    detailCache[cacheKey(sub, _detailSort.value)] =
                        CachedPage(deduped, detailAfterCursor, detailHasMore)
                }
            } catch (e: com.example.data.repository.RedditRateLimitedException) {
                Log.w("WallpaperViewModel", "Rate limited loading detail posts; retry in ${e.retryAfterSeconds}s")
                if (_detailPosts.value.isEmpty()) {
                    _detailError.value = "Reddit is busy (rate limit). Retrying automatically…"
                    startCooldownThenRetry(e.retryAfterSeconds)
                }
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

    /**
     * Counts down [seconds] (from Reddit's own x-ratelimit-reset), updating
     * [detailCooldown] each second so the UI can show "retry in Ns", then auto-retries
     * the fetch once the window resets. Cancels any prior countdown.
     */
    private fun startCooldownThenRetry(seconds: Int) {
        cooldownJob?.cancel()
        cooldownJob = viewModelScope.launch {
            var remaining = seconds.coerceAtLeast(1)
            while (remaining > 0) {
                _detailCooldown.value = remaining
                kotlinx.coroutines.delay(1000)
                remaining--
            }
            _detailCooldown.value = 0
            // Window should be clear now — retry the current sort (still no cache).
            if (_detailSubreddit.value != null && _detailPosts.value.isEmpty()) {
                _detailError.value = null
                loadMoreDetailPosts(reset = true)
            }
        }
    }

    fun clearUiMessage() {
        _uiMessage.value = null
    }

    /**
     * Records a manually-set wallpaper so the Scheduler screen shows it as the current
     * wallpaper, matching what the automatic rotation records. Also prepends it to the
     * history list (capped at 10) like rotateWallpaper does.
     */
    fun setCurrentWallpaper(url: String, subreddit: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            val current = settings.value
            val newHistory = (listOf(url) + current.historyUrls.split(",").filter { it.isNotBlank() })
                .distinct()
                .take(10)
                .joinToString(",")
            repository.saveSettings(
                current.copy(
                    currentWallpaperUrl = url,
                    currentWallpaperSubreddit = subreddit,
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
