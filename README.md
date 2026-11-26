# Unsplash Wallpaper

Android app that rotates your wallpaper from Unsplash topics, search keywords and saved pictures.

It started as a Reddit wallpaper app. Reddit ended its anonymous RSS feeds on
**November 13, 2026** (its `.json` endpoints were already blocked and the public Data
API is closing in stages through March 2027), so the data source was replaced with the
[Unsplash API](https://unsplash.com/developers). Rotation, scheduling, the widget,
favourites, history and the block list carry over from the Reddit version. The Unsplash
behaviour (quality filter, Photos/Illustrations, attribution) follows the AI Studio web
prototype at `monsieurludo/unsplash-wallpaper`.

## Features

- **Explore**: browse Unsplash editorial topics or search a keyword (550 ms debounce),
  with a **Photos | Illustrations** toggle. Results are newest first.
- **Quality filter**: only photos of at least **1080 × 2424** are shown or rotated.
  *Allow landscape photos* (Settings, on by default) keeps larger landscape images and
  centre-crops them to portrait; turn it off for portrait only.
- **Favourites**: star topics and searches (shown in a bar above the topic list) and
  save individual pictures with their photographer attribution.
- **Rotation**: automatic or manual, from favourite topics, saved pictures, or a mix of
  both, to the home screen, lock screen or both. Skips recent history and the block
  list, with an optional light-background-only filter. A home-screen widget triggers
  a rotation.
- **Scheduling**: every 2 to 48 hours, or at a fixed time of day, optionally Wi-Fi only.
- **Backup and restore** of settings, favourite topics and saved pictures as JSON.
  Old Reddit backups still import: saved pictures and settings are kept, subreddits are
  dropped because they mean nothing on Unsplash.
- **Attribution**: the full-screen viewer shows "Photo by … on Unsplash" and links to the
  photographer with Unsplash's UTM parameters. When a photo is set as wallpaper the app
  pings its `download_location`, as the Unsplash API guidelines require.

## Setup

You need an Unsplash API access key (create an application at
<https://unsplash.com/oauth/applications>, use the *Access Key*).

1. Add it to `local.properties` (git-ignored):

   ```
   UNSPLASH_ACCESS_KEY=your_access_key
   ```

   The `UNSPLASH_ACCESS_KEY` environment variable also works. It is compiled into
   `BuildConfig`. Without a key the app still builds; browsing then shows
   "Unsplash key not configured" and rotation from *Saved Pics* keeps working.
2. Build and install: `./gradlew assembleDebug`

The key is stored in the APK, which is fine for a personal app but means it can be
extracted from a distributed build. For public distribution put a small proxy in front
of the API instead.

### Building on a machine with a stub `java`

If `java` on your PATH is only an installer stub, point Gradle at a real JDK, for
example Android Studio's bundled one:

```
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew testDebugUnitTest assembleDebug
```

## Rate limit (50 requests per hour)

Unsplash's demo tier allows **50 API requests per hour per key**. The app is built around that:

- Responses are cached for 20 minutes, so revisiting a screen costs nothing.
- Each rotation makes at most a few requests (usually one) and image downloads from the
  Unsplash CDN do not count against the limit.
- The remaining count comes from Unsplash's `X-Ratelimit-Remaining` header and is shown in
  **Settings** ("N/50 requests left this hour"). Explore shows a warning banner when 5 or
  fewer are left. The count is unknown until the first request, and it is per key, so
  anything else using the same key spends the same 50.
- At the limit, browsing shows the time until the reset and retries by itself. A failed
  background rotation keeps the current wallpaper and waits at least 30 minutes (or until
  the reset, whichever is later) before trying again.

Heavier use needs Unsplash's production access.

## Project layout

- `data/api`: Retrofit service and models for Unsplash, plus the quality filter.
- `data/repository`: `UnsplashFeed` (fetching, caching, quality filter, download ping),
  `UnsplashRateLimiter` (hourly quota), `WallpaperRepository` (rotation engine),
  backup format and mappers.
- `data/db`: Room database (version 7). The 6 to 7 migration keeps settings and saved
  pictures and drops the Reddit-only subreddit favourites.
- `data/worker`: WorkManager rotation worker and the pure scheduling rules.
- `ui`: Compose screens (`WallpaperApp.kt`) and the latest-wins loaders (`Browsers.kt`).

## Tests

`./gradlew testDebugUnitTest` runs the JVM tests (85 at the time of writing): models and
quality filter, service and rate limiter, feed paging and caching, rotation selection,
the Room migration (Robolectric), backup formats, scheduling and the browse loaders.

## Status and known gaps

This migration was built and unit-tested but **has not been run on a device or
emulator**. Still to check by hand: the Room upgrade on a real install, the UI,
setting a wallpaper from the viewer, the widget, and background rotation.

Known follow-ups:
- *Mix* rotation does not fall back to saved pictures when the topic fetch fails or no
  key is configured.
- A rotation can use more than one request when it has to try extra pages.
- Request URLs, including search keywords, are logged in release builds.
- Backup import does not validate download or author URLs, or reject JSON that is not a backup.
- The Unsplash illustrations endpoints were taken from the web prototype and not verified
  against the live API.
