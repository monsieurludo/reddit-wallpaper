package com.example.data

import com.example.data.db.FavoriteCategory
import com.example.data.db.FavoriteImage
import com.example.data.db.Settings
import com.example.data.repository.buildBackupJson
import com.example.data.repository.parseBackupJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupFormatTest {
    private val settings = Settings(
        isRotationEnabled = true, intervalHours = 12, onlyWifi = false, onlyLightBackgrounds = true,
        wallpaperTarget = 2, themePreference = 2, wallpaperSource = 2, historyUrls = "h1,h2",
        blockedUrls = "b1", preferredScheduleHour = 7, preferredScheduleMinute = 15, allowLandscape = false
    )
    private val category = FavoriteCategory("topic:photos:nature", "Nature", "topic", "photos", 11L)
    private val image = FavoriteImage(
        id = "i1", title = "T", subreddit = "nature", url = "full", thumbnailUrl = "thumb", addedAt = 22L,
        authorName = "Jane", authorUrl = "https://unsplash.com/@jane", downloadLocationUrl = "dl"
    )

    @Test fun `v2 backup round trips settings categories and images`() {
        val json = buildBackupJson(settings, listOf(category), listOf(image))
        val current = Settings(lastUpdateTime = 99, currentWallpaperUrl = "keep", currentWallpaperSubreddit = "keepcat")
        val parsed = parseBackupJson(json, current)!!
        assertEquals(listOf(category), parsed.categories)
        assertEquals(listOf(image), parsed.images)
        val s = parsed.settings!!
        assertEquals(12, s.intervalHours)
        assertFalse(s.allowLandscape)
        assertEquals("h1,h2", s.historyUrls)
        assertEquals("b1", s.blockedUrls)
        assertEquals(7, s.preferredScheduleHour)
        assertEquals("runtime fields are kept from the current settings", 99L, s.lastUpdateTime)
        assertEquals("keep", s.currentWallpaperUrl)
        assertEquals("keepcat", s.currentWallpaperSubreddit)
    }

    @Test fun `legacy reddit v1 backup imports images and ignores subreddits`() {
        val v1 = """{"settings":{"intervalHours":6,"wallpaperSource":1,"historyUrls":"x","blockedUrls":""},
            "favoriteSubreddits":[{"name":"earthporn","displayName":"EarthPorn","addedAt":1}],
            "favoriteImages":[{"id":"r1","title":"old","subreddit":"earthporn","url":"https://i.redd.it/a.jpg",
            "thumbnailUrl":"https://i.redd.it/t.jpg","addedAt":5}]}"""
        val parsed = parseBackupJson(v1, Settings())!!
        assertTrue(parsed.categories.isEmpty())
        val img = parsed.images.single()
        assertEquals("r1", img.id)
        assertEquals("", img.authorName)
        assertEquals(6, parsed.settings!!.intervalHours)
        assertTrue("allowLandscape keeps the current default", parsed.settings!!.allowLandscape)
    }

    @Test fun `malformed json returns null instead of throwing`() {
        assertNull(parseBackupJson("not json {", Settings()))
        assertNull(parseBackupJson("", Settings()))
    }

    @Test fun `entries missing required fields are skipped`() {
        val json = """{"favoriteImages":[{"id":"","url":"u"},{"id":"ok","url":"u2"},{"id":"nourl"}],
            "favoriteCategories":[{"slug":"","title":"x"},{"slug":"search:photos:fox","title":"fox","type":"search","mediaType":"photos"}]}"""
        val parsed = parseBackupJson(json, Settings())!!
        assertEquals(listOf("ok"), parsed.images.map { it.id })
        assertEquals(listOf("search:photos:fox"), parsed.categories.map { it.slug })
        assertNotNull(parsed)
        assertNull("no settings block means no settings change", parsed.settings)
    }
}
