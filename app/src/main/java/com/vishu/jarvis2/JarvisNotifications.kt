package com.vishu.jarvis2

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Notification access bridge used by PhoneCommands.kt.
 *
 * The user must explicitly enable JARVIS under Android's Notification access settings.
 * This service only reads notifications after that system-level approval.
 */
object JarvisNotifications {
    private const val TAG = "JARVIS-Notifications"
    private const val MAX_STORED = 50
    private const val SUMMARY_LIMIT = 7
    private const val MAX_TITLE_LENGTH = 100
    private const val MAX_TEXT_LENGTH = 260

    @Volatile
    var i: JarvisNotificationListener? = null
        private set

    private data class Entry(
        val key: String,
        val packageName: String,
        val title: String,
        val text: String,
        val postedAt: Long,
        val notification: Notification
    )

    private val lock = Any()
    private val recent = mutableListOf<Entry>()

    internal fun attach(service: JarvisNotificationListener) {
        i = service
    }

    internal fun detach(service: JarvisNotificationListener) {
        if (i === service) i = null
    }

    internal fun record(sbn: StatusBarNotification, ownPackage: String) {
        try {
            if (sbn.packageName == ownPackage) return

            val notification = sbn.notification ?: return
            if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

            val extras = notification.extras ?: Bundle()
            val title = sequenceOf(
                extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

            val text = sequenceOf(
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
                extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
                extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString(),
                extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotBlank) }
                ?.joinToString("; ")
                .orEmpty()

            val finalText = (if (text.isNotBlank()) text else lines)
                .replace(Regex("\\s+"), " ")
                .take(MAX_TEXT_LENGTH)

            // Ignore silent/empty notifications: there is nothing useful to read or reply to.
            if (title.isBlank() && finalText.isBlank()) return

            val entry = Entry(
                key = sbn.key ?: "${sbn.packageName}:${sbn.postTime}",
                packageName = sbn.packageName.orEmpty(),
                title = title.replace(Regex("\\s+"), " ").take(MAX_TITLE_LENGTH),
                text = finalText,
                postedAt = sbn.postTime,
                notification = notification
            )

            synchronized(lock) {
                recent.removeAll { it.key == entry.key }
                recent.add(entry)
                if (recent.size > MAX_STORED) {
                    recent.subList(0, recent.size - MAX_STORED).clear()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read notification", e)
        }
    }

    /** Human-readable summary of the latest notifications, newest first. */
    fun summary(): String {
        if (i == null) return "पहले JARVIS को Notification access की अनुमति दो।"

        val snapshot = synchronized(lock) {
            recent.sortedByDescending { it.postedAt }.take(SUMMARY_LIMIT)
        }
        if (snapshot.isEmpty()) return "अभी पढ़ने लायक कोई नई notification नहीं मिली।"

        val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
        return buildString {
            append("हाल की notifications:")
            snapshot.forEachIndexed { index, entry ->
                append("\n")
                append(index + 1)
                append(". ")
                append(entry.title.ifBlank { entry.packageName })
                if (entry.text.isNotBlank()) {
                    append(" — ")
                    append(entry.text)
                }
                append(" ( ")
                append(timeFormat.format(Date(entry.postedAt)))
                append(" )")
            }
        }
    }

    /**
     * Replies only when the latest notification containing a supported RemoteInput action
     * is available. It does not tap arbitrary screen controls or send a regular SMS itself.
     */
    fun replyLast(message: String): Boolean {
        val service = i ?: return false
        val replyText = message.trim()
        if (replyText.isEmpty()) return false

        val candidate = synchronized(lock) {
            recent.sortedByDescending { it.postedAt }
                .firstOrNull { entry -> hasReplyAction(entry.notification) }
        } ?: return false

        val actions = candidate.notification.actions ?: return false
        for (action in actions.toList().asReversed()) {
            val inputs = action.remoteInputs ?: continue
            val freeFormInput = inputs.firstOrNull { it.allowFreeFormInput } ?: continue
            val pendingIntent: PendingIntent = action.actionIntent ?: continue

            return try {
                val fillInIntent = Intent()
                val results = Bundle().apply {
                    putCharSequence(freeFormInput.resultKey, replyText)
                }
                RemoteInput.addResultsToIntent(inputs, fillInIntent, results)
                pendingIntent.send(service, 0, fillInIntent)
                true
            } catch (e: PendingIntent.CanceledException) {
                Log.w(TAG, "Reply action expired", e)
                false
            } catch (e: SecurityException) {
                Log.w(TAG, "Reply action was blocked", e)
                false
            } catch (e: Exception) {
                Log.w(TAG, "Could not send notification reply", e)
                false
            }
        }
        return false
    }

    private fun hasReplyAction(notification: Notification): Boolean {
        val actions = notification.actions ?: return false
        return actions.any { action ->
            val inputs = action.remoteInputs
            action.actionIntent != null && inputs != null && inputs.any { it.allowFreeFormInput }
        }
    }
}

/** Android-bound service. Add its declaration to AndroidManifest.xml as shown separately. */
class JarvisNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        JarvisNotifications.attach(this)

        // Populate the cache with notifications that were already visible when access connected.
        try {
            activeNotifications?.forEach { sbn ->
                JarvisNotifications.record(sbn, packageName)
            }
        } catch (e: SecurityException) {
            Log.w("JARVIS-Notifications", "Cannot access active notifications yet", e)
        } catch (e: Exception) {
            Log.w("JARVIS-Notifications", "Could not load active notifications", e)
        }
    }

    private var lastEventSpokenAt = 0L
    private val eventSensitive = Regex("(?i)(otp|one.time|verification code|password|passcode|upi|bank|payment|transaction|cvv|pin|पासवर्ड|ओटीपी|बैंक|भुगतान)")

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        JarvisNotifications.record(sbn, packageName)
        announceEvent(sbn)
    }

    private fun announceEvent(sbn: StatusBarNotification) {
        val enabled = try { Brain.flag("event_triggers", false) && Brain.on } catch (_: UninitializedPropertyAccessException) { false }
        if (!enabled || sbn.packageName == packageName || sbn.isOngoing ||
            (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val sourcePackage = sbn.packageName.lowercase()
        if (listOf("bank", "upi", "paytm", "phonepe", "gpay", "wallet", "authenticator").any { sourcePackage.contains(it) }) return
        val title = sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = sbn.notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val isCall = sbn.notification.category == Notification.CATEGORY_CALL
        if (title.isBlank() && body.isBlank() && !isCall) return
        val content = (if (isCall) "Incoming call. " else "") +
            listOf(title, body).filter { it.isNotBlank() }.joinToString(". ").take(180)
        if (eventSensitive.containsMatchIn(content)) return
        val now = System.currentTimeMillis()
        if (now - lastEventSpokenAt < 8000L) return
        lastEventSpokenAt = now
        val appLabel = try {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) { "An app" }
        Brain.say("New notification from $appLabel. $content")
    }

    override fun onListenerDisconnected() {
        JarvisNotifications.detach(this)
        super.onListenerDisconnected()
        NotificationListenerService.requestRebind(
            android.content.ComponentName(this, JarvisNotificationListener::class.java)
        )
    }

    override fun onDestroy() {
        JarvisNotifications.detach(this)
        super.onDestroy()
    }
}
