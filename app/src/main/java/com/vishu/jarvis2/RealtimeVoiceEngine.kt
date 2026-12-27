package com.vishu.jarvis2

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import livekit.org.webrtc.CandidatePairChangeEvent
import livekit.org.webrtc.DataChannel
import livekit.org.webrtc.IceCandidate
import livekit.org.webrtc.MediaConstraints
import livekit.org.webrtc.MediaStream
import livekit.org.webrtc.PeerConnection
import livekit.org.webrtc.PeerConnectionFactory
import livekit.org.webrtc.RtpReceiver
import livekit.org.webrtc.RtpTransceiver
import livekit.org.webrtc.SdpObserver
import livekit.org.webrtc.SessionDescription
import livekit.org.webrtc.audio.JavaAudioDeviceModule
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native Android WebRTC client for GPT-Live. Audio is carried on negotiated
 * media tracks; the data channel is reserved for session events and transcripts.
 */
object RealtimeVoiceEngine {
    private const val SESSION_URL = "https://jarvis-auth-api.vishal1604422.workers.dev/live/session"
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val transcriptLock = Any()
    private val userTranscript = StringBuilder()
    private val assistantTranscript = StringBuilder()
    @Volatile private var lastFinalUserTranscript = ""
    @Volatile private var lastFinalAssistantTranscript = ""
    private data class LiveFunctionCall(val callId: String, val name: String, val arguments: String, var output: String? = null)
    private data class LiveToolBatch(
        var responseId: String = "",
        var completed: Boolean = false,
        val calls: LinkedHashMap<String, LiveFunctionCall> = LinkedHashMap()
    )
    private val liveToolLock = Any()
    private val liveToolBatches = HashMap<String, LiveToolBatch>()
    private val liveResponseDelegations = HashMap<String, String>()
    private val flushUser = Runnable { flushTranscript("user") }
    private val flushAssistant = Runnable { flushTranscript("model") }
    @Volatile private var peer: PeerConnection? = null
    @Volatile private var channel: DataChannel? = null
    @Volatile private var factory: PeerConnectionFactory? = null
    @Volatile private var audioModule: JavaAudioDeviceModule? = null
    @Volatile private var audioSource: livekit.org.webrtc.AudioSource? = null
    @Volatile private var audioTrack: livekit.org.webrtc.AudioTrack? = null
    @Volatile private var closedLatch = CountDownLatch(1)
    @Volatile private var startedLatch = CountDownLatch(1)
    @Volatile private var oldAudioMode = AudioManager.MODE_NORMAL
    @Volatile private var oldSpeaker = false
    @Volatile private var audioManager: AudioManager? = null
    @Volatile private var onState: ((String) -> Unit)? = null
    @Volatile private var onTranscript: ((String, String, Boolean) -> Unit)? = null
    @Volatile private var onError: ((String) -> Unit)? = null
    private var app: Context? = null
    private var webRtcInitialized = false
    @Volatile private var teardownLatch = CountDownLatch(0)

    @Synchronized
    fun start(
        context: Context,
        userContext: String,
        history: JSONArray,
        state: (String) -> Unit,
        transcript: (String, String, Boolean) -> Unit,
        error: (String) -> Unit
    ) {
        if (running.get()) return
        app = context.applicationContext
        onState = state
        onTranscript = transcript
        onError = error
        running.set(true)
        closedLatch = CountDownLatch(1)
        startedLatch = CountDownLatch(1)
        synchronized(transcriptLock) { userTranscript.setLength(0); assistantTranscript.setLength(0) }
        val previousTeardown = teardownLatch
        notifyState("Connecting to GPT-Live…")
        Thread({
            try { previousTeardown.await(17, TimeUnit.SECONDS) } catch (_: Exception) {}
            if (running.get()) connect(userContext, history)
        }, "Jarvis-GPT-Live").start()
    }

    private fun notifyState(value: String) { main.post { onState?.invoke(value) } }
    private fun fail(message: String) {
        if (!running.getAndSet(false)) return
        val completed = CountDownLatch(1)
        teardownLatch = completed
        Thread({
            try { cleanup() } finally { completed.countDown() }
        }, "Jarvis-live-cleanup").start()
        main.post { onError?.invoke(message) }
    }

    private fun connect(userContext: String, history: JSONArray) {
        try {
            val ctx = app ?: throw IllegalStateException("JARVIS context is unavailable.")
            val auth = GoogleOAuth.sessionToken(ctx)
            if (auth.isBlank()) throw IllegalStateException("पहले JARVIS account में sign in करो; GPT-Live उसी सुरक्षित session से जुड़ेगा।")

            initializeWebRtc(ctx)
            val servers = listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
            )
            val config = PeerConnection.RTCConfiguration(servers).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            }
            val pc = factory?.createPeerConnection(config, observer())
                ?: throw IllegalStateException("WebRTC peer connection नहीं बन पाया।")
            peer = pc

            val source = factory!!.createAudioSource(MediaConstraints())
            audioSource = source
            val track = factory!!.createAudioTrack("jarvis-microphone", source)
            audioTrack = track
            track.setEnabled(true)
            pc.addTrack(track, listOf("jarvis-audio"))

            val events = pc.createDataChannel("oai-events", DataChannel.Init())
                ?: throw IllegalStateException("Realtime event channel नहीं बन पाया।")
            channel = events
            events.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(previousAmount: Long) {}
                override fun onStateChange() {
                    if (events.state() == DataChannel.State.OPEN) notifyState("Live connected · बोलो, JARVIS सुन रहा है")
                }
                override fun onMessage(buffer: DataChannel.Buffer) {
                    if (!buffer.binary) {
                        val bytes = ByteArray(buffer.data.remaining())
                        buffer.data.get(bytes)
                        handleEvent(String(bytes, Charsets.UTF_8))
                    }
                }
            })

            val localSet = CountDownLatch(1)
            var offerSdp = ""
            pc.createOffer(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) {
                    offerSdp = description.description
                    pc.setLocalDescription(object : SdpObserver {
                        override fun onCreateSuccess(description: SessionDescription) {}
                        override fun onSetSuccess() { localSet.countDown() }
                        override fun onCreateFailure(error: String) { localSet.countDown() }
                        override fun onSetFailure(error: String) { localSet.countDown() }
                    }, description)
                }
                override fun onSetSuccess() {}
                override fun onCreateFailure(error: String) { localSet.countDown() }
                override fun onSetFailure(error: String) { localSet.countDown() }
            }, MediaConstraints())
            if (!localSet.await(15, TimeUnit.SECONDS)) throw IllegalStateException("Local WebRTC offer तैयार नहीं हुआ।")
            if (offerSdp.isBlank()) throw IllegalStateException("WebRTC ने खाली SDP offer दिया।")

            val iceReady = CountDownLatch(1)
            iceGatheringLatch = iceReady
            if (peer?.iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE &&
                !iceReady.await(15, TimeUnit.SECONDS)) {
                throw IllegalStateException("Network ICE gathering timed out. Internet connection जाँचो।")
            }

            val finalSdp = pc.localDescription?.description ?: offerSdp
            val openAiKey = Llm.savedKey("openai").ifBlank {
                val active = Llm.load()
                if (active.prov.id == "openai") active.key else ""
            }.trim()
            if (openAiKey.isBlank()) {
                throw IllegalStateException("GPT-Live के लिए Settings > AI Engine में OpenAI API key सेव करो।")
            }
            val result = createServerSession(auth, openAiKey, finalSdp, userContext, history)
            val answer = result.optJSONObject("transport")?.optString("sdp").orEmpty()
            if (answer.isBlank()) throw IllegalStateException("Cloudflare backend से WebRTC SDP answer नहीं मिला।")

            val remoteSet = CountDownLatch(1)
            pc.setRemoteDescription(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) {}
                override fun onSetSuccess() { remoteSet.countDown() }
                override fun onCreateFailure(error: String) { remoteSet.countDown() }
                override fun onSetFailure(error: String) { remoteSet.countDown() }
            }, SessionDescription(SessionDescription.Type.ANSWER, answer))
            if (!remoteSet.await(15, TimeUnit.SECONDS)) throw IllegalStateException("Realtime audio connection पूरा नहीं हुआ।")
            if (!startedLatch.await(20, TimeUnit.SECONDS)) throw IllegalStateException("GPT-Live ने session.started event नहीं भेजा।")
            if (running.get()) notifyState("Listening · GPT-Live 1.2")
        } catch (e: Exception) {
            val raw = e.message ?: "unknown error"
            val message = when {
                raw.contains("OPENAI_API_KEY", true) -> "Cloudflare Worker में OPENAI_API_KEY secret अभी सेट नहीं है।"
                raw.contains("401") || raw.contains("Unauthorized", true) -> "JARVIS login expire है। पहले account में दोबारा sign in करो।"
                raw.contains("429") -> "GPT-Live rate limit पर है। थोड़ी देर बाद कोशिश करो।"
                else -> "GPT-Live connection नहीं बन पाया: $raw"
            }
            fail(message)
        }
    }

    @Volatile private var iceGatheringLatch: CountDownLatch? = null

    private fun initializeWebRtc(ctx: Context) {
        if (factory != null) return
        synchronized(this) {
            if (factory != null) return
            if (!webRtcInitialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(ctx).createInitializationOptions()
                )
                webRtcInitialized = true
            }
            val module = JavaAudioDeviceModule.builder(ctx)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            audioModule = module
            factory = PeerConnectionFactory.builder()
                .setAudioDeviceModule(module)
                .createPeerConnectionFactory()
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager = am
            oldAudioMode = am.mode
            oldSpeaker = am.isSpeakerphoneOn
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = true
        }
    }

    private fun observer() = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            when (state) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> notifyState("Live connected · बोलो")
                PeerConnection.IceConnectionState.FAILED -> fail("WebRTC network connection failed.")
                PeerConnection.IceConnectionState.DISCONNECTED -> notifyState("Live reconnecting…")
                else -> {}
            }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) iceGatheringLatch?.countDown()
        }
        override fun onIceCandidate(candidate: IceCandidate?) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(dataChannel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
            (receiver?.track() as? livekit.org.webrtc.AudioTrack)?.setEnabled(true)
        }
        override fun onTrack(transceiver: RtpTransceiver?) {
            (transceiver?.receiver?.track() as? livekit.org.webrtc.AudioTrack)?.setEnabled(true)
        }
        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            if (newState == PeerConnection.PeerConnectionState.FAILED) fail("Realtime peer connection failed.")
        }
        override fun onStandardizedIceConnectionChange(newState: PeerConnection.IceConnectionState?) {}
        override fun onSelectedCandidatePairChanged(event: CandidatePairChangeEvent?) {}
    }

    private fun createServerSession(token: String, openAiKey: String, sdp: String, context: String, history: JSONArray): JSONObject {
        val connection = (URL(SESSION_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 35000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Cache-Control", "no-store")
        }
        try {
            // The key is sent only over TLS to the authenticated user's Worker and is never persisted.
            val payload = JSONObject().put("sdp", sdp).put("context", context.take(6000))
                .put("history", history).put("openai_api_key", openAiKey)
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val data = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
            if (code !in 200..299) {
                val error = data.optString("error").ifBlank { "HTTP $code" }
                throw IllegalStateException("$error (HTTP $code)")
            }
            if (!data.optBoolean("success")) throw IllegalStateException(data.optString("error", "Session creation failed."))
            return data
        } finally {
            connection.disconnect()
        }
    }

    private fun appendTranscript(role: String, delta: String) {
        if (delta.isEmpty()) return
        val snapshot: String
        synchronized(transcriptLock) {
            val buffer = if (role == "user") userTranscript else assistantTranscript
            if (buffer.isEmpty()) {
                if (role == "user") lastFinalUserTranscript = "" else lastFinalAssistantTranscript = ""
            }
            buffer.append(delta)
            snapshot = buffer.toString()
            val flush = if (role == "user") flushUser else flushAssistant
            main.removeCallbacks(flush)
            main.postDelayed(flush, 2200)
        }
        main.post { onTranscript?.invoke(role, snapshot, false) }
    }

    /** Prefer the provider's completed transcript and suppress duplicate delta/final events. */
    private fun finishTranscript(role: String, authoritativeText: String = "") {
        val flush = if (role == "user") flushUser else flushAssistant
        main.removeCallbacks(flush)
        val value = synchronized(transcriptLock) {
            val buffer = if (role == "user") userTranscript else assistantTranscript
            val fallback = buffer.toString()
            buffer.setLength(0)
            authoritativeText.trim().ifBlank { fallback }.trim()
        }
        if (value.isBlank()) return
        val duplicate = synchronized(transcriptLock) {
            val previous = if (role == "user") lastFinalUserTranscript else lastFinalAssistantTranscript
            if (previous == value) true
            else {
                if (role == "user") lastFinalUserTranscript = value else lastFinalAssistantTranscript = value
                false
            }
        }
        if (!duplicate) main.post { onTranscript?.invoke(role, value, true) }
    }

    private fun flushTranscript(role: String) = finishTranscript(role)

    private fun handleEvent(raw: String, delegationId: String = "") {
        try {
            val event = JSONObject(raw)
            val type = event.optString("type")
            when (type) {
                "session.started" -> {
                    startedLatch.countDown()
                    notifyState("Listening · GPT-Live 1.2")
                }
                "session.closed" -> {
                    flushTranscript("user")
                    flushTranscript("model")
                    closedLatch.countDown()
                    notifyState("Live session closed")
                }
                "session.input_transcript.delta", "conversation.item.input_audio_transcription.delta" -> appendTranscript("user", event.optString("delta"))
                "session.output_transcript.delta", "response.output_audio_transcript.delta", "response.output_text.delta" -> appendTranscript("model", event.optString("delta"))
                "conversation.item.input_audio_transcription.completed" -> {
                    finishTranscript("user", event.optString("transcript"))
                }
                "response.output_audio_transcript.done", "response.output_text.done" -> {
                    finishTranscript("model", event.optString("transcript").ifBlank { event.optString("text") })
                }
                "response.event" -> {
                    val nested = event.optJSONObject("event")
                    if (nested != null) handleEvent(nested.toString(), event.optString("delegation_id"))
                }
                "response.created" -> registerLiveResponse(delegationId, event)
                "response.output_item.done" -> registerLiveFunctionCall(delegationId, event)
                "response.completed", "response.done" -> completeLiveResponse(delegationId, event)
                "error" -> {
                    val message = event.optJSONObject("error")?.optString("message").orEmpty()
                    if (message.isNotBlank()) notifyState("Live warning: $message")
                }
            }
        } catch (_: Exception) {}
    }

    private fun registerLiveResponse(delegationId: String, event: JSONObject) {
        val responseId = event.optJSONObject("response")?.optString("id").orEmpty()
        if (responseId.isBlank()) return
        synchronized(liveToolLock) {
            val key = delegationId.ifBlank { responseId }
            liveResponseDelegations[responseId] = key
            val batch = liveToolBatches.getOrPut(key) { LiveToolBatch() }
            batch.responseId = responseId
        }
    }

    private fun registerLiveFunctionCall(delegationId: String, event: JSONObject) {
        val item = event.optJSONObject("item") ?: return
        if (item.optString("type") != "function_call") return
        val callId = item.optString("call_id").trim()
        val name = item.optString("name").trim()
        if (callId.isBlank() || name.isBlank()) return
        val responseId = event.optString("response_id").ifBlank {
            event.optJSONObject("response")?.optString("id").orEmpty()
        }
        val key = synchronized(liveToolLock) {
            val mapped = liveResponseDelegations[responseId].orEmpty()
            delegationId.ifBlank { mapped.ifBlank { responseId } }
        }
        if (key.isBlank()) {
            notifyState("Live tool call arrived without a response ID.")
            return
        }
        val call = LiveFunctionCall(callId, name, item.optString("arguments", "{}"))
        val accepted = synchronized(liveToolLock) {
            val batch = liveToolBatches.getOrPut(key) { LiveToolBatch(responseId = responseId) }
            if (batch.calls.containsKey(callId)) false else {
                batch.calls[callId] = call
                true
            }
        }
        if (!accepted) return
        Thread({
            val result = try {
                executeLiveFunction(call.name, call.arguments)
            } catch (e: Exception) {
                "Tool failed safely: " + (e.message ?: "unknown error")
            }
            synchronized(liveToolLock) {
                liveToolBatches[key]?.calls?.get(callId)?.output = result.take(12000)
            }
            finishLiveToolBatch(key)
        }, "Jarvis-live-tool").start()
    }

    private fun completeLiveResponse(delegationId: String, event: JSONObject) {
        val responseId = event.optJSONObject("response")?.optString("id")
            ?.takeIf { it.isNotBlank() } ?: event.optString("response_id")
        val key = synchronized(liveToolLock) {
            delegationId.ifBlank { liveResponseDelegations[responseId].orEmpty().ifBlank { responseId } }
        }
        if (key.isBlank()) return
        synchronized(liveToolLock) {
            val batch = liveToolBatches.getOrPut(key) { LiveToolBatch(responseId = responseId) }
            batch.completed = true
        }
        finishLiveToolBatch(key)
    }

    /** Return every local function result before asking the delegated Responses model to continue. */
    private fun finishLiveToolBatch(key: String) {
        val ready = synchronized(liveToolLock) {
            val batch = liveToolBatches[key] ?: return
            if (!batch.completed || batch.calls.values.any { it.output == null }) return
            liveToolBatches.remove(key)
            if (batch.responseId.isNotBlank()) liveResponseDelegations.remove(batch.responseId)
            if (batch.calls.isEmpty()) return
            batch.calls.values.toList()
        }
        val dc = channel
        if (dc == null || dc.state() != DataChannel.State.OPEN) {
            notifyState("Live tool completed, but its result could not be returned to the backend.")
            return
        }
        try {
            for (call in ready) {
                val resultEvent = JSONObject()
                    .put("type", "response.item.create")
                    .put("event_id", "jarvis_tool_result_" + System.nanoTime())
                    .put("item", JSONObject()
                        .put("type", "function_call_output")
                        .put("call_id", call.callId)
                        .put("output", call.output.orEmpty()))
                if (!dc.send(DataChannel.Buffer(ByteBuffer.wrap(resultEvent.toString().toByteArray(Charsets.UTF_8)), false))) {
                    throw IllegalStateException("Could not send a live tool result.")
                }
            }
            val continueEvent = JSONObject()
                .put("type", "response.create")
                .put("event_id", "jarvis_continue_" + System.nanoTime())
            if (!dc.send(DataChannel.Buffer(ByteBuffer.wrap(continueEvent.toString().toByteArray(Charsets.UTF_8)), false))) {
                throw IllegalStateException("Could not continue the delegated response.")
            }
        } catch (e: Exception) {
            notifyState("Live tool result delivery failed: " + (e.message ?: "unknown error"))
        }
    }

    private fun executeLiveFunction(name: String, rawArguments: String): String {
        val args = try { JSONObject(rawArguments) } catch (_: Exception) { JSONObject() }
        return when (name) {
            "execute_phone_task" -> {
                val goal = args.optString("goal").trim()
                if (goal.isBlank()) "No phone task was supplied."
                else {
                    val previousBusy = Brain.busy
                    try { Agent.run(goal) } finally { Brain.busy = previousBusy }
                }
            }
            "remember_user_fact" -> {
                val key = args.optString("key").trim()
                val value = args.optString("value").trim()
                if (key.isBlank() || value.isBlank()) "Memory was not saved: both key and value are required."
                else {
                    JarvisMemory.remember(app ?: throw IllegalStateException("App context unavailable."), key, value)
                    "Saved the requested memory fact."
                }
            }
            "search_gmail", "search_drive_files", "list_calendar_events",
            "list_github_repositories", "list_github_issues" ->
                Brain.executeConnectorReadTool(name, rawArguments)
            else -> "Unsupported live function: $name"
        }
    }

    /** Cancel the active assistant response without tearing down the live audio session. */
    fun interrupt() {
        val dc = channel ?: return
        if (!running.get() || dc.state() != DataChannel.State.OPEN) return
        val event = JSONObject()
            .put("type", "response.cancel")
            .put("event_id", "jarvis_interrupt_" + System.nanoTime())
        val sent = try {
            dc.send(DataChannel.Buffer(ByteBuffer.wrap(event.toString().toByteArray(Charsets.UTF_8)), false))
        } catch (_: Exception) { false }
        if (sent) notifyState("Assistant response interrupted.")
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        val completed = CountDownLatch(1)
        teardownLatch = completed
        val dc = channel
        Thread({
            try {
                if (dc?.state() == DataChannel.State.OPEN) {
                    dc.send(DataChannel.Buffer(ByteBuffer.wrap("""{"type":"session.close"}""".toByteArray()), false))
                    closedLatch.await(15, TimeUnit.SECONDS)
                }
            } catch (_: Exception) {}
            try { cleanup() } finally { completed.countDown() }
        }, "Jarvis-live-stop").start()
    }

    @Synchronized private fun cleanup() {
        synchronized(liveToolLock) {
            liveToolBatches.clear()
            liveResponseDelegations.clear()
        }
        main.removeCallbacks(flushUser)
        main.removeCallbacks(flushAssistant)
        flushTranscript("user")
        flushTranscript("model")
        try { channel?.unregisterObserver() } catch (_: Exception) {}
        try { channel?.close() } catch (_: Exception) {}
        channel = null
        try { peer?.close() } catch (_: Exception) {}
        try { peer?.dispose() } catch (_: Exception) {}
        peer = null
        try { audioTrack?.setEnabled(false); audioTrack?.dispose() } catch (_: Exception) {}
        audioTrack = null
        try { audioSource?.dispose() } catch (_: Exception) {}
        audioSource = null
        try { factory?.dispose() } catch (_: Exception) {}
        factory = null
        try { audioModule?.release() } catch (_: Exception) {}
        audioModule = null
        try {
            audioManager?.mode = oldAudioMode
            audioManager?.isSpeakerphoneOn = oldSpeaker
        } catch (_: Exception) {}
        audioManager = null
    }
}