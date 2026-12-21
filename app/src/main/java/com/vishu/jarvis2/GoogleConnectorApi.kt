package com.vishu.jarvis2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Authenticated-by-device Google API adapter. OAuth tokens stay in Cloudflare D1,
 * encrypted at rest; the Android client only receives connector data.
 */
object GoogleConnectorApi {
    private const val BASE = "https://jarvis-auth-api.vishal1604422.workers.dev"

    private fun request(
        context: Context,
        path: String,
        method: String = "GET",
        payload: JSONObject? = null,
        callback: (Boolean, JSONObject) -> Unit
    ) {
        val app = context.applicationContext
        val deviceId = GoogleOAuth.connectorDeviceId(app)
        Thread {
            var ok = false
            var result = JSONObject()
            try {
                val url = URL(BASE + path + if (path.contains("?")) "&device_id=$deviceId" else "?device_id=$deviceId")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Authorization", "Bearer " + GoogleOAuth.sessionToken(app))
                    if (payload != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                    }
                }
                if (payload != null) connection.outputStream.use {
                    it.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
                val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                result = if (body.isBlank()) JSONObject() else JSONObject(body)
                ok = connection.responseCode in 200..299 && result.optBoolean("success", false)
                connection.disconnect()
            } catch (e: Exception) {
                result = JSONObject().put("error", e.message ?: "Google connector request failed")
            }
            (context as? android.app.Activity)?.runOnUiThread { callback(ok, result) }
                ?: callback(ok, result)
        }.start()
    }

    fun gmailMessages(context: Context, query: String = "in:inbox", callback: (Boolean, JSONArray) -> Unit) {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        request(context, "/connectors/google/gmail/messages?q=$q") { ok, data ->
            callback(ok, data.optJSONArray("messages") ?: JSONArray())
        }
    }

    fun sendGmail(context: Context, to: String, subject: String, body: String, callback: (Boolean, JSONObject) -> Unit) {
        request(context, "/connectors/google/gmail/send", "POST",
            JSONObject().put("to", to).put("subject", subject).put("body", body), callback)
    }

    fun driveFiles(context: Context, query: String = "", callback: (Boolean, JSONArray) -> Unit) {
        val q = if (query.isBlank()) "" else "&q=" + java.net.URLEncoder.encode(query, "UTF-8")
        request(context, "/connectors/google/drive/files?page_size=30$q") { ok, data ->
            callback(ok, data.optJSONArray("files") ?: JSONArray())
        }
    }

    fun calendarEvents(context: Context, callback: (Boolean, JSONArray) -> Unit) {
        request(context, "/connectors/google/calendar/events?max_results=30") { ok, data ->
            callback(ok, data.optJSONArray("events") ?: JSONArray())
        }
    }
}
