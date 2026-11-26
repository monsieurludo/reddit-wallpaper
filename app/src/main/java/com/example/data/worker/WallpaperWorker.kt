package com.example.data.worker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkManager
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import com.example.R
import com.example.data.db.AppDatabase
import com.example.data.db.Settings
import com.example.data.repository.WallpaperRepository
import com.example.widget.WallpaperUpdateWidget

class WallpaperWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        Log.d("WallpaperWorker", "Starting scheduled background wallpaper rotation task.")
        com.example.utils.SchedulerLogger.log(applicationContext, "Background worker started.")
        
        return try {
            val database = AppDatabase.getDatabase(applicationContext)
            val repository = WallpaperRepository(
                com.example.data.repository.UnsplashFeed.shared,
                database.categoryDao(),
                database.imageDao(),
                database.settingsDao()
            )

            val success = repository.rotateWallpaper(applicationContext)
            // If it failed specifically because Unsplash's hourly limit is used up, say so honestly
            // (the widget & toast then explain the wait instead of blaming connection).
            val rateLimited = !success &&
                com.example.data.repository.UnsplashRateLimiter.secondsRemaining() > 0
            
            // Schedule the next run safely in a separate coroutine after a short delay
            // to ensure this worker has completely finished and is no longer in the RUNNING state.
            val settings = database.settingsDao().getSettings() ?: Settings()
            if (settings.isRotationEnabled) {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                    kotlinx.coroutines.delay(5000)
                    // A failed run must not look "overdue" or it would retry every few seconds.
                    scheduleWallpaperWorker(applicationContext, settings, resetSchedule = true, afterFailure = !success)
                }
            }

            // Update widget status text immediately
            try {
                val appWidgetManager = AppWidgetManager.getInstance(applicationContext)
                val thisWidget = android.content.ComponentName(applicationContext, WallpaperUpdateWidget::class.java)
                val appWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
                if (appWidgetIds.isNotEmpty()) {
                    val views = RemoteViews(applicationContext.packageName, R.layout.widget_wallpaper_update)
                    views.setTextViewText(
                        R.id.widget_status_text,
                        when {
                            success -> "Success!"
                            rateLimited -> "Limit reached"
                            else -> "Failed!"
                        }
                    )
                    
                    // Re-bind click intent to ensure button is interactive
                    val intent = Intent(applicationContext, WallpaperUpdateWidget::class.java).apply {
                        action = WallpaperUpdateWidget.ACTION_UPDATE_WALLPAPER
                    }
                    val pendingIntent = PendingIntent.getBroadcast(
                        applicationContext, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_button, pendingIntent)
                    appWidgetManager.updateAppWidget(appWidgetIds, views)
                }
            } catch (widgetEx: Exception) {
                Log.e("WallpaperWorker", "Failed to update widget UI: ${widgetEx.message}")
            }
            
            // Show toast to notify widget users of completion
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            handler.post {
                val msg = when {
                    success -> "Wallpaper updated successfully!"
                    rateLimited -> "Unsplash hourly limit reached. Try again later."
                    else -> "Could not update wallpaper. Verify connection."
                }
                android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show()
            }

            if (success) {
                Log.d("WallpaperWorker", "Background wallpaper rotation succeeded!")
                com.example.utils.SchedulerLogger.log(applicationContext, "Background rotation completed successfully.")
                Result.success()
            } else {
                Log.w("WallpaperWorker", "Background wallpaper rotation returned false.")
                com.example.utils.SchedulerLogger.log(applicationContext, "Background rotation returned false (failed).")
                Result.failure()
            }
        } catch (e: Exception) {
            Log.e("WallpaperWorker", "Exception in background wallpaper worker: ${e.message}", e)
            com.example.utils.SchedulerLogger.log(applicationContext, "Worker error: ${e.message}")
            
            // Reschedule next run on failure as well so the rotation schedule is not lost
            try {
                val database = AppDatabase.getDatabase(applicationContext)
                val settings = database.settingsDao().getSettings() ?: Settings()
                if (settings.isRotationEnabled) {
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                        kotlinx.coroutines.delay(5000)
                        scheduleWallpaperWorker(applicationContext, settings, resetSchedule = true, afterFailure = true)
                    }
                }
            } catch (reschedEx: Exception) {
                Log.e("WallpaperWorker", "Failed to reschedule on exception: ${reschedEx.message}")
            }
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "WallpaperRotation"
        /** Pre-Unsplash name; cancelled on every (re)schedule so upgrades never double-schedule. */
        const val LEGACY_WORK_NAME = "RedditWallpaperRotation"

        fun scheduleWallpaperWorker(
            context: Context,
            settings: Settings,
            resetSchedule: Boolean = false,
            afterFailure: Boolean = false
        ) {
            val workManager = WorkManager.getInstance(context)

            if (!settings.isRotationEnabled) {
                workManager.cancelUniqueWork(WORK_NAME)
                workManager.cancelUniqueWork(LEGACY_WORK_NAME)
                Log.d("WallpaperScheduler", "Scheduled periodic task cancelled.")
                com.example.utils.SchedulerLogger.log(context, "Automatic rotation disabled. Scheduled task cancelled.")
                return
            }

            val networkType = if (settings.onlyWifi) {
                NetworkType.UNMETERED
            } else {
                NetworkType.CONNECTED
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val decision = computeSchedule(
                settings,
                System.currentTimeMillis(),
                afterFailure = afterFailure,
                cooldownSeconds = com.example.data.repository.UnsplashRateLimiter.secondsRemaining()
            )
            val runImmediately = decision.runImmediately
            val debugReason = decision.reason
            val initialDelaySeconds = decision.delaySeconds

            val oneTimeWorkRequest = OneTimeWorkRequestBuilder<WallpaperWorker>()
                .setConstraints(constraints)
                .setInitialDelay(initialDelaySeconds, TimeUnit.SECONDS)
                .build()

            val policy = if (resetSchedule) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP

            // Upgrade path: drop any schedule still registered under the pre-Unsplash name.
            workManager.cancelUniqueWork(LEGACY_WORK_NAME)
            workManager.enqueueUniqueWork(
                WORK_NAME,
                policy,
                oneTimeWorkRequest
            )
            
            val schedLog = if (runImmediately) {
                "Run scheduled immediately (Reason: $debugReason)."
            } else {
                val nextTime = if (settings.preferredScheduleHour in 0..23) {
                    val cal = java.util.Calendar.getInstance()
                    cal.add(java.util.Calendar.SECOND, initialDelaySeconds.toInt())
                    val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                    sdf.format(cal.time)
                } else {
                    "${initialDelaySeconds / 60}m"
                }
                "Next rotation in ${initialDelaySeconds / 60}m (at $nextTime). Wifi: ${settings.onlyWifi}"
            }
            com.example.utils.SchedulerLogger.log(context, schedLog)
            Log.d("WallpaperScheduler", "OneTime task scheduled! Next run in ${initialDelaySeconds}s. Reason: $debugReason. Reset: $resetSchedule")
        }
    }
}
