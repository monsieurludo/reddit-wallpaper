package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log

fun scaleAndCenterCropBitmap(context: Context, bitmap: Bitmap): Bitmap {
    return try {
        val metrics = context.resources.displayMetrics
        // Ignore WallpaperManager's desired dimensions because they are often very wide for parallax scrolling,
        // which causes extreme vertical cropping (zooming in) for portrait images.
        // Instead, fit the image to the screen's aspect ratio.
        val targetWidth = metrics.widthPixels
        val targetHeight = metrics.heightPixels
        
        if (targetWidth <= 0 || targetHeight <= 0) return bitmap

        val sourceWidth = bitmap.width
        val sourceHeight = bitmap.height

        val targetRatio = targetWidth.toFloat() / targetHeight.toFloat()
        val sourceRatio = sourceWidth.toFloat() / sourceHeight.toFloat()

        var cropWidth = sourceWidth
        var cropHeight = sourceHeight
        var cropX = 0
        var cropY = 0

        if (sourceRatio > targetRatio) {
            // Source is wider than target format (crop left and right)
            cropWidth = (sourceHeight * targetRatio).toInt()
            cropX = (sourceWidth - cropWidth) / 2
        } else {
            // Source is taller than target format (crop top and bottom)
            cropHeight = (sourceWidth / targetRatio).toInt()
            cropY = (sourceHeight - cropHeight) / 2
        }

        // To prevent any memory pressure and also unnecessary massive texture uploads on low-tier screens,
        // we can cap the dimension maximum (e.g. matching 2x desired dimension)
        // so that we maintain stellar crispiness without crashing the app with OutOfMemoryError.
        val maxTargetDim = Math.max(targetWidth, targetHeight) * 2
        val currentMaxDim = Math.max(cropWidth, cropHeight)
        
        val finalBitmap = if (currentMaxDim > maxTargetDim) {
            val scaleFactor = maxTargetDim.toFloat() / currentMaxDim
            val finalWidth = (cropWidth * scaleFactor).toInt().coerceAtLeast(1)
            val finalHeight = (cropHeight * scaleFactor).toInt().coerceAtLeast(1)
            
            val scaledBitmap = Bitmap.createBitmap(finalWidth, finalHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(scaledBitmap)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            
            val srcRect = android.graphics.Rect(cropX, cropY, cropX + cropWidth, cropY + cropHeight)
            val dstRect = android.graphics.Rect(0, 0, finalWidth, finalHeight)
            canvas.drawBitmap(bitmap, srcRect, dstRect, paint)
            scaledBitmap
        } else {
            Bitmap.createBitmap(bitmap, cropX, cropY, cropWidth, cropHeight)
        }
        
        finalBitmap
    } catch (e: Exception) {
        Log.e("WallpaperHelper", "Error in scaleAndCenterCropBitmap: ${e.message}", e)
        bitmap
    }
}
