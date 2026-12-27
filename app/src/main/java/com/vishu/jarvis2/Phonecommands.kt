package com.vishu.jarvis2

import android.Manifest
import android.app.NotificationManager
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.telephony.SmsManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Asks "are you sure?" before risky commands (delete, payment, reset...). */
object SafetyGuard {
    @Volatile var pending: String? = null

    private val risky = listOf(
        "delete", "डिलीट", "हटा", "factory reset", "फैक्ट्री", "format", "uninstall", "अनइंस्टॉल",
        "clear memory", "clear all data", "wipe data", "sab bhool", "सब भूल", "याददाश्त मिटा"
    )
    private val yes = setOf("haan", "han", "ha", "yes", "हाँ", "हां", "हा", "ok", "okay", "confirm", "theek", "ठीक")
    private val no = setOf("nahi", "nahin", "no", "नहीं", "ना", "cancel", "ruko", "रुको", "mat", "मत")

    fun isRisky(t: String) = risky.any { t.contains(it) }

    private fun short(t: String): List<String> {
        val w = t.split(' ').filter { it.isNotEmpty() }
        return if (w.size <= 3) w else emptyList()
    }

    fun isYes(t: String) = short(t).any { it in yes }
    fun isNo(t: String) = short(t).any { it in no }
}

/**
 * Direct phone commands that need no AI. PhoneCommands.run(ctx, spokenText) returns the reply to speak,
 * or null if the text is not a phone command (then send it to the AI).
 */
object PhoneCommands {

    /** Called with the final result of routines that run in the background. Set it to your speak() function. */
    @Volatile var onAsyncReply: ((String) -> Unit)? = null

    /** true = after preparing a WhatsApp message JARVIS also taps Send. Off by default for safety. */
    @Volatile var autoSend = false
    @Volatile private var pendingWhatsappSendThread: Thread? = null

    fun cancelPendingActions() {
        pendingWhatsappSendThread?.interrupt()
        pendingWhatsappSendThread = null
    }

    private var ringtone: Ringtone? = null

    private val noGo = listOf("bank", "upi", "paytm", "phonepe", "gpay", "paisa", "wallet", "password", "authenticator")

    fun norm(s: String): String =
        s.lowercase(Locale.ROOT).replace(Regex("[.,?!।]"), " ").replace(Regex("\\s+"), " ").trim()

    fun run(ctx: Context, raw: String): String? {
        val app = ctx.applicationContext
        val t = norm(raw)
        if (t.isEmpty()) return null

        // Resolve an existing confirmation before parsing a new command. Never overwrite
        // a pending send/call confirmation with an unrelated utterance.
        val pending = SafetyGuard.pending
        if (pending != null) {
            if (SafetyGuard.isYes(t)) {
                SafetyGuard.pending = null
                return execute(app, pending)
            }
            if (SafetyGuard.isNo(t)) {
                SafetyGuard.pending = null
                return "ठीक है, रद्द कर दिया"
            }
            return "पहले पिछली कार्रवाई के लिए हाँ या नहीं बताओ।"
        }

        // Parse compound app + task commands before generic app-name resolution.
        whatsappCompoundMessage(app, t)?.let { return it }

        // Only treat a sentence as an app launch when it is actually an app-launch-only
        // command. Never pass the remaining recipient/message text to the app resolver.
        openByName(app, t)?.let { return it }

        // JARVIS intentionally has no payment/transfer execution feature.
        val paymentIntent = Regex(
            "(\\b(pay|payment|pay now|checkout|purchase|buy now|send money|transfer money|upi payment)\\b|पेमेंट|भुगतान|पैसे भेज|रुपये भेज|ट्रांसफर करो)",
            RegexOption.IGNORE_CASE
        )
        if (paymentIntent.containsMatchIn(t)) {
            return "पेमेंट या पैसे ट्रांसफर करने की सुविधा JARVIS में बंद है। बाकी सामान्य फोन कमांड उपलब्ध हैं।"
        }
        if (SafetyGuard.isRisky(t)) {
            SafetyGuard.pending = t
            return "ये जोखिम वाला काम है। पक्का करूँ? हाँ या ना बोलो"
        }
        return execute(app, t)
    }

    private fun execute(ctx: Context, t: String): String? {
        val parts = t.split('|', limit = 4)
        when (parts.firstOrNull()) {
            "confirm_whatsapp" -> return sendConfirmedWhatsApp(ctx, parts)
            "confirm_sms" -> return sendConfirmedSms(ctx, parts)
            "confirm_call" -> return callConfirmed(ctx, parts)
        }
        return meta(ctx, t) ?: notes(ctx, t) ?: info(ctx, t) ?: notif(ctx, t) ?: torch(ctx, t) ?: dnd(ctx, t)
            ?: volume(ctx, t) ?: brightness(ctx, t) ?: findPhone(ctx, t) ?: alarmTimer(ctx, t)
            ?: social(ctx, t) ?: places(ctx, t) ?: web(ctx, t) ?: media(ctx, t) ?: apps(ctx, t)
            ?: screenControl(ctx, t) ?: settingsScreens(ctx, t) ?: openByName(ctx, t) ?: extraSkillCommands(t)
    }

    private fun sendConfirmedWhatsApp(ctx: Context, parts: List<String>): String {
        if (parts.size != 4 || parts[2].isBlank() || parts[3].isBlank()) return "मैसेज की जानकारी अधूरी है; नहीं भेजा।"
        val packageName = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
            try { ctx.packageManager.getPackageInfo(it, 0); true } catch (_: Exception) { false }
        } ?: return "WhatsApp app installed नहीं है; मैसेज नहीं भेजा।"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + parts[2] + "?text=" + Uri.encode(parts[3])))
            .setPackage(packageName)
        if (!start(ctx, intent)) return "WhatsApp चैट नहीं खुल पाई।"
        if (JarvisService.i == null) return "WhatsApp में मैसेज तैयार है; Phone control उपलब्ध नहीं, इसलिए Send नहीं किया।"
        val worker = Thread {
            try {
                Thread.sleep(2800)
                val service = JarvisService.i
                val snapshot = service?.snapshot()
                val visible = snapshot?.text.orEmpty()
                val recipientVisible = visible.contains(parts[1], ignoreCase = true)
                val messageVisible = visible.contains(parts[3].take(12), ignoreCase = true)
                if (snapshot?.pkg !in listOf("com.whatsapp", "com.whatsapp.w4b") || !recipientVisible || !messageVisible) {
                    ActionReceipts.record("whatsapp", "blocked", "recipient_or_draft_not_verified", "send_not_attempted")
                    Brain.notice("सही WhatsApp recipient या message draft स्क्रीन पर verify नहीं हुआ; मैसेज नहीं भेजा।")
                    return@Thread
                }
                if (Thread.currentThread().isInterrupted) {
                    ActionReceipts.record("whatsapp", "cancelled", "user_interrupted_before_send", "send_not_attempted")
                    return@Thread
                }
                val tapped = service?.tapAny(listOf("Send", "भेजें", "सेंड")) == true
                ActionReceipts.record("whatsapp", "unknown", "send_tap_not_delivery_receipt", if (tapped) "send_tapped" else "send_button_not_found")
                Brain.notice(
                    if (tapped) "WhatsApp Send बटन दबाया गया; delivery की पुष्टि उपलब्ध नहीं है।"
                    else "मैसेज तैयार है, लेकिन Send बटन नहीं मिला।"
                )
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                ActionReceipts.record("whatsapp", "cancelled", "user_interrupted_before_send", "send_not_attempted")
                Brain.notice("आपके interrupt पर WhatsApp Send से पहले रुक गया; मैसेज नहीं भेजा।")
            } catch (_: Exception) {
                ActionReceipts.record("whatsapp", "failed", "send_attempt_failed", "send_attempt_exception")
                Brain.notice("WhatsApp Send की कोशिश पूरी नहीं हो पाई।")
            } finally {
                if (pendingWhatsappSendThread === Thread.currentThread()) pendingWhatsappSendThread = null
            }
        }
        pendingWhatsappSendThread = worker
        worker.start()
        return "पुष्टि मिल गई। WhatsApp में सही recipient और draft verify करके Send की कोशिश शुरू की है।"
    }

    private fun sendConfirmedSms(ctx: Context, parts: List<String>): String {
        if (parts.size != 4 || parts[2].isBlank() || parts[3].isBlank()) return "SMS की जानकारी अधूरी है; नहीं भेजा।"
        if (ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            ActionReceipts.record("sms", "failed", "permission_missing", "sms_not_submitted")
            return "SMS permission नहीं मिली; मैसेज नहीं भेजा।"
        }
        return try {
            val manager = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            manager.sendMultipartTextMessage(parts[2], null, manager.divideMessage(parts[3]), null, null)
            ActionReceipts.record("sms", "unknown", "android_sms_manager_accepted", "carrier_delivery_unconfirmed")
            "SMS अनुरोध Android को दे दिया गया; carrier delivery की पुष्टि नहीं है।"
        } catch (e: Exception) {
            ActionReceipts.record("sms", "failed", "sms_submission_failed", "sms_not_submitted")
            "SMS नहीं भेजा जा सका: " + (e.message ?: "unknown error")
        }
    }

    private fun callConfirmed(ctx: Context, parts: List<String>): String {
        if (parts.size < 3 || parts[2].isBlank()) return "कॉल का नंबर उपलब्ध नहीं है।"
        val canCall = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        return when {
            !startCall(ctx, parts[2]) -> {
                ActionReceipts.record("call", "failed", "call_launch_failed", "call_not_started")
                "कॉल शुरू नहीं हो पाई।"
            }
            canCall -> {
                ActionReceipts.record("call", "unknown", "call_intent_accepted", "connection_unconfirmed")
                "कॉल शुरू करने का अनुरोध दिया गया; connect होने की पुष्टि नहीं है।"
            }
            else -> {
                ActionReceipts.record("call", "unknown", "dialer_opened", "call_not_placed")
                "Dialer खुल गया है; permission न होने से कॉल नहीं लगाई गई।"
            }
        }
    }

    // The extra 50+ offline commands were present as skill packs but were not connected
    // to the live voice router. Run them only after the primary phone-command handlers.
    private fun extraSkillCommands(t: String): String? {
        Skills.match(t)?.let { return it }
        for (skill in Skills2.build()) {
            val match = skill.re.find(t) ?: continue
            try {
                val result = skill.run(t, match)
                if (result != null) return result
            } catch (e: Exception) {
                return "यह कमांड पूरा नहीं हो पाया: " + (e.message ?: "unknown error")
            }
        }
        return null
    }

    // ---------------------------------------------------------------- helpers

    private fun has(t: String, vararg k: String) = k.any { t.contains(it) }

    private fun strip(t: String, words: Set<String>) =
        t.split(' ').filter { it.isNotEmpty() && it !in words }.joinToString(" ")

    private fun number(t: String): Int? = Regex("\\d+").find(t)?.value?.toIntOrNull()

    private fun start(ctx: Context, i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (e: Exception) {
        false
    }

    private fun openSettings(ctx: Context, action: String, label: String): String =
        if (start(ctx, Intent(action))) "$label खोल दिया" else "$label नहीं खुल पाया"

    private fun needAccessibility(ctx: Context): String {
        start(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        return "पहले JARVIS का Accessibility चालू करो, सेटिंग खोल दी है"
    }

    /** Text after the last trigger; if nothing follows, the text before the first trigger. */
    private fun bodyOf(t: String, vararg triggers: String): String {
        var end = -1
        var first = Int.MAX_VALUE
        for (k in triggers) {
            val i = t.indexOf(k)
            if (i >= 0) {
                end = maxOf(end, i + k.length)
                first = minOf(first, i)
            }
        }
        if (end < 0) return ""
        val after = t.substring(end).trim()
        return if (after.isNotEmpty()) after else t.substring(0, first).trim()
    }

    private val fillerWords = setOf(
        "karo", "kar", "do", "ko", "mein", "me", "में", "को", "करो", "कर", "दो", "please", "ye", "ये", "ki", "कि", "ka", "ke"
    )

    private val nameNoise = setOf(
        "call", "phone", "dial", "ko", "karo", "kar", "do", "lagao", "laga", "ka", "ki", "ke", "number", "contact",
        "please", "mujhe", "zara", "jara", "ek", "whatsapp", "message", "msg", "sms", "bhejo", "send",
        "कॉल", "फोन", "को", "करो", "कर", "दो", "लगाओ", "लगा", "का", "की", "के", "नंबर", "मुझे", "जरा", "ज़रा", "एक"
    )

    private fun cleanName(s: String) = strip(s, nameNoise)

    private fun cleanBody(s: String): String {
        val lead = setOf(
            "pe", "par", "per", "se", "पे", "पर", "से", "ki", "कि", "ye", "ये", "likh", "likho", "लिख", "लिखो",
            "ke", "ka", "that", "saying", "kehna", "कहना", "bolo", "बोलो"
        )
        val trail = setOf(
            "bhejo", "bhej", "do", "karo", "kar", "भेजो", "भेज", "दो", "करो", "कर", "send", "please"
        )
        val w = s.trim().split(' ').filter { it.isNotEmpty() }.toMutableList()
        while (w.isNotEmpty() && w.first() in lead) w.removeAt(0)
        while (w.isNotEmpty() && w.last() in trail) w.removeAt(w.size - 1)
        return w.joinToString(" ")
    }

    // ---------------------------------------------------------------- routines and memory

    private fun meta(ctx: Context, t: String): String? {
        JarvisRoutines.parseCreate(ctx, t)?.let { return it }
        if (has(t, "routine list", "रूटीन लिस्ट", "mere routine", "मेरे रूटीन")) return JarvisRoutines.describe(ctx)
        JarvisRoutines.findByText(ctx, t)?.let { return JarvisRoutines.run(ctx, it) }
        if (has(t, "sab bhool", "सब भूल", "clear memory", "memory clear", "याददाश्त मिटा")) {
            JarvisMemory.clearAll(ctx)
            return "सब भूल गया"
        }
        if (has(t, "yaad rakho", "याद रखो", "yaad rakhna", "याद रखना", "remember")) {
            return if (JarvisMemory.learnFrom(ctx, t)) "ठीक है, याद रख लिया" else null
        }
        return null
    }

    // ---------------------------------------------------------------- todo, notes, expenses

    private fun notes(ctx: Context, t: String): String? {
        val isTodo = has(t, "todo", "to do", "to-do", "टू डू", "टूडू", "task", "kaam jodo", "काम जोड़")
        val addWords = has(t, "add", "jodo", "जोड़", "daalo", "डालो", "likho", "लिखो", "banao", "बनाओ")

        if (isTodo && addWords) {
            val body = strip(bodyOf(t, "add", "jodo", "जोड़ो", "जोड़", "daalo", "डालो", "likho", "लिखो"), fillerWords)
            if (body.isBlank()) return "कौन सा काम जोड़ूँ?"
            JarvisNotes.addTodo(ctx, body)
            return "काम जोड़ दिया: $body"
        }
        if (isTodo && has(t, "list", "mere", "मेरे", "kya kya", "सुनाओ", "sunao", "batao", "बताओ", "padho", "पढ़ो", "dikhao", "दिखाओ")) {
            val l = JarvisNotes.todos(ctx)
            return if (l.isEmpty()) "कोई काम बाकी नहीं है"
            else "आपके काम: " + l.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString(", ")
        }
        if (isTodo && has(t, "clear", "saaf", "साफ", "हटा")) {
            JarvisNotes.clearTodos(ctx)
            return "सारे काम हटा दिए"
        }

        if (has(t, "note karo", "note likho", "note kar", "नोट करो", "नोट लिखो", "नोट कर", "note down", "note this")) {
            val body = strip(bodyOf(t, "note karo", "note likho", "note kar", "नोट करो", "नोट लिखो", "नोट कर", "note down", "note this"), fillerWords)
            if (body.isBlank()) return "क्या नोट करूँ?"
            JarvisNotes.addNote(ctx, body)
            return "नोट कर लिया"
        }
        if (has(t, "mere notes", "my notes", "notes padho", "नोट्स सुनाओ", "notes sunao", "नोट्स पढ़ो")) {
            val l = JarvisNotes.notes(ctx)
            return if (l.isEmpty()) "कोई नोट नहीं है" else "आपके नोट: " + l.takeLast(5).joinToString(". ")
        }

        val isExp = has(t, "kharcha", "kharch", "खर्चा", "खर्च", "expense", "spent")
        if (isExp) {
            val m = Regex("\\d+(?:\\.\\d+)?").find(t)
            val asksTotal = has(t, "total", "kul", "कुल", "kitna", "कितना", "kitne", "कितने")
            if (m != null && !asksTotal) {
                val amt = m.value.toDoubleOrNull() ?: return null
                val desc = strip(
                    t.replace(m.value, " "),
                    setOf("kharcha", "kharch", "खर्चा", "खर्च", "expense", "spent", "rupaye", "rupay", "rs", "₹", "रुपये",
                        "ka", "ke", "ki", "ko", "hua", "hue", "add", "karo", "kar", "do", "likho", "का", "के", "की", "हुआ", "करो")
                )
                JarvisNotes.addExpense(ctx, amt, desc)
                return "${JarvisNotes.fmt(amt)} रुपये का खर्चा नोट कर लिया" + if (desc.isNotBlank()) " ($desc)" else ""
            }
            return "आज का खर्चा ${JarvisNotes.fmt(JarvisNotes.expenseToday(ctx))} रुपये, कुल ${JarvisNotes.fmt(JarvisNotes.expenseTotal(ctx))} रुपये"
        }
        return null
    }

    // ---------------------------------------------------------------- information

    private fun info(ctx: Context, t: String): String? {
        if (has(t, "battery saver", "बैटरी सेवर", "power saving", "पावर सेविंग"))
            return openSettings(ctx, Settings.ACTION_BATTERY_SAVER_SETTINGS, "बैटरी सेवर")
        if (has(t, "kitne baje", "कितने बजे", "time kya", "टाइम क्या", "what time", "समय क्या", "time batao", "टाइम बताओ", "abhi time"))
            return "अभी " + SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date()) + " बजे हैं"
        if (has(t, "aaj kya din", "आज कौन सा दिन", "date kya", "tarikh", "तारीख", "what day", "aaj ki date", "आज की तारीख", "which day"))
            return "आज " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date()) + " है"
        if (has(t, "battery", "बैटरी") &&
            has(t, "kitni", "kitna", "कितनी", "कितना", "level", "percent", "status", "batao", "बताओ", "how much", "kya hai"))
            return batteryText(ctx)
        if (has(t, "internet chal", "net chal", "internet hai", "इंटरनेट चल", "network status", "इंटरनेट है"))
            return networkText(ctx)
        return null
    }

    private fun batteryText(ctx: Context): String {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val st = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = st?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return "बैटरी $level% है" + if (charging) ", चार्ज हो रही है" else ""
    }

    private fun networkText(ctx: Context): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val n = cm.activeNetwork ?: return "इंटरनेट नहीं है"
        val caps = cm.getNetworkCapabilities(n) ?: return "इंटरनेट नहीं है"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi से इंटरनेट चल रहा है"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "मोबाइल डेटा से इंटरनेट चल रहा है"
            else -> "इंटरनेट चल रहा है"
        }
    }

    // ---------------------------------------------------------------- notifications

    private fun notif(ctx: Context, t: String): String? {
        val about = has(t, "notification", "नोटिफिकेशन")
        if (about && has(t, "padho", "पढ़ो", "sunao", "सुनाओ", "kya aaya", "क्या आया", "read", "batao", "बताओ")) {
            if (JarvisNotifications.i == null) {
                start(ctx, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                return "पहले Notification access चालू करो, सेटिंग खोल दी है"
            }
            return JarvisNotifications.summary()
        }
        if (has(t, "reply karo", "reply", "jawab do", "जवाब दो", "रिप्लाई")) {
            val body = bodyOf(t, "reply karo", "reply", "jawab do", "जवाब दो", "रिप्लाई")
            if (body.isBlank()) return "क्या जवाब भेजूँ?"
            return if (JarvisNotifications.replyLast(body)) "जवाब भेज दिया" else "जवाब देने लायक notification नहीं मिला"
        }
        return null
    }

    // ---------------------------------------------------------------- hardware

    private fun torch(ctx: Context, t: String): String? {
        if (!has(t, "torch", "flashlight", "flash light", "टॉर्च", "टार्च", "फ्लैशलाइट", "फ्लैश लाइट")) return null
        val on = !has(t, "off", "band", "बंद", "bujha", "बुझा", "ऑफ")
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (id == null) {
                "इस फोन में फ्लैश नहीं मिला"
            } else {
                cm.setTorchMode(id, on)
                if (on) "टॉर्च चालू" else "टॉर्च बंद"
            }
        } catch (e: Exception) {
            "टॉर्च नहीं चल पाई"
        }
    }

    private fun dnd(ctx: Context, t: String): String? {
        if (!has(t, "do not disturb", "dnd", "डू नॉट डिस्टर्ब", "silent mode", "साइलेंट मोड", "disturb mat")) return null
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            start(ctx, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return "पहले Do Not Disturb की permission दो, सेटिंग खोल दी है"
        }
        val off = has(t, "off", "band", "बंद", "ऑफ")
        nm.setInterruptionFilter(
            if (off) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_NONE
        )
        return if (off) "Do Not Disturb बंद" else "Do Not Disturb चालू"
    }

    private fun volume(ctx: Context, t: String): String? {
        if (!has(t, "volume", "awaaz", "आवाज़", "आवाज", "वॉल्यूम")) return null
        if (has(t, "settings", "सेटिंग")) return null
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val s = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(s)
        val n = number(t)
        return when {
            n != null -> {
                am.setStreamVolume(s, max * n.coerceIn(0, 100) / 100, AudioManager.FLAG_SHOW_UI)
                "वॉल्यूम ${n.coerceIn(0, 100)}% कर दिया"
            }
            has(t, "mute", "म्यूट", "band", "बंद", "zero", "silent") -> {
                am.setStreamVolume(s, 0, AudioManager.FLAG_SHOW_UI)
                "आवाज़ बंद कर दी"
            }
            has(t, "full", "max", "poori", "पूरी", "फुल") -> {
                am.setStreamVolume(s, max, AudioManager.FLAG_SHOW_UI)
                "वॉल्यूम फुल कर दिया"
            }
            has(t, "kam", "कम", "ghata", "घटा", "down", "decrease", "dheere", "धीरे", "low") -> {
                am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "आवाज़ कम कर दी"
            }
            else -> {
                am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "आवाज़ बढ़ा दी"
            }
        }
    }

    private fun brightness(ctx: Context, t: String): String? {
        if (!has(t, "brightness", "ब्राइटनेस", "roshni", "रोशनी")) return null
        if (!Settings.System.canWrite(ctx)) {
            start(ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            return "पहले 'Modify system settings' की permission दो, सेटिंग खोल दी है"
        }
        val cr = ctx.contentResolver
        val cur = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
        val n = number(t)
        val v = when {
            n != null -> 255 * n.coerceIn(0, 100) / 100
            has(t, "max", "full", "फुल", "poori", "पूरी") -> 255
            has(t, "min", "minimum") -> 10
            has(t, "kam", "कम", "low", "dim", "ghata", "घटा") -> maxOf(10, cur - 60)
            else -> minOf(255, cur + 60)
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v)
        return "ब्राइटनेस ${v * 100 / 255}% कर दी"
    }

    private fun findPhone(ctx: Context, t: String): String? {
        val r = ringtone
        if (r != null && r.isPlaying && has(t, "stop", "ruko", "रुको", "bas", "बस", "band", "बंद", "mil gaya", "मिल गया")) {
            r.stop()
            return "रिंग बंद कर दी"
        }
        if (has(t, "phone dhundo", "फोन ढूंढो", "फोन ढूँढो", "mera phone kahan", "मेरा फोन कहाँ", "find my phone", "phone bajao", "फोन बजाओ")) {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            val rt = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                ?: return "रिंगटोन नहीं मिली"
            rt.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            if (Build.VERSION.SDK_INT >= 28) rt.isLooping = true
            rt.play()
            ringtone = rt
            return "फोन बज रहा है, रोकने के लिए 'रुको' बोलो"
        }
        return null
    }

    // ---------------------------------------------------------------- alarm and timer

    private fun alarmTimer(ctx: Context, t: String): String? {
        if (has(t, "timer", "टाइमर")) {
            val n = number(t) ?: return "कितने का टाइमर लगाऊँ?"
            val sec = when {
                has(t, "ghanta", "ghante", "hour", "घंटा", "घंटे") -> n * 3600
                has(t, "second", "sec", "सेकंड", "सेकेंड") -> n
                else -> n * 60
            }
            val i = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, sec)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            return if (start(ctx, i)) "टाइमर लगा दिया" else "टाइमर नहीं लग पाया"
        }
        if (has(t, "alarm", "अलार्म")) {
            if (has(t, "dikhao", "दिखाओ", "show", "list")) {
                return if (start(ctx, Intent(AlarmClock.ACTION_SHOW_ALARMS))) "अलार्म दिखा रहा हूँ" else "नहीं खुल पाया"
            }
            val m = Regex("(\\d{1,2})(?:[:.](\\d{2}))?").find(t) ?: return "कितने बजे का अलार्म लगाऊँ?"
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            val words = t.split(' ')
            val pm = words.any { it in setOf("pm", "shaam", "sham", "शाम", "raat", "रात", "dopahar", "दोपहर") }
            val am = words.any { it in setOf("am", "subah", "सुबह") }
            if (pm && h < 12) h += 12
            if (am && h == 12) h = 0
            if (h > 23 || min > 59) return "समय समझ नहीं आया, दोबारा बोलो"
            val i = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, h)
                .putExtra(AlarmClock.EXTRA_MINUTES, min)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            return if (start(ctx, i)) "अलार्म ${"%02d:%02d".format(h, min)} का लगा दिया" else "अलार्म नहीं लग पाया"
        }
        return null
    }

    // ---------------------------------------------------------------- calls, messages, email

    private fun startCall(ctx: Context, number: String): Boolean {
        val canCall = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val i = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))
        return start(ctx, i)
    }

    private fun waNumber(n: String): String {
        var d = n.filter { it.isDigit() }
        if (d.startsWith("0")) d = d.trimStart('0')
        if (d.length == 10) d = "91$d"
        return d
    }

    private val msgWords = listOf(
        "message", "msg", "sms", "whatsapp", "व्हाट्सएप", "वाट्सएप", "व्हाट्सऐप", "मैसेज", "मेसेज", "watsapp"
    )

    private fun social(ctx: Context, t: String): String? {
        // WhatsApp calls must go through the dedicated confirmed action, not the
        // generic phone-call handler below.
        if (has(t, "whatsapp", "व्हाट्सएप", "वाट्सएप", "व्हाट्सऐप") && has(t, "call", "कॉल")) return null
        if (has(t, "email", "e-mail", "ईमेल") || (has(t, "mail", "मेल") && has(t, "send", "bhejo", "भेजो"))) {
            val body = strip(t, setOf("email", "e-mail", "mail", "ईमेल", "मेल", "send", "bhejo", "भेजो", "karo", "करो"))
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_TEXT, body)
            return if (start(ctx, i)) "ईमेल तैयार है" else "ईमेल ऐप नहीं मिला"
        }

        if (msgWords.any { t.contains(it) }) {
            val m1 = Regex("^(.+?)\\s+(?:ko|को)\\s+(?:.*?)(?:whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप|message|msg|sms|मैसेज|मेसेज)\\s*(.*)$").find(t)
            val m2 = Regex("(?:send|text|message|whatsapp|sms)\\s+(?:a\\s+)?(?:message\\s+)?(?:to\\s+)?(\\S+)\\s*(.*)$").find(t)
            val name: String
            val body: String
            if (m1 != null) {
                name = m1.groupValues[1]
                body = cleanBody(m1.groupValues[2])
            } else if (m2 != null) {
                name = m2.groupValues[1]
                body = cleanBody(m2.groupValues[2])
            } else {
                name = cleanName(t)
                body = ""
            }
            if (!ContactResolver.hasPermission(ctx)) return "Contacts की permission दो, तभी नाम से ढूँढ पाऊँगा"
            val matches = ContactResolver.findAll(ctx, cleanName(name), min = 0.55)
            val c = matches.firstOrNull { it.score >= 0.72 } ?: return "'$name' नाम का contact नहीं मिला"
            val tied = matches.dropWhile { it != c }.drop(1).firstOrNull { c.score - it.score < 0.08 }
            if (tied != null) return "इस नाम से एक से ज़्यादा contact मिले: ${c.name} और ${tied.name}। किसको भेजना है?"

            if (body.isNotBlank()) {
                val channel = if (has(t, "sms")) "SMS" else "WhatsApp"
                SafetyGuard.pending = (if (channel == "SMS") "confirm_sms" else "confirm_whatsapp") +
                    "|" + c.name + "|" + c.number + "|" + body
                return "$channel से ${c.name} को यह मैसेज भेजना है: $body. भेज दूँ?"
            }
            if (!has(t, "sms")) {
                val wa = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + waNumber(c.number)))
                    .setPackage("com.whatsapp")
                return if (start(ctx, wa)) "${c.name} की WhatsApp चैट खोल दी।" else "WhatsApp नहीं खुल पाया।"
            }
            val sms = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + c.number))
            return if (start(ctx, sms)) "${c.name} की SMS चैट खोल दी।" else "मैसेज ऐप नहीं खुला।"
        }

        if (has(t, "call", "कॉल", "dial", "phone kar", "फोन कर", "phone lagao", "फोन लगा", "लगाओ", "lagao")) {
            val digits = t.filter { it.isDigit() }
            val number: String
            val label: String
            if (digits.length >= 6) {
                number = digits
                label = digits
            } else {
                if (!ContactResolver.hasPermission(ctx)) return "Contacts की permission दो, तभी नाम से ढूँढ पाऊँगा"
                val name = cleanName(t)
                if (name.isEmpty()) return "किसे कॉल करूँ?"
                val matches = ContactResolver.findAll(ctx, name, min = 0.55)
                val c = matches.firstOrNull { it.score >= 0.72 } ?: return "'$name' नाम का contact नहीं मिला"
                val tied = matches.dropWhile { it != c }.drop(1).firstOrNull { c.score - it.score < 0.08 }
                if (tied != null) return "इस नाम से एक से ज़्यादा contact मिले: ${c.name} और ${tied.name}। किसको कॉल करनी है?"
                number = c.number
                label = c.name
            }
            SafetyGuard.pending = "confirm_call|$label|$number"
            return "$label को कॉल करनी है। कॉल शुरू कर दूँ?"
        }
        return null
    }

    // ---------------------------------------------------------------- maps

    private val placeNoise = setOf(
        "navigate", "to", "directions", "ka", "ke", "ki", "rasta", "रास्ता", "batao", "बताओ", "route", "le", "chalo",
        "ले", "चलो", "mujhe", "मुझे", "ko", "को", "tak", "तक", "jana", "jaana", "hai", "है", "map", "मैप", "dikhao",
        "दिखाओ", "karo", "करो", "on", "mein", "में", "ka", "का", "की", "के", "open", "kholo", "खोलो", "me"
    )

    private fun places(ctx: Context, t: String): String? {
        val nav = has(t, "navigate", "directions", "rasta", "रास्ता", "route", "le chalo", "ले चलो")
        val map = has(t, "map", "मैप", "nearby", "near me", "paas mein", "पास में", "आसपास")
        if (!nav && !map) return null
        val place = strip(t, placeNoise)
        if (place.isEmpty()) return "कहाँ का रास्ता बताऊँ?"
        val uri = if (nav) "google.navigation:q=" + Uri.encode(place) else "geo:0,0?q=" + Uri.encode(place)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage("com.google.android.apps.maps")
        if (start(ctx, i)) return if (nav) "$place का रास्ता खोल रहा हूँ" else "$place मैप पर दिखा रहा हूँ"
        val j = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))
        return if (start(ctx, j)) "$place मैप पर दिखा रहा हूँ" else "मैप ऐप नहीं मिला"
    }

    // ---------------------------------------------------------------- web, youtube

    private fun web(ctx: Context, t: String): String? {
        // Normalize common Hindi/English speech-recognition variants before generic web search.
        val ytText = t.replace("you tube", "youtube").replace("you-tube", "youtube")
        if (has(ytText, "youtube", "यूट्यूब", "yt", "वाई ट्यूब")) {
            val q = strip(
                ytText,
                setOf("youtube", "यूट्यूब", "you", "tube", "yt", "वाई", "ट्यूब",
                    "pe", "par", "पर", "पे", "on", "search", "सर्च", "dhundo", "ढूंढो", "ढूँढो",
                    "play", "chalao", "chala do", "चलाओ", "चला दो", "kholo", "khol", "khol do",
                    "खोलो", "खोल", "खोल दो", "dikhao", "dikha do", "दिखाओ", "दिखा दो",
                    "karo", "करो", "ka", "ki", "ke", "ko", "को", "open", "me", "mein", "में",
                    "channel", "चैनल", "video", "वीडियो")
            )
            if (q.isEmpty()) return openByNameText(ctx, "youtube")
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)))
            return if (start(ctx, i)) "YouTube पर $q खोज रहा हूँ" else "YouTube नहीं खुला"
        }
        val site = Regex("([a-z0-9-]+\\.(?:com|in|org|net|co|io|app))").find(t)
        if (site != null) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://" + site.value))
            return if (start(ctx, i)) "${site.value} खोल रहा हूँ" else "वेबसाइट नहीं खुली"
        }
        if (has(t, "search", "सर्च", "google", "गूगल", "khojo", "खोजो", "dhundo", "ढूंढो", "ढूँढो")) {
            val q = strip(
                t,
                setOf("search", "सर्च", "google", "गूगल", "karo", "करो", "kar", "khojo", "खोजो", "dhundo", "ढूंढो", "ढूँढो",
                    "ke", "baare", "bare", "mein", "में", "के", "बारे", "on", "for", "about", "ko", "को", "pe", "par")
            )
            if (q.isEmpty()) return "क्या खोजूँ?"
            val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)
            return if (start(ctx, i)) "$q खोज रहा हूँ" else "सर्च नहीं हो पाया"
        }
        return null
    }

    // ---------------------------------------------------------------- music keys

    private fun mediaKey(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun media(ctx: Context, t: String): String? {
        if (has(t, "next song", "agla gana", "अगला गाना", "next gana", "next track", "अगला गाने")) {
            mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT); return "अगला गाना"
        }
        if (has(t, "previous song", "pichla gana", "पिछला गाना", "previous track", "पिछला गाने")) {
            mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS); return "पिछला गाना"
        }
        if (has(t, "pause", "gana roko", "गाना रोको", "music roko", "म्यूजिक रोको", "song pause", "गाना बंद")) {
            mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE); return "गाना रोक दिया"
        }
        if (has(t, "play music", "gana chalao", "गाना चलाओ", "music chalao", "म्यूजिक चलाओ", "resume", "play song", "गाना चालू")) {
            mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY); return "गाना चला दिया"
        }
        return null
    }

    // ---------------------------------------------------------------- camera, gallery, contacts, calendar

    private fun apps(ctx: Context, t: String): String? {
        if (has(t, "video record", "वीडियो रिकॉर्ड", "video banao", "वीडियो बनाओ")) {
            return if (start(ctx, Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA))) "वीडियो कैमरा खोल दिया" else "कैमरा नहीं खुला"
        }
        if (has(t, "camera", "कैमरा", "photo kheench", "फोटो खींच", "selfie", "सेल्फी", "photo lo", "फोटो लो")) {
            return if (start(ctx, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) "कैमरा खोल दिया" else "कैमरा नहीं खुला"
        }
        if (has(t, "gallery", "गैलरी", "photos dikhao", "फोटो दिखाओ")) {
            val i = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            return if (start(ctx, i)) "गैलरी खोल दी" else "गैलरी नहीं खुली"
        }
        if (has(t, "contacts kholo", "contact list", "कॉन्टैक्ट खोलो", "कांटेक्ट", "contacts dikhao", "कॉन्टैक्ट्स")) {
            val i = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
            return if (start(ctx, i)) "Contacts खोल दिए" else "Contacts नहीं खुले"
        }
        if (has(t, "calendar", "कैलेंडर", "meeting", "event", "इवेंट", "मीटिंग") &&
            has(t, "add", "jodo", "जोड़", "banao", "बनाओ", "set", "schedule", "लगाओ", "lagao")) {
            val title = strip(
                t,
                setOf("calendar", "कैलेंडर", "add", "jodo", "जोड़ो", "जोड़", "banao", "बनाओ", "set", "schedule", "karo",
                    "करो", "me", "mein", "में", "ko", "को", "event", "इवेंट", "lagao", "लगाओ")
            )
            if (title.isBlank()) return "इवेंट का नाम बताओ"
            val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
            return if (start(ctx, i)) "कैलेंडर में '$title' जोड़ने के लिए खोल दिया" else "कैलेंडर नहीं खुला"
        }
        return null
    }

    // ---------------------------------------------------------------- settings screens

    private val screens: List<Triple<List<String>, String, String>> = listOf(
        Triple(listOf("wifi", "wi-fi", "वाईफाई", "वाई-फाई", "वाई फाई"), Settings.ACTION_WIFI_SETTINGS, "WiFi सेटिंग"),
        Triple(listOf("bluetooth", "ब्लूटूथ"), Settings.ACTION_BLUETOOTH_SETTINGS, "ब्लूटूथ सेटिंग"),
        Triple(listOf("airplane", "flight mode", "हवाई जहाज", "एयरप्लेन"), Settings.ACTION_AIRPLANE_MODE_SETTINGS, "एयरप्लेन मोड"),
        Triple(listOf("hotspot", "हॉटस्पॉट", "mobile data", "मोबाइल डेटा", "network settings"), Settings.ACTION_WIRELESS_SETTINGS, "नेटवर्क सेटिंग"),
        Triple(listOf("location", "gps", "लोकेशन"), Settings.ACTION_LOCATION_SOURCE_SETTINGS, "लोकेशन सेटिंग"),
        Triple(listOf("display", "screen timeout", "डिस्प्ले"), Settings.ACTION_DISPLAY_SETTINGS, "डिस्प्ले सेटिंग"),
        Triple(listOf("sound", "ringtone", "साउंड", "रिंगटोन"), Settings.ACTION_SOUND_SETTINGS, "साउंड सेटिंग"),
        Triple(listOf("storage", "स्टोरेज"), Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "स्टोरेज"),
        Triple(listOf("nfc", "एनएफसी"), Settings.ACTION_NFC_SETTINGS, "NFC सेटिंग"),
        Triple(listOf("accessibility", "एक्सेसिबिलिटी"), Settings.ACTION_ACCESSIBILITY_SETTINGS, "Accessibility सेटिंग"),
        Triple(listOf("date and time", "date time", "तारीख और समय"), Settings.ACTION_DATE_SETTINGS, "तारीख-समय सेटिंग"),
        Triple(listOf("language", "भाषा", "bhasha"), Settings.ACTION_LOCALE_SETTINGS, "भाषा सेटिंग"),
        Triple(listOf("all apps", "app list", "ऐप लिस्ट"), Settings.ACTION_APPLICATION_SETTINGS, "ऐप्स की सेटिंग"),
        Triple(listOf("notification access", "notification permission"), Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, "Notification access"),
        Triple(listOf("settings", "सेटिंग"), Settings.ACTION_SETTINGS, "सेटिंग")
    )

    private fun settingsScreens(ctx: Context, t: String): String? {
        if (!has(t, "kholo", "khol", "open", "on karo", "off karo", "chalu", "band", "चालू", "बंद", "खोलो", "खोल",
                "ऑन", "ऑफ", "settings", "सेटिंग", "dikhao", "दिखाओ")) return null
        for ((keys, action, label) in screens) {
            if (keys.any { t.contains(it) }) return openSettings(ctx, action, label)
        }
        return null
    }

    // ---------------------------------------------------------------- screen control (Accessibility)

    private fun screenControl(ctx: Context, t: String): String? {
        val svc = JarvisService.i
        if (has(t, "screen par kya hai", "screen pe kya hai", "स्क्रीन पर क्या है", "स्क्रीन पे क्या है",
                "read screen", "screen padho", "स्क्रीन पढ़ो", "what is on screen", "page samjhao", "पेज समझाओ")) {
            val s = svc ?: return needAccessibility(ctx)
            val appName = s.foregroundAppName() ?: return "अभी स्क्रीन की जानकारी उपलब्ध नहीं है"
            val content = s.screenText()?.trim().orEmpty()
            if (content.isBlank()) return "$appName खुला है, लेकिन पढ़ने योग्य टेक्स्ट नहीं मिला"
            return "$appName पर दिख रहा है: " + content.take(1100)
        }

        if (has(t, "screen par dhundo", "screen pe dhundo", "स्क्रीन पर ढूंढो", "स्क्रीन पे ढूँढो",
                "find on screen", "screen mein dhundo", "स्क्रीन में ढूंढो")) {
            val s = svc ?: return needAccessibility(ctx)
            val query = bodyOf(t, "screen par dhundo", "screen pe dhundo", "स्क्रीन पर ढूंढो",
                "स्क्रीन पे ढूँढो", "find on screen", "screen mein dhundo", "स्क्रीन में ढूंढो")
            if (query.isBlank()) return "स्क्रीन पर क्या ढूँढूँ?"
            return if (s.findOnScreen(query)) "हाँ, '$query' स्क्रीन पर दिख रहा है" else "'$query' अभी स्क्रीन पर नहीं मिला"
        }

        if (has(t, "which app open", "kaunsa app khula", "कौन सा ऐप खुला", "कौनसा ऐप खुला", "current app")) {
            val s = svc ?: return needAccessibility(ctx)
            return s.foregroundAppName()?.let { "$it खुला है" } ?: "अभी ऐप की जानकारी उपलब्ध नहीं है"
        }

        val g: String? = when {
            t == "back" || has(t, "peeche jao", "पीछे जाओ", "go back", "wapas jao", "वापस जाओ", "back jao", "back karo") -> "back"
            has(t, "home jao", "home screen", "होम स्क्रीन", "होम पर", "home par") -> "home"
            has(t, "recent apps", "recents", "रीसेंट", "recent dikhao") -> "recents"
            has(t, "notification khol", "notifications khol", "नोटिफिकेशन खोल", "notification dikhao", "नोटिफिकेशन दिखा", "pull down") -> "notifications"
            has(t, "quick settings", "क्विक सेटिंग") -> "quick"
            has(t, "power menu", "पावर मेन्यू") -> "power"
            has(t, "split screen", "स्प्लिट स्क्रीन") -> "split"
            has(t, "lock karo", "lock screen", "लॉक करो", "स्क्रीन लॉक", "phone lock", "फोन लॉक") -> "lock"
            has(t, "screenshot", "स्क्रीनशॉट") -> "screenshot"
            else -> null
        }
        if (g != null) {
            val s = JarvisService.i ?: return needAccessibility(ctx)
            return if (s.global(g)) "ठीक है" else "ये नहीं हो पाया"
        }

        if (has(t, "scroll", "स्क्रॉल", "swipe", "स्वाइप")) {
            val s = JarvisService.i ?: return needAccessibility(ctx)
            val dir = when {
                has(t, "left", "बाएं", "baayen") -> "left"
                has(t, "right", "दाएं", "daayen") -> "right"
                has(t, "up", "upar", "ऊपर") -> "down"
                else -> "up"
            }
            return if (s.swipe(dir)) "स्क्रॉल कर दिया" else "स्क्रॉल नहीं हो पाया"
        }

        if (has(t, "copy karo", "कॉपी करो", "paste karo", "पेस्ट करो", "cut karo", "कट करो")) {
            val s = JarvisService.i ?: return needAccessibility(ctx)
            val action = when {
                has(t, "paste", "पेस्ट") -> AccessibilityNodeInfo.ACTION_PASTE
                has(t, "cut", "कट") -> AccessibilityNodeInfo.ACTION_CUT
                else -> AccessibilityNodeInfo.ACTION_COPY
            }
            return if (s.editAction(action)) "हो गया" else "पहले टेक्स्ट वाले बॉक्स पर क्लिक करो"
        }

        if (has(t, "long press", "लॉन्ग प्रेस", "देर तक दबाओ")) {
            val s = JarvisService.i ?: return needAccessibility(ctx)
            val label = bodyOf(t, "long press", "लॉन्ग प्रेस", "देर तक दबाओ")
            if (label.isBlank()) return "किस पर लॉन्ग प्रेस करूँ?"
            return if (s.longPress(listOf(label))) "$label पर लॉन्ग प्रेस किया" else "$label नहीं मिला"
        }

        if (has(t, "tap on", "click on", "tap ", "click ", "दबाओ", "क्लिक करो", "टैप करो")) {
            val s = JarvisService.i ?: return needAccessibility(ctx)
            val label = bodyOf(t, "tap on", "click on", "tap", "click", "दबाओ", "क्लिक करो", "टैप करो")
            if (label.isBlank()) return "किस पर क्लिक करूँ?"
            return if (s.tap(label)) "$label दबा दिया" else "$label स्क्रीन पर नहीं मिला"
        }

        if (has(t, "type ", "likho", "लिखो", "टाइप करो")) {
            val s = JarvisService.i ?: return needAccessibility(ctx)
            val body = bodyOf(t, "type", "likho", "लिखो", "टाइप करो")
            if (body.isBlank()) return "क्या लिखूँ?"
            return if (s.type(body)) "लिख दिया" else "पहले टेक्स्ट वाले बॉक्स पर क्लिक करो"
        }
        return null
    }

    // ---------------------------------------------------------------- open apps by name

    /**
     * Understands one natural compound WhatsApp command containing app, recipient,
     * message body and an explicit send instruction. Keeps message text intact.
     */
    private fun whatsappCompoundMessage(ctx: Context, t: String): String? {
        val pattern = Regex(
            "^(?:whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप|वॉट्सऐप|वॉट्सएप)\\s+(?:open|launch|खोलो|खोल|खोल दो|ओपन)?\\s*(?:और|and)?\\s+(.+?)\\s+(?:को|ko)\\s+(?:लिखकर भेजो|लिख कर भेजो|लिखकर भेज|लिखो|मैसेज भेजो|मैसेज लिखो|message bhejo|message likho|text|write)\\s+(?:कि\\s+|that\\s+)?(.+?)$",
            RegexOption.IGNORE_CASE
        )
        val match = pattern.find(t) ?: return null
        val recipientText = match.groupValues[1].trim()
        var body = match.groupValues[2].trim()
        val explicitSend = Regex("(?:\\s+और)?\\s*(?:send दबा दो|सेंड दबा दो|send दबाओ|सेंड दबाओ|send कर दो|भेज दो|send it)$", RegexOption.IGNORE_CASE)
            .containsMatchIn(body)
        body = body.replace(
            Regex("(?:\\s+और)?\\s*(?:send दबा दो|सेंड दबा दो|send दबाओ|सेंड दबाओ|send कर दो|भेज दो|send it)$", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        if (recipientText.isBlank() || body.isBlank()) return "किसको और क्या मैसेज भेजना है, यह साफ़ नहीं हुआ।"
        if (!ContactResolver.hasPermission(ctx)) return "Contacts की permission दो, तभी उदय/नाम ढूँढकर मैसेज भेज पाऊँगा।"
        val matches = ContactResolver.findAll(ctx, recipientText, min = 0.55)
        val best = matches.firstOrNull { it.score >= 0.72 }
            ?: return "'$recipientText' नाम का contact नहीं मिला। Contacts में सेव नाम एक बार जाँच लो।"
        val tied = matches.dropWhile { it != best }.drop(1).firstOrNull { best.score - it.score < 0.08 }
        if (tied != null) return "इस नाम से एक से ज़्यादा contact मिले: ${best.name} और ${tied.name}। किसको भेजना है?"
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://wa.me/" + waNumber(best.number) + "?text=" + Uri.encode(body))
        ).setPackage("com.whatsapp")
        if (!start(ctx, intent)) return "WhatsApp नहीं खुल पाया।"
        SafetyGuard.pending = "confirm_whatsapp|${best.name}|${waNumber(best.number)}|$body"
        return "${best.name} को यह WhatsApp मैसेज भेजना है: $body. भेज दूँ?"
    }

    private fun openByName(ctx: Context, t: String): String? {
        val match = Regex(
            "^(?:please\\s+)?(?:open|launch|start|kholo|khol|khol do|kholna|खोलो|खोल|खोल दो|खोलना|ओपन|चालू करो|chalu karo)\\s+(.+?)(?:\\s+(?:app|application|ऐप|एप))?$",
            RegexOption.IGNORE_CASE
        ).find(t) ?: return null
        val name = match.groupValues[1].trim()
        if (name.isEmpty() || name.split(Regex("\\s+")).size > 4) return null
        return openByNameText(ctx, name)
    }

    fun openByNameText(ctx: Context, name: String): String? {
        val q = name.trim()
        if (q.isEmpty()) return null
        val pm = ctx.packageManager
        val alias = q.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()
        if (alias in setOf("google pay", "g pay", "gpay")) {
            val direct = pm.getLaunchIntentForPackage("com.google.android.apps.nbu.paisa.user")
            if (direct != null && start(ctx, direct)) return "Google Pay खोल रहा हूँ"
        }
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        var best: android.content.pm.ResolveInfo? = null
        var bestScore = 0.0
        var bestLabel = ""
        for (ri in list) {
            val label = ri.loadLabel(pm).toString()
            val s = ContactResolver.similarity(q, label)
            if (s > bestScore) {
                best = ri
                bestScore = s
                bestLabel = label
            }
        }
        val b = best
        if (b == null || bestScore < 0.7) return "'$q' नाम का ऐप नहीं मिला"
        if (noGo.any { bestLabel.lowercase().contains(it) }) return "सुरक्षा के लिए ये ऐप मैं नहीं खोलता"
        val i = pm.getLaunchIntentForPackage(b.activityInfo.packageName) ?: return "$bestLabel नहीं खुल पाया"
        return if (start(ctx, i)) "$bestLabel खोल रहा हूँ" else "$bestLabel नहीं खुल पाया"
    }
}
