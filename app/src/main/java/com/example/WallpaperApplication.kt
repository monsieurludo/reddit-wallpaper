package com.example

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.request.CachePolicy

/**
 * Coil loader that never writes images to disk. Wallpapers are fetched into memory, shown,
 * and (when applied) handed to WallpaperManager; no copies pile up in the app's cache.
 * The cost is that re-opening a picture after the memory cache evicts it downloads it again.
 */
fun buildAppImageLoader(context: Context): ImageLoader =
    ImageLoader.Builder(context)
        .diskCache(null)
        .diskCachePolicy(CachePolicy.DISABLED)
        .crossfade(true)
        .build()

class WallpaperApplication : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = buildAppImageLoader(this)
}
