package com.vishu.jarvis2

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Brain {
    lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private var realtimePendingUser = ""
    val listeners = ArrayList<(String) -> Unit>()
    val researchListeners = ArrayList<(String) -> Unit>()
    @Volatile var researchSnapshot = ""
    var state = "Standby"; var lastU = ""; var lastA = ""
    @Volatile var on = false
    @Volatile var speaking = false
    @Volatile var busy = false
    @Volatile var pending = ""
    private var awake = false; private var wasFar = false; private var errs = 0
    private var tts: TextToSpeech? = null; private var ttsReady = false
    private var sr: SpeechRecognizer? = null
    @Volatile private var forceAndroidStt = false
    private var sm: SensorManager? = null
    // The visible chat is session-scoped; full snapshots are synced to the authenticated Cloudflare archive.
    private val hist = ArrayList<Pair<String, String>>()
    private val histSequences = ArrayList<Int>()
    private var remoteMessageSequence = 0
    private var historyProfileId = ""
    private var remoteChatSessionId = java.util.UUID.randomUUID().toString()
    private fun historyKey(id: String) = "conversation_history_" + id
    private fun saveHistory() {
        if (historyProfileId.isBlank()) return
        val data = JSONArray()
        hist.takeLast(40).forEach { (role, text) -> data.put(JSONObject().put("role", role).put("text", text.take(8000))) }
        p().edit().putString(historyKey(historyProfileId), data.toString()).apply()
    }
    private fun loadHistory(id: String) {
        hist.clear()
        histSequences.clear()
        remoteMessageSequence = 0
        historyProfileId = id
        val saved = try { JSONArray(p().getString(historyKey(id), "[]")) } catch (_: Exception) { JSONArray() }
        for (i in 0 until saved.length()) {
            val item = saved.optJSONObject(i) ?: continue
            val role = item.optString("role")
            val text = item.optString("text")
            if (role in listOf("user", "model") && text.isNotBlank()) {
                hist.add(role to text)
                remoteMessageSequence++
                histSequences.add(remoteMessageSequence)
            }
        }
        while (hist.size > 40) {
            hist.removeAt(0)
            histSequences.removeAt(0)
        }
    }
    private fun ensureHistoryProfile(id: String) { if (historyProfileId != id) loadHistory(id) }
    private fun addHistory(role: String, text: String) {
        if (text.isBlank()) return
        hist.add(role to text.take(8000))
        remoteMessageSequence++
        histSequences.add(remoteMessageSequence)
        while (hist.size > 40) {
            hist.removeAt(0)
            histSequences.removeAt(0)
        }
        saveHistory()
        syncRemoteHistory()
    }
    private fun replaceLastModel(text: String) {
        if (hist.lastOrNull()?.first == "model") {
            hist[hist.lastIndex] = "model" to text.take(8000)
            saveHistory()
            syncRemoteHistory()
        } else addHistory("model", text)
    }

    private fun syncRemoteHistory() {
        if (!::app.isInitialized) return
        val token = GoogleOAuth.sessionToken(app)
        if (token.isBlank()) return
        val sessionId = remoteChatSessionId
        val messages = JSONArray()
        hist.forEachIndexed { index, pair ->
            val (role, text) = pair
            messages.put(JSONObject()
                .put("sequence", histSequences.getOrElse(index) { index + 1 })
                .put("role", role)
                .put("text", text.take(8000))
                .put("created_at", System.currentTimeMillis()))
        }
        val payload = JSONObject().put("session_id", sessionId).put("messages", messages).toString()
        app.getSharedPreferences("j", Context.MODE_PRIVATE).edit()
            .putString("chat_sync_payload_" + sessionId, payload).apply()
        ConversationSyncWorker.enqueue(app, sessionId)
    }
    // Serialize incoming requests so rapid follow-ups are never run against a half-updated context.
    private val requestQueue = java.util.ArrayDeque<String>()
    private val requestQueueLock = Any()
    private data class PendingToolConfirmation(val type: String, val arg: String, val remaining: JSONArray)
    @Volatile private var pendingToolConfirmation: PendingToolConfirmation? = null
    @Volatile private var approvedActionSignature = ""
    @Volatile private var actionChainRunning = false
    @Volatile private var actionChainCancelled = false
    @Volatile private var drainingRequests = false
    private val watch = Runnable { finishSpeak() }
    // Keep the wake-word session open for short follow-up turns instead of
    // requiring the user to repeat "Jarvis" before every sentence.
    private val wakeTimeout = Runnable { awake = false }
    private fun refreshWakeSession() {
        if (!flag("wake", false)) return
        awake = true
        main.removeCallbacks(wakeTimeout)
        main.postDelayed(wakeTimeout, 15000L)
    }
    private val prox = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val far = e.values[0] >= e.sensor.maximumRange
            if (far) wasFar = true else if (wasFar) interrupt(cancelActions = false)
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    fun p() = app.getSharedPreferences("j", 0)
    fun key(): String {
        val prefs = p()
        val stored = prefs.getString("key", "") ?: ""
        val clear = ApiKeyVault.reveal(stored)
        if (stored.isNotBlank() && !stored.startsWith("enc:v1:")) prefs.edit().putString("key", ApiKeyVault.protect(clear)).apply()
        return clear
    }
    fun flag(n: String, d: Boolean) = p().getBoolean(n, d)
    fun arr(n: String): JSONArray = try { JSONArray(p().getString(n, "[]")) } catch (e: Exception) { JSONArray() }
    fun mem(): String = if (::app.isInitialized) JarvisMemory.promptContext(app, AssistantProfiles.activeId(app)) else ""

    // Start a clean conversation without deleting the automatically saved Activity log.
    fun resetConversation() {
        val profile = if (::app.isInitialized) AssistantProfiles.activeId(app) else ""
        // Archive the complete previous session before clearing the in-memory chat.
        // Starting a new chat must never delete the conversation used for follow-up recall.
        if (profile.isNotBlank() && hist.isNotEmpty()) {
            val archived = JSONArray()
            hist.forEach { (role, text) ->
                archived.put(JSONObject().put("role", role).put("text", text))
            }
            p().edit()
                .putString("conversation_archive_${profile}_${remoteChatSessionId}", archived.toString())
                .apply()
        }
        hist.clear()
        historyProfileId = profile
        remoteChatSessionId = java.util.UUID.randomUUID().toString()
        remoteMessageSequence = 0
        histSequences.clear()
        lastU = ""
        lastA = ""
        pending = ""
        busy = false
        synchronized(requestQueueLock) {
            requestQueue.clear()
            drainingRequests = false
        }
    }

    fun routines(): JSONArray {
        if (!p().contains("routines")) saveRoutines(JSONArray().put(JSONObject().put("name", "good morning").put("steps", "time; date; battery")))
        return arr("routines")
    }
    fun saveRoutines(a: JSONArray) { p().edit().putString("routines", a.toString()).apply() }
    private fun routineFor(t: String): String? {
        val tl = t.lowercase(); val rs = routines()
        val rr = try { JSONArray(p().getString("remote_skills", "[]")) } catch (e: Exception) { JSONArray() }
        for (i in 0 until rr.length()) rs.put(rr.getJSONObject(i))
        for (i in 0 until rs.length()) {
            val o = rs.getJSONObject(i); val n = o.getString("name").lowercase()
            if (n.isNotEmpty() && tl.contains(n) && tl.length < n.length + 22) return o.getString("steps")
        }
        return null
    }

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        Llm.migrateLegacyKeys(app)
        loadHistory(AssistantProfiles.activeId(app))
        // Keep the active chat in process memory; persistent recall is supplied separately as context.
        tts = TextToSpeech(app) { s ->
            ttsReady = s == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { main.post { finishSpeak() } }
                    override fun onError(id: String?) { main.post { finishSpeak() } }
                })
            }
        }
    }

    private fun notifyUi() { main.post { listeners.toList().forEach { it(state) } } }
    fun publishResearch(payload: String) {
        researchSnapshot = payload
        main.post { researchListeners.toList().forEach { it(payload) } }
    }
    private fun changeState(s: String) { state = s; notifyUi() }
    fun voices(): List<android.speech.tts.Voice> = try {
        (tts?.voices ?: emptySet<android.speech.tts.Voice>()).filter { it.locale.language == "en" || it.locale.language == "hi" }.sortedBy { it.locale.toString() + it.name }
    } catch (e: Exception) { emptyList() }
    fun say(t: String) { main.post { lastA = t; notifyUi(); speak(t) } }
    private val dog = object : Runnable {
        override fun run() {
            if (on && earMode() && !Ear.running()) {
                val src = MediaRecorder.AudioSource.VOICE_COMMUNICATION
                Ear.start(app, src, { on && !busy && !speaking && !(flag("media_guard", true) && MediaPlaybackGuard.isActive(app)) }, { pcm -> onUtterance(pcm) }, { m -> earFailed(m) })
            }
            if (on) main.postDelayed(this, 5000)
        }
    }
    fun notice(s: String) { if (s.isNotEmpty()) { lastA = lastA + "\n" + s; notifyUi(); Tools.toast(s) } }

    private fun beeps(mute: Boolean) {
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val f = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, f, 0)
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, f, 0)
        } catch (e: Exception) {}
    }
    fun unmuteBeeps() { if (::app.isInitialized && !on) beeps(false) }

    // Prefer the configured audio engine, but fall back if AudioRecord cannot start.
    private fun earMode() = !forceAndroidStt && Llm.sttPlan().kind != "android"

    private fun earFailed(message: String) {
        main.post {
            if (!on) return@post
            forceAndroidStt = true
            lastA = message + " Switching to the phone speech recognizer."
            if (SpeechRecognizer.isRecognitionAvailable(app)) {
                changeState("Listening")
                listen()
            } else {
                on = false
                lastA += " Speech recognition is unavailable; enable Google speech services and microphone permission."
                changeState("Standby")
            }
        }
    }

    /** Supplies screen text only when privacy permits, and explicit blockers otherwise. */
    private fun screenContextForPrompt(): String? {
        if (!flag("privacy_screen_context", true)) return null
        val service = JarvisService.i
            ?: return "(SCREEN CONTEXT UNAVAILABLE: Android Phone control/Accessibility service is not connected. Do not guess screen contents.)"
        if (service.isPrivateScreen()) {
            return "(SCREEN CONTEXT BLOCKED: the current screen is protected or sensitive. Do not infer or guess its contents.)"
        }
        val text = service.screenText()?.trim()
        return if (text.isNullOrEmpty()) {
            "(SCREEN TEXT UNAVAILABLE: the current app exposes no readable accessibility text. Do not guess.)"
        } else text.take(6000)
    }

    private fun realtimeContext(): String = buildString {
        append(mem())
        append("\\nPreferred conversation style: ").append(JarvisPersona.style(app))
        append("\\nPreferred language mode: ").append(JarvisPersona.langStyle(app))
        append("\\n").append(connectorPromptContext())
    }.take(6000)

    private fun realtimeHistory(): JSONArray {
        val history = JSONArray()
        hist.takeLast(12).forEach { (role, text) ->
            history.put(JSONObject().put("role", if (role == "model") "assistant" else "user").put("text", text.take(1200)))
        }
        return history
    }

    fun realtimeState(value: String) { main.post { changeState(value) } }

    fun realtimeTranscript(role: String, text: String, final: Boolean) {
        val clean = text.trim()
        if (clean.isBlank()) return
        main.post {
            if (role == "user") lastU = clean else lastA = clean
            if (final) {
                ensureHistoryProfile(AssistantProfiles.activeId(app))
                if (role == "user") {
                    realtimePendingUser = clean
                    addHistory("user", clean)
                } else {
                    addHistory("model", clean)
                    if (flag("privacy_activity_log", true)) {
                        val log = arr("act")
                        log.put(JSONObject()
                            .put("t", SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date()))
                            .put("u", realtimePendingUser.ifBlank { lastU })
                            .put("a", clean).put("s", clean)
                            .put("links", JSONArray()).put("follow_ups", JSONArray()))
                        p().edit().putString("act", log.toString()).apply()
                    }
                    realtimePendingUser = ""
                }
            }
            notifyUi()
        }
    }
    fun realtimeFailure(message: String) {
        main.post {
            on = false
            busy = false
            lastA = message
            changeState("Standby")
            RealtimeVoiceEngine.stop()
        }
    }

    fun start() {
        if (on) return
        forceAndroidStt = false
        realtimePendingUser = ""
        on = true; errs = 0; busy = false
        if (flag("realtime_voice", false)) {
            if (!GoogleOAuth.hasSession(app)) {
                on = false
                lastA = "GPT-Live के लिए पहले JARVIS account में sign in करो।"
                changeState("Standby")
                return
            }
            changeState("Connecting to GPT-Live…")
            RealtimeVoiceEngine.start(app, realtimeContext(), realtimeHistory(),
                state = { realtimeState(it) },
                transcript = { role, text, final -> realtimeTranscript(role, text, final) },
                error = { realtimeFailure(it) })
            return
        }
        if (earMode()) {
            val src = if (flag("talkover", false)) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            Ear.start(app, src, { on && !busy && !(speaking && !flag("talkover", false)) && !(flag("media_guard", true) && MediaPlaybackGuard.isActive(app)) }, { pcm -> onUtterance(pcm) },
                { m -> earFailed(m) })
        } else if (flag("quiet", true)) beeps(true)
        changeState("Listening")
        if (!earMode()) listen()
        main.removeCallbacks(dog); main.postDelayed(dog, 5000)
    }
    fun stop() {
        RealtimeVoiceEngine.stop()
        actionChainCancelled = true
        pendingToolConfirmation = null
        approvedActionSignature = ""
        SafetyGuard.pending = null
        PhoneCommands.cancelPendingActions()
        main.removeCallbacks(dog); Agent.stop(); on = false; speaking = false; busy = false; main.removeCallbacks(watch); unreg(); ElevenLabsSpeaker.stop(); tts?.stop(); beeps(false); Ear.stop()
        main.post { sr?.destroy(); sr = null }
        forceAndroidStt = false
        changeState("Standby")
    }
    fun pause(): String { on = false; RealtimeVoiceEngine.stop(); beeps(false); Ear.stop(); main.post { sr?.cancel(); changeState("Paused") }; return "Paused" }
    fun interrupt(cancelActions: Boolean = true) {
        if (cancelActions) {
            actionChainCancelled = true
            Agent.stop()
            pendingToolConfirmation = null
            approvedActionSignature = ""
            SafetyGuard.pending = null
            PhoneCommands.cancelPendingActions()
        }
        if (flag("realtime_voice", false)) {
            RealtimeVoiceEngine.interrupt()
            return
        }
        main.post { tts?.stop(); ElevenLabsSpeaker.stop(); finishSpeak() }
    }

    fun isActionChainCancelled(): Boolean = actionChainCancelled

    private fun idle() { busy = false; if (on) changeState("Listening") }
    private fun resume() { if (earMode()) idle() else listen() }

    // ---------- phone's own recognizer (fallback) ----------
    private fun newSr() {
        sr?.destroy()
        sr = SpeechRecognizer.createSpeechRecognizer(app)
        sr?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) {
                val candidates = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: emptyList<String>()
                val t = Tools.bestVoiceTranscript(candidates) ?: candidates.firstOrNull()
                if (flag("media_guard", true) && MediaPlaybackGuard.isActive(app)) {
                    main.postDelayed({ listen() }, 900)
                } else if (t.isNullOrBlank()) main.postDelayed({ listen() }, 250) else { errs = 0; spoken(t) }
            }
            override fun onError(e: Int) {
                when (e) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { lastA = "Microphone permission needed."; on = false; changeState("Standby") }
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> main.postDelayed({ listen() }, 250)
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> { sr?.cancel(); main.postDelayed({ listen() }, 700) }
                    else -> {
                        errs++
                        if (errs >= 6) {
                            lastA = "Phone speech recognition is unstable. Reconnecting microphone…"
                            notifyUi()
                            errs = 0
                            newSr()
                            main.postDelayed({ listen() }, 1800)
                        } else {
                            newSr()
                            main.postDelayed({ listen() }, 900)
                        }
                    }
                }
            }
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(r: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(b: Bundle?) {
                if (!speaking || !flag("talkover", false) || (flag("media_guard", true) && MediaPlaybackGuard.isActive(app))) return
                val partial = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                // Stop playback as soon as a real interruption is detected; final text is handled by onResults.
                if (!partial.isNullOrBlank() && partial.trim().length >= 3) interrupt(cancelActions = true)
            }
            override fun onEvent(t: Int, b: Bundle?) {}
        })
    }

    private fun listen() {
        main.post {
            if (earMode()) return@post
            if (!on || speaking) return@post
            if (flag("media_guard", true) && MediaPlaybackGuard.isActive(app)) {
                main.postDelayed({ listen() }, 900)
                return@post
            }
            if (!SpeechRecognizer.isRecognitionAvailable(app)) {
                lastA = "Speech recognition is not available. Install or enable the Google app."; on = false; changeState("Standby"); return@post
            }
            if (sr == null) newSr()
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (flag("hindi", true)) "hi-IN" else "en-IN")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
                // Wake-word mode must respond quickly; the previous 2–2.5s silence window
                // made every short command feel unresponsive.
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (flag("wake", false)) 900L else 2500L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (flag("wake", false)) 650L else 2000L)
            try { sr?.startListening(i) } catch (e: Exception) { newSr(); main.postDelayed({ listen() }, 900) }
        }
    }

    // ---------- always-on mic: one utterance at a time ----------
    private fun onUtterance(pcm: ByteArray) {
        if (busy || !on) return
        clearResearch()
        busy = true; pending = "(voice)"; changeState("Thinking")
        Thread {
            try {
                val plan = Llm.sttPlan(); val wav = Ear.wav(pcm)
                if (plan.kind == "chat") {
                    val assistantId = AssistantProfiles.activeId(app)
                    ensureHistoryProfile(assistantId)
                    val screen = screenContextForPrompt()
                    val memory = JarvisMemory.promptContext(app, assistantId, "(voice message)") + "\n" + connectorPromptContext()
                    try {
                        val frame = if (ScreenShareService.active && JarvisService.i?.isPrivateScreen() == false) ScreenShareService.latestJpeg?.copyOf() else null
                        val raw = Llm.ask(Llm.load(), hist.toList() + ("user" to "(voice message)"), screen, memory, flag("friendly", true), flag("autosend", true), wav, assistantId, image = frame, onUiMarkdown = { partial -> MainActivity.updateStreamingText(partial) })
                        val j = Llm.parse(raw)
                        val h = j?.optString("heard", "") ?: ""
                        val say = j?.optString("voice_script").orEmpty().ifBlank { j?.optString("say").orEmpty() }
                        val display = j?.optString("ui_markdown").orEmpty().ifBlank { j?.optString("display").orEmpty() }.ifBlank { say }
                        val links = j?.optJSONArray("links") ?: JSONArray()
                        val linksFromResponses = j?.optString("__verified_links_source") == "responses_annotations"
                        val followUps = j?.optJSONArray("follow_ups") ?: JSONArray()
                        val mood = normalizedReplyMood(j?.optString("mood", "friendly"))
                        val acts = j?.optJSONArray("actions")
                        main.post { onHeard(h, say, display, acts, assistantId, mood, links, followUps, linksFromResponses) }
                    } catch (e: Exception) {
                        val status = (e as? HttpErr)?.code ?: 0
                        val audioProvider = plan.prov
                        if (audioProvider?.id == "openai" && Llm.load().model == "gpt-6.3-astra" && status !in listOf(401, 403)) {
                            val transcript = Llm.transcribe(audioProvider, plan.key, plan.base, wav)
                            main.post { if (transcript.isBlank()) idle() else spoken(transcript) }
                        } else throw e
                    }
                } else {
                    val text = if (plan.kind == "gemini-tx") Llm.geminiTranscribe(plan.key, wav) else Llm.transcribe(plan.prov ?: Llm.byId("openai"), plan.key, plan.base, wav)
                    main.post { if (text.isBlank()) idle() else spoken(text) }
                }
            } catch (e: Exception) { main.post { fail(e, "(voice)") } }
        }.start()
    }

    private fun onHeard(h: String, say: String, display: String, acts: JSONArray?, assistantId: String, mood: String = "friendly", links: JSONArray = JSONArray(), followUps: JSONArray = JSONArray(), linksFromResponses: Boolean = false) {
        if (h.isBlank()) { idle(); return }
        val t = wake(h)
        if (t == null) { idle(); return }
        if (t.isEmpty()) { idle(); return }
        if (handlePendingConfirmation(t, assistantId)) return
        val q = Tools.quick(t)
        if (q != null) {
            if (q.isEmpty()) idle() else { rememberImmediateTurn(t, q, assistantId); done(t, q) }
            return
        }
        val phone = PhoneCommands.run(app, t)
        if (phone != null) {
            if (phone.isEmpty()) idle() else { rememberImmediateTurn(t, phone, assistantId); done(t, phone) }
            return
        }
        val steps = routineFor(t)
        if (steps != null) { runRoutine(t, steps); return }
        val reply = say.ifBlank { "Okay" }
        val fullReply = display.ifBlank { reply }
        addHistory("user", t); addHistory("model", fullReply)
        JarvisMemory.addTurn(app, assistantId, t, fullReply)
        runActs(acts) { results, agentReply ->
            val finalReply = agentReply ?: (fullReply + if (results.isBlank()) "" else "\n\n" + results)
            main.post {
                if (agentReply != null) {
                    replaceLastModel(agentReply)
                    JarvisMemory.addTurn(app, assistantId, t, agentReply)
                }
                val actionSummary = if (results.startsWith("Action results:\n")) {
                    results.substringAfter("Action results:\n").substringBefore("\n\n").trim().take(450)
                } else ""
                done(t, finalReply, if (agentReply != null) agentReply else reply + if (actionSummary.isBlank()) "" else ". " + actionSummary, mood, if (agentReply != null) JSONArray() else verifiedReplyLinks(links, linksFromResponses), if (agentReply != null) JSONArray() else followUps)
            }
        }
    }

    /** null = ignore this sentence, "" = already handled, otherwise the text to act on. */
    private fun wake(t0: String): String? {
        if (!flag("wake", false)) return t0
        // Speech recognizers often render the same wake word phonetically in Hindi/Hinglish.
        // Accept common ASR variants while keeping the wake gate enabled by the user's setting.
        val re = Regex(
            "(?i)(hey\\s+|ok\\s+)?(jarvis|jarvish|jarves|जारविस|जार्विस|जर्विस|जार्विज|चार\\s*वीस|चार्विस|चारवीस)"
        )
        if (!awake) {
            if (!re.containsMatchIn(t0)) return null
            val t = re.replace(t0, "").trim { it.isWhitespace() || it == ',' || it == '.' || it == '!' || it == '?' }
            refreshWakeSession()
            if (t.isEmpty()) { speak("Yes?"); return "" }
            return t
        }
        // The wake word stays active for a short conversation window. Each
        // follow-up sentence renews the window, so multi-step requests work.
        refreshWakeSession()
        return t0
    }

    private fun spoken(t0: String) {
        val t = wake(t0)
        if (t == null) { resume(); return }
        if (t.isEmpty()) return
        submit(t)
    }

    fun submit(t: String) {
        val clean = t.trim()
        if (clean.isEmpty()) return
        val startNow = synchronized(requestQueueLock) {
            requestQueue.addLast(clean)
            if (drainingRequests) false else { drainingRequests = true; true }
        }
        if (startNow) processNextRequest()
        else notice("आपका अगला काम कतार में रख दिया है; पहले वाला काम पूरा होते ही इसे शुरू करूँगा।")
    }

    private fun processNextRequest() {
        // Do not overlap a queued turn with an action chain or an accessibility agent still unwinding.
        if (actionChainRunning || Agent.running) return
        val next = synchronized(requestQueueLock) {
            if (requestQueue.isEmpty()) {
                drainingRequests = false
                null
            } else requestQueue.removeFirst()
        } ?: return
        val was = speaking
        if (was) interrupt()
        val assistantId = AssistantProfiles.activeId(app)
        ensureHistoryProfile(assistantId)
        if (handlePendingConfirmation(next, assistantId)) return
        val q = Tools.quick(next)
        if (q != null) {
            if (q.isEmpty()) { if (!was) resume(); finishQueuedRequest() }
            else { rememberImmediateTurn(next, q, assistantId); done(next, q) }
            return
        }
        val phone = PhoneCommands.run(app, next)
        if (phone != null) {
            if (phone.isEmpty()) { if (!was) resume(); finishQueuedRequest() }
            else { rememberImmediateTurn(next, phone, assistantId); done(next, phone) }
            return
        }
        val steps = routineFor(next)
        if (steps != null) { runRoutine(next, steps); return }
        ask(next, next)
    }

    private fun finishQueuedRequest() {
        main.post { processNextRequest() }
    }

    private fun confirmationRequired(type: String): Boolean =
        type in setOf("whatsapp", "sms", "gmail_send", "call", "whatsapp_call", "whatsapp_video", "github_create_issue")

    private fun confirmationPrompt(type: String, arg: String): String {
        val parts = split2(arg)
        val destination = parts.first.ifBlank { "selected recipient" }
        val detail = parts.second
        return when (type) {
            "whatsapp" -> "WhatsApp पर $destination को यह संदेश भेजना है: $detail. भेजने के बाद इसे वापस लेने की गारंटी नहीं है। भेज दूँ?"
            "sms" -> "SMS से $destination को यह संदेश भेजना है: $detail. भेज दूँ?"
            "gmail_send" -> {
                val fields = arg.split('|', limit = 3)
                "Gmail से ${fields.getOrElse(0) { destination }} को '${fields.getOrElse(1) { "" }}' विषय वाला email भेजना है। संदेश: ${fields.getOrElse(2) { "" }.take(180)}। भेजने के बाद इसे वापस लेने की गारंटी नहीं है। भेज दूँ?"
            }
            "call" -> "$destination को फोन कॉल लगानी है। कॉल शुरू कर दूँ?"
            "whatsapp_call" -> "$destination को WhatsApp voice call करनी है। शुरू करूँ?"
            "whatsapp_video" -> "$destination को WhatsApp video call करनी है। शुरू करूँ?"
            "github_create_issue" -> {
                val fields = arg.split('|', limit = 3)
                "GitHub repository ${fields.getOrElse(0) { destination }} में '${fields.getOrElse(1) { "" }}' शीर्षक वाला issue बनाना है। विवरण: ${fields.getOrElse(2) { "" }.take(160)}। यह repository में दिखाई देगा। बनाऊँ?"
            }
            else -> "इस बाहरी कार्रवाई से पहले पुष्टि चाहिए। आगे बढ़ूँ?"
        }
    }

    /** Consumes a pending high-impact action only after an explicit yes/no reply. */
    private fun handlePendingConfirmation(text: String, assistantId: String): Boolean {
        val pendingTool = pendingToolConfirmation
        val pendingAgentGoal = Agent.pendingSendGoal
        if (pendingTool == null && pendingAgentGoal.isNullOrBlank()) return false

        val answer = text.trim().lowercase(Locale.ROOT)
        val yes = Regex("(?i)(^|\\s)(yes|yeah|yep|haan|han|ha|ok|okay|confirm)(\\s|$)").containsMatchIn(answer) ||
            listOf("कर दो", "भेज दो", "हाँ", "हां", "जी", "ठीक है", "आगे बढ़ो").any { answer == it || answer.startsWith("$it ") }
        val no = Regex("(?i)(^|\\s)(no|nope|nah|nahi|nahin|cancel|stop)(\\s|$)").containsMatchIn(answer) ||
            listOf("मत करो", "रद्द", "नहीं", "ना", "रुको", "बस").any { answer == it || answer.startsWith("$it ") }

        if (!yes && !no) {
            done(text, "इस कार्रवाई के लिए बस हाँ या नहीं बताओ।")
            return true
        }
        if (no) {
            pendingToolConfirmation = null
            Agent.clearPendingSendGoal()
            rememberImmediateTurn(text, "ठीक है, कार्रवाई नहीं की।", assistantId)
            done(text, "ठीक है, कार्रवाई नहीं की।")
            return true
        }

        if (!pendingAgentGoal.isNullOrBlank()) {
            val goal = Agent.takePendingSendGoal() ?: pendingAgentGoal
            Thread {
                val result = Agent.run(
                    goal + "\nThe user explicitly confirmed the pending send. Complete only that exact pending send; do not change its recipient or message.",
                    approvedSend = true
                )
                main.post {
                    rememberImmediateTurn(text, result, assistantId)
                    done(text, result)
                }
            }.start()
            return true
        }

        val pending = pendingTool ?: return false
        pendingToolConfirmation = null
        approvedActionSignature = pending.type + "|" + pending.arg
        val actions = JSONArray().put(JSONObject().put("type", pending.type).put("arg", pending.arg))
        for (i in 0 until pending.remaining.length()) {
            pending.remaining.optJSONObject(i)?.let { actions.put(it) }
        }
        runActs(actions) { results, agentReply ->
            val response = agentReply ?: when {
                results.isNotBlank() -> results
                else -> "कार्रवाई शुरू की गई, लेकिन बाहरी सेवा से अंतिम पुष्टि उपलब्ध नहीं हुई।"
            }
            main.post {
                rememberImmediateTurn(text, response, assistantId)
                done(text, response)
            }
        }
        return true
    }

    private fun runRoutine(shown: String, steps: String) {
        busy = true
        Thread {
            val facts = ArrayList<String>(); val rest = ArrayList<String>()
            for (s in steps.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
                val r = Tools.quick(s)
                if (r == null) rest.add(s) else if (r.isNotEmpty()) facts.add(r)
            }
            if (rest.isEmpty()) main.post { done(shown, facts.joinToString(". ")) }
            else ask(shown, "Tell the user these facts: " + facts.joinToString(". ") + ". Then do: " + rest.joinToString("; "))
        }.start()
    }

    /** Local phone/app actions bypass the LLM path, so persist them for follow-up turns. */
    private fun rememberImmediateTurn(user: String, reply: String, assistantId: String) {
        addHistory("user", user)
        addHistory("model", reply)
        JarvisMemory.addTurn(app, assistantId, user, reply)
    }

    private fun verifiedReplyLinks(raw: JSONArray?, fromResponsesAnnotations: Boolean = false): JSONArray {
        val allowed = LinkedHashMap<String, JSONObject>()
        if (!fromResponsesAnnotations) {
            val snapshot = try { JSONObject(researchSnapshot) } catch (_: Exception) { JSONObject() }
            val sources = snapshot.optJSONArray("sources") ?: JSONArray()
            for (i in 0 until sources.length()) {
                val source = sources.optJSONObject(i) ?: continue
                if (source.optString("status") !in setOf("read", "analyzed")) continue
                val url = source.optString("url").trim()
                val uri = try { Uri.parse(url) } catch (_: Exception) { null }
                if (uri?.scheme.equals("https", true) && !uri?.host.isNullOrBlank() && uri?.userInfo == null && url.length <= 2048) {
                    allowed[url] = source
                }
            }
        }
        val clean = JSONArray()
        val seen = HashSet<String>()
        if (raw != null) {
            for (i in 0 until minOf(raw.length(), 8)) {
                val item = raw.optJSONObject(i) ?: continue
                val url = item.optString("url").trim()
                val source = if (fromResponsesAnnotations) item else allowed[url]
                if (source == null || !seen.add(url)) continue
                val uri = try { Uri.parse(url) } catch (_: Exception) { null }
                if (!uri?.scheme.equals("https", true) || uri?.host.isNullOrBlank() || uri?.userInfo != null || url.length > 2048) continue
                clean.put(JSONObject()
                    .put("title", source.optString("title").trim().ifBlank { uri?.host ?: "Source" }.take(120))
                    .put("url", url)
                    .put("description", source.optString("description").trim().ifBlank { source.optString("excerpt").trim() }.take(240)))
            }
        }
        if (!fromResponsesAnnotations && clean.length() == 0) {
            allowed.entries.take(8).forEach { (url, source) ->
                val uri = try { Uri.parse(url) } catch (_: Exception) { null } ?: return@forEach
                clean.put(JSONObject().put("title", source.optString("title").trim().ifBlank { uri.host ?: "Source" }.take(120))
                    .put("url", url).put("description", source.optString("description").trim().ifBlank { source.optString("excerpt").trim() }.take(240)))
            }
        }
        return safeReplyLinks(clean)
    }

    private fun clearResearch() {
        publishResearch(JSONObject().put("status", "").put("sources", JSONArray()).put("analyzed", 0).toString())
    }

    private fun safeReplyLinks(raw: JSONArray): JSONArray {
        val clean = JSONArray()
        for (i in 0 until minOf(raw.length(), 8)) {
            val item = raw.optJSONObject(i) ?: continue
            val value = item.optString("url").trim()
            val uri = try { Uri.parse(value) } catch (_: Exception) { null }
            if (uri?.scheme.equals("https", true) && !uri?.host.isNullOrBlank() && uri?.userInfo == null) {
                clean.put(JSONObject().put("title", item.optString("title").trim().ifBlank { uri?.host ?: "Source" }.take(120))
                    .put("url", value.take(2048)).put("description", item.optString("description").trim().take(240)))
            }
        }
        return clean
    }

    private fun safeFollowUps(raw: JSONArray): JSONArray {
        val clean = JSONArray()
        for (i in 0 until minOf(raw.length(), 2)) {
            val value = raw.optString(i).trim()
            if (value.isNotBlank() && value.length <= 180) clean.put(value)
        }
        return clean
    }

    private fun done(u: String, a: String, speech: String = a, mood: String = "friendly", links: JSONArray = JSONArray(), followUps: JSONArray = JSONArray()) {
        busy = false
        pending = ""; lastU = u; lastA = a
        if (flag("privacy_activity_log", true)) {
            val l = arr("act")
            l.put(JSONObject().put("t", SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date())).put("u", u).put("a", a).put("s", speech).put("links", safeReplyLinks(links)).put("follow_ups", safeFollowUps(followUps)))
            // Keep the complete activity archive. The active chat uses chat_start_index
            // to show only the current session; trimming this array breaks that index
            // once it reaches 50 and makes new turns replace/disappear from the screen.
            p().edit().putString("act", l.toString()).apply()
        }
        if (on && speech.isNotBlank()) {
            speak(speech, mood)
        } else {
            changeState(if (on) "Listening" else "Standby")
            finishQueuedRequest()
        }
    }

    private fun fail(e: Exception, shown: String) {
        MainActivity.updateStreamingText("")
        val m = e.message ?: "unknown"
        val code = (e as? HttpErr)?.code ?: 0
        val msg = when {
            code == 429 || code == 500 || code == 502 || code == 503 || code == 504 -> "The AI is busy right now. I tried a few times. Try again in a moment, or switch the AI engine in Settings."
            code == 401 || code == 403 || m.contains("API key", true) -> "The AI key was rejected. Open Settings, AI engine, and enter a working key."
            code == 404 -> "That model name was not found. Open Settings, AI engine, and check the model."
            else -> "Error: $m"
        }
        done(shown, msg)
    }

    /** Route clear website/link requests to the app's search pipeline before relying on model intent parsing. */
    private fun directWebsiteSearchQuery(prompt: String): String? {
        val text = prompt.trim()
        if (text.isBlank()) return null
        val asksForLink = Regex("(?i)\\b(web|website|site|link|url|homepage|official page|download page)\\b|वेबसाइट|वेब|लिंक|साइट|पेज")
            .containsMatchIn(text)
        if (!asksForLink) return null
        return if (Regex("(?i)\\b(download|install)\\b|डाउनलोड|इंस्टॉल").containsMatchIn(text))
            "$text official download page"
        else "$text official website"
    }

    private fun ask(shown: String, prompt: String) {
        clearResearch()
        busy = true; pending = shown; changeState("Thinking")
        val assistantId = AssistantProfiles.activeId(app)
        Thread {
            try {
                ensureHistoryProfile(assistantId)
                addHistory("user", prompt)
                val screen = screenContextForPrompt()
                val memory = JarvisMemory.promptContext(app, assistantId, prompt) + "\n" + connectorPromptContext()
                val directSearchQuery = directWebsiteSearchQuery(prompt)
                val raw = if (directSearchQuery != null) {
                    JSONObject().put("heard", "").put("say", "एक सेकंड, सही वेबसाइट खोजता हूँ।")
                        .put("display", "वेबसाइट खोज रहा हूँ…")
                        .put("actions", JSONArray().put(JSONObject().put("type", "web_search").put("arg", directSearchQuery))).toString()
                } else {
                    val frame = if (ScreenShareService.active && JarvisService.i?.isPrivateScreen() == false) ScreenShareService.latestJpeg?.copyOf() else null
                    Llm.ask(Llm.load(), hist.toList(), screen, memory, flag("friendly", true), flag("autosend", true), assistantId = assistantId, image = frame, onUiMarkdown = { partial -> MainActivity.updateStreamingText(partial) })
                }
                val j = Llm.parse(raw)
                val say = if (j == null) "माफ़ करना, जवाब का फ़ॉर्मेट सही नहीं आया। एक बार फिर पूछो।" else j.optString("voice_script", j.optString("say", "")).ifBlank { "Okay" }
                val display = if (j == null) say else j.optString("ui_markdown", j.optString("display", "")).ifBlank { say }
                val links = verifiedReplyLinks(j?.optJSONArray("links"), j?.optString("__verified_links_source") == "responses_annotations")
                val followUps = j?.optJSONArray("follow_ups") ?: JSONArray()
                val mood = normalizedReplyMood(j?.optString("mood", "friendly"))
                runActs(j?.optJSONArray("actions")) { results, agentReply ->
                    if (agentReply != null) {
                        addHistory("model", agentReply)
                        JarvisMemory.addTurn(app, assistantId, prompt, agentReply)
                        main.post { done(shown, agentReply, agentReply, mood) }
                    } else if (results.isBlank()) {
                        addHistory("model", display)
                        JarvisMemory.addTurn(app, assistantId, prompt, display)
                        main.post { done(shown, display, say, mood, links, followUps) }
                    } else {
                        try {
                            val synthesisPrompt = "SYNTHESIS ONLY: Do not run another web search or perform actions. The user asked: $prompt\n\nUse live web results for factual claims and preserve action outcomes exactly. Never turn 'requested', 'attempted', 'unknown' or 'not confirmed' into 'completed'. A provider message ID is a provider receipt; a button tap is not proof of delivery. Include exact source URLs for factual web claims. Do not repeat raw page dumps.\n\n$results"
                            val finalRaw = Llm.ask(Llm.load(), hist.toList() + ("user" to synthesisPrompt), screen, memory, flag("friendly", true), flag("autosend", true), assistantId = assistantId, allowTools = false, onUiMarkdown = { partial -> MainActivity.updateStreamingText(partial) })
                            val finalJson = Llm.parse(finalRaw)
                            val finalSay = if (finalJson == null) "वेब स्रोत मिल गए हैं, लेकिन जवाब को व्यवस्थित नहीं कर पाया।" else finalJson.optString("voice_script", finalJson.optString("say", "")).ifBlank { say }
                            val finalDisplay = finalJson?.optString("ui_markdown", finalJson.optString("display", ""))?.ifBlank { finalSay } ?: finalSay
                            val finalLinks = verifiedReplyLinks(finalJson?.optJSONArray("links"), finalJson?.optString("__verified_links_source") == "responses_annotations")
                            val finalFollowUps = finalJson?.optJSONArray("follow_ups") ?: JSONArray()
                            val finalMood = normalizedReplyMood(finalJson?.optString("mood", mood) ?: mood)
                            addHistory("model", finalDisplay)
                            JarvisMemory.addTurn(app, assistantId, prompt, finalDisplay)
                            main.post { done(shown, finalDisplay, finalSay, finalMood, finalLinks, finalFollowUps) }
                        } catch (researchError: Exception) {
                            val fallback = say + "\n\nवेब स्रोत मिल गए हैं, लेकिन उनका सार तैयार नहीं हो पाया। नीचे स्रोतों की जानकारी देखें।"
                            addHistory("model", fallback)
                            JarvisMemory.addTurn(app, assistantId, prompt, fallback)
                            main.post { done(shown, fallback, fallback, mood) }
                        }
                    }
                }
            } catch (e: Exception) {
                if (hist.lastOrNull()?.first == "user") { hist.removeAt(hist.lastIndex); saveHistory() }
                main.post { fail(e, shown) }
            }
        }.start()
    }

    private fun runActs(acts: JSONArray?, onFinished: (String, String?) -> Unit = { _, _ -> }) {
        if (acts == null || acts.length() == 0) {
            ActionReceipts.record("intent_router", "completed", "intent_lane", "answer_direct")
            onFinished("", null)
            return
        }
        if (actionChainRunning) {
            onFinished("पिछली action chain अभी रुक रही है; इस बार कोई नया action execute नहीं किया।", null)
            return
        }
        actionChainCancelled = false
        actionChainRunning = true
        Thread {
            val seen = HashSet<String>()
            val webResults = ArrayList<String>()
            val actionResults = ArrayList<String>()
            var agentReply: String? = null
            val lane = IntentLaneRouter.classify(acts)
            ActionReceipts.record("intent_router", "completed", "intent_lane", lane.name.lowercase())
            try {
                val limit = minOf(acts.length(), 8)
                if (acts.length() > limit) notice("इस command chain को सुरक्षा के लिए 8 actions तक सीमित किया गया।")
                for (i in 0 until limit) {
                    if (actionChainCancelled) {
                        actionResults.add("आपके interrupt करने पर बाकी actions रोक दिए गए।")
                        break
                    }
                    val item = acts.optJSONObject(i) ?: continue
                    val type = item.optString("type").trim().lowercase()
                    val arg = item.optString("arg").trim()
                    if (type.isEmpty()) continue
                    val signature = type + "|" + arg
                    if (!seen.add(signature)) continue
                    if (confirmationRequired(type) && approvedActionSignature != signature) {
                        val remaining = JSONArray()
                        for (nextIndex in i + 1 until limit) acts.optJSONObject(nextIndex)?.let { remaining.put(it) }
                        pendingToolConfirmation = PendingToolConfirmation(type, arg, remaining)
                        agentReply = confirmationPrompt(type, arg)
                        break
                    }
                    if (approvedActionSignature == signature) approvedActionSignature = ""
                    Thread.sleep(250)
                    if (actionChainCancelled) {
                        actionResults.add("आपके interrupt करने पर action शुरू होने से पहले रोक दिया गया।")
                        break
                    }
                    try {
                        if (type == "web_search") {
                            val found = WebsiteSearch.search(arg) { event -> publishResearch(event) }
                            if (found.isNotBlank()) webResults.add(found)
                        } else if (type == "agent") {
                            agentReply = Agent.run(arg)
                            break
                        } else {
                            val outcome = act(type, arg)
                            if (outcome.isNotBlank()) actionResults.add(outcome)
                            val failed = outcome.contains("failed", ignoreCase = true) ||
                                outcome.contains("नहीं", ignoreCase = true) ||
                                outcome.contains("not found", ignoreCase = true)
                            val providerReceipt = outcome.contains("provider accepted", ignoreCase = true) ||
                                outcome.contains("issue created:", ignoreCase = true)
                            val readReceipt = type in setOf("gmail_list", "drive_list", "calendar_list", "github_repos", "github_issues") &&
                                !outcome.contains("timed out", ignoreCase = true)
                            ActionReceipts.record(
                                type,
                                when { failed -> "failed"; providerReceipt || readReceipt -> "completed"; else -> "unknown" },
                                when { failed -> "handler_failure"; providerReceipt -> "provider_receipt"; readReceipt -> "provider_read_response"; else -> "handler_result_received" },
                                when { failed -> "action_failed"; providerReceipt -> "provider_receipt_returned"; readReceipt -> "read_result_returned"; else -> "result_returned_not_delivery_proof" }
                            )
                            val uncertain = listOf(
                                "not confirmed", "unknown", "pending", "not yet verified", "timed out",
                                "not connected", "permission", "not been placed", "draft opened",
                                "automatic sending is disabled"
                            ).any { outcome.contains(it, ignoreCase = true) }
                            if (failed || uncertain) {
                                actionResults.add("आगे के dependent steps रोक दिए गए, क्योंकि इस step का परिणाम पूरी तरह verify नहीं हुआ।")
                                break
                            }
                            if (actionChainCancelled) {
                                actionResults.add("मौजूदा action के बाद आपके interrupt पर बाकी actions रोक दिए गए।")
                                break
                            }
                        }
                    } catch (e: Exception) {
                        if (type == "web_search") {
                            val message = e.message ?: "unknown error"
                            webResults.add("वेब खोज असफल रही: $message")
                            publishResearch(JSONObject().put("query", arg).put("status", "error").put("sources", JSONArray()).put("analyzed", 0).toString())
                        } else {
                            actionResults.add("Action failed: " + (e.message ?: "unknown error"))
                            ActionReceipts.record(type, "failed", "handler_exception", "action_failed")
                            notice("Action failed: " + (e.message ?: "unknown error"))
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                actionResults.add("Action chain stopped: " + (e.message ?: "unknown error"))
            } finally {
                actionChainRunning = false
            }
            val combined = buildList {
                if (actionResults.isNotEmpty()) add("Action results:\n" + actionResults.joinToString("\n"))
                if (webResults.isNotEmpty()) add(webResults.joinToString("\n\n"))
            }.joinToString("\n\n")
            onFinished(combined, agentReply)
        }.start()
    }

    private fun connectorPromptContext(): String {
        val google = GoogleOAuth.connectedEmail(app)
        val status = if (google.isBlank() || !GoogleOAuth.hasSession(app)) "not connected" else "connected as ${google}"
        return """
Google connectors:
- Gmail: ${status}. Actions: gmail_list (arg=Gmail search query, e.g. in:inbox newer_than:7d); gmail_send (arg=recipient email|subject|body).
- Google Drive: ${status}. Action: drive_list (arg=Drive API query, e.g. name contains 'report'; empty means recent files).
- Google Calendar: ${status}. Action: calendar_list (arg=empty; lists upcoming events).\n- GitHub: ${if (ConnectorHub.githubToken(app).isBlank()) "not connected" else "connected"}. Actions: github_repos (arg=empty); github_issues (arg=owner/repo); github_create_issue (arg=owner/repo|title|description).
Use these actions only for explicit requests to access the user's Google account. If Google is not connected, tell the user to connect it in Settings > Connectors. Never claim success before the connector action returns.
""".trimIndent()
    }

    /** Read-only connector tools return real account data to the reasoning model for multi-step follow-up. */
    fun executeConnectorReadTool(name: String, rawArguments: String = "{}"): String {
        val args = try { JSONObject(rawArguments) } catch (_: Exception) { JSONObject() }
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference("Connector request did not return a result.")
        fun finish(value: String) { result.set(value.take(12000)); latch.countDown() }
        fun rows(title: String, items: JSONArray, render: (JSONObject, Int) -> String): String {
            if (items.length() == 0) return "$title: no matching items found."
            return "$title:\n" + (0 until minOf(items.length(), 15)).joinToString("\n\n") { i ->
                render(items.optJSONObject(i) ?: JSONObject(), i + 1)
            }
        }
        val googleConnected = GoogleOAuth.hasSession(app) && GoogleOAuth.connectedEmail(app).isNotBlank()
        val githubConnected = ConnectorHub.githubToken(app).isNotBlank()
        when (name) {
            "search_gmail" -> {
                if (!googleConnected) return "Google account is not connected. Connect it in Settings > Connectors."
                val query = args.optString("query").ifBlank { "in:inbox" }
                GoogleConnectorApi.gmailMessages(app, query) { ok, items ->
                    finish(if (!ok) "Gmail search failed. Check the Google connection and permissions."
                    else rows("Gmail results for '$query'", items) { m, i ->
                        "$i. ${m.optString("subject").ifBlank { "(No subject)" }}\nFrom: ${m.optString("from")}\n${m.optString("snippet")}"
                    })
                }
            }
            "search_drive_files" -> {
                if (!googleConnected) return "Google account is not connected. Connect it in Settings > Connectors."
                val query = args.optString("query")
                GoogleConnectorApi.driveFiles(app, query) { ok, items ->
                    finish(if (!ok) "Google Drive search failed. Check the Google connection and permissions."
                    else rows("Google Drive files", items) { f, i ->
                        "$i. ${f.optString("name")} (${f.optString("mimeType")})\n${f.optString("webViewLink")}"
                    })
                }
            }
            "list_calendar_events" -> {
                if (!googleConnected) return "Google account is not connected. Connect it in Settings > Connectors."
                GoogleConnectorApi.calendarEvents(app) { ok, items ->
                    finish(if (!ok) "Google Calendar request failed. Check the Google connection and permissions."
                    else rows("Upcoming Calendar events", items) { e, i ->
                        "$i. ${e.optString("summary").ifBlank { "(No title)" }}\nStart: ${e.optString("start")}\nEnd: ${e.optString("end")}\n${e.optString("location")}"
                    })
                }
            }
            "list_github_repositories" -> {
                if (!githubConnected) return "GitHub is not connected. Connect it in Settings > Connectors."
                GitHubConnectorApi.repos(app) { ok, items ->
                    finish(if (!ok) "GitHub repositories could not be loaded. Check token permissions."
                    else rows("GitHub repositories", items) { repo, i ->
                        "$i. ${repo.optString("full_name")}\n${repo.optString("description")}\n${repo.optString("html_url")}"
                    })
                }
            }
            "list_github_issues" -> {
                if (!githubConnected) return "GitHub is not connected. Connect it in Settings > Connectors."
                val repository = args.optString("repository").trim()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) return "Use repository in owner/repo format."
                GitHubConnectorApi.issues(app, repository) { ok, items ->
                    finish(if (!ok) "GitHub issues could not be loaded. Check repository access."
                    else rows("Open issues in $repository", items) { issue, i ->
                        "$i. #${issue.optInt("number")} ${issue.optString("title")}\n${issue.optString("html_url")}"
                    })
                }
            }
            else -> return "Unsupported connector read tool."
        }
        if (!latch.await(25, java.util.concurrent.TimeUnit.SECONDS)) return "Connector request timed out. No result was confirmed."
        return result.get()
    }

    private fun googleReady(): Boolean {
        if (GoogleOAuth.connectedEmail(app).isBlank() || !GoogleOAuth.hasSession(app)) {
            notice("पहले Settings > Connectors में अपना Google account connect करो।")
            return false
        }
        return true
    }

    private fun awaitArrayConnector(
        startRequest: ((Boolean, JSONArray) -> Unit) -> Unit,
        failureMessage: String,
        render: (JSONArray) -> String
    ): String {
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference("Request timed out; no result was confirmed.")
        try {
            startRequest { ok, items ->
                try {
                    result.set(if (ok) render(items) else failureMessage)
                } catch (_: Exception) {
                    result.set("The connector returned data, but it could not be formatted.")
                } finally {
                    latch.countDown()
                }
            }
        } catch (e: Exception) {
            return "Connector request failed: " + (e.message ?: "unknown error")
        }
        return if (!latch.await(25, java.util.concurrent.TimeUnit.SECONDS)) {
            "Connector request timed out. Its final status is unknown; check the account before retrying."
        } else result.get()
    }

    private fun googleGmailList(query: String): String {
        if (!googleReady()) return "Google account is not connected."
        val q = query.ifBlank { "in:inbox" }
        return awaitArrayConnector(
            { callback -> GoogleConnectorApi.gmailMessages(app, q, callback) },
            "Gmail search failed. Check the Google connection and permissions."
        ) { messages ->
            val lines = (0 until minOf(messages.length(), 10)).map { i ->
                val m = messages.optJSONObject(i) ?: JSONObject()
                "${i + 1}. ${m.optString("subject").ifBlank { "(No subject)" }} — ${m.optString("from")}\n${m.optString("snippet")}"
            }
            if (lines.isEmpty()) "Inbox में कोई matching email नहीं मिला。"
            else "Gmail messages:\n" + lines.joinToString("\n\n")
        }
    }

    private fun googleDriveList(query: String): String {
        if (!googleReady()) return "Google account is not connected."
        return awaitArrayConnector(
            { callback -> GoogleConnectorApi.driveFiles(app, query, callback) },
            "Google Drive request असफल रही।"
        ) { files ->
            val lines = (0 until minOf(files.length(), 15)).map { i ->
                val f = files.optJSONObject(i) ?: JSONObject()
                "${i + 1}. ${f.optString("name")} (${f.optString("mimeType")})"
            }
            if (lines.isEmpty()) "Google Drive में कोई file नहीं मिली।"
            else "Google Drive files:\n" + lines.joinToString("\n")
        }
    }

    private fun googleCalendarList(): String {
        if (!googleReady()) return "Google account is not connected."
        return awaitArrayConnector(
            { callback -> GoogleConnectorApi.calendarEvents(app, callback) },
            "Google Calendar request असफल रही।"
        ) { events ->
            val lines = (0 until minOf(events.length(), 15)).map { i ->
                val e = events.optJSONObject(i) ?: JSONObject()
                "${i + 1}. ${e.optString("summary").ifBlank { "(No title)" }} — ${e.optString("start")}"
            }
            if (lines.isEmpty()) "आने वाले Calendar events नहीं मिले।"
            else "Google Calendar:\n" + lines.joinToString("\n")
        }
    }

    private fun googleGmailSend(arg: String): String {
        if (!googleReady()) return "Google account is not connected."
        val parts = arg.split('|', limit = 3)
        if (parts.size != 3 || parts[0].isBlank() || parts[2].isBlank()) {
            return "Email भेजने के लिए recipient|subject|message body चाहिए।"
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference("Email send status is unknown; check Sent before retrying.")
        try {
            GoogleConnectorApi.sendGmail(app, parts[0].trim(), parts[1].trim(), parts[2].trim()) { ok, response ->
                result.set(
                    if (ok && response.optString("messageId").isNotBlank()) {
                        "Email provider accepted the message. Message ID: ${response.optString("messageId")}"
                    } else {
                        "Email was not confirmed as sent. Check Gmail Sent before retrying."
                    }
                )
                latch.countDown()
            }
        } catch (e: Exception) {
            return "Email request failed: " + (e.message ?: "unknown error")
        }
        return if (!latch.await(25, java.util.concurrent.TimeUnit.SECONDS)) {
            "Email send status is unknown; check Gmail Sent before retrying. I will not send it again automatically."
        } else result.get()
    }

    private fun githubReady(): Boolean {
        if (ConnectorHub.githubToken(app).isBlank()) {
            notice("पहले Settings > Connectors में GitHub connect करो।")
            return false
        }
        return true
    }

    private fun githubRepos(): String {
        if (!githubReady()) return "GitHub is not connected."
        return awaitArrayConnector(
            { callback -> GitHubConnectorApi.repos(app, callback) },
            "GitHub repositories नहीं खुलीं। Token की repository access जाँचो।"
        ) { repos ->
            val lines = (0 until repos.length().coerceAtMost(20)).map { i ->
                val repoItem = repos.optJSONObject(i) ?: JSONObject()
                "${i + 1}. ${repoItem.optString("full_name")} · ${repoItem.optString("description")}"
            }
            if (lines.isEmpty()) "GitHub पर repositories नहीं मिलीं।"
            else "GitHub repositories:\n" + lines.joinToString("\n")
        }
    }

    private fun githubIssues(repository: String): String {
        if (!githubReady()) return "GitHub is not connected."
        if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) return "Use repository in owner/repo format."
        return awaitArrayConnector(
            { callback -> GitHubConnectorApi.issues(app, repository, callback) },
            "Repository issues नहीं पढ़ पाए। owner/repo और token access जाँचो।"
        ) { issues ->
            val lines = (0 until issues.length().coerceAtMost(20)).map { i ->
                val issue = issues.optJSONObject(i) ?: JSONObject()
                "#${issue.optInt("number")} ${issue.optString("title")}"
            }
            if (lines.isEmpty()) "${repository} में open issues नहीं हैं।"
            else "Open issues in ${repository}:\n" + lines.joinToString("\n")
        }
    }

    private fun githubCreateIssue(arg: String): String {
        if (!githubReady()) return "GitHub is not connected."
        val parts = arg.split('|', limit = 3)
        if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) {
            return "Issue बनाने के लिए owner/repo|title|description format चाहिए।"
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = java.util.concurrent.atomic.AtomicReference("GitHub issue creation status is unknown.")
        try {
            GitHubConnectorApi.createIssue(app, parts[0].trim(), parts[1].trim(), parts.getOrElse(2) { "" }) { ok, issue ->
                result.set(
                    if (ok) "GitHub issue created: #${issue.optInt("number")} ${issue.optString("html_url")}"
                    else "GitHub issue was not confirmed as created."
                )
                latch.countDown()
            }
        } catch (e: Exception) {
            return "GitHub issue request failed: " + (e.message ?: "unknown error")
        }
        return if (!latch.await(25, java.util.concurrent.TimeUnit.SECONDS)) {
            "GitHub issue creation status is unknown; check the repository before retrying."
        } else result.get()
    }

    private fun split2(arg: String): Pair<String, String> {
        val i = arg.indexOf('|')
        return if (i < 0) arg.trim() to "" else arg.substring(0, i).trim() to arg.substring(i + 1).trim()
    }

    private fun act(type: String, arg: String): String {
        return when (type) {
        "agent" -> Agent.run(arg)
        "gmail_list" -> googleGmailList(arg)
        "gmail_send" -> googleGmailSend(arg)
        "drive_list" -> googleDriveList(arg)
        "calendar_list" -> googleCalendarList()
        "github_repos" -> githubRepos()
        "github_issues" -> githubIssues(arg)
        "github_create_issue" -> githubCreateIssue(arg)
        "whatsapp_call" -> Tools.whatsappCall(arg, false)
        "whatsapp_video" -> Tools.whatsappCall(arg, true)
        "open_app" -> if (Tools.openApp(arg)) "App launch accepted; foreground state is not yet verified." else "App '$arg' was not found or could not be launched."
        "open_url" -> if (MainActivity.openWebsite(arg)) "In-app browser opened; page-load verification is still pending." else "The in-app browser could not open that URL."
        "whatsapp" -> { val (target, message) = split2(arg); Tools.whatsapp(target, message) }
        "sms" -> { val (target, message) = split2(arg); Tools.sms(target, message) }
        "call" -> Tools.call(arg)
        "alarm" -> Tools.alarmArg(arg)
        "timer" -> Tools.timerArg(arg)
        "routine" -> {
            val (name, steps) = split2(arg)
            if (name.isNotEmpty() && steps.isNotEmpty()) {
                val savedRoutines = routines()
                savedRoutines.put(JSONObject().put("name", name).put("steps", steps))
                saveRoutines(savedRoutines)
                "Routine saved: $name"
            } else "Routine name or steps are missing."
        }
        "remember" -> {
            val memories = arr("mem")
            memories.put(arg)
            p().edit().putString("mem", memories.toString()).apply()
            "Saved."
        }
        else -> {
            val service = JarvisService.i ?: return "Turn on Phone control in Settings first."
            val dispatched = when (type) {
                "tap" -> service.tap(arg)
                "type" -> service.type(arg)
                "scroll" -> service.scroll()
                "swipe" -> service.swipe(arg)
                else -> service.global(type)
            }
            if (dispatched) "Device action dispatched; resulting state is not yet verified."
            else "Device action could not be dispatched."
        }
        }
    }

    private fun normalizedReplyMood(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "calm" -> "calm"
        "energetic" -> "energetic"
        else -> "friendly"
    }

    fun speak(t: String, mood: String = "friendly") {
        main.post {
            val clean = VoiceText.forSpeech(t)
            if (clean.isEmpty()) {
                // Never start a cloud TTS request for an empty UI/streaming placeholder.
                finishSpeak()
                return@post
            }
            speaking = true
            changeState("Speaking")
            val profileId = AssistantProfiles.activeId(app)
            val baseSpeechRate = AssistantProfiles.rate(app, profileId)
            // Keep the selected voice identity; apply only subtle, bounded mood delivery changes.
            val speechRate = (baseSpeechRate * when (normalizedReplyMood(mood)) {
                "calm" -> 0.94f
                "energetic" -> 1.06f
                else -> 1.0f
            }).coerceIn(0.7f, 1.2f)
            val speechPitch = when (normalizedReplyMood(mood)) {
                "calm" -> 0.97f
                "energetic" -> 1.04f
                else -> 1.0f
            }
            if (flag("wave", true)) reg()
            main.removeCallbacks(watch)
            main.postDelayed(watch, 60000L + clean.length * 120L)
            ElevenLabsSpeaker.speak(
                app, clean, speechRate, 1f,
                onStarted = {},
                onUnavailable = { reason ->
                    // ElevenLabs quota/auth/provider failures must never silence JARVIS.
                    // Use the already initialized Android TTS engine as the automatic fallback.
                    notice("ElevenLabs voice unavailable; switching to the phone's default voice.")
                    speakWithAndroidTts(clean, profileId, speechRate)
                },
                onCompleted = { finishSpeak() },
                pitch = speechPitch,
                mood = normalizedReplyMood(mood)
            )
            // The microphone stays paused during cloud playback and its Android TTS fallback.
        }
    }

    private fun speakWithAndroidTts(t: String, profileId: String, speechRate: Float) {
        val e = tts
        if (!ttsReady || e == null) {
            lastA = t + "\n(Voice engine not ready. Install Google Speech Services.)"
            finishSpeak()
            return
        }
        val loc = if (Regex("[\\u0900-\\u097F]").containsMatchIn(t)) Locale("hi", "IN") else Locale("en", "IN")
        val r = e.setLanguage(loc)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) e.setLanguage(Locale.getDefault())
        e.setSpeechRate(speechRate)
        e.setPitch(AssistantProfiles.pitch(app, profileId))
        val vn = AssistantProfiles.voice(app, profileId)
        if (vn.isNotEmpty()) {
            val v = e.voices?.firstOrNull { it.name == vn && it.locale.language == loc.language }
            if (v != null) e.voice = v
        }
        if (e.speak(t, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime()) != TextToSpeech.SUCCESS) finishSpeak()
    }

    private fun hasQueuedRequests(): Boolean = synchronized(requestQueueLock) { requestQueue.isNotEmpty() }

    private fun finishSpeak() {
        ElevenLabsSpeaker.stop()
        main.removeCallbacks(watch)
        speaking = false
        busy = false
        unreg()
        if (on) {
            changeState("Listening")
            if (!hasQueuedRequests()) listen()
        } else changeState("Standby")
        finishQueuedRequest()
    }

    private fun reg() {
        wasFar = false
        sm = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sm?.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm?.registerListener(prox, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }
    private fun unreg() { sm?.unregisterListener(prox) }
}
