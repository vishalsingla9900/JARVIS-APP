package com.vishu.jarvis2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Talks to the AI. Works with Claude, OpenAI (ChatGPT) and Gemini, each with its own saved key.
 * Call AiRouter.configure(context, "claude", "YOUR_KEY") once per AI you want to use.
 * The last configured AI becomes the active one; switch later by voice ("gemini use karo").
 */
object AiRouter {
    private const val PREF = "jarvis_ai"

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** provider: "claude", "openai" or "gemini". Leave model empty to use the default. */
    fun configure(ctx: Context, provider: String, key: String, model: String = "") {
        val p = provider.lowercase().trim()
        sp(ctx).edit()
            .putString("provider", p)
            .putString("key_$p", ApiKeyVault.protect(key.trim()))
            .putString("model", model.trim())
            .apply()
        syncActiveLlm(ctx, p, key.trim(), model)
    }

    fun provider(ctx: Context): String = sp(ctx).getString("provider", "claude") ?: "claude"

    /** Saved key of one AI (also reads a key saved by the older version of this file). */
    fun keyFor(ctx: Context, p: String): String {
        val s = sp(ctx)
        val stored = s.getString("key_$p", "") ?: ""
        if (stored.isNotBlank()) {
            val clear = ApiKeyVault.reveal(stored)
            if (!stored.startsWith("enc:v1:")) s.edit().putString("key_$p", ApiKeyVault.protect(clear)).apply()
            return clear
        }
        val old = s.getString("key", "") ?: ""
        if (old.isNotBlank() && provider(ctx) == p) {
            val clear = ApiKeyVault.reveal(old)
            s.edit().putString("key_$p", ApiKeyVault.protect(clear)).remove("key").apply()
            return clear
        }
        return ""
    }

    fun hasKeyFor(ctx: Context, p: String): Boolean = keyFor(ctx, p).isNotBlank()

    fun hasKey(ctx: Context): Boolean = hasKeyFor(ctx, provider(ctx))

    /** Switches the active AI. Returns false if that AI has no key saved. */
    fun setProvider(ctx: Context, p: String): Boolean {
        if (!hasKeyFor(ctx, p)) return false
        sp(ctx).edit().putString("provider", p).putString("model", "").apply()
        syncActiveLlm(ctx, p, keyFor(ctx, p), "")
        return true
    }

    private fun defaultModel(p: String): String = when (p) {
        "openai" -> "gpt-6.3-astra"
        "gemini" -> Llm.byId("gemini").model
        else -> Llm.byId("anthropic").model
    }

    /** Keep the settings editor and the live conversation engine on the same provider, model and encrypted keys. */
    private fun syncActiveLlm(ctx: Context, active: String, activeKey: String, selectedModel: String) {
        val prefs = ctx.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
        val activeId = if (active == "claude") "anthropic" else active
        val activeProvider = Llm.byId(activeId)
        val edit = prefs.edit()
            .putString("prov", activeId)
            .putString("base", activeProvider.base)
            .putString("model", selectedModel.trim().ifBlank { defaultModel(active) })
        for (oldId in listOf("gemini", "openai", "claude")) {
            val saved = if (oldId == active) activeKey else keyFor(ctx, oldId)
            if (saved.isNotBlank()) {
                val id = if (oldId == "claude") "anthropic" else oldId
                edit.putString("key_$id", ApiKeyVault.protect(saved))
            }
        }
        if (activeKey.isNotBlank()) {
            val protected = ApiKeyVault.protect(activeKey)
            edit.putString("key", protected).putString("key_$activeId", protected)
        }
        edit.apply()
    }

    /** A stronger (slower) model for the "smart AI" command, or null if none is set for this AI. */
    fun smartModel(p: String): String? = when (p) {
        "claude" -> "claude-sonnet-5-5"
        "openai" -> "gpt-6.3-astra"
        else -> null
    }

    fun model(ctx: Context): String {
        val active = provider(ctx)
        val m = sp(ctx).getString("model", "") ?: ""
        if (active == "openai" && !sp(ctx).getBoolean("gpt63_default_migrated", false)) {
            val upgraded = if (m.isBlank() || m in listOf("gpt-4o-mini", "gpt-6.2-sol")) defaultModel(active) else m
            sp(ctx).edit().putBoolean("gpt63_default_migrated", true).putString("model", upgraded).apply()
            syncActiveLlm(ctx, active, keyFor(ctx, active), upgraded)
            return upgraded
        }
        return m.ifBlank { defaultModel(active) }
    }

    fun setModel(ctx: Context, m: String) {
        val active = provider(ctx)
        sp(ctx).edit().putString("model", m.trim()).apply()
        syncActiveLlm(ctx, active, keyFor(ctx, active), m)
    }

    fun webSearch(ctx: Context): Boolean = sp(ctx).getBoolean("web", false)

    /** Claude only: lets the AI search the web for fresh answers. */
    fun setWebSearch(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean("web", on).apply()
    }

    /** Blocking call: run it on a background thread. Throws if there is no key or the network fails. */
    fun raw(ctx: Context, prompt: String, system: String? = null): String {
        val prov = provider(ctx)
        val key = keyFor(ctx, prov)
        if (key.isBlank()) throw IllegalStateException("API key नहीं डाली")
        val model = model(ctx)
        val web = sp(ctx).getBoolean("web", false)

        val text = when (prov) {
            "openai" -> openai(key, model, prompt, system)
            "gemini" -> gemini(key, model, prompt, system)
            else -> claude(key, model, prompt, system, web)
        }
        if (text.isBlank()) throw RuntimeException("खाली जवाब आया")
        return text.trim()
    }

    private fun claude(key: String, model: String, prompt: String, system: String?, web: Boolean): String {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        if (!system.isNullOrBlank()) body.put("system", system)
        if (web) {
            body.put("tools", JSONArray().put(JSONObject().put("type", "web_search_20250305").put("name", "web_search")))
        }
        val resp = post(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
            body.toString()
        )
        val arr = JSONObject(resp).getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val b = arr.getJSONObject(i)
            if (b.optString("type") == "text") sb.append(b.optString("text"))
        }
        return sb.toString()
    }

    private fun openai(key: String, model: String, prompt: String, system: String?): String {
        val msgs = JSONArray()
        if (!system.isNullOrBlank()) msgs.put(JSONObject().put("role", "system").put("content", system))
        msgs.put(JSONObject().put("role", "user").put("content", prompt))
        val body = JSONObject().put("model", model).put("messages", msgs)
        val resp = post(
            "https://api.openai.com/v1/chat/completions",
            mapOf("Authorization" to "Bearer $key"),
            body.toString()
        )
        return JSONObject(resp).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").optString("content")
    }

    private fun gemini(key: String, model: String, prompt: String, system: String?): String {
        val body = JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
        if (!system.isNullOrBlank()) {
            body.put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
            )
        }
        val resp = post(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key),
            body.toString()
        )
        val parts = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString()
    }

    private fun post(url: String, headers: Map<String, String>, body: String): String {
        val endpoint = URL(url)
        require(endpoint.protocol.equals("https", true)) { "Blocked insecure HTTP request. Use an HTTPS API endpoint." }
        require(endpoint.userInfo == null) { "Credentials are not allowed inside API URLs." }
        val c = endpoint.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.requestMethod = "POST"
            c.connectTimeout = 12000
            c.readTimeout = 30000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(4096)
                while (out.length < 1_000_000) {
                    val count = reader.read(buffer, 0, minOf(buffer.size, 1_000_000 - out.length))
                    if (count < 0) break
                    out.append(buffer, 0, count)
                }
                out.toString()
            } ?: ""
            if (code in 300..399) throw RuntimeException("API endpoint attempted an unexpected redirect; request blocked.")
            if (code !in 200..299) throw RuntimeException("API request failed (HTTP $code). Check the provider, model, and API key.")
            return text
        } finally {
            c.disconnect()
        }
    }
}

/**
 * ONE entry point for the whole app:
 *
 *   Jarvis.start(this) { reply -> speak(reply) }                 // once, e.g. in onCreate
 *   Jarvis.handle(this, spokenText) { reply -> speak(reply) }    // for everything the user says
 *
 * Order: phone commands -> multi-step screen agent -> normal AI chat (with memory and personality).
 */
object Jarvis {

    private const val INTENT_SYSTEM = """Classify the user's current request using its meaning and recent conversation context.
Return only one JSON object: {"route":"conversation"} or {"route":"phone_task","task":"complete natural-language task"}.
Use phone_task only when the user is asking the assistant to perform an action on this Android device or inside an installed app. This includes multi-step app workflows and follow-up instructions referring to an unfinished phone task.
Use conversation for questions, explanations, brainstorming, writing, and discussion about apps or devices when no action on the phone is requested.
Do not classify by exact keywords or fixed example phrases. Interpret paraphrases, Hindi, Hinglish, English, speech-recognition errors, and contextual references semantically. Preserve the user's exact message content and resolve only unambiguous references from the supplied context. Never invent missing recipients, content, targets, or permissions."""

    /** Call once. [speak] is used for background results (routines, battery suggestion). */
    fun start(ctx: Context, speak: (String) -> Unit) {
        Brain.init(ctx)
        PhoneCommands.onAsyncReply = speak
        ProactiveWatcher.start(ctx, speak)
    }

    /** Handles one spoken/typed message. Safe to call from the main thread. */
    fun handle(ctx: Context, text: String, onReply: (String) -> Unit) {
        val app = ctx.applicationContext
        if (!Brain::app.isInitialized) Brain.init(app)
        Thread {
            val reply = try {
                process(app, text)
            } catch (e: Exception) {
                "कुछ गड़बड़ हो गई: " + (e.message ?: "")
            }
            if (reply != null) onReply(reply)
        }.start()
    }

    private fun classifyPhoneTask(ctx: Context, text: String): String? {
        val assistantId = AssistantProfiles.activeId(ctx)
        val memory = JarvisMemory.promptContext(ctx, assistantId, text).take(8000)
        val prompt = "RECENT CONVERSATION CONTEXT:\\n" + memory +
            "\\nCURRENT USER REQUEST:\\n" + text
        val raw = AiRouter.raw(ctx, prompt, INTENT_SYSTEM)
        val parsed = Llm.parse(raw) ?: return null
        if (!parsed.optString("route").equals("phone_task", true)) return null
        return parsed.optString("task").trim().ifBlank { text }
    }

    private fun process(ctx: Context, text: String): String? {
        PhoneCommands.run(ctx, text)?.let {
            JarvisMemory.addTurn(ctx, text, it)
            return it
        }
        JarvisMemory.learnFrom(ctx, text)

        if (!AiRouter.hasKey(ctx)) {
            return "इस काम के लिए AI की API key चाहिए। Settings में API key जोड़ो।"
        }

        val phoneTask = try { classifyPhoneTask(ctx, text) } catch (_: Exception) { null }
        if (phoneTask != null) {
            if (JarvisService.i == null) {
                val blocked = "इस काम के लिए Phone control / Accessibility सेवा चालू करनी होगी।"
                JarvisMemory.addTurn(ctx, text, blocked)
                return blocked
            }
            val previousBusy = Brain.busy
            val result = try {
                Agent.run(phoneTask)
            } finally {
                Brain.busy = previousBusy
            }
            JarvisMemory.addTurn(ctx, text, result)
            return result
        }

        val assistantId = AssistantProfiles.activeId(ctx)
        val prompt = JarvisMemory.promptContext(ctx, assistantId, text) + "\\nUser: " + text
        val system = AssistantProfiles.roleHint(assistantId) + "\\n" + JarvisPersona.system(ctx, assistantId)
        val reply = AiRouter.raw(ctx, prompt, system)
        JarvisMemory.addTurn(ctx, text, reply)
        return reply
    }
}
