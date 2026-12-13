package com.ultron.assistant

import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class UltronNotificationService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val notification = sbn.notification
        val extras = notification.extras
        val appName = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(sbn.packageName, 0)
            ).toString()
        } catch (_: Exception) {
            sbn.packageName
        }
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val summary = extras.getCharSequence("android.bigText")?.toString().orEmpty().ifBlank { text }
        if (title.isBlank() && summary.isBlank()) return
        val prefs = getSharedPreferences(WakeAssistantService.PREFS, Context.MODE_PRIVATE)
        val entry = buildString {
            append(appName)
            append(": ")
            if (title.isNotBlank()) append(title).append(" — ")
            append(summary.take(600))
        }
        val previous = prefs.getString("notification_history", "").orEmpty()
        prefs.edit()
            .putString("notification_history", (entry + "\n" + previous).lines().distinct().take(20).joinToString("\n"))
            .apply()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) = Unit

    companion object {
        fun latest(context: Context): String =
            context.getSharedPreferences(WakeAssistantService.PREFS, Context.MODE_PRIVATE)
                .getString("notification_history", "")
                .orEmpty()
                .lineSequence()
                .filter(String::isNotBlank)
                .take(5)
                .joinToString("; ")
    }
}
