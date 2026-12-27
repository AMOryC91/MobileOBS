package com.mobileobs.media

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

/** Определяет, открыто ли выбранное приложение (по событиям использования). */
class AppGate(private val context: Context) {
    private var foreground = ""
    private var since = System.currentTimeMillis() - 3_600_000
    private var openedAt = 0L

    fun open(target: String): Boolean {
        if (!allowed(context)) return false // без разрешения не пропускаем ничего
        val now = System.currentTimeMillis()
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(since, now)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            @Suppress("DEPRECATION")
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) foreground = event.packageName
        }
        since = now - 1000 // события приходят с задержкой
        if (foreground != target) openedAt = 0L else if (openedAt == 0L) openedAt = now
        return openedAt != 0L && now - openedAt > 500 // пропускаем анимацию перехода
    }

    companion object {
        @Suppress("DEPRECATION")
        fun allowed(context: Context) = context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
        ) == AppOpsManager.MODE_ALLOWED
    }
}
