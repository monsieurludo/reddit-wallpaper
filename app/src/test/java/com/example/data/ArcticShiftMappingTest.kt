package com.example.data

import com.example.data.api.ArcticPost
import com.example.data.repository.arcticPostsToRedditPosts
import com.example.data.repository.isImageUrl
import com.example.data.repository.toFullResRedditUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcticShiftMappingTest {

    private fun post(
        id: String = "abc",
        url: String? = "https://i.redd.it/abc.png",
        hint: String? = "image",
        nsfw: Boolean? = false,
        score: Int? = 42
    ) = ArcticPost(id, "Title", "illustration", url, hint, nsfw, score, 1795882958.0, "artist")

    @Test
    fun mapsImagePostWithRealScoreAndTimestamp() {
        val posts = arcticPostsToRedditPosts(listOf(post()), "illustration")
        assertEquals(1, posts.size)
        with(posts.first()) {
            assertEquals("t3_abc", id)
            assertEquals("https://i.redd.it/abc.png", url)
            assertEquals(42, score)
            assertEquals(1795882958.0, created_utc!!, 0.0)
            assertEquals("https://www.reddit.com/r/illustration/comments/abc/", permalink)
        }
    }

    @Test
    fun dropsGalleriesNonImagesAndNsfw() {
        val posts = arcticPostsToRedditPosts(
            listOf(
                post(id = "gallery", url = "https://www.reddit.com/gallery/abc", hint = null),
                post(id = "video", url = "https://v.redd.it/abc", hint = "hosted:video"),
                post(id = "nsfw", nsfw = true),
                post(id = "ok")
            ),
            "illustration"
        )
        assertEquals(listOf("t3_ok"), posts.map { it.id })
    }

    @Test
    fun upgradesPreviewUrlToFullRes() {
        val posts = arcticPostsToRedditPosts(
            listOf(post(url = "https://preview.redd.it/abc.png?width=640&s=x")), "illustration"
        )
        assertEquals("https://i.redd.it/abc.png", posts.first().url)
        assertFalse(posts.first().url!!.contains("preview.redd.it"))
    }

    @Test
    fun imageFilterAcceptsRedditHostsAndQueryStrings() {
        assertTrue(isImageUrl("https://i.redd.it/abc.png"))
        assertTrue(isImageUrl("https://preview.redd.it/abc.jpeg?width=640&s=x"))
        assertFalse(isImageUrl("https://www.reddit.com/gallery/abc"))
        assertFalse(isImageUrl(null))
        assertEquals("https://i.redd.it/a.png", toFullResRedditUrl("https://preview.redd.it/a.png?width=1"))
    }
}
