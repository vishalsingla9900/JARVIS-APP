package com.vishu.jarvis2

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.Settings
import java.util.Random

class Skill(val group: String, val title: String, val example: String, val re: Regex, val run: (String, MatchResult) -> String?)

/** 50+ phone-control commands that work on the phone itself, with no internet and no AI call. */
object Skills {
    private fun ctx(): Context = Brain.app
    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private fun cmd(l: String) = Regex("\\b(on|off|enable|disable|toggle|karo|kar do|kardo|chalu|band|bund|laga|hata)\\b|चालू|बंद|ऑन|ऑफ|करो|कर दो").containsMatchIn(l)
    private fun sw(l: String, labels: List<String>, name: String): String? = if (!cmd(l)) null else tile(labels, on(l), name)
    private fun on(l: String) = !Regex("off|band|बंद|disable|hata|हटा").containsMatchIn(l)
    private val rnd = Random()

    private fun open(a: String, data: String? = null): String {
        val i = Intent(a); if (data != null) i.data = Uri.parse(data); Tools.launch(i); return ""
    }
    private fun settings(a: String, say: String): String { Tools.launch(Intent(a)); return say }

    private fun tile(labels: List<String>, want: Boolean?, name: String): String {
        val s = JarvisService.i ?: return "Turn on Phone control in Settings so I can use the $name switch."
        Thread {
            s.global("quick"); Thread.sleep(1000)
            val n = s.findNode(labels)
            if (n == null) { Brain.notice("I could not find the $name switch."); }
            else {
                val d = ((n.contentDescription ?: "").toString() + " " + (n.text ?: "").toString()).lowercase()
                val isOn = Regex("\\bon\\b|चालू|enabled").containsMatchIn(d); val isOff = Regex("\\boff\\b|बंद|disabled").containsMatchIn(d)
                if (want == null || (want && !isOn) || (!want && !isOff) || (!isOn && !isOff)) s.clickNode(n)
            }
            Thread.sleep(500); s.global("back"); Thread.sleep(300); s.global("home")
        }.start()
        return if (want == null) "Toggling $name" else if (want) "Turning $name on" else "Turning $name off"
    }

    private fun bright(pct: Int): String {
        if (!Settings.System.canWrite(ctx())) { Tools.launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx().packageName))); return "Allow Modify system settings for JARVIS first" }
        Settings.System.putInt(ctx().contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(ctx().contentResolver, Settings.System.SCREEN_BRIGHTNESS, (pct.coerceIn(1, 100) * 255 / 100))
        return "Brightness $pct percent"
    }
    private fun curBright(): Int = try { Settings.System.getInt(ctx().contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255 } catch (e: Exception) { 50 }

    private fun gb(b: Long) = String.format("%.1f", b / 1073741824.0) + " GB"

    private fun math(l: String): String? {
        var e = l.replace("plus", "+").replace("minus", "-").replace("times", "*").replace("multiplied by", "*").replace("into", "*").replace("divided by", "/").replace("by", "/").replace("x", "*").replace("×", "*").replace("÷", "/")
        e = e.replace(Regex("[^0-9+\\-*/.() ]"), "").trim()
        if (!Regex("\\d").containsMatchIn(e) || !Regex("[+\\-*/]").containsMatchIn(e)) return null
        return try {
            val t = Regex("\\d+\\.?\\d*|[+\\-*/()]").findAll(e).map { it.value }.toList(); var p = 0
            fun expr(): Double { var v = term(t, { p }, { p = it }); while (p < t.size && (t[p] == "+" || t[p] == "-")) { val o = t[p++]; val x = term(t, { p }, { p = it }); v = if (o == "+") v + x else v - x }; return v }
            val v = expr(); (if (v == Math.floor(v) && Math.abs(v) < 1e12) v.toLong().toString() else String.format("%.4f", v).trimEnd('0').trimEnd('.'))
        } catch (ex: Exception) { null }
    }
    private fun term(t: List<String>, get: () -> Int, set: (Int) -> Unit): Double {
        var v = atom(t, get, set)
        while (get() < t.size && (t[get()] == "*" || t[get()] == "/")) { val o = t[get()]; set(get() + 1); val x = atom(t, get, set); v = if (o == "*") v * x else v / x }
        return v
    }
    private fun atom(t: List<String>, get: () -> Int, set: (Int) -> Unit): Double {
        val s = t[get()]; set(get() + 1)
        if (s == "(") { var v = term(t, get, set); while (get() < t.size && (t[get()] == "+" || t[get()] == "-")) { val o = t[get()]; set(get() + 1); val x = term(t, get, set); v = if (o == "+") v + x else v - x }; set(get() + 1); return v }
        if (s == "-") return -atom(t, get, set)
        return s.toDouble()
    }

    val list: List<Skill> by lazy { build() }

    private fun build(): List<Skill> {
        val L = ArrayList<Skill>()
        fun add(g: String, t: String, ex: String, re: String, f: (String, MatchResult) -> String?) { L.add(Skill(g, t, ex, r(re), f)) }

        // ---- switches (through quick settings) ----
        add("Switches", "Wi-Fi", "\"Wifi on karo\" · \"wifi band karo\"", "\\b(wi-?fi|वाईफाई|वाई-फाई|wlan)\\b") { l, _ -> sw(l, listOf("Wi-Fi", "WLAN", "Wi‑Fi", "Internet"), "Wi-Fi") }
        add("Switches", "Bluetooth", "\"Bluetooth on karo\"", "bluetooth|ब्लूटूथ") { l, _ -> sw(l, listOf("Bluetooth", "ब्लूटूथ"), "Bluetooth") }
        add("Switches", "Mobile data", "\"Mobile data band karo\"", "mobile data|मोबाइल डेटा|cellular data") { l, _ -> sw(l, listOf("Mobile data", "Cellular data", "Data"), "mobile data") }
        add("Switches", "Airplane mode", "\"Airplane mode on\"", "airplane|flight mode|हवाई जहाज|एयरप्लेन") { l, _ -> sw(l, listOf("Airplane mode", "Flight mode", "Airplane"), "airplane mode") }
        add("Switches", "Hotspot", "\"Hotspot chalu karo\"", "hotspot|हॉटस्पॉट") { l, _ -> sw(l, listOf("Hotspot", "Personal hotspot", "Portable hotspot"), "hotspot") }
        add("Switches", "Location", "\"Location on karo\"", "\\b(gps|location|लोकेशन)\\b.*(on|off|band|chalu|बंद|चालू)|(on|off|band|chalu).*(gps|location)") { l, _ -> sw(l, listOf("Location", "GPS"), "location") }
        add("Switches", "Auto-rotate", "\"Rotation lock on\"", "rotate|rotation|रोटेशन|ऑटो रोटेट") { l, _ -> if (!cmd(l)) null else tile(listOf("Auto-rotate", "Auto rotate", "Rotation", "Portrait"), null, "auto-rotate") }
        add("Switches", "Do Not Disturb", "\"Do not disturb on\"", "do not disturb|\\bdnd\\b|डू नॉट डिस्टर्ब") { l, _ -> sw(l, listOf("Do Not Disturb", "Do not disturb", "DND"), "Do Not Disturb") }
        add("Switches", "Battery saver", "\"Battery saver on\"", "battery saver|power saving|बैटरी सेवर") { l, _ -> sw(l, listOf("Battery Saver", "Battery saver", "Power saving"), "battery saver") }
        add("Switches", "Dark mode", "\"Dark mode on karo\"", "dark mode|dark theme|डार्क मोड") { l, _ -> sw(l, listOf("Dark theme", "Dark mode", "Dark"), "dark mode") }
        // ---- screen and system buttons ----
        add("Phone", "Lock screen", "\"Phone lock karo\"", "^(lock (the )?(phone|screen)|phone lock|screen lock|फोन लॉक)") { _, _ -> if (JarvisService.i?.global("lock") == true) "Locking" else "Turn on Phone control first" }
        add("Phone", "Screenshot", "\"Screenshot lo\"", "screenshot|स्क्रीनशॉट") { _, _ -> if (JarvisService.i?.global("screenshot") == true) "Screenshot taken" else "Turn on Phone control first" }
        add("Phone", "Notifications", "\"Notifications dikhao\"", "^(show |open )?(my )?(notifications?|नोटिफिकेशन)$|^notifications? (dikhao|kholo|dikha do|show)") { _, _ -> if (JarvisService.i?.global("notifications") == true) "Here are your notifications" else "Turn on Phone control first" }
        add("Phone", "Quick settings", "\"Quick settings kholo\"", "quick settings|control center|कंट्रोल सेंटर") { _, _ -> if (JarvisService.i?.global("quick") == true) "Quick settings" else "Turn on Phone control first" }
        add("Phone", "Power menu", "\"Power menu kholo\"", "power menu|power off menu|shutdown menu") { _, _ -> if (JarvisService.i?.global("power") == true) "Power menu" else "Turn on Phone control first" }
        add("Phone", "Recent apps", "\"Recent apps dikhao\"", "recent apps|recents|रीसेंट") { _, _ -> if (JarvisService.i?.global("recents") == true) "Recent apps" else "Turn on Phone control first" }
        add("Phone", "Go home", "\"Home jao\"", "^(go )?home$|^home (jao|par jao|screen)|होम जाओ") { _, _ -> if (JarvisService.i?.global("home") == true) "Home" else "Turn on Phone control first" }
        add("Phone", "Go back", "\"Wapas jao\"", "^(go )?back$|^wapas (jao|chalo)|पीछे जाओ|वापस जाओ") { _, _ -> if (JarvisService.i?.global("back") == true) "Back" else "Turn on Phone control first" }
        add("Phone", "Split screen", "\"Split screen karo\"", "split screen|स्प्लिट स्क्रीन") { _, _ -> if (JarvisService.i?.global("split") == true) "Split screen" else "Turn on Phone control first" }
        add("Phone", "Close all apps", "\"Sab apps band karo\"", "close all apps|clear recents|sab apps band|सारे ऐप बंद") { _, _ ->
            val s = JarvisService.i ?: return@add "Turn on Phone control first"
            Thread { s.global("recents"); Thread.sleep(1200); s.tapAny(listOf("Close all", "Clear all", "Clear", "सभी बंद करें")); Thread.sleep(400); s.global("home") }.start(); "Closing all apps"
        }
        // ---- brightness, sound ----
        add("Display", "Brightness", "\"Brightness 70 percent\" · \"brightness badhao\"", "brightness|ब्राइटनेस|screen light") { l, _ ->
            val n = Regex("(\\d{1,3})").find(l)
            if (n != null) bright(n.groupValues[1].toInt()) else if (Regex("full|max|पूरी").containsMatchIn(l)) bright(100)
            else if (Regex("badha|increase|up\\b|zyada|ज्यादा|बढ़ा|बढा").containsMatchIn(l)) bright(curBright() + 20)
            else if (Regex("kam|ghata|decrease|down\\b|कम|घटा|low|dim").containsMatchIn(l)) bright(curBright() - 20) else null
        }
        add("Display", "Screen timeout", "\"Screen timeout 2 minute\"", "screen timeout|screen off time|स्क्रीन टाइमआउट") { l, _ ->
            if (!Settings.System.canWrite(ctx())) { Tools.launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx().packageName))); return@add "Allow Modify system settings for JARVIS first" }
            val n = Regex("(\\d+)").find(l)?.groupValues?.get(1)?.toInt() ?: return@add null
            val ms = if (Regex("sec|सेकंड").containsMatchIn(l)) n * 1000 else n * 60000
            Settings.System.putInt(ctx().contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms); "Screen timeout set"
        }
        add("Sound", "Ring mode", "\"Silent mode\" · \"vibrate mode\" · \"normal mode\"", "(silent|vibrate|normal|ring|साइलेंट|वाइब्रेट)\\s*mode|mode\\s*(silent|vibrate|normal)") { l, _ ->
            val am = ctx().getSystemService(Context.AUDIO_SERVICE) as AudioManager
            try {
                if (Regex("silent|साइलेंट").containsMatchIn(l)) { am.ringerMode = AudioManager.RINGER_MODE_SILENT; "Silent mode" }
                else if (Regex("vibrate|वाइब्रेट").containsMatchIn(l)) { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE; "Vibrate mode" }
                else { am.ringerMode = AudioManager.RINGER_MODE_NORMAL; "Normal mode" }
            } catch (e: Exception) { Tools.launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); "Allow Do Not Disturb access for JARVIS first" }
        }
        add("Sound", "Find my phone", "\"Phone dhundo\" · \"find my phone\"", "find my phone|phone dhundo|phone kahan hai|फोन ढूंढो|मेरा फोन कहां") { _, _ ->
            val am = ctx().getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            val rt = RingtoneManager.getRingtone(ctx(), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
            rt.streamType = AudioManager.STREAM_ALARM; rt.play()
            Thread { Thread.sleep(25000); try { rt.stop() } catch (e: Exception) {} }.start(); "Ringing your phone"
        }
        // ---- quick launches ----
        add("Open", "Camera", "\"Camera kholo\"", "^(open |kholo )?camera( kholo| open)?$|कैमरा खोलो") { _, _ -> Tools.launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE)); "Opening the camera" }
        add("Open", "Take a photo", "\"Photo kheecho\" · \"selfie lo\"", "take (a )?(photo|picture|selfie)|photo (kheech|khich|le)|selfie (lo|le)|फोटो खींच|सेल्फी") { l, _ ->
            val s = JarvisService.i
            val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE); if (Regex("selfie|सेल्फी").containsMatchIn(l)) i.putExtra("android.intent.extras.CAMERA_FACING", 1)
            Tools.launch(i)
            if (s != null) Thread { Thread.sleep(2500); if (!s.tapAny(listOf("Shutter", "Take photo", "Capture", "फोटो"))) s.tapAny(listOf("Done", "OK")) ; Thread.sleep(1200); s.tapAny(listOf("Done", "OK", "✓")) }.start()
            "Say cheese"
        }
        add("Open", "Gallery", "\"Gallery kholo\"", "^(open |kholo )?(gallery|photos)( kholo| open)?$|गैलरी खोलो") { _, _ -> Tools.launch(Intent(Intent.ACTION_VIEW).setType("image/*")); "Opening photos" }
        add("Open", "Calculator", "\"Calculator kholo\"", "^(open )?calculator( kholo| open)?$|कैलकुलेटर खोलो") { _, _ -> if (Tools.openApp("Calculator")) "Calculator" else null }
        add("Open", "Calendar", "\"Calendar kholo\"", "^(open )?calendar|कैलेंडर खोलो") { _, _ -> if (Tools.openApp("Calendar")) "Calendar" else null }
        add("Open", "Clock and stopwatch", "\"Stopwatch chalu karo\"", "stopwatch|स्टॉपवॉच") { _, _ -> Tools.launch(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)); "Opening the clock" }
        add("Open", "Contacts", "\"Contacts kholo\"", "^(open )?contacts( kholo)?$|कॉन्टैक्ट्स खोलो") { _, _ -> Tools.launch(Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts.CONTENT_URI)); "Contacts" }
        add("Open", "Files", "\"Files kholo\"", "^(open )?(files|file manager)( kholo)?$|फाइल मैनेजर") { _, _ -> if (Tools.openApp("Files") || Tools.openApp("File Manager")) "Files" else null }
        add("Open", "Settings pages", "\"Display settings kholo\" · \"battery settings\"", "(wifi|bluetooth|display|sound|battery|storage|apps|accessibility|developer|language|date|location|security|nfc|cast|data usage|notification|privacy|hotspot) settings|settings (me|mein) (.+)") { l, _ ->
            val a = when {
                l.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS; l.contains("wifi") -> Settings.ACTION_WIFI_SETTINGS
                l.contains("display") -> Settings.ACTION_DISPLAY_SETTINGS; l.contains("sound") -> Settings.ACTION_SOUND_SETTINGS
                l.contains("battery") -> Settings.ACTION_BATTERY_SAVER_SETTINGS; l.contains("storage") -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                l.contains("apps") -> Settings.ACTION_APPLICATION_SETTINGS; l.contains("accessibility") -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                l.contains("developer") -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS; l.contains("language") -> Settings.ACTION_LOCALE_SETTINGS
                l.contains("date") -> Settings.ACTION_DATE_SETTINGS; l.contains("location") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                l.contains("security") -> Settings.ACTION_SECURITY_SETTINGS; l.contains("nfc") -> Settings.ACTION_NFC_SETTINGS
                l.contains("cast") -> Settings.ACTION_CAST_SETTINGS; l.contains("data usage") -> Settings.ACTION_DATA_USAGE_SETTINGS
                l.contains("notification") -> Settings.ACTION_APP_NOTIFICATION_SETTINGS; l.contains("hotspot") -> Settings.ACTION_WIRELESS_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            settings(a, "Opening settings")
        }
        add("Open", "Settings", "\"Settings kholo\"", "^(open )?settings( kholo)?$|सेटिंग खोलो") { _, _ -> settings(Settings.ACTION_SETTINGS, "Settings") }
        // ---- apps ----
        add("Apps", "Uninstall app", "\"Remove an installed app\"", "^(uninstall|delete app|remove app)\\s+(.+)$") { _, m ->
            val n = m.groupValues[2].trim(); val pm = ctx().packageManager
            val a = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).firstOrNull { it.loadLabel(pm).toString().contains(n, true) }
            if (a == null) "I could not find $n" else { Tools.launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + a.activityInfo.packageName))); "Confirm the uninstall on screen" }
        }
        add("Apps", "App info", "\"Installed app details\"", "(.+?) (ki |ka )?app info|app info (of )?(.+)") { _, m ->
            val n = (if (m.groupValues[1].isNotBlank()) m.groupValues[1] else m.groupValues[4]).trim(); val pm = ctx().packageManager
            val a = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).firstOrNull { it.loadLabel(pm).toString().contains(n, true) }
            if (a == null) null else { Tools.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.activityInfo.packageName))); "App info" }
        }
        add("Apps", "Install from Play Store", "\"Find an app in Play Store\"", "^(install|download)\\s+(.+)$") { _, m -> Tools.launch(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(m.groupValues[2].trim())))); "Opening the Play Store" }
        // ---- info ----
        add("Info", "Storage", "\"Kitni storage bachi hai\"", "storage|memory space|स्टोरेज|कितनी जगह") { _, _ ->
            val st = StatFs(Environment.getDataDirectory().path); "Free storage is " + gb(st.availableBytes) + " out of " + gb(st.totalBytes)
        }
        add("Info", "RAM", "\"RAM kitni free hai\"", "\\bram\\b.*(free|kitni|usage|bachi|available)|(free|kitni).*\\bram\\b|रैम") { _, _ ->
            val mi = ActivityManager.MemoryInfo(); (ctx().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi); "Free RAM is " + gb(mi.availMem) + " out of " + gb(mi.totalMem)
        }
        add("Info", "Charging", "\"Charging ho rahi hai?\"", "charging|चार्ज हो रहा|charge ho raha") { _, _ ->
            val bm = ctx().getSystemService(Context.BATTERY_SERVICE) as BatteryManager; "The phone is " + (if (bm.isCharging) "charging" else "not charging") + " at " + bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " percent"
        }
        add("Info", "Phone model", "\"Phone ka model batao\"", "phone model|phone ka model|mobile model|which phone|android version|फोन का मॉडल") { _, _ -> Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE }
        add("Info", "Network", "\"Internet chal raha hai?\"", "internet (chal|on)|am i online|network status|इंटरनेट चल") { _, _ ->
            val cm = ctx().getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            if (cm.activeNetwork != null) "You are online" else "You are offline"
        }
        // ---- clipboard and share ----
        add("Text", "Read clipboard", "\"Clipboard me kya hai\"", "what.?s in (my )?clipboard|clipboard (me|mein) kya|क्लिपबोर्ड में क्या") { _, _ ->
            val c =
          (ctx().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString(); if (c.isNullOrBlank()) "The clipboard is empty" else "The clipboard says: " + c.take(300)
        }
        add("Text", "Copy text", "\"Copy hello world\"", "^copy\\s+(.+)$") { _, m ->
            (ctx().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("jarvis", m.groupValues[1])); "Copied"
        }
        add("Text", "Share text", "\"Share hello with someone\"", "^share\\s+(.+)$") { _, m ->
            Tools.launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.groupValues[1]), "Share")); "Choose where to share"
        }
        // ---- web, maps, mail ----
        add("Web", "Navigate", "\"Navigate to Connaught Place\" · \"Delhi ka rasta\"", "^(navigate to|take me to|directions to|route to)\\s+(.+)$|^(.+?) (ka|ke liye) (rasta|route|direction)") { _, m ->
            val p = (if (m.groupValues[2].isNotBlank()) m.groupValues[2] else m.groupValues[3]).trim()
            Tools.launch(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(p)))); "Navigating to $p"
        }
        add("Web", "Nearby places", "\"Nearby petrol pump\"", "^(nearby|near me|paas (me|mein)|nearest)\\s+(.+)$") { _, m -> Tools.launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(m.groupValues[3].trim())))); "Showing " + m.groupValues[3].trim() + " near you" }
        add("Web", "Search Google", "\"Google search AI news\"", "^(google|search (?:the )?(?:web|internet|online)(?: for)?|search for (?:the )?(?:web|internet|online))\\s+(.+)$") { _, m -> Tools.launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(m.groupValues[2])))); "Searching" }
        add("Web", "Open website", "\"Open github.com\"", "^(open|visit|go to)\\s+((https?://)?[a-z0-9-]+\\.(com|in|org|net|io|co|app|dev)\\S*)$") { _, m ->
            val u = m.groupValues[2]; Tools.launch(Intent(Intent.ACTION_VIEW, Uri.parse(if (u.startsWith("http")) u else "https://$u"))); "Opening $u"
        }
        add("Web", "Send email", "\"Email rahul@gmail.com subject hello\"", "^(send )?email\\s+(\\S+@\\S+)(\\s+(subject|about)\\s+(.+))?$") { _, m ->
            Tools.launch(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + m.groupValues[2])).putExtra(Intent.EXTRA_SUBJECT, m.groupValues[5])); "Opening email"
        }
        // ---- fun and maths ----
        add("Fun", "Flip a coin", "\"Coin flip karo\"", "flip a coin|coin flip|सिक्का उछाल|toss") { _, _ -> if (rnd.nextBoolean()) "Heads" else "Tails" }
        add("Fun", "Roll a dice", "\"Dice roll karo\"", "roll (a )?dice|dice roll|पासा") { _, _ -> "It's a " + (rnd.nextInt(6) + 1) }
        add("Fun", "Random number", "\"Random number 1 se 100\"", "random number( between| from)?\\s*(\\d+)\\s*(to|and|se|-)\\s*(\\d+)") { _, m ->
            val a = m.groupValues[2].toInt(); val b = m.groupValues[4].toInt(); val lo = minOf(a, b); val hi = maxOf(a, b); "" + (lo + rnd.nextInt(hi - lo + 1))
        }
        add("Fun", "Maths", "\"25 times 4\" · \"120 divided by 8\"", "^[\\d\\s.+\\-*/x×÷()]+$|^(what is |calculate |kitna hota hai )?[\\d.]+\\s*(plus|minus|times|into|multiplied by|divided by|by|x)\\s*[\\d.]+") { l, _ ->
            val v = math(l.replace(Regex("^(what is|calculate|kitna hota hai)\\s+"), "")); if (v == null) null else "It is $v"
        }
        return L
    }

    fun match(l: String): String? {
        for (s in list) {
            if (l.length > 45 && s.group in setOf("Switches", "Phone", "Display", "Sound", "Open", "Info")) continue
            val m = s.re.find(l) ?: continue
            val out = try { s.run(l, m) } catch (e: Exception) { "That did not work: " + e.message }
            if (out != null) return out
        }
        return null
    }
}
