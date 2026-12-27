package com.vishu.jarvis2

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.SmsManager
import android.view.KeyEvent
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Tools {
    private val ui = Handler(Looper.getMainLooper())
    private var torch = false
    var note = ""

    private fun ctx(): Context = Brain.app
    private fun has(l: String, re: String) = Regex(re).containsMatchIn(l)
    fun granted(p: String) = ctx().checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun toast(t: String) { ui.post { Toast.makeText(ctx(), t, Toast.LENGTH_LONG).show() } }

    private fun quickGlobal(action: String, success: String): String {
        val service = JarvisService.i ?: return "Phone control चालू करो, तभी यह command चलेगी।"
        return if (service.global(action)) success else "यह system action अभी नहीं चल पाया।"
    }

    private fun quickSwipe(direction: String): String {
        val service = JarvisService.i ?: return "Phone control चालू करो, तभी यह gesture चलेगा।"
        return if (service.swipe(direction)) "ठीक है।" else "यह swipe अभी नहीं हो पाया।"
    }

    /** Starts an activity and reports whether Android accepted the launch. */
    fun launch(i: Intent): Boolean {
        fun startNow(): Boolean = try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            (JarvisService.i ?: ctx()).startActivity(i)
            true
        } catch (e: Exception) {
            toast("Could not open: " + (e.message ?: "unknown error"))
            false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) return startNow()
        val latch = java.util.concurrent.CountDownLatch(1)
        var launched = false
        if (!ui.post { launched = startNow(); latch.countDown() }) return false
        return try { latch.await(6, java.util.concurrent.TimeUnit.SECONDS) && launched } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /** Returns null = not a local command, "" = handled silently, text = reply. */
    fun quick(t: String): String? {
        val raw = t.trim()
        val l = normalizeVoiceCommand(raw)
        val short = l.length <= 30
        if (short && has(l, "^(pause listening|stop listening|listening band|सुनना बंद)")) return Brain.pause()
        if (short && has(l, "^(bas|stop|never ?mind|ruk|ruko|chup|बस|रुको|रुक|चुप)(\\s|$)")) { Brain.interrupt(cancelActions = true); return "" }
        if (short && has(l, "^(undo|undo last action|galti ho gayi|wrong ho gaya|peeche jao|pichhe jao|गलती हो गई|गलत हो गया|पीछे जाओ)$")) return Agent.undoLastAction()
        if (short && has(l, "^(event alerts on|notification alerts on|alerts on|अलर्ट चालू)$")) { Brain.p().edit().putBoolean("event_triggers", true).apply(); launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); return "Event alerts चालू हैं। Notifications के लिए Android की Notification access setting में JARVIS को अनुमति भी दें।" }
        if (short && has(l, "^(event alerts off|notification alerts off|alerts off|अलर्ट बंद)$")) { Brain.p().edit().putBoolean("event_triggers", false).apply(); return "Event alerts बंद कर दिए।" }
        if (short && has(l, "^(back|go back|peeche|pichhe|वापस|पीछे)$")) return quickGlobal("back", "पीछे वाले पेज पर आ गया।")
        if (short && has(l, "^(home|go home|home screen|होम|होम स्क्रीन)$")) return quickGlobal("home", "होम स्क्रीन पर आ गया।")
        if (short && has(l, "^(recents|recent apps|recent app|हाल के ऐप्स)$")) return quickGlobal("recents", "Recent apps खोल दिए।")
        if (short && has(l, "^(scroll up|upar scroll|ऊपर स्क्रॉल)$")) return quickSwipe("up")
        if (short && has(l, "^(scroll down|neeche scroll|नीचे स्क्रॉल)$")) return quickSwipe("down")
        if (short && has(l, "^(scroll|स्क्रॉल)$")) {
            val service = JarvisService.i ?: return "Phone control चालू करो, तभी scroll कर पाऊँगा।"
            return if (service.scroll()) "नीचे scroll कर दिया।" else "इस स्क्रीन पर scroll करने लायक जगह नहीं मिली।"
        }
        if (short && has(l, "^(swipe left|बाएँ स्वाइप)$")) return quickSwipe("left")
        if (short && has(l, "^(swipe right|दाएँ स्वाइप)$")) return quickSwipe("right")
        if (has(l, "torch|flashlight|टॉर्च|फ्लैशलाइट|टार्च")) return torch(l)
        if (has(l, "volume|वॉल्यूम|आवाज|awaaz|mute|म्यूट|silent|साइलेंट")) volume(l)?.let { return it }
        if (has(l, "music|gaana|gana|song|गाना|गाने|म्यूजिक") && !has(l, "youtube|spotify|saavn|wynk") && has(l, "pause|resume|next|skip|agla|previous|pichla|रोक|अगला|पिछला|बंद|band|stop|^play (the )?(music|song|gaana)|(music|gaana|गाना) (play|chalu|चला)")) return music(l)
        if (has(l, "timer|टाइमर")) timerText(l)?.let { return it }
        if (has(l, "alarm|अलार्म")) alarmText(l)?.let { return it }
        if (short && has(l, "battery|बैटरी")) return battery()
        if (short && has(l, "kitne baje|कितने बजे|^time(\\s|\\?|$)|what time|what's the time|samay|समय|टाइम क्या|टाइम बताओ") && !has(l, "timer|alarm")) return "It's " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        if (short && has(l, "\\bdate\\b|tarikh|तारीख|aaj ka din|which day|कौन सा दिन")) return "Today is " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())
        waCallLocal(l)?.let { return it }
        waLocal(l)?.let { return it }
        callLocal(l)?.let { return it }
        Skills.match(l)?.let { return it }
        // Resolve short app-launch commands locally before asking the AI. Accept
        // both English/Hinglish word order and common Hindi speech-recognition variants.
        val appName = Regex("^(?:please\\s+)?(?:open|launch|start|khol|kholo|kholna|खोल|खोलो|खोलना|चालू करो|चला)\\s+(.+?)(?:\\s+(?:app|application))?$").find(l)?.groupValues?.get(1)
            ?: Regex("^(.+?)\\s+(?:open|launch|start|khol|kholo|khol do|khol de|khol kar|kholkar|kar|karo|kar do|kardo|ghar|खोल|खोलो|खोल दो|खोल दे|खोल कर|खोलकर|कर|करो|कर दो|घर)(?:\\s+(?:app|application))?$").find(l)?.groupValues?.get(1)
        if (!appName.isNullOrBlank() && appName.length < 45) {
            val n = appName.trim().removeSuffix(" app")
            if (openApp(n)) return "Opening $n"
            // A URL or a recognizable domain is a website request, not a missing app.
            val url = normalizeWebsiteUrl(n)
            if (url != null && MainActivity.openWebsite(url)) return "Opening $url"
        }
        return null
    }


    /**
     * Repairs only high-confidence command-context ASR substitutions. Do not globally
     * replace Hindi words: "ghar" is valid user content outside an app-opening command.
     */
    private fun normalizeVoiceCommand(raw: String): String {
        var s = raw.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        s = s.replace(Regex("^(?:व्हाट्सएप|वाट्सएप|व्हाट्सऐप|वॉट्सऐप|वॉट्सएप)"), "whatsapp")
            .replace(Regex("^(?:यूट्यूब)"), "youtube")
        // Normalize Hindi ASR output for app-launch commands before contact/AI routing.
        // Keep this scoped to a known app name followed by an opening verb.
        s = s.replace(
            Regex("^(whatsapp|youtube|instagram|facebook|telegram|chrome|google maps|maps|gmail)\\s+(?:ओपन|खोलो|खोल|खोलना|करो|कर|घर)$"),
            "$1 open"
        )
        return s
    }

    /** Prefer an alternate ASR hypothesis when it clearly preserves an app/action command. */
    fun bestVoiceTranscript(candidates: List<String>): String? {
        if (candidates.isEmpty()) return null
        fun score(candidate: String): Int {
            val s = normalizeVoiceCommand(candidate)
            var points = 0
            if (Regex("\\b(whatsapp|youtube|instagram|facebook|telegram|chrome|maps|gmail)\\b").containsMatchIn(s)) points += 5
            if (Regex("\\b(open|launch|start|khol|kholo|kar|karo|ghar|navigate|go to)\\b|खोल|खोलो|कर|घर").containsMatchIn(s)) points += 4
            if (Regex("\\b(group|chat|website|site|browser)\\b|ग्रुप|चैट").containsMatchIn(s)) points += 2
            return points
        }
        return candidates.withIndex().maxWithOrNull(compareBy<IndexedValue<String>> { score(it.value) }.thenBy { -it.index })?.value
    }

    private fun normalizeWebsiteUrl(value: String): String? {
        val v = value.trim().removeSuffix("/")
        if (v.matches(Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE))) return v
        if (v.matches(Regex("(?:www\\.)?[a-z0-9-]+(?:\\.[a-z]{2,})(?:/[^\\s]*)?", RegexOption.IGNORE_CASE))) return "https://" + v
        val known = mapOf("google" to "https://www.google.com", "youtube" to "https://www.youtube.com",
            "gmail" to "https://mail.google.com", "facebook" to "https://www.facebook.com",
            "instagram" to "https://www.instagram.com", "chatgpt" to "https://chatgpt.com",
            "whatsapp web" to "https://web.whatsapp.com", "wikipedia" to "https://www.wikipedia.org")
        return known[v.lowercase(Locale.ROOT)]
    }

    private val waRe = listOf(
        Regex("^(?:send )?(?:whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप|वॉट्सऐप|वॉट्सएप)(?: message| msg)?(?: to)?\\s+(.+?)\\s+(?:ko|को)\\s+(?:bolo|bol do|bhejo|bhej do|likho|message|msg|बोलो|बोल दो|भेजो|भेज दो|लिखो|मैसेज)\\s+(.+)$"),
        Regex("^(?:whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप|वॉट्सऐप|वॉट्सएप)\\s+(.+?)\\s+(?:ko|को)\\s+(.+?)\\s+(?:bolo|bol do|bhejo|bhej do|likho|बोलो|बोल दो|भेजो|भेज दो|लिखो)$"),
        Regex("^(?:send (?:a )?message to|message|msg|text) (.+?)(?: saying| that| on whatsapp)\\s+(.+)$")
    )
    private val callRe = listOf(
        Regex("^(?:call|phone|dial)\\s+(.+)$"),
        Regex("^(.+?)\\s+(?:ko|को)\\s+(?:call|phone|कॉल|फोन|फ़ोन)\\s*(?:karo|kar do|kardo|lagao|laga do|करो|कर दो|लगाओ|लगा दो)?$")
    )


    private val waCallRe = listOf(
        Regex("^(?:whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप|वॉट्सऐप|वॉट्सएप)\\s+(video\\s+|वीडियो\\s+)?(?:call|कॉल)\\s+(.+)$"),
        Regex("^(?:call|कॉल)\\s+(.+?)\\s+(?:on|par|pe|पर|से)\\s+(?:whatsapp|व्हाट्सएप|वाट्सएप)$"),
        Regex("^(.+?)\\s+(?:ko|को)\\s+(?:whatsapp|व्हाट्सएप|वाट्सएप|व्हाट्सऐप)\\s*(?:par|pe|पर|से)?\\s+(video\\s+|वीडियो\\s+)?(?:call|कॉल)\\s*(?:karo|kar do|lagao|laga do|करो|कर दो|लगाओ|लगा दो)?$")
    )
    // Calls are routed through the confirmation gate; never auto-dial from the quick parser.
    private fun waCallLocal(l: String): String? = null

    // Messages are routed through the confirmation gate instead of auto-sending in the quick parser.
    private fun waLocal(l: String): String? = null

    // Phone calls are routed through the confirmation gate instead of auto-dialing locally.
    private fun callLocal(l: String): String? = null

    private fun torch(l: String): String = try {
        val cm = ctx().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        torch = if (has(l, "off|band|बंद")) false else if (has(l, "\\bon\\b|chalu|चालू|जला")) true else !torch
        cm.setTorchMode(id, torch); if (torch) "Torch on" else "Torch off"
    } catch (e: Exception) { "Torch is not available on this phone" }

    private fun battery(): String {
        val bm = ctx().getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return "Battery is " + bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " percent" + (if (bm.isCharging) " and charging" else "")
    }

    private fun volume(l: String): String? {
        val am = ctx().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (has(l, "unmute|अनम्यूट")) { return try { am.ringerMode = AudioManager.RINGER_MODE_NORMAL; "Phone unmuted" } catch (e: Exception) { "Allow Do Not Disturb access in Settings first" } }
        if (has(l, "mute|म्यूट|silent|साइलेंट")) { return try { am.ringerMode = AudioManager.RINGER_MODE_SILENT; "Phone muted" } catch (e: Exception) { "Allow Do Not Disturb access in Settings first" } }
        val num = Regex("(\\d{1,3})").find(l)
        if (num != null) { val pct = num.groupValues[1].toInt().coerceIn(0, 100); am.setStreamVolume(AudioManager.STREAM_MUSIC, max * pct / 100, AudioManager.FLAG_SHOW_UI); return "Volume $pct percent" }
        if (has(l, "full|max|पूरा")) { am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI); return "Volume full" }
        if (has(l, "badha|increase|up\\b|zyada|ज्यादा|बढ़ा|बढा")) { repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }; return "Volume up" }
        if (has(l, "kam|ghata|decrease|down\\b|कम|घटा|low")) { repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }; return "Volume down" }
        return null
    }

    private fun music(l: String): String {
        val code = when {
            has(l, "next|skip|agla|अगला") -> KeyEvent.KEYCODE_MEDIA_NEXT
            has(l, "previous|pichla|पिछला") -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            has(l, "pause|रोक|band|बंद|stop") -> KeyEvent.KEYCODE_MEDIA_PAUSE
            else -> KeyEvent.KEYCODE_MEDIA_PLAY
        }
        val am = ctx().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "Okay"
    }

    private fun timerText(l: String): String? {
        val m = Regex("(\\d+)\\s*(second|sec|सेकंड|सेकेंड|minute|min|मिनट|hour|ghant|घंट)").find(l) ?: return null
        val n = m.groupValues[1].toInt(); val u = m.groupValues[2]
        val secs = if (u.startsWith("h") || u.startsWith("घंट") || u.startsWith("g")) n * 3600 else if (u.startsWith("m") || u.startsWith("मिन")) n * 60 else n
        setTimer(secs, ""); return "Timer set for " + m.groupValues[0]
    }

    private fun alarmText(l: String): String? {
        val m = Regex("(\\d{1,2})[:.](\\d{2})").find(l)
        var h: Int; var min = 0
        if (m != null) { h = m.groupValues[1].toInt(); min = m.groupValues[2].toInt() }
        else { val m2 = Regex("(\\d{1,2})\\s*(baje|बजे|am|pm)?").find(l) ?: return null; h = m2.groupValues[1].toInt() }
        val pm = has(l, "\\bpm\\b|p\\.m|shaam|sham|evening|raat|night|dopahar|शाम|रात|दोपहर")
        if (pm && h < 12) h += 12
        if (!pm && h == 12 && has(l, "subah|सुबह|morning|\\bam\\b")) h = 0
        if (h > 23 || min > 59) return null
        setAlarm(h, min, ""); return "Alarm set for " + h + ":" + String.format("%02d", min)
    }

    fun setTimer(secs: Int, label: String) {
        launch(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs).putExtra(AlarmClock.EXTRA_MESSAGE, label).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
    }
    fun setAlarm(h: Int, m: Int, label: String) {
        launch(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m).putExtra(AlarmClock.EXTRA_MESSAGE, label).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
    }
    fun alarmArg(arg: String): String {
        val p = arg.split("|"); val t = p[0].trim().split(":")
        val h = t.getOrNull(0)?.trim()?.toIntOrNull() ?: return "Could not understand the alarm time."
        setAlarm(h, t.getOrNull(1)?.trim()?.toIntOrNull() ?: 0, p.getOrElse(1) { "" }.trim()); return ""
    }
    fun timerArg(arg: String): String {
        val p = arg.split("|"); val s = p[0].trim().toIntOrNull() ?: return "Could not understand the timer."
        setTimer(s, p.getOrElse(1) { "" }.trim()); return ""
    }

    private fun normalizeAppName(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("\\b(app|application)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("[^\\p{L}\\p{N}]"), "")
            .trim()

    private fun appNameSimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        if (a.startsWith(b) || b.startsWith(a)) {
            val shorter = minOf(a.length, b.length).toDouble()
            val longer = maxOf(a.length, b.length).toDouble()
            return 0.88 + 0.12 * shorter / longer
        }
        val previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            var diagonal = previous[0]
            previous[0] = i + 1
            for (j in b.indices) {
                val above = previous[j + 1]
                previous[j + 1] = minOf(
                    previous[j + 1] + 1,
                    previous[j] + 1,
                    diagonal + if (a[i] == b[j]) 0 else 1
                )
                diagonal = above
            }
        }
        return 1.0 - previous[b.length].toDouble() / maxOf(a.length, b.length)
    }

    /** Resolve any installed launcher app by exact label first, then safe fuzzy matching. */
    fun openApp(name: String): Boolean {
        val pm = ctx().packageManager
        val query = normalizeAppName(name)
        if (query.isBlank()) return false
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).distinctBy { it.activityInfo.packageName }
        val ranked = apps.mapNotNull { info ->
            val label = info.loadLabel(pm)?.toString().orEmpty()
            val normalized = normalizeAppName(label)
            val packageName = normalizeAppName(info.activityInfo.packageName.replace('.', ' '))
            val score = maxOf(appNameSimilarity(query, normalized), appNameSimilarity(query, packageName))
            if (normalized.isBlank() && packageName.isBlank()) null else Triple(info, label, score)
        }.sortedByDescending { it.third }
        val best = ranked.firstOrNull() ?: return false
        val second = ranked.getOrNull(1)
        // Refuse close fuzzy ties rather than opening the wrong installed app.
        if (best.third < 0.72 || (second != null && best.third - second.third < 0.07 && best.third < 0.96)) {
            val contains = ranked.firstOrNull { (_, label, _) ->
                val candidate = normalizeAppName(label)
                candidate.contains(query) || query.contains(candidate)
            }
            if (contains == null || (second != null && best.third - second.third < 0.035)) return false
            val launchInfo = contains.first
            val intent = pm.getLaunchIntentForPackage(launchInfo.activityInfo.packageName) ?: return false
            return launch(intent)
        }
        val intent = pm.getLaunchIntentForPackage(best.first.activityInfo.packageName) ?: return false
        return launch(intent)
    }

    // ---------- contacts, calls, messages ----------
    fun resolve(name: String): String? {
        val query = name.trim()
        if (query.count { it.isDigit() } >= 7) return query
        if (!granted(Manifest.permission.READ_CONTACTS)) {
            note = "Contacts permission चाहिए ताकि $query को ढूँढ सकूँ। JARVIS Settings में Contacts permission चालू करो।"
            toast(note)
            return null
        }
        // Use the shared Hindi/Hinglish-aware resolver instead of SQL LIKE alone.
        // This handles common speech-recognition spelling differences while refusing
        // close ties rather than silently selecting the wrong person.
        val matches = ContactResolver.findAll(ctx(), query, min = 0.72)
        if (matches.isEmpty() || matches.first().score < 0.78) {
            note = "$query नाम का contact नहीं मिला। नाम एक बार साफ़ बोल दो।"
            toast(note)
            return null
        }
        val best = matches.first()
        val ambiguous = matches.drop(1).takeWhile { best.score - it.score < 0.08 }
        if (ambiguous.isNotEmpty()) {
            val names = (listOf(best) + ambiguous).take(4).joinToString(", ") { it.name }
            note = "इस नाम से कई contacts मिल रहे हैं: $names। किसको भेजना है?"
            toast(note)
            return null
        }
        return best.number
    }

    fun norm(num: String): String {
        var d = num.filter { it.isDigit() }
        if (d.startsWith("00")) d = d.drop(2)
        if (d.length == 11 && d.startsWith("0")) d = "91" + d.drop(1)
        if (d.length == 10) d = "91$d"
        return d
    }

    fun whatsapp(target: String, msg: String): String {
        val num = resolve(target) ?: return note
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + norm(num) + "?text=" + Uri.encode(msg)))
        val pm = ctx().packageManager
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { try { pm.getPackageInfo(it, 0); true } catch (_: Exception) { false } }
            ?: return "WhatsApp app is not installed."
        if (msg.isBlank()) return "Message text is empty; nothing was sent."
        i.setPackage(pkg)
        if (!launch(i)) return "WhatsApp chat could not be opened."
        if (!Brain.flag("autosend", true)) return "Message draft opened in WhatsApp; automatic sending is disabled."
        val service = JarvisService.i ?: return "Message draft opened. Turn on Phone control to continue."
        Thread.sleep(3000)
        if (Brain.isActionChainCancelled()) return "आपके interrupt करने पर Send से पहले रुक गया; मैसेज नहीं भेजा।"
        var snapshot = service.snapshot()
        if (snapshot?.pkg !in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            return "WhatsApp did not become the foreground app; message was not sent."
        }
        var visible = snapshot?.text.orEmpty()
        val numericTarget = target.count { it.isDigit() } >= 7
        if (!numericTarget && !visible.contains(target, ignoreCase = true)) {
            return "The intended WhatsApp recipient could not be verified on screen; message was not sent."
        }
        if (!visible.contains(msg.take(12), ignoreCase = true)) {
            if (!service.type(msg)) return "Message draft could not be entered; nothing was sent."
            Thread.sleep(500)
            snapshot = service.snapshot()
            visible = snapshot?.text.orEmpty()
            if (snapshot?.pkg !in listOf("com.whatsapp", "com.whatsapp.w4b") ||
                !visible.contains(msg.take(12), ignoreCase = true)
            ) return "The message draft could not be verified on screen; nothing was sent."
        }
        repeat(6) {
            if (service.tapAny(listOf("Send", "भेजें"))) {
                return "WhatsApp Send button was tapped; message delivery is not confirmed."
            }
            Thread.sleep(1200)
        }
        return "Message draft is ready, but the Send button could not be verified."
    }

    fun call(target: String): String {
        val num = resolve(target) ?: return note
        val tel = Uri.parse("tel:" + num.filter { it.isDigit() || it == '+' })
        val auto = Brain.flag("autosend", true)
        if (auto && granted(Manifest.permission.CALL_PHONE)) {
            return if (launch(Intent(Intent.ACTION_CALL, tel))) "Phone call launch requested; connection is not confirmed."
            else "Phone call could not be started."
        }
        return if (launch(Intent(Intent.ACTION_DIAL, tel))) "Dialer opened; call has not been placed."
        else "Dialer could not be opened."
    }


    fun whatsappCall(name: String, video: Boolean): String {
        if (!granted(Manifest.permission.READ_CONTACTS)) {
            return "Allow Contacts permission in JARVIS Settings so I can find $name."
        }
        val matches = ContactResolver.findAll(ctx(), name, min = 0.55)
        val contact = matches.firstOrNull { it.score >= 0.72 }
            ?: return "'$name' नाम का contact नहीं मिला।"
        val tied = matches.dropWhile { it != contact }.drop(1).firstOrNull { contact.score - it.score < 0.08 }
        if (tied != null) return "इस नाम से कई contacts मिले: ${contact.name} और ${tied.name}। किसको कॉल करनी है?"
        val packageName = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
            try { ctx().packageManager.getPackageInfo(it, 0); true } catch (_: Exception) { false }
        } ?: return "WhatsApp app installed नहीं है।"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + norm(contact.number)))
            .setPackage(packageName)
        if (!launch(intent)) return "WhatsApp chat नहीं खुल पाई।"
        val service = JarvisService.i ?: return "WhatsApp chat खुल गई, लेकिन Phone control नहीं है; call नहीं की।"
        Thread.sleep(2800)
        if (Brain.isActionChainCancelled()) return "आपके interrupt करने पर call शुरू करने से पहले रुक गया।"
        val snapshot = service.snapshot()
        val visible = snapshot?.text.orEmpty()
        if (snapshot?.pkg !in listOf("com.whatsapp", "com.whatsapp.w4b") ||
            !visible.contains(contact.name, ignoreCase = true)
        ) return "सही WhatsApp recipient verify नहीं हुआ; call नहीं की।"
        val labels = if (video) listOf("Video call", "वीडियो कॉल") else listOf("Voice call", "Audio call", "वॉइस कॉल")
        if (!service.tapAny(labels)) return "सही chat खुली है, लेकिन call button नहीं मिला।"
        ActionReceipts.record("whatsapp_call", "unknown", "call_control_tapped", "connection_unconfirmed")
        return "WhatsApp call button दबाया गया; call connect होने की पुष्टि नहीं है।"
    }

    fun sms(target: String, msg: String): String {
        val num = resolve(target) ?: return note
        if (!granted(Manifest.permission.SEND_SMS)) return "Allow the SMS permission in JARVIS Settings first."
        val sm: SmsManager = if (Build.VERSION.SDK_INT >= 31) ctx().getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        sm.sendMultipartTextMessage(num.filter { it.isDigit() || it == '+' }, null, sm.divideMessage(msg), null, null)
        return "SMS submission handed to Android; carrier delivery is not confirmed."
    }
}
