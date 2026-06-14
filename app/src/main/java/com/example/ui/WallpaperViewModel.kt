package com.example.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.*
import com.example.data.api.RedditPost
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
                        thumbnailUrl = post.thumbnail.orEmpty()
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

    fun updateSettings(newSettings: Settings) {
        viewModelScope.launch {
            repository.saveSettings(newSettings)
            scheduleWallpaperWorker(newSettings)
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
            } else {
                _uiMessage.value = "Could not update. Verify your internet status & wallpapers source!"
            }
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
                detailHasMore = result.after != null && fetchedPosts.isNotEmpty()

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

    private fun scheduleWallpaperWorker(settings: Settings) {
        val context = getApplication<Application>()
        val workManager = WorkManager.getInstance(context)

        if (!settings.isRotationEnabled) {
            workManager.cancelUniqueWork("RedditWallpaperRotation")
            Log.d("WallpaperScheduler", "Scheduled periodic task cancelled.")
            return
        }

        val networkType = if (settings.onlyWifi) {
            NetworkType.UNMETERED
        } else {
            NetworkType.CONNECTED
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .build()

        // Schedules: every 2, 4, 6, 12, 24, 48 hours
        val periodicWorkRequest = PeriodicWorkRequestBuilder<WallpaperWorker>(
            settings.intervalHours.toLong(), TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            "RedditWallpaperRotation",
            ExistingPeriodicWorkPolicy.UPDATE,
            periodicWorkRequest
        )
        Log.d("WallpaperScheduler", "Periodic task scheduled! Every ${settings.intervalHours}h, Wifi: ${settings.onlyWifi}")
    }
}
