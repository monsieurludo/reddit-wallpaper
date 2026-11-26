package com.example.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.data.api.UnsplashPhoto

/**
 * Picks rotation candidates. History/blocked lists hold full-resolution URLs.
 * Blocked photos are NEVER returned; recent history is skipped unless that would
 * leave nothing to choose from.
 */
fun pickRotationCandidates(
    photos: List<UnsplashPhoto>,
    history: List<String>,
    blocked: List<String>
): List<UnsplashPhoto> {
    val notBlocked = photos.filter { it.fullUrl !in blocked }
    val fresh = notBlocked.filter { it.fullUrl !in history }
    return if (fresh.isNotEmpty()) fresh else notBlocked
}

/**
 * Decodes [bytes] with a sample size chosen so the longest side is at most [maxLongSide].
 * Unsplash `urls.full` images can be 6000+ px; decoding them whole risks an OOM.
 * Returns null when the bytes are not a decodable image.
 */
fun decodeSampled(bytes: ByteArray, maxLongSide: Int = 4096): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    var longSide = maxOf(bounds.outWidth, bounds.outHeight)
    // Keep halving until the decoded long side fits within maxLongSide.
    while (longSide > maxLongSide) {
        sample *= 2
        longSide = (longSide + 1) / 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}
