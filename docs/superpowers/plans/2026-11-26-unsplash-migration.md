# Unsplash Migration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the dead Reddit data source with Unsplash while keeping the Android app's rotation, scheduler, widget, favorites, history, block list and backup machinery.

**Architecture:** Swap the data layer only. A new `UnsplashService` (Retrofit) and `UnsplashModels` replace `RedditService`/`RedditModels`. `WallpaperRepository` keeps its rotation engine (history, blocklist, light filter, set-wallpaper) but fetches `UnsplashPhoto` candidates from "categories" (Unsplash topics or search keywords) instead of subreddits. Behaviour is ported from the AI Studio web app's `server.ts` (Pixel quality filter, two-page fallback, 20-min cache, Photos/Illustrations, attribution, download ping). The Express proxy is NOT ported; the key lives in `BuildConfig`.

**Tech Stack:** Kotlin, Room, Retrofit + Moshi, OkHttp, WorkManager, Compose, Coil (all already in the project).

**Spec:** https://github.com/monsieurludo/unsplash-wallpaper (README + `server.ts` + `src/types/wallpaper.ts`). No separate spec doc; the web app is the reference behaviour.

## Global Constraints

- Min resolution filter: `width >= 1080 && height >= 2424` (`PIXEL_MIN_WIDTH`, `PIXEL_MIN_HEIGHT`); `allowLandscape` (default `true`) false means `height > width` only.
- Unsplash demo quota is 50 requests/hour; 403 and 429 both mean rate-limited. Cache responses 20 minutes (`CACHE_TTL_MS = 20 * 60 * 1000`).
- Page size `per_page=30`; `order_by=latest` default; headers `Authorization: Client-ID <key>`, `Accept-Version: v1`.
- Use image URLs exactly as returned by the API (hotlinking rule). Only append query params to them.
- When a wallpaper is set (manually or by rotation), ping the photo's `download_location` (non-blocking, failure ignored).
- Attribution link: `authorUrl` + `?utm_source=personal_wallpaper_app&utm_medium=referral` (use `&` if the URL already has `?`).
- The API key is read from `local.properties` key `UNSPLASH_ACCESS_KEY` into `BuildConfig.UNSPLASH_ACCESS_KEY`; never committed. Builds without it must still compile (empty string).
- Existing Room data must survive: Room version 6 → 7 migration, no destructive fallback.
- Run unit tests with `./gradlew testDebugUnitTest`.

## Review Focus

- Missing/empty API key: fetch fails with a clear "Unsplash key not configured" error, not a crash or a fake "no results".
- 403/429 during background rotation: current wallpaper is kept, worker reports rate-limited, no retry storm.
- A whole page filtered out by the quality filter: second page is tried once, then empty (not an infinite loop).
- `urls.full` photos can be 6000+ px: decoding must downsample so rotation does not OOM.
- Old backups (Reddit format) and old favorite images (Reddit URLs, no author fields) still import/rotate without crashing.
- Topic slug or keyword with spaces/unicode/slashes is URL-encoded, not injected into the path.

---

## File Structure

- Create `app/src/main/java/com/example/data/api/UnsplashModels.kt`: Moshi DTOs, `UnsplashPhoto` domain model, `toPhoto()`, `meetsQuality()`, `attributionUrl()`.
- Create `app/src/main/java/com/example/data/api/UnsplashService.kt`: Retrofit interface + OkHttp client (auth, rate-limit interceptor).
- Create `app/src/main/java/com/example/data/repository/UnsplashRateLimiter.kt`: shared cooldown, replaces `RedditRateLimiter`.
- Modify `data/db/AppDatabase.kt`: entities, DAOs, migration 6→7.
- Modify `data/repository/WallpaperRepository.kt`: fetching, cache, rotation, download ping.
- Modify `data/worker/WallpaperWorker.kt`, `widget/WallpaperUpdateWidget.kt`, `ui/WallpaperViewModel.kt`, `ui/WallpaperApp.kt`, `app/build.gradle.kts`.
- Delete at the end: `RedditService.kt`, `RedditModels.kt`, `RedditRssParsingTest.kt`, `BackoffInterceptorTest.kt` (replaced).
- Tests in `app/src/test/java/com/example/data/`.

---

### Task 1: Unsplash models and quality filter

**Files:**
- Create: `app/src/main/java/com/example/data/api/UnsplashModels.kt`
- Test: `app/src/test/java/com/example/data/UnsplashModelsTest.kt`

**Interfaces:**
- Produces:
  - `const val PIXEL_MIN_WIDTH = 1080`, `const val PIXEL_MIN_HEIGHT = 2424`
  - `@JsonClass(generateAdapter = true) data class UnsplashPhotoDto(id, alt_description, description, width, height, blur_hash, created_at, urls: UnsplashUrlsDto?, user: UnsplashUserDto?, links: UnsplashLinksDto?)` (all nullable)
  - `@JsonClass(generateAdapter = true) data class UnsplashSearchDto(total: Int?, total_pages: Int?, results: List<UnsplashPhotoDto>?)`
  - `@JsonClass(generateAdapter = true) data class UnsplashTopicDto(id: String, slug: String, title: String)`
  - `data class UnsplashPhoto(id: String, title: String, category: String, previewUrl: String, fullUrl: String, width: Int, height: Int, authorName: String, authorUrl: String, downloadLocationUrl: String, createdAt: Double?)` (createdAt = epoch seconds, null if unknown, reuse `parseIso8601ToUtc`)
  - `data class UnsplashPage(photos: List<UnsplashPhoto>, page: Int, hasMore: Boolean)`
  - `fun UnsplashPhotoDto.meetsQuality(allowLandscape: Boolean): Boolean`
  - `fun UnsplashPhotoDto.toPhoto(category: String): UnsplashPhoto`
  - `fun attributionUrl(authorUrl: String): String`

- [ ] **Step 1: Write failing tests** in `UnsplashModelsTest`:
  - `meetsQuality` false for 1079x2424 and 1080x2423; true for 1080x2424; landscape 4000x3000 true when `allowLandscape=true`, false when false; null width/height false.
  - `toPhoto`: `previewUrl` = `urls.regular` (falls back to full), `fullUrl` = `urls.full` (falls back to raw, then preview), title = `alt_description` → `description` → `"Untitled Wallpaper"` (trimmed), author defaults `"Unsplash Creator"` / `https://unsplash.com`, `createdAt` parsed from `created_at`, null when absent (never fabricated).
  - `attributionUrl("https://unsplash.com/@a")` == `https://unsplash.com/@a?utm_source=personal_wallpaper_app&utm_medium=referral`; with existing `?x=1` uses `&`.
  - Moshi parses a captured sample photo JSON and a search JSON (`results`).
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*UnsplashModelsTest'` → FAIL (unresolved).
- [ ] **Step 3: Implement** the signatures above in `UnsplashModels.kt`; leave `RedditModels.kt` untouched for now (move `parseIso8601ToUtc` later in Task 8).
- [ ] **Step 4: Run** the same command → PASS.
- [ ] **Step 5: Commit** `feat: add Unsplash models and quality filter`.

### Task 2: UnsplashService, API key and rate limiter

**Files:**
- Create: `data/api/UnsplashService.kt`, `data/repository/UnsplashRateLimiter.kt`
- Modify: `app/build.gradle.kts`, `.env.example`, `.gitignore` (ensure `local.properties` ignored)
- Test: `app/src/test/java/com/example/data/UnsplashServiceTest.kt` (OkHttp `MockWebServer`; add `testImplementation` for `mockwebserver` if absent)

**Interfaces:**
- Produces:
  - `interface UnsplashService` with `@GET("topics") suspend fun topics(@Query("per_page") perPage: Int = 20, @Query("order_by") orderBy: String = "featured"): List<UnsplashTopicDto>`; `@GET("topics/{slug}/photos") suspend fun topicPhotos(@Path(value="slug", encoded=false) slug: String, page: Int, per_page: Int = 30, order_by: String, orientation: String? = null): List<UnsplashPhotoDto>`; `@GET("search/photos") searchPhotos(query, page, per_page, order_by, orientation): UnsplashSearchDto`; `@GET("illustrations") illustrations(page, per_page, order_by, orientation): List<UnsplashPhotoDto>`; `@GET("search/illustrations") searchIllustrations(...)`: `UnsplashSearchDto`; `@GET suspend fun trackDownload(@Url url: String): ResponseBody`
  - `UnsplashService.create(baseUrl: String = "https://api.unsplash.com/", accessKey: String = BuildConfig.UNSPLASH_ACCESS_KEY): UnsplashService` and `UnsplashService.buildOkHttpClient(accessKey): OkHttpClient`
  - `class UnsplashRateLimitedException(message: String, val retryAfterSeconds: Int) : Exception`; `class UnsplashKeyMissingException : Exception`
  - `object UnsplashRateLimiter { fun noteRateLimited(seconds: Int); fun secondsRemaining(): Int; DEFAULT_COOLDOWN_SECONDS = 300 }`, plus `fun noteRemaining(remaining: Int?)` reading `X-Ratelimit-Remaining`; when it hits 0 set cooldown to the next full hour boundary.

- [ ] **Step 1: Write failing tests** with MockWebServer: request carries `Authorization: Client-ID KEY` and `Accept-Version: v1`; a 403 and a 429 response each record a cooldown in `UnsplashRateLimiter` and surface as `retrofit2.HttpException`; a response with `X-Ratelimit-Remaining: 0` sets `secondsRemaining() > 0`; empty key → `create` still works but the repository (Task 4) treats it as missing (assert `accessKey.isBlank()` is exposed via `UnsplashService.isConfigured(key)`).
- [ ] **Step 2: Run** `--tests '*UnsplashServiceTest'` → FAIL.
- [ ] **Step 3: Implement.** Reuse the structure of `RedditService.buildOkHttpClient` (timeouts, logging at `Level.BASIC` only, never log the Authorization header). In `build.gradle.kts` read `local.properties` and set `buildConfigField("String", "UNSPLASH_ACCESS_KEY", "\"$key\"")` (empty default). Add `UNSPLASH_ACCESS_KEY=` to `.env.example`.
- [ ] **Step 4: Run** → PASS. Also `./gradlew assembleDebug` compiles with no key set.
- [ ] **Step 5: Commit** `feat: add Unsplash Retrofit service and rate limiter`.

### Task 3: Room migration 6 → 7

**Files:**
- Modify: `data/db/AppDatabase.kt`
- Test: `app/src/androidTest/java/com/example/MigrationTest.kt` (Room `MigrationTestHelper`; set `exportSchema = true` and add schema dir) or, if instrumented tests are impractical, a JVM test with Robolectric-free `SupportSQLiteDatabase` mock is NOT acceptable: use the instrumented test.

**Interfaces:**
- Produces entities:
  - `FavoriteCategory(@PrimaryKey slug: String, title: String, type: String /* "topic"|"search" */, mediaType: String /* "photos"|"illustrations" */, addedAt: Long)`, table `favorite_categories`, DAO `CategoryDao` with the same methods as `SubredditDao` (renamed: `getFavoriteCategories()`, `getFavoriteCategoriesList()`, `insertCategory`, `deleteCategory`, `isCategoryFavorite(slug)`). Primary key: slug + mediaType collision is avoided by slug = `"$type:$mediaType:$key"`.
  - `FavoriteImage` gains `authorName: String = ""`, `authorUrl: String = ""`, `downloadLocationUrl: String = ""`, `subreddit` renamed `category` (keep `url`, `thumbnailUrl`, `title`, `id`).
  - `Settings`: `currentWallpaperSubreddit` → `currentWallpaperCategory`; new `allowLandscape: Boolean = true`.
  - `AppDatabase` `version = 7`, `MIGRATION_6_7`: create `favorite_categories`; copy each `favorite_subreddits` row as a **search** category? No: Reddit subreddit names are meaningless on Unsplash, so drop the table and start empty; rebuild `favorite_images` and `settings` with the new columns preserving all rows.

- [ ] **Step 1: Write the failing migration test:** create v6 DB with one settings row (history, blocked urls, schedule hour 9), one favorite image, one favorite subreddit; migrate; assert settings values preserved, `allowLandscape = 1`, image row preserved with empty author fields, `favorite_subreddits` gone, `favorite_categories` empty.
- [ ] **Step 2: Run** `./gradlew connectedDebugAndroidTest --tests '*MigrationTest'` (emulator/device required) → FAIL.
- [ ] **Step 3: Implement** entities, DAO, migration (`ALTER TABLE ... RENAME COLUMN` is available on API 30+; minSdk may be lower, so use create-copy-drop-rename), register in `getDatabase`; keep `MIGRATION_3_6` and chain it.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: Room v7 categories and Unsplash fields`.

### Task 4: Repository: fetching, cache, download ping

**Files:**
- Modify: `data/repository/WallpaperRepository.kt` (constructor takes `UnsplashService`, `CategoryDao`, `ImageDao`, `SettingsDao`, and an injectable `clock: () -> Long = System::currentTimeMillis`)
- Test: `app/src/test/java/com/example/data/UnsplashRepositoryTest.kt` (fake `UnsplashService`)

**Interfaces:**
- Consumes: Task 1 models, Task 2 service/exceptions, Task 3 DAOs.
- Produces on `WallpaperRepository`:
  - `enum class MediaType { PHOTOS, ILLUSTRATIONS }`; `data class CategoryRef(val type: String, val key: String, val media: MediaType)` (`type` is `"topic"` or `"search"`)
  - `suspend fun loadPage(category: CategoryRef, page: Int, order: String = "latest", allowLandscape: Boolean = true): UnsplashPage`
  - `suspend fun loadTopics(): List<UnsplashTopicDto>` (falls back to a `CURATED_TOPICS` list: wallpapers, 3d-renders, nature, architecture-interior, textures-patterns, minimalism, space on failure)
  - `fun trackDownload(photo: UnsplashPhoto)` fire-and-forget on an app-scoped coroutine; failures only logged
  - `fun clearCache()`

- [ ] **Step 1: Write failing tests:**
  - Endpoint routing: topic+photos → `topicPhotos`; topic "wallpapers"+illustrations → `illustrations`; other topic+illustrations → `searchIllustrations(query = slug with '-' → ' ')`; search+photos → `searchPhotos`; `orientation = "portrait"` only when `allowLandscape=false`.
  - Quality filter applied; if page 1 yields zero kept photos and `hasMore`, page 2 is fetched once; never a third call.
  - `hasMore` = `list.size >= 30` for list endpoints, `page < total_pages` for search endpoints.
  - Same args within 20 min → one service call (cache hit); after clock advances 20 min + 1 ms → second call. Different `allowLandscape`/`media`/`page` → separate cache entries.
  - `latest` order sorts by `createdAt` descending, null timestamps last.
  - Blank key → `UnsplashKeyMissingException` before any network call. HTTP 403/429 → `UnsplashRateLimitedException(retryAfterSeconds = UnsplashRateLimiter.secondsRemaining().coerceAtLeast(1))`; 404 → `Exception("Topic \"$slug\" was not found on Unsplash.")`.
  - Slug/keyword containing `"a b/ü?"` reaches the service as a single encoded value (Retrofit `@Path` encoding; assert via MockWebServer path).
- [ ] **Step 2: Run** `--tests '*UnsplashRepositoryTest'` → FAIL.
- [ ] **Step 3: Implement.** Port the logic of `server.ts` topic/search handlers; cache is a `ConcurrentHashMap<String, Pair<Long, UnsplashPage>>` keyed like the web app (`topic:slug:media:..:landscape:..:order:..:page:..`). Delete `parseRedditRss`, `isImageUrl`, `toFullResRedditUrl`, `RedditRateLimitedException` and `RedditRateLimiter` from this file; remove the Reddit fetch methods.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: Unsplash fetching with cache and quality filter`.

### Task 5: Rotation engine on Unsplash

**Files:**
- Modify: `WallpaperRepository.kt` (`rotateWallpaper`, `fetchRotationCandidates`, `downloadBitmap`), `utils/WallpaperHelper.kt` if downsampling belongs there
- Test: `app/src/test/java/com/example/data/RotationCandidateTest.kt`

**Interfaces:**
- Consumes: Task 4 `loadPage`, `trackDownload`.
- Produces: `internal fun pickRotationCandidates(photos: List<UnsplashPhoto>, history: List<String>, blocked: List<String>): List<UnsplashPhoto>`; `internal fun decodeSampled(bytes: ByteArray, maxLongSide: Int = 4096): Bitmap?`

Behaviour to keep: `wallpaperSource` 0 = categories, 1 = saved pictures (no network, immediate), 2 = mix; history of 10 and blocklist (never bypass blocklist; history is skipped only if nothing else is left); light-background filter with 15/10 attempts and the 3-candidate fallback; targets 1/2/3.

- [ ] **Step 1: Write failing tests** for `pickRotationCandidates`: excludes blocked always; excludes history unless that leaves nothing; preserves order otherwise. Write `decodeSampled` test that a 6000x4000 PNG encoded in the test decodes with long side `<= 4096` (use `BitmapFactory.Options.inSampleSize` computed from bounds).
- [ ] **Step 2: Run** `--tests '*RotationCandidateTest'` → FAIL.
- [ ] **Step 3: Implement.**
  - One random favorite category per rotation (default `CategoryRef("topic","wallpapers",PHOTOS)` when none), random page in `1..3` for variety, `allowLandscape` from settings; ONE request per rotation to protect the 50/hr quota.
  - On `UnsplashRateLimitedException`: log, keep the current wallpaper, return false immediately (no sleep/retry; unlike Reddit the limit is hourly).
  - `downloadBitmap` reads bytes and uses `decodeSampled`.
  - After a successful `setBitmap`, call `trackDownload(photo)` (Saved Pictures entries use their stored `downloadLocationUrl` when non-blank).
  - Persist `currentWallpaperCategory` as a display label (`"Nature"`, `"search: foo"`, `"Saved Pictures"`).
- [ ] **Step 4: Run** → PASS; then `./gradlew testDebugUnitTest` full suite (Reddit tests still exist and pass until Task 8).
- [ ] **Step 5: Commit** `feat: rotation engine uses Unsplash candidates`.

### Task 6: Worker, widget, ViewModel wiring

**Files:**
- Modify: `data/worker/WallpaperWorker.kt`, `widget/WallpaperUpdateWidget.kt`, `ui/WallpaperViewModel.kt`
- Test: extend `UnsplashRepositoryTest` only where logic moves; ViewModel changes verified in Task 7's manual run.

**Interfaces:**
- Consumes: Task 4/5 repository API.
- Produces ViewModel state: `topics: StateFlow<List<UnsplashTopicDto>>`, `detailCategory: StateFlow<CategoryRef?>`, `detailMedia`, `favoriteCategories`, `enterCategoryDetail(ref)`, `exitCategoryDetail()`, `setDetailMedia(MediaType)`, `toggleCategoryFavorite(ref, title, isFav)`, `toggleImageFavorite(photo: UnsplashPhoto, isFav)`; `searchSubreddit` → `searchCategory(query, media)`; cooldown logic reuses `UnsplashRateLimiter.secondsRemaining()` (countdown message "Unsplash hourly limit reached, retry in N min").

- [ ] **Step 0 (quota indicator):** expose `val quota: StateFlow<QuotaState>` from `UnsplashRateLimiter` (`data class QuotaState(val remaining: Int?, val limit: Int = 50, val resetAtMs: Long?)`), updated from `X-Ratelimit-Remaining` on every response (Task 2 interceptor) and set to `remaining = 0` on 403/429. Resets to unknown (`remaining = null`) once `resetAtMs` passes. Add a pure-JVM test for the state transitions in `UnsplashServiceTest`. ViewModel re-exposes it as `quota`; Task 7 shows "N/50 requests left this hour" in Settings and a banner on Explore when `remaining <= 5`.
- [ ] **Step 1:** Replace `RedditService.create()` with `UnsplashService.create()` in worker/VM/widget; swap `RedditRateLimiter` for `UnsplashRateLimiter`; change status strings ("Reddit busy" → "Unsplash busy").
- [ ] **Step 2:** Rename `*Subreddit*` state/functions to `*Category*` per the Interfaces block; keep the existing detail cache (`cacheKey = "$type:$key:$media:$order"`), paging (`loadMoreDetailPosts` → `loadMorePhotos`) and cooldown auto-retry logic, replacing the `after` cursor with `page` + `hasMore`.
- [ ] **Step 3:** Rename WorkManager unique work `"RedditWallpaperRotation"` → `"WallpaperRotation"`; on app start cancel the old name so existing installs do not double-schedule.
- [ ] **Step 4:** `./gradlew assembleDebug testDebugUnitTest` → compiles, tests pass (UI file will not compile until Task 7; do Tasks 6 and 7 on one branch and compile at the end of 7).
- [ ] **Step 5: Commit** `refactor: ViewModel, worker and widget use categories`.

### Task 7: UI (Explore, detail, settings, attribution)

**Files:**
- Modify: `ui/WallpaperApp.kt` (split new composables into `ui/ExploreScreen.kt`/`ui/CategoryDetailScreen.kt` if the edit would otherwise add to the 2.7k-line file), `res/values/strings.xml`

Port from the web app: Explore shows favorites bar above an "Editorial Topics" chip list (`topics` from the ViewModel) and a debounced (550 ms) search box; a Photos | Illustrations toggle on Explore, on each favorite, and in detail; detail grid with Load More and manual refresh; full-screen viewer shows author name linking to `attributionUrl(authorUrl)` and "Photo by X on Unsplash"; Settings gets an "Allow landscape (centered crop)" switch bound to `Settings.allowLandscape`; every user-facing "subreddit"/"r/" string becomes "topic"/"category".

- [ ] **Step 1:** Replace subreddit browse UI with topic chips + search; wire `setDetailMedia`.
- [ ] **Step 2:** Add attribution row to the full-screen viewer and make it open the URL via `LocalUriHandler`.
- [ ] **Step 3:** Add the landscape switch in Settings; clear the browse cache when it changes.
- [ ] **Step 4:** Show friendly errors for `UnsplashKeyMissingException` ("Add UNSPLASH_ACCESS_KEY to local.properties and rebuild") and rate limit (countdown).
- [ ] **Step 5:** `./gradlew assembleDebug` compiles; install on a device/emulator, then manually verify: browse topic, toggle Illustrations, search a keyword with a space, favorite a topic, set wallpaper (home/lock/both), confirm attribution link opens, force the rate-limit path by using a bad key (expect the key-error message, no crash).
- [ ] **Step 6: Commit** `feat: Unsplash browsing UI with attribution`.

### Task 8: Backup format, cleanup, README

**Files:**
- Modify: `ui/WallpaperViewModel.kt` (`exportConfigJson`, `importConfigJson`), `README.md`
- Delete: `RedditService.kt`, `RedditModels.kt`, `RedditRssParsingTest.kt`, `BackoffInterceptorTest.kt`
- Move `parseIso8601ToUtc` into `UnsplashModels.kt`
- Test: `app/src/test/java/com/example/data/BackupFormatTest.kt` (extract the JSON building/parsing into pure functions `buildBackupJson(...)`/`parseBackupJson(...)` so they are testable on the JVM)

**Interfaces:**
- Produces: backup JSON `version: 2` with `favoriteCategories[{slug,title,type,mediaType,addedAt}]`, `favoriteImages[{id,title,category,url,thumbnailUrl,authorName,authorUrl,downloadLocationUrl,addedAt}]`, settings incl. `allowLandscape`. Import accepts v1 (Reddit): ignores `favoriteSubreddits`, imports images with empty author fields, leaves `allowLandscape` default.

- [ ] **Step 1: Write failing tests:** round-trip a v2 backup; import a captured v1 backup JSON (use the shape `exportConfigJson` produced before this change) and assert images imported, no categories, no exception; malformed JSON returns failure rather than throwing.
- [ ] **Step 2: Run** `--tests '*BackupFormatTest'` → FAIL.
- [ ] **Step 3: Implement** the pure functions and delegate the ViewModel methods to them.
- [ ] **Step 4:** Delete the Reddit files; `./gradlew testDebugUnitTest assembleDebug` → all green; `grep -ri reddit app/src/main` returns only the migration comment and legacy-backup handling.
- [ ] **Step 5:** Rewrite README: drop the "Reddit broken" notice; document Unsplash key setup (`local.properties`), the 50 req/hr demo limit and that production access must be requested from Unsplash for heavier use, the attribution/download-ping behaviour.
- [ ] **Step 6: Commit** `chore: remove Reddit code, update backup format and README`.

---

## Self-Review

- **Spec coverage:** topics, search, Photos/Illustrations, latest ordering, quality filter, landscape toggle, cache, rate-limit handling, attribution, download ping, favorites (topics/searches/pics), scheduler/rotation modes, backup/restore: each has a task. Web-only items (Express proxy, image-proxy download, theme in React) intentionally not ported.
- **Type consistency:** `CategoryRef`, `MediaType`, `UnsplashPhoto`, `UnsplashPage`, `UnsplashRateLimitedException`, `UnsplashRateLimiter` are defined in Tasks 1, 2 and 4 and used under the same names afterwards.
- **Review Focus coverage:** key missing → Task 4 test; 403/429 in rotation → Task 5; empty page fallback → Task 4; OOM → Task 5 `decodeSampled`; legacy data → Tasks 3 and 8; encoding → Task 4.
- **Known risk:** the 50 req/hr demo limit is shared across browsing and rotation; the 20-min cache and one-request-per-rotation design are the mitigation.
