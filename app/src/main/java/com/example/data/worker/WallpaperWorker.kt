package com.example.data.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.api.RedditService
import com.example.data.db.AppDatabase
import com.example.data.repository.WallpaperRepository

class WallpaperWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        Log.d("WallpaperWorker", "Starting scheduled background wallpaper rotation task.")
        return try {
            val database = AppDatabase.getDatabase(applicationContext)
            val redditService = RedditService.create()
            val repository = WallpaperRepository(
                redditService,
                database.subredditDao(),
                database.imageDao(),
                database.settingsDao()
            )

            val success = repository.rotateWallpaper(applicationContext)
            if (success) {
                Log.d("WallpaperWorker", "Background wallpaper rotation succeeded!")
                Result.success()
            } else {
                Log.w("WallpaperWorker", "Background wallpaper rotation returned false.")
                Result.failure()
            }
        } catch (e: Exception) {
            Log.e("WallpaperWorker", "Exception in background wallpaper worker: ${e.message}", e)
            Result.retry()
        }
    }
}
