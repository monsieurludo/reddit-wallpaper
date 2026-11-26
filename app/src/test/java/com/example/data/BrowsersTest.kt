package com.example.data

import com.example.data.api.UnsplashPage
import com.example.data.api.UnsplashPhoto
import com.example.data.repository.CategoryRef
import com.example.data.repository.MediaType
import com.example.data.repository.UnsplashKeyMissingException
import com.example.data.repository.UnsplashRateLimitedException
import com.example.ui.DetailBrowser
import com.example.ui.ExploreBrowser
import com.example.ui.UiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private fun photo(id: String) = UnsplashPhoto(
    id = id, title = id, category = "c", previewUrl = "p", fullUrl = "f-$id", width = 1080, height = 2424,
    authorName = "a", authorUrl = "u", downloadLocationUrl = "d", createdAt = null
)

private fun page(vararg ids: String, p: Int = 1, more: Boolean = true) =
    UnsplashPage(ids.map { photo(it) }, p, more)

/**
 * A foreground scope: advanceUntilIdle() ignores backgroundScope work, and a separate Job
 * means runTest does not wait for it to finish.
 */
private fun TestScope.fg() = CoroutineScope(coroutineContext + Job())

private val nature = CategoryRef("topic", "nature", MediaType.PHOTOS)
private val space = CategoryRef("topic", "space", MediaType.PHOTOS)

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreBrowserTest {
    @Test fun `a slow earlier response cannot overwrite a newer one`() = runTest {
        val gate = CompletableDeferred<UnsplashPage>()
        val b = ExploreBrowser(fg(), { true }) { ref, _ ->
            if (ref.key == "nature") gate.await() else page("space1")
        }
        b.browse(nature); runCurrent()
        b.browse(space); advanceUntilIdle()
        gate.complete(page("nature1")); advanceUntilIdle()

        assertEquals(space, b.category.value)
        val state = b.state.value
        assertTrue("state was $state", state is UiState.Success)
        assertEquals(listOf("space1"), (state as UiState.Success).data.map { it.id })
    }

    @Test fun `a cancelled request never shows up as an error`() = runTest {
        val gate = CompletableDeferred<UnsplashPage>()
        val b = ExploreBrowser(fg(), { true }) { ref, _ ->
            if (ref.key == "nature") gate.await() else page("s")
        }
        b.browse(nature); runCurrent()
        b.browse(space); advanceUntilIdle()
        assertTrue(b.state.value is UiState.Success)
    }

    @Test fun `empty result and failures become friendly errors`() = runTest {
        var mode = 0
        val b = ExploreBrowser(fg(), { true }) { _, _ ->
            when (mode) {
                0 -> UnsplashPage(emptyList(), 1, false)
                1 -> throw UnsplashRateLimitedException("x", 600)
                2 -> throw UnsplashKeyMissingException()
                else -> throw IOException("offline")
            }
        }
        for (m in 0..3) {
            mode = m; b.browse(nature); advanceUntilIdle()
            assertTrue("mode $m", b.state.value is UiState.Error)
        }
        mode = 1; b.browse(nature); advanceUntilIdle()
        assertTrue((b.state.value as UiState.Error).message.contains("10 min"))
    }

    @Test fun `every browse reads the landscape setting fresh`() = runTest {
        var landscape = true
        val seen = mutableListOf<Boolean>()
        val b = ExploreBrowser(fg(), { landscape }) { _, l -> seen += l; page("a") }
        b.browse(nature); advanceUntilIdle()
        landscape = false
        b.reload(); advanceUntilIdle()
        assertEquals(listOf(true, false), seen)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DetailBrowserTest {
    private fun TestScopeHolder.browser(
        landscape: () -> Boolean = { true },
        load: suspend (CategoryRef, Int, String, Boolean) -> UnsplashPage
    ) = DetailBrowser(scope, { landscape() }, load) { messages += it }

    private class TestScopeHolder(val scope: kotlinx.coroutines.CoroutineScope) {
        val messages = mutableListOf<String>()
    }

    @Test fun `open loads the first page`() = runTest {
        val h = TestScopeHolder(fg())
        val b = h.browser { _, p, _, _ -> page("a$p", p = p) }
        b.open(nature); advanceUntilIdle()
        assertEquals(listOf("a1"), b.photos.value.map { it.id })
        assertFalse(b.isLoading.value)
        assertNull(b.error.value)
    }

    @Test fun `a failed load-more stops paging and tells the user once`() = runTest {
        val h = TestScopeHolder(fg())
        var calls = 0
        val b = h.browser { _, p, _, _ -> calls++; if (p == 1) page("a") else throw IOException("offline") }
        b.open(nature); advanceUntilIdle()
        b.loadMore(); advanceUntilIdle()
        assertEquals(2, calls)
        repeat(5) { b.loadMore(); advanceUntilIdle() }
        assertEquals("no request storm", 2, calls)
        assertEquals(1, h.messages.size)
        assertEquals(listOf("a"), b.photos.value.map { it.id })
        assertNull("photos stay visible, no blocking error", b.error.value)
    }

    @Test fun `an empty fully-filtered page stops paging instead of looping`() = runTest {
        val h = TestScopeHolder(fg())
        var calls = 0
        val b = h.browser { _, p, _, _ -> calls++; if (p == 1) page("a") else UnsplashPage(emptyList(), p, true) }
        b.open(nature); advanceUntilIdle()
        b.loadMore(); advanceUntilIdle()
        repeat(5) { b.loadMore(); advanceUntilIdle() }
        assertEquals(2, calls)
    }

    @Test fun `switching category while loading discards the stale result`() = runTest {
        val h = TestScopeHolder(fg())
        val gate = CompletableDeferred<UnsplashPage>()
        val b = h.browser { ref, _, _, _ -> if (ref.key == "nature") gate.await() else page("space1") }
        b.open(nature); runCurrent()
        b.open(space); advanceUntilIdle()
        gate.complete(page("nature1")); advanceUntilIdle()
        assertEquals(space, b.category.value)
        assertEquals(listOf("space1"), b.photos.value.map { it.id })
        assertFalse(b.isLoading.value)
    }

    @Test fun `changing the order while loading applies the new order`() = runTest {
        val h = TestScopeHolder(fg())
        val gate = CompletableDeferred<UnsplashPage>()
        val b = h.browser { _, _, order, _ -> if (order == "latest") gate.await() else page("popular1") }
        b.open(nature); runCurrent()
        b.setOrder("popular"); advanceUntilIdle()
        gate.complete(page("latest1")); advanceUntilIdle()
        assertEquals(listOf("popular1"), b.photos.value.map { it.id })
        assertEquals("popular", b.order.value)
    }

    @Test fun `close cancels the in-flight load and clears state`() = runTest {
        val h = TestScopeHolder(fg())
        val gate = CompletableDeferred<UnsplashPage>()
        val b = h.browser { _, _, _, _ -> gate.await() }
        b.open(nature); runCurrent()
        b.close()
        gate.complete(page("late")); advanceUntilIdle()
        assertNull(b.category.value)
        assertTrue(b.photos.value.isEmpty())
        assertFalse(b.isLoading.value)
    }

    @Test fun `rate limited first page shows a countdown then retries once it clears`() = runTest {
        val h = TestScopeHolder(fg())
        var calls = 0
        val b = h.browser { _, _, _, _ -> if (calls++ == 0) throw UnsplashRateLimitedException("x", 3) else page("a") }
        b.open(nature); runCurrent()
        assertNotNull(b.error.value)
        assertEquals(3, b.cooldownSeconds.value)
        advanceTimeBy(1_100)
        assertEquals(2, b.cooldownSeconds.value)
        advanceUntilIdle()
        assertEquals(listOf("a"), b.photos.value.map { it.id })
        assertNull(b.error.value)
        assertEquals(0, b.cooldownSeconds.value)
        assertEquals(2, calls)
    }

    @Test fun `closing during a countdown cancels the retry`() = runTest {
        val h = TestScopeHolder(fg())
        var calls = 0
        val b = h.browser { _, _, _, _ -> calls++; throw UnsplashRateLimitedException("x", 5) }
        b.open(nature); runCurrent()
        b.close()
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(0, b.cooldownSeconds.value)
    }

    @Test fun `rate limited load-more keeps the photos stops paging and informs`() = runTest {
        val h = TestScopeHolder(fg())
        var calls = 0
        val b = h.browser { _, p, _, _ -> calls++; if (p == 1) page("a") else throw UnsplashRateLimitedException("x", 600) }
        b.open(nature); advanceUntilIdle()
        b.loadMore(); advanceUntilIdle()
        repeat(3) { b.loadMore(); advanceUntilIdle() }
        assertEquals(2, calls)
        assertEquals(1, h.messages.size)
        assertTrue(h.messages.single().contains("10 min"))
        assertEquals(listOf("a"), b.photos.value.map { it.id })
    }

    @Test fun `refresh reads the landscape setting again`() = runTest {
        val h = TestScopeHolder(fg())
        var landscape = true
        val seen = mutableListOf<Boolean>()
        val b = h.browser({ landscape }) { _, _, _, l -> seen += l; page("a") }
        b.open(nature); advanceUntilIdle()
        landscape = false
        b.refresh(); advanceUntilIdle()
        assertEquals(listOf(true, false), seen)
    }

    @Test fun `the page reported by the feed drives the next request`() = runTest {
        val h = TestScopeHolder(fg())
        val requested = mutableListOf<Int>()
        val b = h.browser { _, p, _, _ -> requested += p; if (p == 1) page("a", p = 2) else page("b", p = p) }
        b.open(nature); advanceUntilIdle()
        b.loadMore(); advanceUntilIdle()
        assertEquals(listOf(1, 3), requested)
    }

    @Test fun `media switch reloads the same topic as illustrations`() = runTest {
        val h = TestScopeHolder(fg())
        val seen = mutableListOf<CategoryRef>()
        val b = h.browser { ref, _, _, _ -> seen += ref; page("a") }
        b.open(nature); advanceUntilIdle()
        b.setMedia(MediaType.ILLUSTRATIONS); advanceUntilIdle()
        assertEquals(nature.copy(media = MediaType.ILLUSTRATIONS), b.category.value)
        assertEquals(2, seen.size)
    }
}
