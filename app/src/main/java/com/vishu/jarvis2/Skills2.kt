package com.vishu.jarvis2

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.AlarmClock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.TimeZone

/** 50 more instant commands: screen control, small talk, JARVIS settings by voice, and everyday tools. */
object Skills2 {
    private val rnd = Random()
    private fun <T> pick(l: List<T>): T = l[rnd.nextInt(l.size)]
    private fun ctx(): Context = Brain.app
    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private fun nr() = "Turn on Phone control in Settings first."
    private fun f(v: Double): String = if (v == Math.floor(v) && Math.abs(v) < 1e12) v.toLong().toString() else String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    private val jokes = listOf("Why did the phone go to school? To get smarter.", "I told my phone a joke. It didn't laugh, it just hung up.", "Why was the computer cold? It left its Windows open.",
        "Mere phone ki battery aur meri neend, dono hamesha kam rehti hain.", "Teacher: homework kahan hai? Student: cloud mein hai, network nahi aa raha.", "Why do programmers prefer dark mode? Because light attracts bugs.",
        "Dost: tum itne shant kyun ho? Main: Wi-Fi ka password yaad kar raha hoon.", "I would tell you a UDP joke, but you might not get it.")
    private val quotes = listOf("Small steps every day make big changes.", "Jo ho gaya usse seekho, jo hona hai uspe kaam karo.", "Dream big, start small, keep going.",
        "Mehnat ka phal der se milta hai, par milta zaroor hai.", "You are stronger than you think.", "Aaj ka kaam kal par mat chhodo.", "Discipline beats motivation.", "Girke uthna hi asli jeet hai.")
    private val facts = listOf("Honey never spoils. Archaeologists found edible honey in ancient tombs.", "A day on Venus is longer than its year.", "Octopuses have three hearts.",
        "Bananas are berries but strawberries are not.", "India has the world's largest postal network.", "Lightning is hotter than the surface of the sun.", "Sharks are older than trees.", "Your brain uses about twenty percent of your body's energy.")
    private val riddles = listOf("What has hands but cannot clap? A clock.", "Paheli: jitna dhoo, utna chhota. Kya hai? Mombatti.", "What gets wetter the more it dries? A towel.",
        "What has keys but opens no locks? A keyboard.", "Paheli: ek cheez jo bina pair ke chalti hai. Kya hai? Ghadi ka samay.", "What can you catch but not throw? A cold.")
    private val hellos = listOf("Hey! I am here. What do you need?", "Namaste! Bolo, kya karna hai?", "Hello! Ready when you are.", "Hi yaar! Kya haal hai?")
    private val fine = listOf("I am great, thanks for asking! You tell me, how is your day?", "Ekdum mast! Aap batao, kya chal raha hai?", "Doing well and ready to help.")
    private val cheer = listOf("Arre tension mat lo, sab theek ho jayega. Main hoon na. Chaho to ek joke sunaun?", "I am sorry you feel like that. Take a deep breath. Want a joke or some music?", "Chal yaar, ek chhota break lo. Pani piyo, thoda tehlo, phir mil ke kaam karte hain.")
    private val zones = mapOf("tokyo" to "Asia/Tokyo", "japan" to "Asia/Tokyo", "london" to "Europe/London", "uk" to "Europe/London", "new york" to "America/New_York", "usa" to "America/New_York", "dubai" to "Asia/Dubai",
        "singapore" to "Asia/Singapore", "paris" to "Europe/Paris", "berlin" to "Europe/Berlin", "sydney" to "Australia/Sydney", "los angeles" to "America/Los_Angeles", "san francisco" to "America/Los_Angeles",
        "chicago" to "America/Chicago", "toronto" to "America/Toronto", "moscow" to "Europe/Moscow", "beijing" to "Asia/Shanghai", "china" to "Asia/Shanghai", "hong kong" to "Asia/Hong_Kong",
        "delhi" to "Asia/Kolkata", "mumbai" to "Asia/Kolkata", "india" to "Asia/Kolkata", "karachi" to "Asia/Karachi", "dhaka" to "Asia/Dhaka", "kathmandu" to "Asia/Kathmandu", "colombo" to "Asia/Colombo",
        "cairo" to "Africa/Cairo", "riyadh" to "Asia/Riyadh", "doha" to "Asia/Qatar", "istanbul" to "Europe/Istanbul", "seoul" to "Asia/Seoul", "bangkok" to "Asia/Bangkok", "jakarta" to "Asia/Jakarta",
        "johannesburg" to "Africa/Johannesburg", "nairobi" to "Africa/Nairobi", "sao paulo" to "America/Sao_Paulo")
    private val unit = mapOf("km" to "km", "kilometer" to "km", "kilometers" to "km", "kilometre" to "km", "kilometres" to "km", "mile" to "mi", "miles" to "mi", "mi" to "mi", "kg" to "kg", "kilogram" to "kg", "kilograms" to "kg",
        "pound" to "lb", "pounds" to "lb", "lb" to "lb", "lbs" to "lb", "celsius" to "c", "fahrenheit" to "f", "c" to "c", "f" to "f", "meter" to "m", "meters" to "m", "metre" to "m", "metres" to "m", "m" to "m",
        "feet" to "ft", "foot" to "ft", "ft" to "ft", "cm" to "cm", "centimeter" to "cm", "centimeters" to "cm", "inch" to "in", "inches" to "in", "liter" to "l", "liters" to "l", "litre" to "l", "litres" to "l", "l" to "l",
        "gallon" to "gal", "gallons" to "gal")
    private fun conv(v: Double, a: String, b: String): Double? = when (a + ">" + b) {
        "km>mi" -> v * 0.621371; "mi>km" -> v / 0.621371; "kg>lb" -> v * 2.20462; "lb>kg" -> v / 2.20462; "c>f" -> v * 9 / 5 + 32; "f>c" -> (v - 32) * 5 / 9
        "m>ft" -> v * 3.28084; "ft>m" -> v / 3.28084; "cm>in" -> v / 2.54; "in>cm" -> v * 2.54; "l>gal" -> v * 0.264172; "gal>l" -> v / 0.264172; else -> null
    }
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private fun streamVol(l: String, st: Int, pct: Int): String {
        val am = ctx().getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.setStreamVolume(st, am.getStreamMaxVolume(st) * pct.coerceIn(0, 100) / 100, AudioManager.FLAG_SHOW_UI); return "Done"
    }

    fun build(): List<Skill> {
        val L = ArrayList<Skill>()
        fun add(g: String, t: String, ex: String, re: String, run: (String, MatchResult) -> String?) { L.add(Skill(g, t, ex, r(re), run)) }
        fun s() = JarvisService.i

        // ---------- screen control ----------
        add("Screen", "Scroll down", "\"Scroll down\" · \"neeche scroll karo\"", "^(scroll|swipe) (down|neeche)|neeche scroll|नीचे स्क्रॉल|^scroll karo$") { _, _ -> if (s()?.swipe("up") == true) "" else nr() }
        add("Screen", "Scroll up", "\"Scroll up\" · \"upar scroll karo\"", "^(scroll|swipe) (up|upar)|upar scroll|ऊपर स्क्रॉल") { _, _ -> if (s()?.swipe("down") == true) "" else nr() }
        add("Screen", "Swipe left or right", "\"Swipe left\" · \"swipe right\"", "^swipe (left|right)|^(left|right) swipe") { l, _ -> if (s()?.swipe(if (l.contains("left")) "left" else "right") == true) "" else nr() }
        add("Screen", "Go to top", "\"Go to the top\"", "go to (the )?top|upar tak|सबसे ऊपर") { _, _ -> val x = s(); if (x == null) nr() else { Thread { repeat(4) { x.swipe("down"); Thread.sleep(450) } }.start(); "" } }
        add("Screen", "Go to bottom", "\"Go to the bottom\"", "go to (the )?bottom|neeche tak|सबसे नीचे") { _, _ -> val x = s(); if (x == null) nr() else { Thread { repeat(5) { x.swipe("up"); Thread.sleep(450) } }.start(); "" } }
        add("Screen", "Tap something", "\"Tap Send\" · \"click Search\"", "^(tap|click|press|dabao)( on)?\\s+(?!enter$|search it$|go$)(.+)$") { _, m -> val x = s(); if (x == null) nr() else if (x.tapAny(listOf(m.groupValues[3].trim()))) "" else "I could not find " + m.groupValues[3].trim() + " on the screen" }
        add("Screen", "Long press", "\"Long press Photos\"", "^long press( on)?\\s+(.+)$") { _, m -> val x = s(); if (x == null) nr() else if (x.longPress(listOf(m.groupValues[2].trim()))) "" else "I could not find that" }
        add("Screen", "Read the screen", "\"Read the screen\" · \"ye padho\"", "read (the |this )?(screen|page)|screen (padho|pado)|ye padho|स्क्रीन पढ़ो") { _, _ ->
            val t = s()?.screenText(); if (t == null) nr() else if (t.isBlank()) "I cannot read this app" else t.replace("\n", ". ").take(450)
        }
        add("Screen", "Type text", "\"Type hello how are you\"", "^type\\s+(.+)$") { _, m -> val x = s(); if (x == null) nr() else if (x.type(m.groupValues[1])) "" else "Tap a text box first" }
        add("Screen", "Press enter", "\"Press enter\" · \"search\"", "^(press )?(enter|go|search it|send it)$") { _, _ -> val x = s(); if (x == null) nr() else { x.pressEnter(x.focused()); "" } }
        add("Screen", "Paste", "\"Paste here\"", "^paste( here)?$") { _, _ -> val x = s(); if (x == null) nr() else if (x.editAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_PASTE)) "" else "Tap a text box first" }
        add("Screen", "Go back several times", "\"Back 3 times\"", "back (\\d) times?") { _, m -> val x = s(); if (x == null) nr() else { val n = m.groupValues[1].toInt(); Thread { repeat(n) { x.global("back"); Thread.sleep(500) } }.start(); "" } }

        // ---------- small talk ----------
        add("Chat", "Hello", "\"Hi\" · \"namaste\"", "^(hi|hello|hey|namaste|namaskar|नमस्ते|हेलो|हाय)( jarvis| yaar)?[!. ]*$") { _, _ -> pick(hellos) }
        add("Chat", "How are you", "\"Kaise ho?\"", "how are you|kaise ho|kya haal|कैसे हो|क्या हाल") { _, _ -> pick(fine) }
        add("Chat", "Who are you", "\"Tum kaun ho?\"", "who are you|tum kaun ho|aap kaun ho|तुम कौन हो|आप कौन हो|your name|tumhara naam") { _, _ -> "I am JARVIS, your phone's own assistant. I can open any app and work inside it, call, message, play songs and control the phone." }
        add("Chat", "What can you do", "\"Tum kya kar sakte ho?\"", "what can you do|kya kar sakte|tum kya kar|क्या कर सकते|help me$") { _, _ -> "I can discover installed apps, work through their available controls, communicate where supported, manage phone settings, use media controls, set alarms, do maths and answer questions. Just tell me the task." }
        add("Chat", "Thank you", "\"Thanks\" · \"shukriya\"", "^(thanks|thank you|shukriya|dhanyavad|धन्यवाद|शुक्रिया)") { _, _ -> pick(listOf("Anytime!", "Koi baat nahi yaar!", "Happy to help!")) }
        add("Chat", "Good morning", "\"Good morning\" · \"suprabhat\"", "^(good morning|suprabhat|सुप्रभात|gm)\\b") { _, _ -> "Good morning! It is " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()) + ". Have a wonderful day." }
        add("Chat", "Good night", "\"Good night\" · \"shubh ratri\"", "^(good night|shubh ratri|शुभ रात्रि|gn)\\b") { _, _ -> "Good night! Sweet dreams. I will be here in the morning." }
        add("Chat", "Joke", "\"Ek joke sunao\"", "joke|chutkula|चुटकुला|hasao|हंसाओ|हँसाओ") { _, _ -> pick(jokes) }
        add("Chat", "Quote", "\"Motivate me\"", "quote|motivat|suvichar|सुविचार|inspire") { _, _ -> pick(quotes) }
        add("Chat", "Fun fact", "\"Koi fun fact batao\"", "fun fact|interesting fact|koi fact|रोचक तथ्य") { _, _ -> pick(facts) }
        add("Chat", "Riddle", "\"Ek paheli puchho\"", "riddle|paheli|पहेली") { _, _ -> pick(riddles) }
        add("Chat", "Cheer me up", "\"Main bore ho raha hoon\"", "i am (sad|bored|tired|stressed)|i'm (sad|bored|tired|stressed)|udaas|bore ho|thak gaya|उदास|बोर|थक गया") { _, _ -> pick(cheer) }
        add("Chat", "Compliment", "\"Tum bahut acche ho\"", "you are (great|awesome|smart|good|the best)|tum bahut (acche|achhe)|तुम बहुत अच्छे") { _, _ -> pick(listOf("Aww, thank you! You are pretty awesome too.", "Shukriya yaar! Aap bhi kamaal ho.")) }
        add("Chat", "Repeat that", "\"Phir se bolo\"", "repeat that|say that again|phir se bolo|dobara bolo|फिर से बोलो") { _, _ -> if (Brain.lastA.isBlank()) "I have nothing to repeat yet" else Brain.lastA.take(400) }

        // ---------- JARVIS by voice ----------
        add("JARVIS", "Speak slower", "\"Dheere bolo\"", "speak slower|slow down|dheere bolo|धीरे बोलो") { _, _ -> Brain.p().edit().putFloat("rate", (Brain.p().getFloat("rate", 1.05f) - 0.15f).coerceAtLeast(0.6f)).apply(); "Okay, slower now" }
        add("JARVIS", "Speak faster", "\"Tez bolo\"", "speak faster|talk faster|tez bolo|तेज़ बोलो|तेज बोलो") { _, _ -> Brain.p().edit().putFloat("rate", (Brain.p().getFloat("rate", 1.05f) + 0.15f).coerceAtMost(2.0f)).apply(); "Okay, faster now" }
        add("JARVIS", "Change my voice", "\"Deep voice\" · \"bright voice\" · \"normal voice\"", "(deep|bright|normal) voice|bhari awaaz|patli awaaz") { l, _ ->
            val e = Brain.p().edit(); if (l.contains("deep") || l.contains("bhari")) e.putFloat("pitch", 0.8f) else if (l.contains("bright") || l.contains("patli")) e.putFloat("pitch", 1.25f) else { e.putFloat("pitch", 1.0f); e.putFloat("rate", 1.05f) }
            e.apply(); "How does this sound?"
        }
        add("JARVIS", "Friendly or professional", "\"Be professional\" · \"be friendly\"", "(friendly|professional) mode|be (friendly|professional)") { l, _ ->
            val fr = l.contains("friendly"); Brain.p().edit().putBoolean("friendly", fr).apply(); if (fr) "Friendly mode on, yaar!" else "Professional mode on."
        }
        add("JARVIS", "Remember", "\"Remember that I like tea\"", "^remember( that)?\\s+(.+)$") { _, m -> val a = Brain.arr("mem"); a.put(m.groupValues[2].trim()); Brain.p().edit().putString("mem", a.toString()).apply(); "Got it, I will remember that" }
        add("JARVIS", "My name is", "\"My name is Vishu\"", "^my name is\\s+(.+)$|^mera naam\\s+(.+?)\\s+hai$") { _, m ->
            val n = (if (m.groupValues[1].isNotBlank()) m.groupValues[1] else m.groupValues[2]).trim(); val a = Brain.arr("mem"); a.put("The user's name is $n"); Brain.p().edit().putString("mem", a.toString()).apply(); "Nice to meet you, $n"
        }
        add("JARVIS", "What do you remember", "\"Tumhe kya yaad hai?\"", "what do you (know|remember)|tumhe kya yaad|तुम्हें क्या याद") { _, _ -> val m = Brain.mem(); if (m.isBlank()) "Nothing yet. Tell me to remember something." else m.take(400) }
        add("JARVIS", "Forget everything", "\"Sab bhool jao\"", "forget everything|sab bhool jao|सब भूल जाओ") { _, _ -> Brain.p().edit().remove("mem").apply(); "Done, I forgot everything" }
        add("JARVIS", "Clear chat", "\"Clear chat\"", "clear (the )?(chat|history)|chat saaf") { _, _ -> Brain.p().edit().remove("act").apply(); "Chat cleared" }
        add("JARVIS", "Check for update", "\"Update check karo\"", "check (for )?(an )?update|update check|नया अपडेट") { _, _ ->
            Thread { try { Updater.remote(ctx()); Brain.say(if (Updater.check(ctx())) "A new version is ready. Open JARVIS and tap Update." else "You are on the latest version.") } catch (e: Exception) { Brain.say("I could not check right now.") } }.start(); "Checking"
        }
        add("JARVIS", "Be quiet", "\"Chup raho\"", "be quiet|shut up|chup raho|चुप रहो|stop talking") { _, _ -> "" }

        // ---------- everyday tools ----------
        add("Tools", "Time in a city", "\"Time in Tokyo\" · \"London ka time\"", "time in (.+)|(.+?) (me|mein) (kitne baje|time)|(.+?) ka time") { l, m ->
            val c = (m.groups[1]?.value ?: m.groups[2]?.value ?: m.groups[5]?.value ?: "").trim().lowercase()
            val z = zones[c] ?: return@add null
            val sdf = SimpleDateFormat("h:mm a, EEEE", Locale.getDefault()); sdf.timeZone = TimeZone.getTimeZone(z); "It is " + sdf.format(Date()) + " in " + c
        }
        add("Tools", "Percent", "\"20 percent of 450\"", "(\\d+(?:\\.\\d+)?)\\s*(?:%|percent|प्रतिशत)\\s*(?:of|ka|ki|ke)\\s*(\\d+(?:\\.\\d+)?)") { _, m -> f(m.groupValues[1].toDouble() * m.groupValues[2].toDouble() / 100) }
        add("Tools", "Square root", "\"Square root of 144\"", "(?:square root of|sqrt of|root of)\\s*(\\d+(?:\\.\\d+)?)|(\\d+(?:\\.\\d+)?)\\s*ka (?:square )?root") { _, m -> f(Math.sqrt((m.groupValues[1].ifBlank { m.groupValues[2] }).toDouble())) }
        add("Tools", "Square and cube", "\"Square of 12\" · \"cube of 5\"", "(square|cube) of (\\d+(?:\\.\\d+)?)") { _, m -> val v = m.groupValues[2].toDouble(); f(if (m.groupValues[1] == "square") v * v else v * v * v) }
        add("Tools", "Table", "\"Table of 7\" · \"7 ka table\"", "table of (\\d+)|(\\d+) ka (?:table|pahada)") { _, m -> val n = (m.groupValues[1].ifBlank { m.groupValues[2] }).toInt(); (1..10).joinToString(". ") { "$n times $it is ${n * it}" } }
        add("Tools", "Days until", "\"Days until 25 December\"", "days (?:until|left (?:for|until)|to)\\s+(\\d{1,2})\\s+([a-z]+)") { _, m ->
            val mi = months.indexOf(m.groupValues[2].take(3)); if (mi < 0) return@add null
            val now = Calendar.getInstance(); val t = Calendar.getInstance(); t.set(now.get(Calendar.YEAR), mi, m.groupValues[1].toInt(), 0, 0, 0)
            if (t.before(now)) t.add(Calendar.YEAR, 1); val d = (t.timeInMillis - now.timeInMillis) / 86400000L + 1; "$d days left"
        }
        add("Tools", "Leap year", "\"Is 2028 a leap year?\"", "(\\d{4}).*leap year|leap year.*(\\d{4})") { _, m -> val y = (m.groupValues[1].ifBlank { m.groupValues[2] }).toInt(); if ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0) "Yes, $y is a leap year" else "No, $y is not a leap year" }
        add("Tools", "Age", "\"Born in 1998, my age?\"", "born in (\\d{4})|(\\d{4}) (?:me|mein) paida") { _, m -> val y = (m.groupValues[1].ifBlank { m.groupValues[2] }).toInt(); "You are about " + (Calendar.getInstance().get(Calendar.YEAR) - y) + " years old" }
        add("Tools", "Tip", "\"10 percent tip on 800\"", "(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s*tip (?:on|for)\\s*(\\d+(?:\\.\\d+)?)") { _, m -> val t = m.groupValues[1].toDouble() * m.groupValues[2].toDouble() / 100; "Tip is " + f(t) + ", total " + f(m.groupValues[2].toDouble() + t) }
        add("Tools", "Split a bill", "\"Split 1200 between 4\"", "split (\\d+(?:\\.\\d+)?)\\s*(?:between|among|in|by)\\s*(\\d+)") { _, m -> "Each person pays " + f(m.groupValues[1].toDouble() / m.groupValues[2].toInt()) }
        add("Tools", "Password", "\"Make a strong password\"", "(generate|make|create) (a )?(strong )?password|password (banao|bana do)") { _, _ ->
            val ch = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789@#%!"; val p = (1..14).map { ch[rnd.nextInt(ch.length)] }.joinToString("")
            (ctx().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("password", p)); "I copied a strong password to your clipboard"
        }
        add("Tools", "Pick for me", "\"Pick between pizza or burger\"", "pick (?:one )?(?:between|from)\\s+(.+)$") { _, m ->
            val o = m.groupValues[1].split(Regex("\\s+or\\s+|\\s+aur\\s+|,")).map { it.trim() }.filter { it.isNotEmpty() }; if (o.size < 2) null else "I pick " + pick(o)
        }
        add("Tools", "Countdown", "\"Countdown 30 seconds\"", "countdown (?:of )?(\\d+)") { _, m -> Tools.setTimer(m.groupValues[1].toInt(), "Countdown"); "Countdown started" }
        add("Tools", "Remind me in", "\"Remind me in 10 minutes to call mom\"", "remind me in (\\d+)\\s*(minutes?|min|hours?|seconds?)(?: to (.+))?") { _, m ->
            val n = m.groupValues[1].toInt(); val u = m.groupValues[2]; val secs = if (u.startsWith("h")) n * 3600 else if (u.startsWith("s")) n else n * 60
            Tools.setTimer(secs, m.groupValues[3].ifBlank { "Reminder" }); "Okay, I will remind you in $n $u"
        }
        add("Tools", "Wake me at", "\"Wake me at 6:30 am\"", "wake me (?:up )?at\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?") { _, m ->
            var h = m.groupValues[1].toInt(); val mi = m.groupValues[2].ifBlank { "0" }.toInt()
            if (m.groupValues[3].lowercase() == "pm" && h < 12) h += 12; if (m.groupValues[3].lowercase() == "am" && h == 12) h = 0
            if (h > 23) null else { Tools.setAlarm(h, mi, "Wake up"); "Alarm set for $h:" + String.format("%02d", mi) }
        }
        add("Tools", "Stop alarm or timer", "\"Stop the alarm\" · \"cancel timer\"", "(stop|dismiss|cancel|band karo) (the )?(alarm|timer)") { l, _ ->
            Tools.launch(Intent(if (l.contains("timer")) AlarmClock.ACTION_DISMISS_TIMER else AlarmClock.ACTION_DISMISS_ALARM)); "Okay"
        }
        add("Tools", "Set a volume", "\"Ring volume 50\" · \"alarm volume 80\" · \"media volume 30\"", "(ring|ringer|alarm|media|notification) volume\\s*(\\d{1,3})") { _, m ->
            val st = when (m.groupValues[1]) { "alarm" -> AudioManager.STREAM_ALARM; "media" -> AudioManager.STREAM_MUSIC; "notification" -> AudioManager.STREAM_NOTIFICATION; else -> AudioManager.STREAM_RING }
            try { streamVol(m.value, st, m.groupValues[2].toInt()) } catch (e: Exception) { "Allow Do Not Disturb access first" }
        }

        add("Tools", "Convert units", "\"10 km to miles\" · \"50 kg in pounds\" · \"30 c to f\"", "(-?\\d+(?:\\.\\d+)?)\\s*([a-z]+)\\s*(?:to|in|into|ko|me|mein|se)\\s*([a-z]+)") { _, m ->
            val a = unit[m.groupValues[2]] ?: return@add null; val b = unit[m.groupValues[3]] ?: return@add null
            val v = conv(m.groupValues[1].toDouble(), a, b) ?: return@add null; f(m.groupValues[1].toDouble()) + " " + m.groupValues[2] + " is " + f(v) + " " + m.groupValues[3]
        }
        return L
    }
}
