package com.example.data

import androidx.test.core.app.ApplicationProvider
import coil.request.CachePolicy
import com.example.buildAppImageLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ImageCacheTest {
    @Test fun `app image loader never writes images to disk`() {
        val loader = buildAppImageLoader(ApplicationProvider.getApplicationContext())
        assertNull("no disk cache means no image files on the phone", loader.diskCache)
        assertEquals(CachePolicy.DISABLED, loader.defaults.diskCachePolicy)
    }
}
