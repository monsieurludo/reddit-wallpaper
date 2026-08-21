package com.example.data

import com.example.data.api.parseIso8601ToUtc
import com.example.data.repository.isImageUrl
import com.example.data.repository.parseRedditRss
import com.example.data.repository.toFullResRedditUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the RSS-first fetch path. These are the guarantees that fix the
 * "stale images / sort-by-newest lies" bug: real timestamps only, no fabrication,
 * and posts without images are dropped.
 */
class RedditRssParsingTest {

    private fun entry(
        id: String,
        title: String,
        published: String?,
        contentHtml: String
    ): String {
        val publishedTag = if (published != null) "<published>$published</published>" else ""
        return """
            <entry>
              <id>$id</id>
              <title>$title</title>
              <link href="https://www.reddit.com/r/wallpaper/comments/${id.removePrefix("t3_")}/x/" />
              $publishedTag
              <author><name>u/tester</name></author>
              <content type="html">${contentHtml.replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")}</content>
            </entry>
        """.trimIndent()
    }

    private fun feed(vararg entries: String): String =
        "<feed>${entries.joinToString("\n")}</feed>"

    @Test
    fun parsesImagePostWithRealTimestampAndId() {
        val xml = feed(
            entry(
                id = "t3_abc123",
                title = "A lovely mountain",
                published = "2026-08-10T12:00:00+00:00",
                contentHtml = """<div><a href="https://i.redd.it/abc123.jpg"><img src="https://preview.redd.it/abc123.jpg" /></a></div>"""
            )
        )

        val posts = parseRedditRss(xml, "wallpaper")

        assertEquals(1, posts.size)
        val post = posts.first()
        assertEquals("t3_abc123", post.id)
        assertEquals("A lovely mountain", post.title)
        assertEquals("https://i.redd.it/abc123.jpg", post.url)
        assertFalse("url must not be a preview", post.url!!.contains("preview.redd.it"))
        // Real timestamp, derived from the same ISO parser (no hardcoded magic epoch).
        assertEquals(parseIso8601ToUtc("2026-08-10T12:00:00+00:00")!!, post.created_utc!!, 0.0)
    }

    @Test
    fun missingDateYieldsNullTimestampNeverFabricated() {
        val xml = feed(
            entry(
                id = "t3_nodate",
                title = "No date here",
                published = null,
                contentHtml = """<div><img src="https://i.redd.it/nodate.png" /></div>"""
            )
        )

        val posts = parseRedditRss(xml, "wallpaper")

        assertEquals(1, posts.size)
        // The whole point of the revamp: a missing date must be null, not a made-up value.
        assertNull(posts.first().created_utc)
    }

    @Test
    fun dropsPostsWithoutImages() {
        val xml = feed(
            entry(
                id = "t3_textonly",
                title = "Just a discussion",
                published = "2026-08-10T12:00:00Z",
                contentHtml = """<div><p>No image, only text and a comments link.</p></div>"""
            )
        )

        val posts = parseRedditRss(xml, "wallpaper")

        assertTrue("text-only posts should be dropped", posts.isEmpty())
    }

    @Test
    fun realFeedEntryYieldsFullResDirectImageUrl() {
        // Reproduces the ACTUAL r/wallpaper/new.rss shape: the content HTML is
        // double-encoded (&amp;amp;) and contains a cropped preview.redd.it <img src>
        // WITH a query string, plus a clean full-res i.redd.it [link]. The wallpaper
        // should use the full-res direct link, not the query-string preview.
        val rawContent =
            "&lt;table&gt; &lt;tr&gt;&lt;td&gt; " +
            "&lt;a href=&quot;https://www.reddit.com/r/wallpaper/comments/abc/x/&quot;&gt; " +
            "&lt;img src=&quot;https://preview.redd.it/abc.jpeg?width=640&amp;amp;crop=smart&amp;amp;auto=webp&amp;amp;s=deadbeef&quot; /&gt; " +
            "&lt;/a&gt; &lt;/td&gt;&lt;td&gt; submitted by " +
            "&lt;span&gt;&lt;a href=&quot;https://i.redd.it/abc.jpeg&quot;&gt;[link]&lt;/a&gt;&lt;/span&gt; " +
            "&lt;/td&gt;&lt;/tr&gt;&lt;/table&gt;"
        val xml = """
            <feed>
              <entry>
                <id>t3_abc</id>
                <title>A real-looking post</title>
                <link href="https://www.reddit.com/r/wallpaper/comments/abc/x/" />
                <published>2026-08-11T08:00:00+00:00</published>
                <author><name>/u/tester</name></author>
                <content type="html">$rawContent</content>
              </entry>
            </feed>
        """.trimIndent()

        val posts = parseRedditRss(xml, "wallpaper")

        assertEquals(1, posts.size)
        val post = posts.first()
        // The full-res direct image must be chosen as the wallpaper URL,
        // and it must survive the image filter (clean host, no query string).
        assertEquals("https://i.redd.it/abc.jpeg", post.url)
        assertTrue("full-res url must pass image filter", isImageUrl(post.url))
    }

    @Test
    fun imageFilterAcceptsPreviewHostAndQueryStrings() {
        assertTrue(isImageUrl("https://i.redd.it/abc.jpeg"))
        assertTrue(isImageUrl("https://preview.redd.it/abc.jpeg?width=640&crop=smart&s=x"))
        assertTrue(isImageUrl("https://external-preview.redd.it/abc.png?auto=webp&s=y"))
        assertTrue(isImageUrl("https://i.imgur.com/abc.jpg"))
        assertEquals(false, isImageUrl("https://www.reddit.com/r/wallpaper/comments/abc/x/"))
        assertEquals(false, isImageUrl(null))
    }

    @Test
    fun upgradesPreviewUrlToFullResolution() {
        // The cropped preview and full-res original share the same image ID.
        assertEquals(
            "https://i.redd.it/abc123.png",
            toFullResRedditUrl("https://preview.redd.it/abc123.png?width=640&crop=smart&auto=webp&s=deadbeef")
        )
        // Already full-res / unrelated URLs pass through unchanged.
        assertEquals("https://i.redd.it/xyz.jpeg", toFullResRedditUrl("https://i.redd.it/xyz.jpeg"))
        assertEquals("https://i.imgur.com/x.jpg", toFullResRedditUrl("https://i.imgur.com/x.jpg"))
        // External previews have no i.redd.it original, so leave them alone.
        assertEquals(
            "https://external-preview.redd.it/x.jpg?s=y",
            toFullResRedditUrl("https://external-preview.redd.it/x.jpg?s=y")
        )
        assertNull(toFullResRedditUrl(null))
    }

    @Test
    fun fallbackToPreviewStillYieldsFullResUrl() {
        // A post whose [link] is NOT a direct image (so the parser falls back to the
        // preview src) must still produce a full-res i.redd.it wallpaper URL.
        val rawContent =
            "&lt;a href=&quot;https://www.reddit.com/r/x/comments/abc/&quot;&gt; " +
            "&lt;img src=&quot;https://preview.redd.it/fallbackid.png?width=640&amp;amp;s=zzz&quot; /&gt;&lt;/a&gt; " +
            "&lt;span&gt;&lt;a href=&quot;https://www.reddit.com/r/x/comments/abc/&quot;&gt;[link]&lt;/a&gt;&lt;/span&gt;"
        val xml = """
            <feed>
              <entry>
                <id>t3_fb</id>
                <title>Fallback post</title>
                <published>2026-08-13T00:00:00Z</published>
                <content type="html">$rawContent</content>
              </entry>
            </feed>
        """.trimIndent()

        val posts = parseRedditRss(xml, "x")

        assertEquals(1, posts.size)
        assertEquals("https://i.redd.it/fallbackid.png", posts.first().url)
    }

    /**
     * Invariant: post.url (the field used to download and set the wallpaper) must NEVER
     * contain "preview.redd.it" regardless of what the RSS feed contains. Covers the
     * three possible feed shapes in one shot:
     *   A — clean i.redd.it [link] (happy path)
     *   B — [link] points at comments page, parser falls back to preview src
     *   C — no [link] at all, only a preview src
     */
    @Test
    fun wallpaperUrlNeverContainsPreviewReddIt() {
        // Shape A: clean [link] — should use i.redd.it directly
        val entryA =
            "&lt;img src=&quot;https://preview.redd.it/aaa.png?width=640&amp;amp;s=x&quot;/&gt; " +
            "&lt;span&gt;&lt;a href=&quot;https://i.redd.it/aaa.png&quot;&gt;[link]&lt;/a&gt;&lt;/span&gt;"

        // Shape B: [link] is a comment URL (not an image) — parser falls back to preview src,
        // which must be upgraded to i.redd.it
        val entryB =
            "&lt;img src=&quot;https://preview.redd.it/bbb.jpeg?width=640&amp;amp;s=y&quot;/&gt; " +
            "&lt;span&gt;&lt;a href=&quot;https://www.reddit.com/r/x/comments/bbb/title/&quot;&gt;[link]&lt;/a&gt;&lt;/span&gt;"

        // Shape C: no [link] span at all, only a preview src — must be upgraded
        val entryC =
            "&lt;img src=&quot;https://preview.redd.it/ccc.webp?width=640&amp;amp;s=z&quot;/&gt;"

        fun makeEntry(id: String, content: String) = """
            <entry>
              <id>$id</id><title>Post $id</title>
              <published>2026-08-13T00:00:00Z</published>
              <content type="html">$content</content>
            </entry>
        """.trimIndent()

        val xml = "<feed>${makeEntry("t3_a", entryA)}${makeEntry("t3_b", entryB)}${makeEntry("t3_c", entryC)}</feed>"
        val posts = parseRedditRss(xml, "test")

        assertEquals("expected 3 posts", 3, posts.size)
        posts.forEach { post ->
            assertFalse(
                "post.url must never contain preview.redd.it (got: ${post.url})",
                post.url?.contains("preview.redd.it") == true
            )
            assertTrue(
                "post.url must start with https://i.redd.it (got: ${post.url})",
                post.url?.startsWith("https://i.redd.it/") == true
            )
        }
    }

    @Test
    fun parseIso8601HandlesZAndOffsetForms() {
        // "Z" and "+00:00" denote the same instant.
        assertEquals(
            parseIso8601ToUtc("2026-08-10T12:00:00+00:00")!!,
            parseIso8601ToUtc("2026-08-10T12:00:00Z")!!,
            0.0
        )
        assertNull(parseIso8601ToUtc(null))
        assertNull(parseIso8601ToUtc(""))
        assertNull(parseIso8601ToUtc("not-a-date"))
    }
}
