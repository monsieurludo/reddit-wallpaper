package com.example.data

import com.example.data.api.UnsplashLinksDto
import com.example.data.api.UnsplashPhotoDto
import com.example.data.api.UnsplashSearchDto
import com.example.data.api.UnsplashUrlsDto
import com.example.data.api.UnsplashUserDto
import com.example.data.api.UnsplashUserLinksDto
import com.example.data.api.attributionUrl
import com.example.data.api.meetsQuality
import com.example.data.api.toPhoto
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsplashModelsTest {

    private fun dto(w: Int?, h: Int?) = UnsplashPhotoDto(id = "x", width = w, height = h)

    @Test fun `quality rejects width just under minimum`() =
        assertFalse(dto(1079, 2424).meetsQuality(true))

    @Test fun `quality rejects height just under minimum`() =
        assertFalse(dto(1080, 2423).meetsQuality(true))

    @Test fun `quality accepts exact minimum`() =
        assertTrue(dto(1080, 2424).meetsQuality(true))

    @Test fun `landscape accepted when allowed`() =
        assertTrue(dto(4000, 3000).meetsQuality(true))

    @Test fun `portrait accepted when landscape not allowed`() =
        assertTrue(dto(3000, 4000).meetsQuality(false))

    @Test fun `landscape and square rejected when not allowed`() {
        assertFalse(dto(4000, 3000).meetsQuality(false))
        assertFalse(dto(2500, 2500).meetsQuality(false))
    }

    @Test fun `null dimensions rejected`() {
        assertFalse(dto(null, 2424).meetsQuality(true))
        assertFalse(dto(1080, null).meetsQuality(true))
    }

    @Test fun `toPhoto maps urls title author and timestamp`() {
        val p = UnsplashPhotoDto(
            id = "abc",
            alt_description = "  a mountain  ",
            description = "ignored",
            width = 3000, height = 4000,
            created_at = "2026-11-01T10:00:00Z",
            urls = UnsplashUrlsDto(regular = "R", full = "F", raw = "W"),
            user = UnsplashUserDto(name = "Jane", links = UnsplashUserLinksDto(html = "https://unsplash.com/@jane")),
            links = UnsplashLinksDto(download_location = "https://api.unsplash.com/photos/abc/download")
        ).toPhoto("nature")
        assertEquals("a mountain", p.title)
        assertEquals("R", p.previewUrl)
        assertEquals("F", p.fullUrl)
        assertEquals("Jane", p.authorName)
        assertEquals("https://unsplash.com/@jane", p.authorUrl)
        assertEquals("https://api.unsplash.com/photos/abc/download", p.downloadLocationUrl)
        assertEquals("nature", p.category)
        assertEquals(java.time.Instant.parse("2026-11-01T10:00:00Z").epochSecond.toDouble(), p.createdAt!!, 0.0)
    }

    @Test fun `toPhoto falls back for urls title author and leaves timestamp null`() {
        val onlyRaw = UnsplashPhotoDto(id = "a", urls = UnsplashUrlsDto(raw = "W")).toPhoto("c")
        assertEquals("W", onlyRaw.previewUrl)
        assertEquals("W", onlyRaw.fullUrl)

        val onlyRegular = UnsplashPhotoDto(id = "b", urls = UnsplashUrlsDto(regular = "R")).toPhoto("c")
        assertEquals("R", onlyRegular.fullUrl)

        val bare = UnsplashPhotoDto(id = "c", description = "desc").toPhoto("c")
        assertEquals("desc", bare.title)
        assertEquals("Unsplash Creator", bare.authorName)
        assertEquals("https://unsplash.com", bare.authorUrl)
        assertNull(bare.createdAt)

        assertEquals("Untitled Wallpaper", UnsplashPhotoDto(id = "d").toPhoto("c").title)
    }

    @Test fun `attribution adds utm params with the right separator`() {
        assertEquals(
            "https://unsplash.com/@a?utm_source=personal_wallpaper_app&utm_medium=referral",
            attributionUrl("https://unsplash.com/@a")
        )
        assertEquals(
            "https://unsplash.com/@a?x=1&utm_source=personal_wallpaper_app&utm_medium=referral",
            attributionUrl("https://unsplash.com/@a?x=1")
        )
    }

    @Test fun `moshi parses search json`() {
        val json = """{"total":1,"total_pages":1,"results":[{"id":"q","width":1080,"height":2424,
            "urls":{"regular":"r","full":"f"},"user":{"name":"N","links":{"html":"h"}},
            "links":{"download_location":"d"},"unknown_field":5}]}"""
        val moshi = Moshi.Builder().build()
        val parsed = moshi.adapter(UnsplashSearchDto::class.java).fromJson(json)
        assertNotNull(parsed)
        assertEquals("q", parsed!!.results!!.single().id)
        assertEquals("d", parsed.results!!.single().links!!.download_location)
    }
}
