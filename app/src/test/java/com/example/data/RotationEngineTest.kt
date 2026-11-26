package com.example.data

import android.graphics.Bitmap
import com.example.data.api.UnsplashPhoto
import com.example.data.repository.decodeSampled
import com.example.data.repository.toFavorite
import com.example.data.repository.toPhoto
import com.example.data.repository.pickRotationCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RotationEngineTest {
    private fun photo(id: String) = UnsplashPhoto(
        id = id, title = id, category = "c", previewUrl = "p-$id", fullUrl = "f-$id",
        width = 1080, height = 2424, authorName = "a", authorUrl = "u", downloadLocationUrl = "d", createdAt = null
    )

    @Test fun `blocked photos are always excluded`() {
        val result = pickRotationCandidates(listOf(photo("a"), photo("b")), history = emptyList(), blocked = listOf("f-a"))
        assertEquals(listOf("b"), result.map { it.id })
    }

    @Test fun `history is skipped while other candidates remain`() {
        val result = pickRotationCandidates(listOf(photo("a"), photo("b"), photo("c")), history = listOf("f-b"), blocked = emptyList())
        assertEquals(listOf("a", "c"), result.map { it.id })
    }

    @Test fun `history is ignored when it would leave nothing but blocked is still enforced`() {
        val photos = listOf(photo("a"), photo("b"))
        val result = pickRotationCandidates(photos, history = listOf("f-a", "f-b"), blocked = listOf("f-b"))
        assertEquals(listOf("a"), result.map { it.id })
    }

    @Test fun `everything blocked yields nothing`() {
        val result = pickRotationCandidates(listOf(photo("a")), history = emptyList(), blocked = listOf("f-a"))
        assertTrue(result.isEmpty())
    }

    private fun pngBytes(w: Int, h: Int): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    @Test fun `decodeSampled downsamples oversized images to the max long side`() {
        val decoded = decodeSampled(pngBytes(1500, 1000), maxLongSide = 500)
        assertNotNull(decoded)
        val longSide = maxOf(decoded!!.width, decoded.height)
        assertTrue("long side $longSide", longSide <= 500 && longSide >= 250)
    }

    @Test fun `decodeSampled leaves small images at full size`() {
        val decoded = decodeSampled(pngBytes(300, 200), maxLongSide = 500)
        assertEquals(300, decoded!!.width)
        assertEquals(200, decoded.height)
    }

    @Test fun `decodeSampled returns null for garbage bytes`() {
        assertNull(decodeSampled(byteArrayOf(1, 2, 3, 4), maxLongSide = 500))
    }
}

@RunWith(RobolectricTestRunner::class)
class PhotoMappersTest {
    private val photo = UnsplashPhoto(
        id = "p1", title = "T", category = "nature", previewUrl = "prev", fullUrl = "full",
        width = 3000, height = 4000, authorName = "Jane", authorUrl = "https://unsplash.com/@jane",
        downloadLocationUrl = "dl", createdAt = 5.0
    )

    @Test fun `photo to favorite keeps urls and attribution`() {
        val fav = photo.toFavorite()
        assertEquals("p1", fav.id)
        assertEquals("full", fav.url)
        assertEquals("prev", fav.thumbnailUrl)
        assertEquals("nature", fav.subreddit)
        assertEquals("Jane", fav.authorName)
        assertEquals("https://unsplash.com/@jane", fav.authorUrl)
        assertEquals("dl", fav.downloadLocationUrl)
    }

    @Test fun `favorite back to photo round trips urls and attribution`() {
        val back = photo.toFavorite().toPhoto()
        assertEquals("full", back.fullUrl)
        assertEquals("prev", back.previewUrl)
        assertEquals("Jane", back.authorName)
        assertEquals("dl", back.downloadLocationUrl)
    }

    @Test fun `legacy favorite without attribution maps to blank author fields`() {
        val legacy = com.example.data.db.FavoriteImage(
            id = "r1", title = "old", subreddit = "earthporn", url = "https://i.redd.it/a.jpg",
            thumbnailUrl = "https://i.redd.it/t.jpg", addedAt = 5000
        ).toPhoto()
        assertEquals("", legacy.authorName)
        assertEquals("", legacy.authorUrl)
        assertEquals("", legacy.downloadLocationUrl)
        assertEquals(5.0, legacy.createdAt!!, 0.0)
    }
}
