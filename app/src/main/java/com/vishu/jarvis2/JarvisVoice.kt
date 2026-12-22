package com.vishu.jarvis2

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * JARVIS voice: speaking (TTS), wake word, and voice settings.
 *
 * UI hooks (all optional): onState("listening" / "sleeping" / "thinking" / "speaking" / "stopped"),
 * onHeard(text the user said), onSaid(text JARVIS said).
 */
object JarvisVoice {
    @Volatile var liveMuted = false
    private const val PREF = "jarvis_voice"

    @Volatile var onState: ((String) -> Unit)? = null
    @Volatile var onHeard: ((String) -> Unit)? = null
    @Volatile var onSaid: ((String) -> Unit)? = null

    // ---- settings (saved on the phone)
    @Volatile var rate = 1.0f
    @Volatile var pitch = 1.0f
    @Volatile var volume = 1.0f
    @Volatile var langMode = "auto"          // auto / hi / en  (language JARVIS speaks)
    @Volatile var voiceIndex = 0
    @Volatile var replyOn = true             // false = only text, no speaking
    @Volatile var wakeWord = "jarvis"
    @Volatile var beepMute = true
    @Volatile var bargeIn = false            // true = user can interrupt JARVIS while it speaks
    @Volatile var recogLang = "hi-IN"        // language JARVIS listens in
    @Volatile var shortReplies = true
    @Volatile var idleSleepMin = 0           // 0 = never go to sleep by itself
    @Volatile var preferOfflineRecognition = true // use on-device speech recognition when Android provides it
    @Volatile var mediaPlaybackGuard = true // pause command recognition while media audio is playing

    // ---- state
    @Volatile var awake = false
    @Volatile var handling = false
        private set
    @Volatile var speaking = false
        private set
    @Volatile var level = 0f                  // microphone loudness 0..1 (drives the avatar)
    @Volatile var lastHeard = ""
    @Volatile var last = ""
    @Volatile var lastTtsEndAt = 0L
        private set
    @Volatile var oneShotRate: Float? = null
    private var lastActive = 0L

    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private val waiting = ArrayList<() -> Unit>()

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = sp(ctx)
        rate = p.getFloat("rate", 1.0f)
        pitch = p.getFloat("pitch", 1.0f)
        volume = p.getFloat("volume", 1.0f)
        langMode = p.getString("lang", "auto") ?: "auto"
        voiceIndex = p.getInt("voice", 0)
        replyOn = p.getBoolean("reply", true)
        wakeWord = p.getString("wake", "jarvis") ?: "jarvis"
        beepMute = p.getBoolean("beep", true)
        bargeIn = p.getBoolean("barge", false)
        recogLang = p.getString("rlang", "hi-IN") ?: "hi-IN"
        shortReplies = p.getBoolean("short", true)
        idleSleepMin = p.getInt("idle", 0)
        preferOfflineRecognition = p.getBoolean("offline_recognition", true)
        mediaPlaybackGuard = p.getBoolean("media_guard", true)
    }

    fun save(ctx: Context) {
        sp(ctx).edit()
            .putFloat("rate", rate).putFloat("pitch", pitch).putFloat("volume", volume)
            .putString("lang", langMode).putInt("voice", voiceIndex).putBoolean("reply", replyOn)
            .putString("wake", wakeWord).putBoolean("beep", beepMute).putBoolean("barge", bargeIn)
            .putString("rlang", recogLang).putBoolean("short", shortReplies).putInt("idle", idleSleepMin)
            .putBoolean("offline_recognition", preferOfflineRecognition)
            .putBoolean("media_guard", mediaPlaybackGuard)
            .apply()
    }

    fun reset(ctx: Context) {
        rate = 1.0f; pitch = 1.0f; volume = 1.0f; langMode = "auto"; voiceIndex = 0
        replyOn = true; wakeWord = "jarvis"; beepMute = true; bargeIn = false
        recogLang = "hi-IN"; shortReplies = true; idleSleepMin = 0; preferOfflineRecognition = true; mediaPlaybackGuard = true
        save(ctx)
    }

    /** Extra line for the AI prompt, so spoken answers have the right length. */
    fun styleHint(): String =
        if (shortReplies) " Keep every reply under 2 short sentences."
        else " You may give longer, detailed answers when the question needs it."

    // ---------------------------------------------------------------- speaking

    @Synchronized
    fun init(ctx: Context, onReady: (() -> Unit)? = null) {
        load(ctx)
        if (ready) {
            onReady?.invoke()
            return
        }
        if (onReady != null) waiting.add(onReady)
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { status ->
            synchronized(this) {
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            speaking = true
                            onState?.invoke("speaking")
                        }

                        override fun onDone(utteranceId: String?) {
                            speaking = false
                            lastTtsEndAt = SystemClock.elapsedRealtime()
                            onState?.invoke(if (awake) "listening" else "sleeping")
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            speaking = false
                            lastTtsEndAt = SystemClock.elapsedRealtime()
                        }
                    })
                    val w = waiting.toList()
                    waiting.clear()
                    w.forEach { it() }
                } else {
                    tts = null
                }
            }
        }
    }

    private fun currentLocale(text: String): Locale = when (langMode) {
        "hi" -> Locale("hi", "IN")
        "en" -> Locale("en", "IN")
        else -> if (text.any { it in '\u0900'..'\u097F' }) Locale("hi", "IN") else Locale("en", "IN")
    }

    private fun voicesFor(t: TextToSpeech, loc: Locale): List<Voice> = try {
        (t.voices ?: emptySet<Voice>())
            .filter { it.locale.language == loc.language }
            .sortedWith(compareBy<Voice>({ it.isNetworkConnectionRequired }, { it.name }))
    } catch (e: Exception) {
        emptyList()
    }

    private fun applyVoice(ctx: Context, t: TextToSpeech, text: String) {
        val loc = currentLocale(text)
        val r = t.setLanguage(loc)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.getDefault())
        val vs = voicesFor(t, loc)
        val profileVoice = AssistantProfiles.voice(ctx)
        val selected = vs.firstOrNull { it.name == profileVoice }
        if (selected != null) t.setVoice(selected)
        else if (vs.isNotEmpty()) t.setVoice(vs[Math.floorMod(voiceIndex, vs.size)])
    }

    fun speak(ctx: Context, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        last = clean
        onSaid?.invoke(clean)
        if (!replyOn) return
        val profileId = AssistantProfiles.activeId(ctx)
        val r = oneShotRate ?: AssistantProfiles.rate(ctx, profileId)
        oneShotRate = null
        speaking = true
        onState?.invoke("speaking")
        ElevenLabsSpeaker.speak(
            ctx.applicationContext, clean, (r * 0.85f).coerceIn(0.65f, 0.9f), volume,
            onStarted = {},
            onUnavailable = { speakLocal(ctx, clean, profileId, r) },
            onCompleted = {
                speaking = false
                lastTtsEndAt = SystemClock.elapsedRealtime()
                onState?.invoke(if (awake) "listening" else "sleeping")
            }
        )
    }

    private fun speakLocal(ctx: Context, clean: String, profileId: String, speechRate: Float) {
        val t = tts
        if (!ready || t == null) {
            init(ctx) { speakLocal(ctx, clean, profileId, speechRate) }
            return
        }
        applyVoice(ctx, t, clean)
        t.setSpeechRate(speechRate)
        t.setPitch(AssistantProfiles.pitch(ctx, profileId))
        val params = Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume)
        t.speak(clean.take(3900), TextToSpeech.QUEUE_FLUSH, params, "jarvis-" + System.nanoTime())
    }

    fun stop() {
        ElevenLabsSpeaker.stop()
        tts?.stop()
        speaking = false
    }

    fun shutdown() {
        ElevenLabsSpeaker.stop()
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        speaking = false
    }

    fun voiceCount(): Int {
        val t = tts ?: return 0
        return voicesFor(t, currentLocale(last.ifBlank { "नमस्ते" })).size
    }

    fun voiceName(): String = try { tts?.voice?.name ?: "डिफ़ॉल्ट" } catch (e: Exception) { "डिफ़ॉल्ट" }

    fun nextVoice(ctx: Context, step: Int): String {
        val n = voiceCount()
        if (n <= 1) return "इस भाषा की कोई दूसरी आवाज़ नहीं मिली। फोन की सेटिंग में Text-to-speech से और आवाज़ें डाउनलोड कर सकते हो"
        val vs = voicesFor(tts ?: return "आवाज़ का इंजन अभी तैयार नहीं है", currentLocale(last.ifBlank { "नमस्ते" }))
        voiceIndex = Math.floorMod(voiceIndex + step, n)
        vs.getOrNull(voiceIndex)?.let { AssistantProfiles.setVoice(ctx, AssistantProfiles.activeId(ctx), it.name) }
        save(ctx)
        return "आवाज़ बदल दी, ये आवाज़ नंबर ${Math.floorMod(voiceIndex, n) + 1} है"
    }

    /** Looks for a voice named "female" / "male". Phone engines do not always tell, so it falls back to the next voice. */
    fun pickVoice(ctx: Context, female: Boolean): String {
        val t = tts ?: return "आवाज़ का इंजन अभी तैयार नहीं है"
        val vs = voicesFor(t, currentLocale(last.ifBlank { "नमस्ते" }))
        if (vs.isEmpty()) return "इस भाषा की कोई दूसरी आवाज़ नहीं मिली"
        val idx = vs.indexOfFirst { v ->
            val x = v.name.lowercase()
            if (female) x.contains("female") else (x.contains("male") && !x.contains("female"))
        }
        if (idx >= 0) {
            voiceIndex = idx
            AssistantProfiles.setVoice(ctx, AssistantProfiles.activeId(ctx), vs[idx].name)
            save(ctx)
            return "ठीक है, ये रही नई आवाज़"
        }
        voiceIndex = Math.floorMod(voiceIndex + 1, vs.size)
        AssistantProfiles.setVoice(ctx, AssistantProfiles.activeId(ctx), vs[voiceIndex].name)
        save(ctx)
        return "फोन का इंजन आवाज़ का लिंग नहीं बताता, इसलिए अगली आवाज़ लगा दी है। पसंद न आए तो 'आवाज़ बदलो' बोलो"
    }

    // ---------------------------------------------------------------- hearing and wake word

    private val jarvisVariants = listOf(
        "jarvis", "जार्विस", "जारविस", "जर्विस", "जारवीस", "जार्विज", "जारविज", "jarvish", "जरविस"
    )
    private val onWords = setOf(
        "", "on", "ऑन", "चालू", "उठो", "जागो", "हेलो", "hello", "hi", "सुनो", "suno", "uth", "jaago", "jago"
    )
    private fun wakeVariant(t: String): String? {
        val configured = PhoneCommands.norm(wakeWord)
        val candidates = (if (configured == "jarvis") jarvisVariants else listOf(configured))
            .filter { it.isNotBlank() }
            .sortedByDescending { it.length }
        return candidates.firstOrNull { candidate ->
            val pattern = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(candidate) + "(?![\\p{L}\\p{N}])")
            pattern.containsMatchIn(t)
        }
    }

    private fun removeWakeVariant(text: String, variant: String): String {
        val pattern = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(variant) + "(?![\\p{L}\\p{N}])")
        return text.replaceFirst(pattern, " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun isSleepCommand(text: String): Boolean {
        val p = PhoneCommands.norm(text)
        // Match an intentional sleep phrase, not ordinary commands such as "turn off Wi-Fi".
        return p in setOf(
            "off", "ऑफ", "band", "बंद", "so jao", "सो जाओ", "sleep",
            "चुप", "bye", "बाय", "good night", "शुभ रात्रि", "sleep now", "go to sleep"
        ) || p.startsWith("so jao ") || p.startsWith("सो जाओ ")
    }

    /** Feed every sentence the user says (from the listener or from your own mic code) into this. */
    fun hear(ctx: Context, text: String) {
        val app = ctx.applicationContext
        val t = PhoneCommands.norm(text)
        if (t.isEmpty()) return
        lastHeard = text

        val now = System.currentTimeMillis()
        if (awake && idleSleepMin > 0 && now - lastActive > idleSleepMin * 60000L) awake = false

        val variant = wakeVariant(t)
        val rest = if (variant != null) removeWakeVariant(t, variant) else t

        if (!awake) {
            if (variant == null) return
            if (rest in onWords) {
                awake = true
                lastActive = now
                onState?.invoke("listening")
                speak(app, "हाँ, बोलिए")
                return
            }
            if (isSleepCommand(rest)) return
            awake = true
        } else if (variant != null && isSleepCommand(rest)) {
            awake = false
            onState?.invoke("sleeping")
            speak(app, "ठीक है, मैं सो रहा हूँ। जगाने के लिए बोलो $wakeWord on")
            return
        }

        lastActive = now
        if (rest.isBlank()) {
            speak(app, "हाँ, बोलिए")
            return
        }
        if (handling) return
        handling = true
        onHeard?.invoke(rest)
        onState?.invoke("thinking")
        Jarvis.handle(app, rest) { reply ->
            handling = false
            speak(app, reply)
            if (reply.isBlank()) UiBus.changeBusy("")
            if (!speaking) onState?.invoke(if (awake) "listening" else "sleeping")
        }
    }
}

/** Spoken voice settings. Runs first in the command chain, so these never go to the AI. */
object VoiceCommands {

    private fun has(t: String, vararg k: String) = k.any { t.contains(it) }

    fun run(ctx: Context, raw: String): String? {
        val v = JarvisVoice
        val t = raw.replace("ज़", "ज").replace("\u093C", "")

        // ----- repeat, spell, test
        if (has(t, "dheere se dobara", "धीरे से दोबारा", "slowly repeat")) {
            v.oneShotRate = 0.7f
            return v.last.ifBlank { "अभी कुछ बोला ही नहीं" }
        }
        if (has(t, "dobara bolo", "दोबारा बोलो", "phir se bolo", "फिर से बोलो", "repeat that", "repeat karo", "फिर से सुनाओ"))
            return v.last.ifBlank { "अभी कुछ बोला ही नहीं" }
        val spell = Regex("(?:spell karo|स्पेल करो|spell)\\s+(.+)").find(t)
        if (spell != null) return spell.groupValues[1].replace(" ", "").toCharArray().joinToString(", ")
        if (has(t, "awaaz test", "आवाज टेस्ट", "mic test", "माइक टेस्ट", "voice test"))
            return "टेस्ट: एक, दो, तीन। मैं JARVIS बोल रहा हूँ, आप मुझे सुन पा रहे हैं?"
        if (has(t, "ek se das gino", "एक से दस गिनो", "ek se das tak gino"))
            return "एक, दो, तीन, चार, पाँच, छह, सात, आठ, नौ, दस"
        if (has(t, "a se z bolo", "ए से जेड बोलो", "alphabet bolo"))
            return "A, B, C, D, E, F, G, H, I, J, K, L, M, N, O, P, Q, R, S, T, U, V, W, X, Y, Z"

        // ----- stop talking, reply on/off, short/long
        if (has(t, "chup raho", "चुप रहो", "chup ho jao", "चुप हो जाओ", "chup ho ja", "चुप हो जा", "khamosh ho ja", "खामोश हो जा", "stop talking", "bolna roko", "बोलना रोको")) {
            // Explicit user command: enter standby but keep the always-on listener running.
            v.awake = false
            v.stop()
            v.onState?.invoke("sleeping")
            return ""
        }
        if (has(t, "bolna band", "बोलना बंद", "voice reply off", "maun raho", "मौन रहो")) {
            v.replyOn = false
            v.save(ctx)
            return "ठीक है, अब सिर्फ़ लिखकर जवाब दूँगा"
        }
        if (has(t, "bolna shuru", "बोलना शुरू", "voice reply on", "bolna chalu", "बोलना चालू")) {
            v.replyOn = true
            v.save(ctx)
            return "ठीक है, अब बोलकर जवाब दूँगा"
        }
        if (has(t, "short jawab", "छोटे जवाब", "short reply", "chhote jawab")) {
            v.shortReplies = true
            v.save(ctx)
            return "ठीक है, अब छोटे जवाब दूँगा"
        }
        if (has(t, "lambe jawab", "लंबे जवाब", "detailed replies", "lamba jawab")) {
            v.shortReplies = false
            v.save(ctx)
            return "ठीक है, ज़रूरत हो तो लंबे जवाब दूँगा"
        }

        // ----- speed
        if (has(t, "bahut tez bolo", "बहुत तेज बोलो", "very fast")) { v.rate = 1.8f; v.save(ctx); return "अब बहुत तेज़ बोलूँगा" }
        if (has(t, "bahut dheere bolo", "बहुत धीरे बोलो", "very slow")) { v.rate = 0.5f; v.save(ctx); return "अब बहुत धीरे बोलूँगा" }
        if (has(t, "normal speed", "सामान्य गति", "normal bolo", "नॉर्मल स्पीड")) { v.rate = 1.0f; v.save(ctx); return "अब सामान्य गति से बोलूँगा" }
        if (has(t, "tez bolo", "तेज बोलो", "speak faster", "fast bolo", "speed badhao")) {
            v.rate = (v.rate + 0.25f).coerceIn(0.4f, 2.0f); v.save(ctx); return "अब तेज़ बोलूँगा"
        }
        if (has(t, "dheere bolo", "धीरे बोलो", "speak slower", "slow bolo", "speed kam")) {
            v.rate = (v.rate - 0.25f).coerceIn(0.4f, 2.0f); v.save(ctx); return "अब धीरे बोलूँगा"
        }

        // ----- pitch
        if (has(t, "normal pitch", "नॉर्मल पिच")) { v.pitch = 1.0f; v.save(ctx); return "पिच सामान्य कर दी" }
        if (has(t, "pitch badhao", "पिच बढ़ाओ", "patli awaaz", "पतली आवाज")) {
            v.pitch = (v.pitch + 0.2f).coerceIn(0.5f, 2.0f); v.save(ctx); return "आवाज़ पतली कर दी"
        }
        if (has(t, "pitch kam", "पिच कम", "bhaari awaaz", "भारी आवाज")) {
            v.pitch = (v.pitch - 0.2f).coerceIn(0.5f, 2.0f); v.save(ctx); return "आवाज़ भारी कर दी"
        }

        // ----- which voice
        if (has(t, "ladki ki awaaz", "लड़की की आवाज", "female voice")) return v.pickVoice(ctx, true)
        if (has(t, "ladke ki awaaz", "लड़के की आवाज", "male voice")) return v.pickVoice(ctx, false)
        if (has(t, "purani awaaz", "पिछली आवाज", "previous voice")) return v.nextVoice(ctx, -1)
        if (has(t, "awaaz badlo", "आवाज बदलो", "voice change", "dusri awaaz", "दूसरी आवाज", "next voice")) return v.nextVoice(ctx, 1)
        if (has(t, "awaaz ka naam", "आवाज का नाम", "kaun si awaaz", "कौन सी आवाज")) return "अभी ${v.voiceName()} आवाज़ चल रही है"
        if (has(t, "kitni awaazein", "कितनी आवाजें", "kitni awaaze", "how many voices")) return "इस भाषा में ${v.voiceCount()} आवाज़ें हैं"

        // ----- speaking volume
        if (has(t, "zor se bolo", "जोर से बोलो", "loud bolo")) { v.volume = 1.0f; v.save(ctx); return "अब ज़ोर से बोलूँगा" }
        if (has(t, "whisper", "फुसफुसाओ", "kam awaaz mein bolo", "कम आवाज में बोलो")) { v.volume = 0.4f; v.save(ctx); return "अब धीमी आवाज़ में बोलूँगा" }
        if (has(t, "normal volume bolo", "नॉर्मल आवाज में बोलो")) { v.volume = 0.8f; v.save(ctx); return "आवाज़ सामान्य कर दी" }

        // ----- language JARVIS speaks
        if (has(t, "hindi mein bolo", "हिंदी में बोलो", "speak hindi")) { v.langMode = "hi"; v.save(ctx); return "अब हिंदी आवाज़ में बोलूँगा" }
        if (has(t, "english mein bolo", "इंग्लिश में बोलो", "speak english", "अंग्रेजी में बोलो")) { v.langMode = "en"; v.save(ctx); return "Okay, I will speak in English now" }
        if (has(t, "auto language", "ऑटो भाषा", "auto bhasha")) { v.langMode = "auto"; v.save(ctx); return "अब भाषा अपने आप चुनूँगा" }

        // ----- language JARVIS listens in
        if (has(t, "sunna hindi mein", "सुनना हिंदी में", "listen in hindi")) {
            v.recogLang = "hi-IN"; v.save(ctx); JarvisListener.restart(); return "अब हिंदी में सुनूँगा"
        }
        if (has(t, "sunna english mein", "सुनना इंग्लिश में", "listen in english")) {
            v.recogLang = "en-IN"; v.save(ctx); JarvisListener.restart(); return "अब अंग्रेज़ी में सुनूँगा"
        }
        if (has(t, "kaunsi bhasha mein sun", "कौन सी भाषा में सुन"))
            return if (v.recogLang.startsWith("hi")) "मैं हिंदी में सुन रहा हूँ" else "मैं अंग्रेज़ी में सुन रहा हूँ"

        // ----- wake word
        if (has(t, "wake word kya", "वेक वर्ड क्या")) return "मेरा जगाने वाला शब्द '${v.wakeWord}' है"
        val ww = Regex("(?:wake word badlo|वेक वर्ड बदलो)\\s+(.+)").find(t)
        if (ww != null) {
            val w = ww.groupValues[1].trim().lowercase()
            if (w.length < 3) return "जगाने वाला शब्द कम से कम 3 अक्षर का रखो"
            v.wakeWord = w
            v.save(ctx)
            return "अब मुझे '$w' बोलकर जगाना"
        }

        // ----- listening controls
        if (has(t, "sunna band karo", "सुनना बंद करो", "stop listening")) {
            JarvisListener.stop()
            return "ठीक है, सुनना बंद कर दिया। दोबारा चालू करने के लिए ऐप खोलो"
        }
        if (has(t, "beep band", "बीप बंद", "awaaz wali beep band")) {
            v.beepMute = true; v.save(ctx); JarvisListener.applyBeep(); return "सुनने वाली बीप बंद कर दी"
        }
        if (has(t, "beep chalu", "बीप चालू")) {
            v.beepMute = false; v.save(ctx); JarvisListener.applyBeep(); return "बीप चालू कर दी"
        }
        if (has(t, "barge in on", "बीच में टोकना चालू", "interrupt on")) {
            v.bargeIn = true; v.save(ctx); return "अब आप मेरे बोलते समय टोक सकते हो। हेडफोन लगाओ, वरना मैं अपनी ही आवाज़ सुन सकता हूँ"
        }
        if (has(t, "barge in off", "बीच में टोकना बंद", "interrupt off")) {
            v.bargeIn = false; v.save(ctx); return "अब बोलते समय मैं नहीं सुनूँगा"
        }
        if (has(t, "tum sun rahe ho", "तुम सुन रहे हो", "kya sun rahe ho", "क्या सुन रहे हो"))
            return if (v.lastHeard.isBlank()) "हाँ, सुन रहा हूँ" else "हाँ, सुन रहा हूँ। आखिरी बात: ${v.lastHeard}"

        // ----- auto sleep
        if (has(t, "auto sleep band", "ऑटो स्लीप बंद", "hamesha jagte raho", "हमेशा जागते रहो")) {
            v.idleSleepMin = 0; v.save(ctx); return "अब मैं हमेशा जागता रहूँगा"
        }
        if (has(t, "auto sleep", "ऑटो स्लीप", "so jana", "सो जाना")) {
            val n = Regex("\\d+").find(t)?.value?.toIntOrNull() ?: return "कितने मिनट बाद सोऊँ?"
            v.idleSleepMin = n; v.save(ctx); return "ठीक है, $n मिनट कुछ न बोलो तो सो जाऊँगा"
        }

        // ----- info and reset
        if (has(t, "mera naam bolo", "मेरा नाम बोलो")) {
            val n = JarvisMemory.facts(ctx)["user_name"]
            return if (n != null) "आपका नाम $n है" else "मुझे आपका नाम नहीं पता, बोलो: मेरा नाम ... है"
        }
        if (has(t, "voice settings batao", "आवाज की सेटिंग बताओ", "awaaz ki settings")) {
            val lang = when (v.langMode) { "hi" -> "हिंदी"; "en" -> "अंग्रेज़ी"; else -> "अपने आप" }
            return "गति ${"%.2f".format(v.rate)}, पिच ${"%.2f".format(v.pitch)}, भाषा $lang, जगाने वाला शब्द ${v.wakeWord}"
        }
        if (has(t, "reset voice", "आवाज रीसेट", "voice reset")) {
            v.reset(ctx)
            return "आवाज़ की सारी सेटिंग पहले जैसी कर दी"
        }
        return null
    }
}

/** Always-on speech recognition. It restarts itself after every sentence. */
object JarvisListener {
    private val main = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var app: Context? = null
    private var onText: ((String) -> Unit)? = null
    private var beepMuted = false
    private var usingOnDevice = false
    private var forceSystemRecognizer = false
    @Volatile var running = false

    fun start(ctx: Context, onText: (String) -> Unit) {
        app = ctx.applicationContext
        this.onText = onText
        running = true
        forceSystemRecognizer = false
        applyBeep()
        main.post {
            create()
            loop(0)
        }
    }

    fun stop() {
        running = false
        main.post { destroy() }
        setBeepMuted(false)
        JarvisVoice.onState?.invoke("stopped")
    }

    fun restart() {
        if (!running) return
        forceSystemRecognizer = false
        main.post {
            destroy()
            create()
            loop(0)
        }
    }

    fun applyBeep() {
        setBeepMuted(running && JarvisVoice.beepMute)
    }

    /** Mutes the "ding" that plays every time listening starts. Side effect: notification sounds are muted while JARVIS listens. */
    private fun setBeepMuted(on: Boolean) {
        val c = app ?: return
        if (on == beepMuted) return
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        for (s in intArrayOf(AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION)) {
            try {
                am.adjustStreamVolume(s, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
            } catch (e: Exception) {
                // Do Not Disturb rules can block this; the beep then stays
            }
        }
        beepMuted = on
    }

    private fun create() {
        val c = app ?: return
        if (!SpeechRecognizer.isRecognitionAvailable(c)) {
            running = false
            JarvisVoice.onState?.invoke("stopped")
            return
        }
        destroy()
        val canUseOnDevice = JarvisVoice.preferOfflineRecognition && !forceSystemRecognizer &&
            Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)
        val r = try {
            if (canUseOnDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(c)
            else SpeechRecognizer.createSpeechRecognizer(c)
        } catch (_: Exception) {
            forceSystemRecognizer = true
            SpeechRecognizer.createSpeechRecognizer(c)
        }
        usingOnDevice = canUseOnDevice && !forceSystemRecognizer
        r.setRecognitionListener(listener)
        rec = r
    }

    private fun destroy() {
        try { rec?.cancel() } catch (e: Exception) { }
        try { rec?.destroy() } catch (e: Exception) { }
        rec = null
    }

    private fun loop(delay: Long) {
        main.postDelayed({
            if (!running) return@postDelayed
            if (JarvisVoice.handling || (JarvisVoice.speaking && !JarvisVoice.bargeIn)) {
                loop(400)
                return@postDelayed
            }
            if (JarvisVoice.mediaPlaybackGuard && !JarvisVoice.speaking && app?.let { MediaPlaybackGuard.isActive(it) } == true) {
                loop(800)
                return@postDelayed
            }
            if (rec == null) create()
            try {
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, JarvisVoice.recogLang)
                i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, JarvisVoice.preferOfflineRecognition)
                i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 600L)
                app?.let { i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, it.packageName) }
                rec?.startListening(i)
                JarvisVoice.onState?.invoke(if (JarvisVoice.awake) "listening" else "sleeping")
            } catch (e: Exception) {
                destroy()
                loop(1000)
            }
        }, delay)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {
            val v = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            JarvisVoice.level += (v - JarvisVoice.level) * 0.35f
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            // Do not interrupt TTS from a partial hypothesis: it often contains JARVIS's own
            // speaker output. The final result is checked against the active TTS text below.
        }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> loop(150)
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                    destroy()
                    loop(700)
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    running = false
                    JarvisVoice.onState?.invoke("stopped")
                }
                12, 13 -> {   // selected language is not available in this recognition engine
                    if (usingOnDevice && !forceSystemRecognizer) {
                        // Keep the user's selected language and retry with Android's system recognizer.
                        forceSystemRecognizer = true
                        destroy()
                        loop(500)
                    } else {
                        running = false
                        destroy()
                        JarvisVoice.onState?.invoke("stopped")
                    }
                }
                else -> loop(1500)
            }
        }

        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) {
                if (JarvisVoice.mediaPlaybackGuard && app?.let { MediaPlaybackGuard.isActive(it) } == true) {
                    loop(800)
                    return
                }
                val heard = PhoneCommands.norm(text)
                val spoken = PhoneCommands.norm(JarvisVoice.last)
                val recentTts = JarvisVoice.speaking || (JarvisVoice.lastTtsEndAt > 0L && SystemClock.elapsedRealtime() - JarvisVoice.lastTtsEndAt < 1800L)
                val likelyOwnTts = recentTts && spoken.isNotBlank() &&
                    (spoken.contains(heard) || heard.contains(spoken) ||
                        heard.split(" ").filter { it.length > 2 }.toSet().intersect(
                            spoken.split(" ").filter { it.length > 2 }.toSet()
                        ).size >= 3)
                if (!likelyOwnTts) {
                    if (JarvisVoice.speaking && JarvisVoice.bargeIn) JarvisVoice.stop()
                    onText?.invoke(text)
                }
            }
            loop(250)
        }
    }
}
