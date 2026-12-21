package com.vishu.jarvis2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object GitHubConnectorApi {
    private fun call(context: Context, path: String, method: String = "GET", body: JSONObject? = null, callback: (Boolean, JSONObject) -> Unit) {
        val token = ConnectorHub.githubToken(context)
        Thread {
            var ok = false
            var data = JSONObject()
            try {
                val c = (URL("https://api.github.com" + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    setRequestProperty("Authorization", "Bearer " + token)
                    if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json") }
                }
                if (body != null) c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                val raw = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                data = when {
                    raw.startsWith("[") -> JSONObject().put("items", JSONArray(raw))
                    raw.startsWith("{") -> JSONObject(raw)
                    else -> JSONObject().put("error", raw)
                }
                ok = code in 200..299
                if (!ok) data.put("httpStatus", code)
                c.disconnect()
            } catch (e: Exception) { data = JSONObject().put("error", e.message ?: "GitHub request failed") }
            (context as? android.app.Activity)?.runOnUiThread { callback(ok, data) } ?: callback(ok, data)
        }.start()
    }

    fun validate(context: Context, token: String, callback: (Boolean, String) -> Unit) {
        Thread {
            var ok = false
            var login = ""
            try {
                val c = (URL("https://api.github.com/user").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 12000; readTimeout = 12000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Authorization", "Bearer " + token.trim())
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
                if (c.responseCode in 200..299) {
                    val data = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    login = data.optString("login")
                    ok = login.isNotBlank()
                }
                c.disconnect()
            } catch (_: Exception) {}
            (context as? android.app.Activity)?.runOnUiThread { callback(ok, login) } ?: callback(ok, login)
        }.start()
    }

    fun repos(context: Context, callback: (Boolean, JSONArray) -> Unit) {
        call(context, "/user/repos?sort=updated&per_page=20&visibility=all") { ok, data ->
            callback(ok, data.optJSONArray("items") ?: JSONArray())
        }
    }

    fun issues(context: Context, repo: String, callback: (Boolean, JSONArray) -> Unit) {
        val parts = repo.trim().split("/")
        if (parts.size != 2) { callback(false, JSONArray()); return }
        val owner = URLEncoder.encode(parts[0], "UTF-8")
        val name = URLEncoder.encode(parts[1], "UTF-8")
        call(context, "/repos/$owner/$name/issues?state=open&per_page=20") { ok, data ->
            callback(ok, data.optJSONArray("items") ?: JSONArray())
        }
    }

    fun createIssue(context: Context, repo: String, title: String, body: String, callback: (Boolean, JSONObject) -> Unit) {
        val parts = repo.trim().split("/")
        if (parts.size != 2 || title.isBlank()) { callback(false, JSONObject().put("error", "Use owner/repo and a title.")); return }
        val owner = URLEncoder.encode(parts[0], "UTF-8")
        val name = URLEncoder.encode(parts[1], "UTF-8")
        call(context, "/repos/$owner/$name/issues", "POST", JSONObject().put("title", title).put("body", body), callback)
    }
}
