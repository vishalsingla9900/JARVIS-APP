package com.vishu.jarvis2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Durable, authenticated cloud archive for chat turns.
 * The visible chat is intentionally reset when a new app session starts;
 * archived sessions remain in Cloudflare D1 and are never auto-restored.
 */
object ConversationSync {
    private const val BASE = "https://jarvis-auth-api.vishal1604422.workers.dev"
    private const val ACTIVE = "conversation_active_id"
    private const val QUEUE = "conversation_sync_queue"
    private val executor = Executors.newSingleThreadExecutor()
    private val lock = Any()

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)

    fun startNewSession(ctx: Context) {
        val id = UUID.randomUUID().toString()
        prefs(ctx).edit()
            .putString(ACTIVE, id)
            .putInt(sequenceKey(id), 0)
            .apply()
        executor.execute { flush(ctx.applicationContext, id) }
    }

    fun appendMessage(ctx: Context, role: String, content: String) {
        if (role !in listOf("user", "model") || content.isBlank()) return
        val app = ctx.applicationContext
        val p = prefs(app)
        val id = p.getString(ACTIVE, "").orEmpty()
        if (id.isBlank()) return
        synchronized(lock) {
            val seq = p.getInt(sequenceKey(id), 0) + 1
            val queue = readQueue(p)
            queue.put(JSONObject()
                .put("conversation_id", id)
                .put("sequence", seq)
                .put("role", role)
                .put("content", content.take(15000))
                .put("created_at", System.currentTimeMillis()))
            p.edit()
                .putInt(sequenceKey(id), seq)
                .putString(QUEUE, queue.toString())
                .apply()
        }
        executor.execute { flush(app, id) }
    }

    private fun sequenceKey(id: String) = "conversation_sequence_$id"

    private fun readQueue(p: android.content.SharedPreferences): JSONArray =
        try { JSONArray(p.getString(QUEUE, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }

    private fun flush(ctx: Context, preferredId: String) {
        val token = GoogleOAuth.sessionToken(ctx)
        if (token.isBlank()) return
        while (true) {
            val item = synchronized(lock) {
                readQueue(prefs(ctx)).optJSONObject(0)?.let { JSONObject(it.toString()) }
            } ?: return
            val id = item.optString("conversation_id")
            if (id.isBlank()) return
            if (!request(ctx, "/conversations", token, JSONObject().put("id", id))) return
            if (!request(ctx, "/conversations/message", token, item)) return
            synchronized(lock) {
                val p = prefs(ctx)
                val queue = readQueue(p)
                val first = queue.optJSONObject(0)
                if (first != null &&
                    first.optString("conversation_id") == item.optString("conversation_id") &&
                    first.optInt("sequence") == item.optInt("sequence")) {
                    val remaining = JSONArray()
                    for (i in 1 until queue.length()) remaining.put(queue.get(i))
                    p.edit().putString(QUEUE, remaining.toString()).apply()
                }
            }
        }
    }

    private fun request(ctx: Context, path: String, token: String, body: JSONObject): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $token")
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            status in 200..299 && JSONObject(response).optBoolean("success", false)
        } catch (_: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }
}
