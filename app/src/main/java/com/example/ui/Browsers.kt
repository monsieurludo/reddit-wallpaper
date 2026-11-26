package com.example.ui

import com.example.data.api.UnsplashPage
import com.example.data.api.UnsplashPhoto
import com.example.data.repository.CategoryRef
import com.example.data.repository.MediaType
import com.example.data.repository.UnsplashRateLimitedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Explore tab loader. Only the LATEST browse() may publish: a slow earlier response is
 * cancelled, so the header and the grid can never disagree.
 */
class ExploreBrowser(
    private val scope: CoroutineScope,
    private val allowLandscape: () -> Boolean,
    initial: CategoryRef = CategoryRef("topic", "wallpapers", MediaType.PHOTOS),
    private val load: suspend (CategoryRef, Boolean) -> UnsplashPage
) {
    private val _state = MutableStateFlow<UiState<List<UnsplashPhoto>>>(UiState.Idle)
    val state: StateFlow<UiState<List<UnsplashPhoto>>> = _state.asStateFlow()

    private val _category = MutableStateFlow(initial)
    val category: StateFlow<CategoryRef> = _category.asStateFlow()

    private var generation = 0
    private var job: Job? = null

    fun browse(ref: CategoryRef) {
        _category.value = ref
        job?.cancel()
        val gen = ++generation
        _state.value = UiState.Loading
        job = scope.launch {
            try {
                val page = load(ref, allowLandscape())
                if (gen != generation) return@launch
                _state.value = if (page.photos.isEmpty()) {
                    UiState.Error("No wallpapers found in ${ref.label} that match your quality settings.")
                } else UiState.Success(page.photos)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                _state.value = UiState.Error(unsplashErrorMessage(e, "Failed to load ${ref.label}."))
            }
        }
    }

    /** Re-run the current category (e.g. after the quality rules changed). */
    fun reload() = browse(_category.value)
}

/**
 * Paged detail browser. Every restart (open / order / media / refresh / close) bumps a
 * generation and cancels the in-flight load, so a stale response can never land in a
 * different category's grid. A failed or empty load-more STOPS paging (and tells the user
 * once) instead of re-firing from the infinite-scroll trigger.
 */
class DetailBrowser(
    private val scope: CoroutineScope,
    private val allowLandscape: () -> Boolean,
    private val load: suspend (CategoryRef, Int, String, Boolean) -> UnsplashPage,
    private val notify: (String) -> Unit
) {
    private val _category = MutableStateFlow<CategoryRef?>(null)
    val category: StateFlow<CategoryRef?> = _category.asStateFlow()
    private val _order = MutableStateFlow("latest")
    val order: StateFlow<String> = _order.asStateFlow()
    private val _photos = MutableStateFlow<List<UnsplashPhoto>>(emptyList())
    val photos: StateFlow<List<UnsplashPhoto>> = _photos.asStateFlow()
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _cooldown = MutableStateFlow(0)
    val cooldownSeconds: StateFlow<Int> = _cooldown.asStateFlow()

    private var page = 0
    private var hasMore = true
    private var generation = 0
    private var job: Job? = null
    private var cooldownJob: Job? = null

    fun open(ref: CategoryRef) {
        _category.value = ref
        _order.value = "latest"
        _error.value = null
        restart()
    }

    fun close() {
        generation++
        job?.cancel(); job = null
        cooldownJob?.cancel(); cooldownJob = null
        _category.value = null
        _photos.value = emptyList()
        _error.value = null
        _cooldown.value = 0
        _isLoading.value = false
        page = 0
        hasMore = true
    }

    fun setOrder(order: String) {
        if (_order.value == order) return
        _order.value = order
        _error.value = null
        restart()
    }

    fun setMedia(media: MediaType) {
        val current = _category.value ?: return
        if (current.media == media) return
        _category.value = current.copy(media = media)
        _error.value = null
        restart()
    }

    /** Hard refresh / retry of the first page. No-op when the browser is closed. */
    fun refresh() {
        if (_category.value == null) return
        _error.value = null
        restart()
    }

    fun loadMore() {
        if (_category.value == null || _isLoading.value || !hasMore) return
        fetch(reset = false)
    }

    private fun restart() {
        cooldownJob?.cancel(); cooldownJob = null
        _cooldown.value = 0
        _photos.value = emptyList()
        page = 0
        hasMore = true
        fetch(reset = true)
    }

    private fun fetch(reset: Boolean) {
        val ref = _category.value ?: return
        val order = _order.value
        if (reset) {
            generation++
            job?.cancel()
        }
        val gen = generation
        _isLoading.value = true
        _error.value = null
        job = scope.launch {
            try {
                val result = load(ref, page + 1, order, allowLandscape())
                if (gen != generation) return@launch
                // Trust the page the feed reports: it may have skipped a fully filtered page.
                page = result.page
                // An empty page ends paging: the scroll trigger must not keep asking.
                hasMore = result.hasMore && result.photos.isNotEmpty()
                val combined = (if (reset) result.photos else _photos.value + result.photos).distinctBy { it.id }
                _photos.value = combined
                if (combined.isEmpty()) {
                    _error.value = "No wallpapers found in ${ref.label} that match your quality settings."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                hasMore = false
                val message = unsplashErrorMessage(e, "Failed loading photos")
                if (_photos.value.isEmpty()) {
                    _error.value = message
                    if (e is UnsplashRateLimitedException) startCooldown(e.retryAfterSeconds)
                } else {
                    notify(message)
                }
            } finally {
                if (gen == generation) _isLoading.value = false
            }
        }
    }

    /** Counts down to the quota reset, then retries the first page once. */
    private fun startCooldown(seconds: Int) {
        cooldownJob?.cancel()
        val gen = generation
        cooldownJob = scope.launch {
            var remaining = seconds.coerceAtLeast(1)
            while (remaining > 0) {
                _cooldown.value = remaining
                delay(1000)
                remaining--
            }
            _cooldown.value = 0
            if (gen == generation && _category.value != null && _photos.value.isEmpty()) {
                _error.value = null
                cooldownJob = null
                restart()
            }
        }
    }
}
