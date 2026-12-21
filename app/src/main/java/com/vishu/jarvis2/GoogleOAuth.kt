package com.vishu.jarvis2

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

object GoogleOAuth {
    private const val BASE = "https://jarvis-auth-api.vishal1604422.workers.dev"
    private const val PREFS = "j"
    private const val DEVICE_KEY = "google_device_id"
    private const val CONNECTED_KEY = "google_connected_email"

    private fun deviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(DEVICE_KEY, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(DEVICE_KEY, created).apply()
        return created
    }

    fun connectedEmail(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(CONNECTED_KEY, "").orEmpty()

    fun start(context: Context) {
        val uri = Uri.parse("$BASE/oauth/google/start").buildUpon()
            .appendQueryParameter("device_id", deviceId(context))
            .build()
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }

    fun refresh(context: Context, callback: (Boolean, String?) -> Unit) {
        val app = context.applicationContext
        val id = deviceId(app)
        Thread {
            var connected = false
            var email: String? = null
            try {
                val url = URL("$BASE/google/status?device_id=$id")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
                }
                val body = (if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream)
                    .bufferedReader().use { it.readText() }
                connection.disconnect()
                val data = JSONObject(body)
                connected = data.optBoolean("connected", false)
                email = data.optString("email").takeIf { it.isNotBlank() && it != "null" }
            } catch (_: Exception) {
                connected = false
            }
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(CONNECTED_KEY, if (connected) email.orEmpty() else "")
                .apply()
            (context as? android.app.Activity)?.runOnUiThread { callback(connected, email) }
        }.start()
    }
}
