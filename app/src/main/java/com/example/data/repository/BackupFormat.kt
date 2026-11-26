package com.example.data.repository

import com.example.data.db.FavoriteCategory
import com.example.data.db.FavoriteImage
import com.example.data.db.Settings
import org.json.JSONArray
import org.json.JSONObject

const val BACKUP_VERSION = 2

data class ParsedBackup(
    val settings: Settings?,
    val categories: List<FavoriteCategory>,
    val images: List<FavoriteImage>
)

fun buildBackupJson(settings: Settings, categories: List<FavoriteCategory>, images: List<FavoriteImage>): String {
    val root = JSONObject()
    root.put("version", BACKUP_VERSION)
    root.put("settings", JSONObject().apply {
        put("isRotationEnabled", settings.isRotationEnabled)
        put("intervalHours", settings.intervalHours)
        put("onlyWifi", settings.onlyWifi)
        put("onlyLightBackgrounds", settings.onlyLightBackgrounds)
        put("allowLandscape", settings.allowLandscape)
        put("wallpaperTarget", settings.wallpaperTarget)
        put("themePreference", settings.themePreference)
        put("wallpaperSource", settings.wallpaperSource)
        put("historyUrls", settings.historyUrls)
        put("blockedUrls", settings.blockedUrls)
        put("preferredScheduleHour", settings.preferredScheduleHour)
        put("preferredScheduleMinute", settings.preferredScheduleMinute)
    })
    root.put("favoriteCategories", JSONArray().also { arr ->
        categories.forEach { c ->
            arr.put(JSONObject().apply {
                put("slug", c.slug); put("title", c.title); put("type", c.type)
                put("mediaType", c.mediaType); put("addedAt", c.addedAt)
            })
        }
    })
    root.put("favoriteImages", JSONArray().also { arr ->
        images.forEach { i ->
            arr.put(JSONObject().apply {
                put("id", i.id); put("title", i.title); put("category", i.subreddit)
                put("url", i.url); put("thumbnailUrl", i.thumbnailUrl); put("addedAt", i.addedAt)
                put("authorName", i.authorName); put("authorUrl", i.authorUrl)
                put("downloadLocationUrl", i.downloadLocationUrl)
            })
        }
    })
    return root.toString(4)
}

/**
 * Parses a v2 backup or a legacy Reddit (v1) one. v1 `favoriteSubreddits` are ignored
 * (meaningless on Unsplash); v1 images import with blank author fields.
 * Returns null when [json] is not a valid backup. Runtime fields of [current]
 * (last update time, current wallpaper) are preserved.
 */
fun parseBackupJson(json: String, current: Settings): ParsedBackup? {
    val root = try { JSONObject(json) } catch (e: Exception) { return null }

    val s = root.optJSONObject("settings")
    val settings = s?.let {
        Settings(
            id = 1,
            isRotationEnabled = it.optBoolean("isRotationEnabled", current.isRotationEnabled),
            intervalHours = it.optInt("intervalHours", current.intervalHours),
            onlyWifi = it.optBoolean("onlyWifi", current.onlyWifi),
            onlyLightBackgrounds = it.optBoolean("onlyLightBackgrounds", current.onlyLightBackgrounds),
            allowLandscape = it.optBoolean("allowLandscape", current.allowLandscape),
            wallpaperTarget = it.optInt("wallpaperTarget", current.wallpaperTarget),
            themePreference = it.optInt("themePreference", current.themePreference),
            wallpaperSource = it.optInt("wallpaperSource", current.wallpaperSource),
            historyUrls = it.optString("historyUrls", current.historyUrls),
            blockedUrls = it.optString("blockedUrls", current.blockedUrls),
            preferredScheduleHour = it.optInt("preferredScheduleHour", current.preferredScheduleHour),
            preferredScheduleMinute = it.optInt("preferredScheduleMinute", current.preferredScheduleMinute),
            lastUpdateTime = current.lastUpdateTime,
            currentWallpaperUrl = current.currentWallpaperUrl,
            currentWallpaperSubreddit = current.currentWallpaperSubreddit
        )
    }

    val categories = mutableListOf<FavoriteCategory>()
    root.optJSONArray("favoriteCategories")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val slug = o.optString("slug")
            if (slug.isEmpty()) continue
            categories += FavoriteCategory(
                slug = slug,
                title = o.optString("title", slug),
                type = o.optString("type", "search"),
                mediaType = o.optString("mediaType", "photos"),
                addedAt = o.optLong("addedAt", System.currentTimeMillis())
            )
        }
    }

    val images = mutableListOf<FavoriteImage>()
    root.optJSONArray("favoriteImages")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val url = o.optString("url")
            if (id.isEmpty() || url.isEmpty()) continue
            images += FavoriteImage(
                id = id,
                title = o.optString("title"),
                // v2 writes "category"; v1 (Reddit) wrote "subreddit"
                subreddit = o.optString("category", o.optString("subreddit")),
                url = url,
                thumbnailUrl = o.optString("thumbnailUrl"),
                addedAt = o.optLong("addedAt", System.currentTimeMillis()),
                authorName = o.optString("authorName"),
                authorUrl = o.optString("authorUrl"),
                downloadLocationUrl = o.optString("downloadLocationUrl")
            )
        }
    }
    return ParsedBackup(settings, categories, images)
}
