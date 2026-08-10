package com.example.data.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.data.db.AppDatabase
import com.example.data.db.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            Log.d("BootReceiver", "Device booted. Rescheduling wallpaper worker if enabled.")
            com.example.utils.SchedulerLogger.log(context, "Device turned on (booted). Rescheduling wallpaper task.")
            
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val database = AppDatabase.getDatabase(context.applicationContext)
                    val settings = database.settingsDao().getSettings() ?: Settings()
                    if (settings.isRotationEnabled) {
                        WallpaperWorker.scheduleWallpaperWorker(context.applicationContext, settings, resetSchedule = true)
                        Log.d("BootReceiver", "Wallpaper worker rescheduled successfully after boot.")
                    }
                } catch (e: Exception) {
                    Log.e("BootReceiver", "Failed to reschedule wallpaper worker on boot: ${e.message}", e)
                    com.example.utils.SchedulerLogger.log(context, "Boot reschedule failed: ${e.message}")
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
