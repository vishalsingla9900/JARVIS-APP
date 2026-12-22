package com.vishu.jarvis2

import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Small live web-search adapter. Search results are untrusted discovery data:
 * callers must label them as results, never as verified official sites.
 */
object WebsiteSearch {
    fun search(query: String): String {
        val q = query.trim()
        if (q.isBlank()) return ""
        val endpoint = URL("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8"))
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9,hi;q=0.8")
        }
        try {
            if (connection.responseCode !in 200..299) return ""
            val html = connection.inputStream.bufferedReader().use { it.readText().take(1_500_000) }
            val anchors = Regex("(?is)<a(?=[^>]*class=[\\\"'][^\\\"']*result__a)(?=[^>]*href=[\\\"']([^\\\"']+)[\\\"'])[^>]*>(.*?)</a>")
            val results = anchors.findAll(html).take(5).mapNotNull { match ->
                val rawHref = match.groupValues[1].replace("&amp;", "&")
                val rawTitle = match.groupValues[2]
                val title = clean(rawTitle)
                val target = try {
                    if (rawHref.startsWith("//")) Uri.parse("https:$rawHref").getQueryParameter("uddg")
                    else if (rawHref.startsWith("/l/")) Uri.parse("https://duckduckgo.com$rawHref").getQueryParameter("uddg")
                    else rawHref
                } catch (_: Exception) { rawHref }
                val safe = try { Uri.parse(target ?: "").takeIf { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }?.toString() } catch (_: Exception) { null }
                if (title.isBlank() || safe.isNullOrBlank()) null else {
                    val tail = html.substring(match.range.last + 1, minOf(html.length, match.range.last + 1200))
                    val snippetHtml = Regex("(?is)class=[\\\"'][^\\\"']*result__snippet[^\\\"']*[\\\"'][^>]*>(.*?)</(?:a|div)>").find(tail)?.groupValues?.get(1).orEmpty()
                    val snippet = clean(snippetHtml).ifBlank { "Open this search result to view the website and its details." }
                    Triple(title, safe, snippet)
                }
            }.toList()
            if (results.isEmpty()) return "मुझे इस खोज के लिए कोई भरोसेमंद वेबसाइट परिणाम नहीं मिला।"
            return results.joinToString("\\n\\n") { (title, link, snippet) ->
                "SITE: $title\\nURL: $link\\nDESC: $snippet"
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun clean(value: String): String = value
        .replace(Regex("(?is)<script.*?</script>|<style.*?</style>"), " ")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("\\s+"), " ").trim()
}
