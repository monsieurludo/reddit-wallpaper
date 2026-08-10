package com.example.utils

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SchedulerLogger {
    private const val PREFS_NAME = "wallpaper_scheduler_logs"
    private const val MAX_LOGS = 25

    @Synchronized
    fun log(context: Context, message: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val currentLogs = getLogs(context).toMutableList()
        
        val timestamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val formattedMessage = "[$timestamp] $message"
        
        currentLogs.add(0, formattedMessage)
        val truncatedLogs = currentLogs.take(MAX_LOGS)
        
        val orderedString = truncatedLogs.joinToString("\n")
        prefs.edit().putString("ordered_logs", orderedString).apply()
    }

    fun getLogs(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val orderedString = prefs.getString("ordered_logs", "") ?: ""
        if (orderedString.isBlank()) return emptyList()
        return orderedString.split("\n")
    }

    @Synchronized
    fun clearLogs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
    }
}
