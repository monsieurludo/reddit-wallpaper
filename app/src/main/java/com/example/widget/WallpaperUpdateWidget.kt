package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.R
import com.example.data.worker.WallpaperWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

class WallpaperUpdateWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_wallpaper_update)
            
            views.setTextViewText(R.id.widget_status_text, "Tap to Update")

            val intent = Intent(context, WallpaperUpdateWidget::class.java).apply {
                action = ACTION_UPDATE_WALLPAPER
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_button, pendingIntent)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_UPDATE_WALLPAPER) {
            // Update widget status immediately to "Analyzing..."
            try {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                val thisWidget = android.content.ComponentName(context, WallpaperUpdateWidget::class.java)
                val appWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
                if (appWidgetIds.isNotEmpty()) {
                    val views = RemoteViews(context.packageName, R.layout.widget_wallpaper_update)
                    views.setTextViewText(R.id.widget_status_text, "Analyzing...")
                    
                    val pendingIntent = PendingIntent.getBroadcast(
                        context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_button, pendingIntent)
                    appWidgetManager.updateAppWidget(appWidgetIds, views)
                }
            } catch (e: Exception) {
                // Ignore
            }

            android.widget.Toast.makeText(context, "Analyzing & fetching wallpaper...", android.widget.Toast.LENGTH_SHORT).show()
            com.example.utils.SchedulerLogger.log(context, "Widget update button clicked.")
            // Trigger wallpaper update using WorkManager
            val workRequest = OneTimeWorkRequestBuilder<WallpaperWorker>().build()
            WorkManager.getInstance(context).enqueue(workRequest)
        }
    }

    companion object {
        const val ACTION_UPDATE_WALLPAPER = "com.example.widget.ACTION_UPDATE_WALLPAPER"
    }
}
