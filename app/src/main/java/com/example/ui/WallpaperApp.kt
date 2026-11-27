package com.example.ui

import android.app.WallpaperManager
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.example.R
import com.example.data.api.QuotaState
import com.example.data.api.UnsplashPhoto
import com.example.data.api.UnsplashTopicDto
import com.example.data.api.attributionUrl
import com.example.data.db.FavoriteCategory
import com.example.data.db.FavoriteImage
import com.example.data.repository.CategoryRef
import com.example.data.repository.MediaType
import com.example.data.repository.toPhoto
import com.example.data.repository.toRef
import kotlinx.coroutines.delay
import com.example.data.db.Settings
import com.example.utils.scaleAndCenterCropBitmap
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperApp(viewModel: WallpaperViewModel) {
    val context = LocalContext.current
    var currentTab by remember { mutableStateOf(0) }

    // Core state observation
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchState by viewModel.searchState.collectAsStateWithLifecycle()
    val exploreCategory by viewModel.exploreCategory.collectAsStateWithLifecycle()
    val topics by viewModel.topics.collectAsStateWithLifecycle()
    val quota by viewModel.quota.collectAsStateWithLifecycle()
    val quotaChecking by viewModel.quotaChecking.collectAsStateWithLifecycle()
    val favoriteCategories by viewModel.favoriteCategories.collectAsStateWithLifecycle()
    val favoriteImages by viewModel.favoriteImages.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isRotating by viewModel.isRotating.collectAsStateWithLifecycle()
    val uiMessage by viewModel.uiMessage.collectAsStateWithLifecycle()

    // Active states and overlays
    val activeDetailCategory by viewModel.detailCategory.collectAsStateWithLifecycle()
    var activeFullViewPhotos by remember { mutableStateOf<List<UnsplashPhoto>>(emptyList()) }
    var fullViewPhotoIndex by remember { mutableStateOf<Int?>(null) }

    if (fullViewPhotoIndex != null) {
        BackHandler {
            fullViewPhotoIndex = null
        }
    } else if (activeDetailCategory != null) {
        BackHandler {
            viewModel.exitCategoryDetail()
        }
    }

    // Handle toast messages
    LaunchedEffect(uiMessage) {
        uiMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearUiMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Wallpaper,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = "Unsplash Wallpapers",
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.testTag("bottom_nav_bar"),
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ) {
                val tabs = listOf(
                    Triple("Explore", Icons.Default.Explore, "nav_explore"),
                    Triple("Favorites", Icons.Default.Favorite, "nav_favorites"),
                    Triple("Scheduler", Icons.Default.Schedule, "nav_scheduler"),
                    Triple("Settings", Icons.Default.Settings, "nav_settings")
                )
                tabs.forEachIndexed { index, (label, icon, tag) ->
                    NavigationBarItem(
                        selected = currentTab == index,
                        onClick = {
                            viewModel.exitCategoryDetail()
                            fullViewPhotoIndex = null
                            currentTab = index
                        },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) },
                        modifier = Modifier.testTag(tag)
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                0 -> ExploreScreen(
                    searchQuery = searchQuery,
                    searchState = searchState,
                    category = exploreCategory,
                    topics = topics,
                    favoriteCategories = favoriteCategories,
                    favoriteImages = favoriteImages,
                    quota = quota,
                    onQueryChange = { viewModel.setSearchQuery(it) },
                    onSearch = { viewModel.search(it) },
                    onBrowse = { ref ->
                        viewModel.setSearchQuery("")
                        viewModel.browse(ref)
                    },
                    onMediaChange = { viewModel.setExploreMedia(it) },
                    onToggleCategory = { ref, isFav -> viewModel.toggleCategoryFavorite(ref, isFav) },
                    onToggleImage = { photo, isFav -> viewModel.toggleImageFavorite(photo, isFav) },
                    onImageClick = { photo ->
                        val list = (searchState as? UiState.Success)?.data ?: emptyList()
                        activeFullViewPhotos = list
                        fullViewPhotoIndex = list.indexOf(photo).coerceAtLeast(0)
                    },
                    onOpenDetail = { viewModel.enterCategoryDetail(it) }
                )
                1 -> FavoritesScreen(
                    favoriteCategories = favoriteCategories,
                    favoriteImages = favoriteImages,
                    onCategoryRemove = { viewModel.toggleCategoryFavorite(it.toRef(), true) },
                    onCategorySelect = { viewModel.enterCategoryDetail(it.toRef()) },
                    onImageClick = { favImage ->
                        activeFullViewPhotos = favoriteImages.map { it.toPhoto() }
                        fullViewPhotoIndex = favoriteImages.indexOf(favImage).coerceAtLeast(0)
                    },
                    onImageRemove = { viewModel.toggleFavImageFavorite(it, true) }
                )
                2 -> SchedulerScreen(
                    settings = settings,
                    isRotating = isRotating,
                    favoriteImages = favoriteImages,
                    onToggleFavoriteUrl = { url, isCurrentlyFav ->
                        viewModel.toggleCurrentWallpaperFavorite(url, isCurrentlyFav)
                    },
                    onSettingsChanged = { viewModel.updateSettings(it) },
                    onForceUpdate = { viewModel.triggerImmediateRotation() },
                    onBlockCurrentWallpaper = { viewModel.blockCurrentWallpaper() }
                )
                3 -> SettingsScreen(
                    settings = settings,
                    quota = quota,
                    quotaChecking = quotaChecking,
                    onCheckQuota = { viewModel.checkQuota() },
                    onSettingsChanged = { viewModel.updateSettings(it) },
                    onExportBackup = { viewModel.exportBackup(it) },
                    onImportBackup = { json, onSuccess, onError -> viewModel.importBackup(json, onSuccess, onError) }
                )
            }

            // Category Detail Screen shown as an overlay on top of the tab, but inside the Scaffold
            activeDetailCategory?.let { ref ->
                val detailOrder by viewModel.detailOrder.collectAsStateWithLifecycle()
                val detailPhotos by viewModel.detailPhotos.collectAsStateWithLifecycle()
                val detailLoading by viewModel.detailLoading.collectAsStateWithLifecycle()
                val detailError by viewModel.detailError.collectAsStateWithLifecycle()
                val detailCooldown by viewModel.detailCooldown.collectAsStateWithLifecycle()

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    CategoryDetailScreen(
                        category = ref,
                        order = detailOrder,
                        photos = detailPhotos,
                        isLoading = detailLoading,
                        error = detailError,
                        cooldownSeconds = detailCooldown,
                        favoriteImages = favoriteImages,
                        onOrderChange = { viewModel.setDetailOrder(it) },
                        onMediaChange = { viewModel.setDetailMedia(it) },
                        onRefresh = { viewModel.refreshDetail() },
                        onLoadMore = { viewModel.loadMoreDetailPhotos() },
                        onBackClick = { viewModel.exitCategoryDetail() },
                        onImageClick = { photo ->
                            activeFullViewPhotos = detailPhotos
                            fullViewPhotoIndex = detailPhotos.indexOf(photo).coerceAtLeast(0)
                        },
                        onToggleFavorite = { photo, isFav ->
                            viewModel.toggleImageFavorite(photo, isFav)
                        }
                    )
                }
            }

            // Full Screen Horizontal Pager Overlay (the bottom menu bar remains visible since we are inside padding)
            fullViewPhotoIndex?.let { index ->
                FullViewPagerScreen(
                    photos = activeFullViewPhotos,
                    initialIndex = index,
                    favoriteImages = favoriteImages,
                    onDismiss = { fullViewPhotoIndex = null },
                    onToggleFavorite = { photo, isFav ->
                        viewModel.toggleImageFavorite(photo, isFav)
                    },
                    onWallpaperSet = { photo -> viewModel.setCurrentWallpaper(photo) }
                )
            }
        }
    }
}

// ========================
// 1. Explore Tab Components
// ========================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExploreScreen(
    searchQuery: String,
    searchState: UiState<List<UnsplashPhoto>>,
    category: CategoryRef,
    topics: List<UnsplashTopicDto>,
    favoriteCategories: List<FavoriteCategory>,
    favoriteImages: List<FavoriteImage>,
    quota: QuotaState,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onBrowse: (CategoryRef) -> Unit,
    onMediaChange: (MediaType) -> Unit,
    onToggleCategory: (CategoryRef, Boolean) -> Unit,
    onToggleImage: (UnsplashPhoto, Boolean) -> Unit,
    onImageClick: (UnsplashPhoto) -> Unit,
    onOpenDetail: (CategoryRef) -> Unit
) {
    // Debounced search-as-you-type (550 ms), skipped when this keyword is already showing.
    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) return@LaunchedEffect
        delay(550)
        if (!(category.type == "search" && category.key.equals(q, ignoreCase = true))) onSearch(q)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        val quotaNow = rememberQuotaNow(quota)
        if (quotaIsLow(quota, quotaNow)) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("quota_banner")
            ) {
                Text(
                    text = quotaLabel(quota, quotaNow),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Search Input Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("category_search_input"),
            label = { Text("Search wallpapers (e.g., misty forest)") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear text")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline
            )
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Photos | Illustrations
        MediaToggle(selected = category.media, onSelect = onMediaChange)

        // Favorites bar (above Editorial Topics)
        if (favoriteCategories.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Favorites",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().testTag("favorites_bar")
            ) {
                items(favoriteCategories) { fav ->
                    val ref = fav.toRef()
                    FilterChip(
                        selected = ref == category,
                        onClick = { onBrowse(ref) },
                        leadingIcon = { Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("${fav.title} · ${if (ref.media == MediaType.ILLUSTRATIONS) "Illus." else "Photos"}") }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Editorial topics
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(
                imageVector = Icons.AutoMirrored.Default.TrendingUp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Editorial Topics",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(topics) { topic ->
                val ref = CategoryRef("topic", topic.slug, category.media)
                FilterChip(
                    selected = category.isTopic && category.key == topic.slug,
                    onClick = { onBrowse(ref) },
                    label = { Text(topic.title) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Header: current category + favorite star; tap for the paged grid
        val isCategoryFav = favoriteCategories.any { it.slug == category.slug }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { onOpenDetail(category) }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Newest first. Tap for the full browser!",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
            IconButton(
                onClick = { onToggleCategory(category, isCategoryFav) },
                modifier = Modifier.testTag("fav_category_toggle")
            ) {
                Icon(
                    imageVector = if (isCategoryFav) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = "Favorite topic or search",
                    tint = if (isCategoryFav) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Image grid / Loading state
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            when (searchState) {
                is UiState.Idle -> {
                    Text(
                        text = "Select a topic or search above to view wallpapers.",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                is UiState.Loading -> {
                    CircularProgressIndicator()
                }
                is UiState.Success -> {
                    ImageGrid(
                        photos = searchState.data,
                        favoriteImages = favoriteImages,
                        onImageClick = onImageClick,
                        onToggleFavorite = onToggleImage
                    )
                }
                is UiState.Error -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = searchState.message,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

/** Photos | Illustrations switch shared by Explore and the detail browser. */
@Composable
fun MediaToggle(selected: MediaType, onSelect: (MediaType) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("media_toggle")) {
        FilterChip(
            selected = selected == MediaType.PHOTOS,
            onClick = { onSelect(MediaType.PHOTOS) },
            label = { Text("Photos") },
            modifier = Modifier.testTag("media_photos")
        )
        FilterChip(
            selected = selected == MediaType.ILLUSTRATIONS,
            onClick = { onSelect(MediaType.ILLUSTRATIONS) },
            label = { Text("Illustrations") },
            modifier = Modifier.testTag("media_illustrations")
        )
    }
}

@Composable
fun ImageGrid(
    photos: List<UnsplashPhoto>,
    favoriteImages: List<FavoriteImage>,
    onImageClick: (UnsplashPhoto) -> Unit,
    onToggleFavorite: (UnsplashPhoto, Boolean) -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(photos) { photo ->
            val isFav = favoriteImages.any { it.id == photo.id }
            ImageGridItem(
                title = photo.title,
                subtitle = photoSubtitle(photo),
                thumbnailUrl = photo.previewUrl,
                isFav = isFav,
                onCardClick = { onImageClick(photo) },
                onFavToggle = { onToggleFavorite(photo, isFav) }
            )
        }
    }
}

/** "Jane Doe · Nov 01, 2026", dropping whichever part is unknown. */
fun photoSubtitle(photo: UnsplashPhoto): String? {
    val date = photo.createdAt?.let {
        android.text.format.DateFormat.format("MMM dd, yyyy", java.util.Date(it.toLong() * 1000)).toString()
    }
    return listOfNotNull(photo.authorName.takeIf { it.isNotBlank() }, date).joinToString(" · ").ifBlank { null }
}

@Composable
fun ImageGridItem(
    title: String,
    subtitle: String? = null,
    thumbnailUrl: String,
    isFav: Boolean,
    onCardClick: () -> Unit,
    onFavToggle: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.75f)
            .clickable(onClick = onCardClick)
            .testTag("wallpaper_grid_card"),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(thumbnailUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Dynamic Dark Gradient on feed bottom to help textual reading
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.5f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                        )
                    )
            )

            // Top action bar for Heart status saving list
            IconButton(
                onClick = onFavToggle,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .size(36.dp)
                    .testTag("favorite_toggle_button")
            ) {
                Icon(
                    imageVector = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Save wallpaper",
                    tint = if (isFav) Color.Red else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Low title display
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ========================
// 2. Favorites Tab Components
// ========================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FavoritesScreen(
    favoriteCategories: List<FavoriteCategory>,
    favoriteImages: List<FavoriteImage>,
    onCategoryRemove: (FavoriteCategory) -> Unit,
    onCategorySelect: (FavoriteCategory) -> Unit,
    onImageClick: (FavoriteImage) -> Unit,
    onImageRemove: (FavoriteImage) -> Unit
) {
    var innerFavTab by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        TabRow(
            selectedTabIndex = innerFavTab,
            containerColor = Color.Transparent,
            modifier = Modifier.fillMaxWidth()
        ) {
            Tab(
                selected = innerFavTab == 0,
                onClick = { innerFavTab = 0 },
                text = { Text("Favorite Topics (${favoriteCategories.size})") }
            )
            Tab(
                selected = innerFavTab == 1,
                onClick = { innerFavTab = 1 },
                text = { Text("Saved Pictures (${favoriteImages.size})") }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (innerFavTab == 0) {
                if (favoriteCategories.isEmpty()) {
                    EmptyFavoritesNotice(
                        title = "No Favorite Topics",
                        desc = "Star a topic or search on the Explore screen so automatic rotation can pull wallpapers from it."
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(favoriteCategories) { fav ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onCategorySelect(fav) },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Default.Explore,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(end = 12.dp)
                                        )
                                        Column {
                                            Text(
                                                text = "${fav.title} · ${if (fav.mediaType == "illustrations") "Illustrations" else "Photos"}",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 16.sp
                                            )
                                            Text(
                                                text = "Tap to browse grid",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onCategoryRemove(fav) }) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (favoriteImages.isEmpty()) {
                    EmptyFavoritesNotice(
                        title = "No saved pictures yet",
                        desc = "Save individual pictures on the Explore screen using the Heart icon to store them here."
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(favoriteImages) { fav ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.75f)
                                    .clickable { onImageClick(fav) },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(LocalContext.current)
                                            .data(fav.thumbnailUrl)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = fav.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .fillMaxHeight(0.35f)
                                            .align(Alignment.BottomCenter)
                                            .background(
                                                Brush.verticalGradient(
                                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))
                                                )
                                            )
                                    )

                                    IconButton(
                                        onClick = { onImageRemove(fav) },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                                            .size(36.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    Text(
                                        text = fav.subreddit,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyFavoritesNotice(title: String, desc: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Outlined.FavoriteBorder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
            modifier = Modifier.size(64.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = desc,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

// ========================
// 3. Scheduler Tab Components
// ========================

private fun formatHour(hour: Int): String {
    val amPm = if (hour >= 12) "PM" else "AM"
    val formattedHour = when {
        hour == 0 -> 12
        hour > 12 -> hour - 12
        else -> hour
    }
    return "$formattedHour:00 $amPm"
}

private fun formatTime(hour: Int, minute: Int): String {
    val formattedHour = String.format(java.util.Locale.getDefault(), "%02d", hour)
    val formattedMinute = String.format(java.util.Locale.getDefault(), "%02d", minute)
    return "$formattedHour:$formattedMinute"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            modifier = Modifier
                .width(IntrinsicSize.Min)
                .height(IntrinsicSize.Min)
                .background(MaterialTheme.colorScheme.surface),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Select Time",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                )
                content()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    dismissButton()
                    Spacer(modifier = Modifier.width(8.dp))
                    confirmButton()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SchedulerScreen(
    settings: Settings,
    isRotating: Boolean,
    favoriteImages: List<FavoriteImage>,
    onToggleFavoriteUrl: (String, Boolean) -> Unit,
    onSettingsChanged: (Settings) -> Unit,
    onForceUpdate: () -> Unit,
    onBlockCurrentWallpaper: () -> Unit
) {
    val intervals = listOf(2, 4, 6, 12, 24, 48)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "Automatic Rotation Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Set background update schedules to automatically rotate wallpapers from your favorite categories.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 4.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Large Status Card with Rotation Switch
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (settings.isRotationEnabled) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            )
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = if (settings.isRotationEnabled) Icons.Default.CloudSync else Icons.Default.SyncDisabled,
                        contentDescription = null,
                        tint = if (settings.isRotationEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Enable Wallpaper Rotation",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (settings.isRotationEnabled) "Updates wallpapers on the set schedule" else "Wallpaper updates are paused",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = settings.isRotationEnabled,
                    onCheckedChange = { onSettingsChanged(settings.copy(isRotationEnabled = it)) },
                    modifier = Modifier.testTag("schedule_toggle_switch")
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Interval selection
        AnimatedVisibility(
            visible = settings.isRotationEnabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Update Interval",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Pick the periodic interval for automatic rotation checks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    intervals.forEach { hr ->
                        val selected = settings.intervalHours == hr
                        FilterChip(
                            selected = selected,
                            onClick = { onSettingsChanged(settings.copy(intervalHours = hr)) },
                            label = { Text("$hr Hours") },
                            modifier = Modifier.testTag("interval_chip_${hr}h")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }

        // Network constraint option
        Text(
            text = "Connection Policy",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = "Control background internet usage properties for updates.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSettingsChanged(settings.copy(onlyWifi = true)) }
                .padding(vertical = 4.dp)
        ) {
            RadioButton(
                selected = settings.onlyWifi,
                onClick = { onSettingsChanged(settings.copy(onlyWifi = true)) }
            )
            Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.padding(horizontal = 8.dp))
            Column {
                Text("Wi-Fi Only", fontWeight = FontWeight.Bold)
                Text("Updates are paused on cellular connections, saving data.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSettingsChanged(settings.copy(onlyWifi = false)) }
                .padding(vertical = 4.dp)
        ) {
            RadioButton(
                selected = !settings.onlyWifi,
                onClick = { onSettingsChanged(settings.copy(onlyWifi = false)) }
            )
            Icon(Icons.Default.SignalCellularAlt, contentDescription = null, modifier = Modifier.padding(horizontal = 8.dp))
            Column {
                Text("Wi-Fi & Cellular", fontWeight = FontWeight.Bold)
                Text("Automatically update wallpaper on any available connection.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Preferred Daily Time Override Card
        Text(
            text = "Daily Update Time Override",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = "Force the automatic updates to run at a specific hour of the day.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

        var showTimePicker by remember { mutableStateOf(false) }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = null,
                            tint = if (settings.preferredScheduleHour != -1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Preferred Update Time", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                text = if (settings.preferredScheduleHour == -1) "No override (runs based on interval from last manual update)" else "Updates daily at ${formatTime(settings.preferredScheduleHour, settings.preferredScheduleMinute)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val nextRunText = remember(settings.isRotationEnabled, settings.preferredScheduleHour, settings.preferredScheduleMinute, settings.intervalHours, settings.lastUpdateTime) {
                                if (settings.isRotationEnabled) {
                                    if (settings.preferredScheduleHour in 0..23) {
                                        val cal = java.util.Calendar.getInstance()
                                        val targetCal = java.util.Calendar.getInstance().apply {
                                            set(java.util.Calendar.HOUR_OF_DAY, settings.preferredScheduleHour)
                                            set(java.util.Calendar.MINUTE, settings.preferredScheduleMinute)
                                            set(java.util.Calendar.SECOND, 0)
                                            set(java.util.Calendar.MILLISECOND, 0)
                                        }
                                        if (targetCal.before(cal) || (targetCal.timeInMillis - cal.timeInMillis < 60_000)) {
                                            if (settings.lastUpdateTime < targetCal.timeInMillis) {
                                                "Pending Immediate Execution"
                                            } else {
                                                targetCal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                                                val sdf = java.text.SimpleDateFormat("MMM dd, h:mm a", java.util.Locale.getDefault())
                                                sdf.format(targetCal.time)
                                            }
                                        } else {
                                            val sdf = java.text.SimpleDateFormat("MMM dd, h:mm a", java.util.Locale.getDefault())
                                            sdf.format(targetCal.time)
                                        }
                                    } else {
                                        val elapsedMs = System.currentTimeMillis() - settings.lastUpdateTime
                                        val intervalMs = settings.intervalHours.toLong() * 3600 * 1000L
                                        val remainingMs = intervalMs - elapsedMs
                                        if (remainingMs <= 0) {
                                            "Pending Immediate Execution"
                                        } else {
                                            val targetCal = java.util.Calendar.getInstance().apply {
                                                timeInMillis = System.currentTimeMillis() + remainingMs
                                            }
                                            val sdf = java.text.SimpleDateFormat("MMM dd, h:mm a", java.util.Locale.getDefault())
                                            sdf.format(targetCal.time)
                                        }
                                    }
                                } else {
                                    "Rotation Disabled"
                                }
                            }
                            Text(
                                text = "Next Run: $nextRunText",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = if (nextRunText.contains("Pending")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    
                    Switch(
                        checked = settings.preferredScheduleHour != -1,
                        onCheckedChange = { checked ->
                            val defaultHour = 8 // Default to 8 AM
                            onSettingsChanged(
                                settings.copy(
                                    preferredScheduleHour = if (checked) defaultHour else -1,
                                    preferredScheduleMinute = 0
                                )
                            )
                        }
                    )
                }

                if (settings.preferredScheduleHour != -1) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Selected Override Time:",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedCard(
                        onClick = { showTimePicker = true },
                        modifier = Modifier.fillMaxWidth().testTag("select_time_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = "Edit Time",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = formatTime(settings.preferredScheduleHour, settings.preferredScheduleMinute),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "Change Time",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (showTimePicker) {
                        val timePickerState = rememberTimePickerState(
                            initialHour = settings.preferredScheduleHour.coerceIn(0, 23),
                            initialMinute = settings.preferredScheduleMinute.coerceIn(0, 59),
                            is24Hour = true
                        )

                        TimePickerDialog(
                            onDismissRequest = { showTimePicker = false },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        onSettingsChanged(
                                            settings.copy(
                                                preferredScheduleHour = timePickerState.hour,
                                                preferredScheduleMinute = timePickerState.minute
                                            )
                                        )
                                        showTimePicker = false
                                    },
                                    modifier = Modifier.testTag("time_picker_confirm")
                                ) {
                                    Text("OK")
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showTimePicker = false },
                                    modifier = Modifier.testTag("time_picker_cancel")
                                ) {
                                    Text("Cancel")
                                }
                            }
                        ) {
                            TimePicker(
                                state = timePickerState,
                                modifier = Modifier.testTag("time_picker")
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Light Background Filter Toggle Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Default.LightMode,
                        contentDescription = null,
                        tint = if (settings.onlyLightBackgrounds) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Opt for Light Backgrounds Only",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "Analyzes candidates to skip dark wallpapers (e.g., AMOLED/pitch-black themes).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = settings.onlyLightBackgrounds,
                    onCheckedChange = { onSettingsChanged(settings.copy(onlyLightBackgrounds = it)) }
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Apply wallpaper Target
        Text(
            text = "Wallpaper Apply Target",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val targets = listOf(
                Triple("Home", 1, Icons.Default.Home),
                Triple("Lock", 2, Icons.Default.Lock),
                Triple("Both", 3, Icons.Default.AllInclusive)
            )

            targets.forEach { (label, value, icon) ->
                val selected = settings.wallpaperTarget == value
                Button(
                    onClick = { onSettingsChanged(settings.copy(wallpaperTarget = value)) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(label, fontSize = 13.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Wallpaper auto-rotation source preference
        Text(
            text = "Rotation Wallpaper Source",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val sources = listOf(
                Triple("Topics Only", 0, Icons.Default.Explore),
                Triple("Saved Pics", 1, Icons.Default.Favorite),
                Triple("Mix Both", 2, Icons.Default.AllInclusive)
            )

            sources.forEach { (label, value, icon) ->
                val selected = settings.wallpaperSource == value
                Button(
                    onClick = { onSettingsChanged(settings.copy(wallpaperSource = value)) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).testTag("wallpaper_source_$value")
                ) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(label, fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Current status display info
        if (settings.currentWallpaperUrl.isNotEmpty()) {
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            
            val allHistory = (listOf(settings.currentWallpaperUrl) + settings.historyUrls.split(",").filter { it.isNotBlank() }).distinct()
            var historyIndex by androidx.compose.runtime.remember(settings.currentWallpaperUrl) { androidx.compose.runtime.mutableStateOf(0) }
            val currentViewUrl = allHistory.getOrNull(historyIndex) ?: settings.currentWallpaperUrl
            val isFav = favoriteImages.any { it.url == currentViewUrl }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Image Preview
                    Box(modifier = Modifier.fillMaxWidth().height(200.dp)) {
                        coil.compose.AsyncImage(
                            model = currentViewUrl,
                            contentDescription = "Wallpaper Preview",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop
                        )
                        // Navigation arrows
                        if (historyIndex < allHistory.size - 1) {
                            IconButton(
                                onClick = { historyIndex++ },
                                modifier = Modifier.align(Alignment.CenterStart).padding(8.dp).background(Color.Black.copy(alpha=0.5f), androidx.compose.foundation.shape.CircleShape)
                            ) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Previous", tint = Color.White)
                            }
                        }
                        if (historyIndex > 0) {
                            IconButton(
                                onClick = { historyIndex-- },
                                modifier = Modifier.align(Alignment.CenterEnd).padding(8.dp).background(Color.Black.copy(alpha=0.5f), androidx.compose.foundation.shape.CircleShape)
                            ) {
                                Icon(Icons.Default.ArrowForward, contentDescription = "Next", tint = Color.White)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            val dateString = if (settings.lastUpdateTime > 0 && historyIndex == 0) {
                                android.text.format.DateFormat.format("MMM dd, yyyy h:mm a", java.util.Date(settings.lastUpdateTime)).toString()
                            } else if (historyIndex > 0) {
                                "Historical Wallpaper"
                            } else "Never"
                            
                            Text(dateString, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            if (settings.currentWallpaperSubreddit.isNotEmpty() && historyIndex == 0) {
                                Text("Source: ${settings.currentWallpaperSubreddit}", fontSize = 12.sp)
                            }
                            Text(
                                text = "Url: $currentViewUrl",
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.primary,
                                textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                                modifier = Modifier
                                    .clickable {
                                        try {
                                            uriHandler.openUri(currentViewUrl)
                                        } catch (e: Exception) {
                                            // Ignore
                                        }
                                    }
                                    .padding(vertical = 4.dp)
                            )
                        }
                        if (historyIndex == 0) {
                            IconButton(onClick = onBlockCurrentWallpaper) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Block wallpaper",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        IconButton(onClick = { onToggleFavoriteUrl(currentViewUrl, isFav) }) {
                            Icon(
                                imageVector = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Toggle Favorite",
                                tint = if (isFav) Color.Red else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Blocked / Deleted Wallpapers (Delete Bin)
        val blockedUrlsList = remember(settings.blockedUrls) {
            settings.blockedUrls.split(",").filter { it.isNotBlank() }
        }

        var isBlockedListExpanded by remember { mutableStateOf(false) }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isBlockedListExpanded = !isBlockedListExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete Bin",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Delete Bin / Blocked Wallpapers (${blockedUrlsList.size})",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    Icon(
                        imageVector = if (isBlockedListExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isBlockedListExpanded) "Collapse" else "Expand"
                    )
                }

                if (isBlockedListExpanded) {
                    Spacer(modifier = Modifier.height(12.dp))
                    if (blockedUrlsList.isEmpty()) {
                        Text(
                            text = "No blocked wallpapers. Wallpapers deleted in other menus will show up here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            blockedUrlsList.forEach { url ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            MaterialTheme.colorScheme.surfaceContainerHigh,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Small thumbnail preview
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color.DarkGray)
                                    ) {
                                        coil.compose.AsyncImage(
                                            model = url,
                                            contentDescription = "Blocked Thumbnail",
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = url,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            val updatedList = blockedUrlsList.filter { it != url }
                                            onSettingsChanged(settings.copy(blockedUrls = updatedList.joinToString(",")))
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Restore,
                                            contentDescription = "Restore Wallpaper",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Diagnostics Logs Card
        var isDiagnosticsExpanded by remember { mutableStateOf(false) }
        val context = LocalContext.current
        var logsList by remember { mutableStateOf(emptyList<String>()) }
        
        LaunchedEffect(isDiagnosticsExpanded) {
            if (isDiagnosticsExpanded) {
                logsList = com.example.utils.SchedulerLogger.getLogs(context)
            }
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isDiagnosticsExpanded = !isDiagnosticsExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.BugReport,
                            contentDescription = "Diagnostics Logs",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Scheduler Diagnostics & Logs",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    Icon(
                        imageVector = if (isDiagnosticsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isDiagnosticsExpanded) "Collapse" else "Expand"
                    )
                }

                if (isDiagnosticsExpanded) {
                    Spacer(modifier = Modifier.height(12.dp))
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Recent scheduling & update attempts:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = {
                                com.example.utils.SchedulerLogger.clearLogs(context)
                                logsList = emptyList()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Clear Logs", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))

                    if (logsList.isEmpty()) {
                        Text(
                            text = "No logs recorded yet. Action logs will populate here as automatic updates or widget clicks trigger.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState())
                                .background(Color.Black.copy(alpha = 0.2f), shape = RoundedCornerShape(8.dp))
                                .padding(8.dp)
                                .fillMaxWidth()
                        ) {
                            logsList.forEach { logLine ->
                                Text(
                                    text = logLine,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = if (logLine.contains("Success", ignoreCase = true)) {
                                        Color(0xFF81C784)
                                    } else if (logLine.contains("Failed", ignoreCase = true) || logLine.contains("Error", ignoreCase = true)) {
                                        Color(0xFFE57373)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Manual rotation button
        Button(
            onClick = onForceUpdate,
            enabled = !isRotating,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("force_update_button"),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            shape = RoundedCornerShape(14.dp)
        ) {
            if (isRotating) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), color = MaterialTheme.colorScheme.onPrimary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Analyzing & Rotating...")
            } else {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Update wallpaper now", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
        }
    }
}

// ========================
// 4. Shared Preview Dialog
// ========================

@Composable
fun WallpaperPreviewDialog(
    title: String,
    url: String,
    subreddit: String,
    isFavorite: Boolean,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onWallpaperSet: (String, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    var isOperating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            color = Color.Black
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // High-resolution background
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(url)
                        .crossfade(true)
                        .build(),
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )

                // Top Close and Heart controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                    ) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = "Close", tint = Color.White)
                    }

                    Row {
                        IconButton(
                            onClick = onToggleFavorite,
                            modifier = Modifier
                                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                                .padding(end = 4.dp)
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Favorite image",
                                tint = if (isFavorite) Color.Red else Color.White
                            )
                        }
                    }
                }

                // Bottom Action Drawer Panel
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                            )
                        )
                        .padding(24.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subreddit,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        isOperating = true
                                        try {
                                            val loader = ImageRequest.Builder(context)
                                                .data(url)
                                                .size(4096, 4096)
                                                .allowHardware(false) // Decode on CPU to write to wallpaper
                                                .build()
                                            
                                            val result = context.imageLoader.execute(loader)
                                            val drawable = result.drawable
                                            if (drawable != null) {
                                                val bitmap = (drawable as android.graphics.drawable.BitmapDrawable).bitmap
                                                val wallpaperManager = WallpaperManager.getInstance(context)
                                                val croppedBitmap = scaleAndCenterCropBitmap(context, bitmap)
                                                
                                                wallpaperManager.setBitmap(croppedBitmap, null, true, WallpaperManager.FLAG_SYSTEM)
                                                if (croppedBitmap != bitmap) {
                                                    croppedBitmap.recycle()
                                                }
                                                onWallpaperSet(url, subreddit)
                                                Toast.makeText(context, "System (Home) wallpaper set successfully!", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, "Could not load image resource.", Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Error updating wallpaper: ${e.message}", Toast.LENGTH_SHORT).show()
                                        } finally {
                                            isOperating = false
                                        }
                                    }
                                },
                                enabled = !isOperating,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                            ) {
                                if (isOperating) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White)
                                } else {
                                    Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Set Home")
                                }
                            }

                            Button(
                                onClick = {
                                    scope.launch {
                                        isOperating = true
                                        try {
                                            val loader = ImageRequest.Builder(context)
                                                .data(url)
                                                .allowHardware(false)
                                                .build()
                                            
                                            val result = context.imageLoader.execute(loader)
                                            val drawable = result.drawable
                                            if (drawable != null) {
                                                val bitmap = (drawable as android.graphics.drawable.BitmapDrawable).bitmap
                                                val wallpaperManager = WallpaperManager.getInstance(context)
                                                val croppedBitmap = scaleAndCenterCropBitmap(context, bitmap)
                                                
                                                wallpaperManager.setBitmap(croppedBitmap, null, true, WallpaperManager.FLAG_LOCK)
                                                if (croppedBitmap != bitmap) {
                                                    croppedBitmap.recycle()
                                                }
                                                onWallpaperSet(url, subreddit)
                                                Toast.makeText(context, "Lock screen wallpaper set successfully!", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, "Could not load image resource.", Toast.LENGTH_SHORT).show()
                                            }
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Error updating wallpaper: ${e.message}", Toast.LENGTH_SHORT).show()
                                        } finally {
                                            isOperating = false
                                        }
                                    }
                                },
                                enabled = !isOperating,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                            ) {
                                if (isOperating) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White)
                                } else {
                                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Set Lock")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ========================
// 5. Category Detail Overlay Screen
// ========================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryDetailScreen(
    category: CategoryRef,
    order: String,
    photos: List<UnsplashPhoto>,
    isLoading: Boolean,
    error: String?,
    cooldownSeconds: Int = 0,
    favoriteImages: List<FavoriteImage>,
    onOrderChange: (String) -> Unit,
    onMediaChange: (MediaType) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onBackClick: () -> Unit,
    onImageClick: (UnsplashPhoto) -> Unit,
    onToggleFavorite: (UnsplashPhoto, Boolean) -> Unit
) {
    val listState = rememberLazyGridState()
    
    val shouldLoadMore = remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItemsNumber = layoutInfo.totalItemsCount
            val lastVisibleItemIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            
            totalItemsNumber > 0 && lastVisibleItemIndex >= totalItemsNumber - 4
        }
    }
    
    LaunchedEffect(shouldLoadMore.value, isLoading) {
        if (shouldLoadMore.value && !isLoading) {
            onLoadMore()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // Top row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
        ) {
            IconButton(
                onClick = onBackClick,
                modifier = Modifier.testTag("detail_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Default.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Infinite scroll browser",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Photos | Illustrations, then ordering
        MediaToggle(selected = category.media, onSelect = onMediaChange)
        Spacer(modifier = Modifier.height(4.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
        ) {
            val sortOptions = listOf(
                Triple("Newest", "latest", Icons.Default.NewReleases),
                Triple("Popular", "popular", Icons.Default.Whatshot)
            )

            items(sortOptions.size) { index ->
                val (label, value, icon) = sortOptions[index]
                val selected = order == value
                FilterChip(
                    selected = selected,
                    onClick = { onOrderChange(value) },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(label, fontSize = 11.sp)
                        }
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.testTag("sort_chip_$value")
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Grid
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            if (photos.isEmpty() && isLoading) {
                CircularProgressIndicator()
            } else if (photos.isEmpty() && !isLoading) {
                if (error != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (cooldownSeconds > 0) {
                            // Rate-limited: show a live countdown; auto-retry fires at zero.
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                "Unsplash hourly limit reached.\nRetrying in ${(cooldownSeconds + 59) / 60} min…",
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(48.dp))
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(error, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = onRefresh) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Try again")
                            }
                        }
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No pictures found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onRefresh) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Refresh")
                        }
                    }
                }
            } else {
                PullToRefreshBox(
                    isRefreshing = isLoading && photos.isNotEmpty(),
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(photos) { photo ->
                            val isFav = favoriteImages.any { it.id == photo.id }
                            ImageGridItem(
                                title = photo.title,
                                subtitle = photoSubtitle(photo),
                                thumbnailUrl = photo.previewUrl,
                                isFav = isFav,
                                onCardClick = { onImageClick(photo) },
                                onFavToggle = { onToggleFavorite(photo, isFav) }
                            )
                        }

                        if (isLoading) {
                            item(span = { GridItemSpan(2) }) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ========================
// 6. Sliding Full-Screen Pager
// ========================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FullViewPagerScreen(
    photos: List<UnsplashPhoto>,
    initialIndex: Int,
    favoriteImages: List<FavoriteImage>,
    onDismiss: () -> Unit,
    onToggleFavorite: (UnsplashPhoto, Boolean) -> Unit,
    onWallpaperSet: (UnsplashPhoto) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isOperating by remember { mutableStateOf(false) }
    var showApplyDialog by remember { mutableStateOf(false) }

    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)),
        pageCount = { photos.size }
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.95f))
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val post = photos.getOrNull(page)
            if (post != null) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(post.fullUrl)
                            .crossfade(true)
                            .build(),
                        contentDescription = post.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )

                    val title = post.title
                    val subreddit = post.category
                    val authorName = post.authorName
                    val isFav = favoriteImages.any { it.id == post.id }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape)
                        ) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = "Close", tint = Color.White)
                        }

                        IconButton(
                            onClick = { onToggleFavorite(post, isFav) },
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape)
                        ) {
                            Icon(
                                imageVector = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Favorite icon",
                                tint = if (isFav) Color.Red else Color.White
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))
                                )
                            )
                            .padding(bottom = 24.dp, top = 48.dp, start = 20.dp, end = 20.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = subreddit,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color.White.copy(alpha = 0.15f))
                                        .clickable {
                                            try {
                                                val profileUrl = attributionUrl(post.authorUrl.ifBlank { "https://unsplash.com" })
                                                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(profileUrl))
                                                context.startActivity(browserIntent)
                                            } catch (e: Exception) {
                                                Toast.makeText(context, "Could not open profile: ${e.message}", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("author_profile_badge")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (authorName.isBlank()) "Unsplash" else "Photo by $authorName on Unsplash",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Button(
                                onClick = { showApplyDialog = true },
                                enabled = !isOperating,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("full_view_set_wallpaper_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                if (isOperating) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Applying Wallpaper...", color = Color.White)
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Wallpaper,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Set Wallpaper", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    if (showApplyDialog) {
                        AlertDialog(
                            onDismissRequest = { showApplyDialog = false },
                            title = { Text("Set Wallpaper Options", fontWeight = FontWeight.SemiBold) },
                            text = {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val options = listOf(
                                        Triple("Home Screen Only", Icons.Default.Home, WallpaperManager.FLAG_SYSTEM),
                                        Triple("Lock Screen Only", Icons.Default.Lock, WallpaperManager.FLAG_LOCK),
                                        Triple("Both Home & Lock Screen", Icons.Default.AllInclusive, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                                    )
                                    
                                    options.forEach { (label, icon, flag) ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    showApplyDialog = false
                                                    scope.launch {
                                                        isOperating = true
                                                        try {
                                                            val loader = ImageRequest.Builder(context)
                                                                .data(post.fullUrl)
                                                                .size(4096, 4096) // Unsplash originals can be 6000+ px; avoid OOM
                                                                .allowHardware(false)
                                                                .build()
                                                            val result = context.imageLoader.execute(loader)
                                                            val drawable = result.drawable
                                                            if (drawable != null) {
                                                                val bitmap = (drawable as android.graphics.drawable.BitmapDrawable).bitmap
                                                                val wallpaperManager = WallpaperManager.getInstance(context)
                                                                val croppedBitmap = scaleAndCenterCropBitmap(context, bitmap)
                                                                wallpaperManager.setBitmap(croppedBitmap, null, true, flag)
                                                                val targetLabel = when(flag) {
                                                                    WallpaperManager.FLAG_SYSTEM -> "Home screen"
                                                                    WallpaperManager.FLAG_LOCK -> "Lock screen"
                                                                    else -> "Home and Lock screens"
                                                                }
                                                                if (croppedBitmap != bitmap) {
                                                                    croppedBitmap.recycle()
                                                                }
                                                                onWallpaperSet(post)
                                                                Toast.makeText(context, "$targetLabel wallpaper set successfully!", Toast.LENGTH_SHORT).show()
                                                            } else {
                                                                Toast.makeText(context, "Could not load image resource.", Toast.LENGTH_SHORT).show()
                                                            }
                                                        } catch (e: Exception) {
                                                            Toast.makeText(context, "Error updating wallpaper: ${e.message}", Toast.LENGTH_SHORT).show()
                                                        } finally {
                                                            isOperating = false
                                                        }
                                                    }
                                                }
                                                .padding(vertical = 12.dp, horizontal = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                            Spacer(modifier = Modifier.width(16.dp))
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            },
                            confirmButton = {},
                            dismissButton = {
                                TextButton(onClick = { showApplyDialog = false }) {
                                    Text("Cancel")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

// ========================
// 7. Settings Screen
// ========================

@Composable
fun SettingsScreen(
    settings: Settings,
    quota: QuotaState,
    quotaChecking: Boolean,
    onCheckQuota: () -> Unit,
    onSettingsChanged: (Settings) -> Unit,
    onExportBackup: (onResult: (String?) -> Unit) -> Unit,
    onImportBackup: (jsonString: String, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            onExportBackup { json ->
                if (json != null) {
                    scope.launch(Dispatchers.IO) {
                        try {
                            context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                                outputStream.write(json.toByteArray())
                            }
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "Backup file saved successfully!", Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, "Failed to save backup: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                } else {
                    Toast.makeText(context, "Failed to generate backup data.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val json = context.contentResolver.openInputStream(uri)?.use { inputStream ->
                        inputStream.bufferedReader().use { it.readText() }
                    }
                    if (json != null) {
                        withContext(Dispatchers.Main) {
                            onImportBackup(
                                json,
                                {
                                    Toast.makeText(context, "Backup restored successfully!", Toast.LENGTH_LONG).show()
                                },
                                { errorMsg ->
                                    Toast.makeText(context, "Restore failed: $errorMsg", Toast.LENGTH_LONG).show()
                                }
                            )
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Could not read backup file.", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Error reading backup file: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        // Unsplash quota + quality rules
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Unsplash API", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                val quotaNow = rememberQuotaNow(quota)
                Text(
                    text = quotaLabel(quota, quotaNow),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (quotaIsLow(quota, quotaNow)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("quota_label")
                )
                OutlinedButton(
                    onClick = onCheckQuota,
                    enabled = !quotaChecking,
                    modifier = Modifier.testTag("quota_check_button")
                ) {
                    if (quotaChecking) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Checking…")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Check now (uses 1 request)")
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Allow landscape photos", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Include high-resolution landscape images, centered and cropped to portrait. Off = portrait only.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.allowLandscape,
                        onCheckedChange = { onSettingsChanged(settings.copy(allowLandscape = it)) },
                        modifier = Modifier.testTag("allow_landscape_switch")
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Application Theme Preference
        Text(
            text = "Application Visual Theme",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(16.dp))

        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            val themes = listOf(
                Triple("System Default", 0, Icons.Default.Settings),
                Triple("Light Theme", 1, Icons.Default.LightMode),
                Triple("Dark Theme", 2, Icons.Default.DarkMode)
            )

            themes.forEach { (label, value, icon) ->
                val selected = settings.themePreference == value
                Card(
                    onClick = { onSettingsChanged(settings.copy(themePreference = value)) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("theme_preference_$value")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Backup & Restore",
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Export your favorite topics, saved pictures with attribution, and scheduler settings. Save directly to Google Drive or local storage so you never lose them across app updates.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = {
                        val timeString = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
                        createDocumentLauncher.launch("UnsplashWallpaper_Backup_$timeString.json")
                    },
                    modifier = Modifier.fillMaxWidth().testTag("backup_export_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Backup,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Backup to Google Drive / Storage")
                }

                FilledTonalButton(
                    onClick = {
                        openDocumentLauncher.launch(arrayOf("application/json"))
                    },
                    modifier = Modifier.fillMaxWidth().testTag("backup_import_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SettingsBackupRestore,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Restore Backup File")
                }
            }
        }
    }
}
