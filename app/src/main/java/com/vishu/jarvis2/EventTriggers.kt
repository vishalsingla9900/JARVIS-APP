package com.vishu.jarvis2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter

/** Opt-in system events; never forwards notification or battery data to a cloud provider. */
class EventTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val enabled = try { Brain.flag("event_triggers", false) && Brain.on } catch (_: UninitializedPropertyAccessException) { false }
        if (!enabled) return
        when (intent?.action) {
            Intent.ACTION_BATTERY_LOW -> Brain.say("Phone की battery low है।")
            Intent.ACTION_POWER_CONNECTED -> Brain.say("Phone charging पर लग गया है।")
            Intent.ACTION_POWER_DISCONNECTED -> Brain.say("Phone charging से हट गया है।")
        }
    }

    companion object {
        fun filter() = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
    }
}

/** Android shows a system consent screen before this listener can receive notifications. */
class JarvisNotificationListener : android.service.notification.NotificationListenerService() {
    private var lastSpokenAt = 0L
    private val sensitive = Regex("(?i)(otp|one.time|verification code|password|passcode|upi|bank|payment|transaction|cvv|pin|पासवर्ड|ओटीपी|बैंक|भुगतान)")

    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {
        val enabled = try { Brain.flag("event_triggers", false) && Brain.on } catch (_: UninitializedPropertyAccessException) { false }
        if (sbn == null || !enabled) return
        if (sbn.packageName == packageName || sbn.isOngoing || (sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return
        val sourcePackage = sbn.packageName.lowercase()
        if (listOf("bank", "upi", "paytm", "phonepe", "gpay", "wallet", "authenticator").any { sourcePackage.contains(it) }) return
        val title = sbn.notification.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = sbn.notification.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val isCall = sbn.notification.category == android.app.Notification.CATEGORY_CALL
        if (title.isBlank() && body.isBlank() && !isCall) return
        val content = (if (isCall) "Incoming call. " else "") +
            listOf(title, body).filter { it.isNotBlank() }.joinToString(". ").take(180)
        if (sensitive.containsMatchIn(content)) return
        val now = System.currentTimeMillis()
        if (now - lastSpokenAt < 8000L) return
        lastSpokenAt = now
        val appLabel = try {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) { "An app" }
        Brain.say("New notification from $appLabel. $content")
    }
}
