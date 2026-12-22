package com.vishu.jarvis2

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Live web discovery plus a bounded read of the best matching pages.
 * Search results are untrusted; a page is marked analyzed only after its HTML is fetched.
 */
object WebsiteSearch {
    private data class Source(
        val title: String,
        val url: String,
        var description: String,
        var excerpt: String = "",
        var status: String = "found"
    ) {
        fun json(): JSONObject {
            val host = try { Uri.parse(url).host.orEmpty().removePrefix("www.") } catch (_: Exception) { "" }
            return JSONObject()
                .put("title", title)
                .put("url", url)
                .put("domain", host)
                .put("description", description)
                .put("excerpt", excerpt)
                .put("status", status)
        }
    }

    fun search(query: String, onUpdate: (String) -> Unit = {}): String {
        val q = query.trim()
        if (q.isBlank()) return ""
        publish(onUpdate, q, "searching", emptyList())
        val endpoint = URL("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(q, "UTF-8"))
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9,hi;q=0.8")
        }
        val sources = try {
            if (connection.responseCode !in 200..299) {
                publish(onUpdate, q, "error", emptyList())
                return "वेब खोज अभी उपलब्ध नहीं है। थोड़ी देर बाद फिर कोशिश करें।"
            }
            val html = connection.inputStream.bufferedReader().use { it.readText().take(1_500_000) }
            val anchors = Regex("(?is)<a(?=[^>]*class=[\\\"'][^\\\"']*result__a)(?=[^>]*href=[\\\"']([^\\\"']+)[\\\"'])[^>]*>(.*?)</a>")
            anchors.findAll(html).take(5).mapNotNull { match ->
                val rawHref = match.groupValues[1].replace("&amp;", "&")
                val title = clean(match.groupValues[2])
                val target = try {
                    if (rawHref.startsWith("//")) Uri.parse("https:$rawHref").getQueryParameter("uddg")
                    else if (rawHref.startsWith("/l/")) Uri.parse("https://duckduckgo.com$rawHref").getQueryParameter("uddg")
                    else rawHref
                } catch (_: Exception) { rawHref }
                val safe = try {
                    Uri.parse(target ?: "").takeIf {
                        it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null
                    }?.toString()
                } catch (_: Exception) { null }
                if (title.isBlank() || safe.isNullOrBlank()) null else {
                    val tail = html.substring(match.range.last + 1, minOf(html.length, match.range.last + 1200))
                    val snippetHtml = Regex("(?is)class=[\\\"'][^\\\"']*result__snippet[^\\\"']*[\\\"'][^>]*>(.*?)</(?:a|div)>")
                        .find(tail)?.groupValues?.get(1).orEmpty()
                    Source(title, safe, clean(snippetHtml).ifBlank { "Open the page to inspect its details." })
                }
            }.distinctBy { it.url }.toList()
        } finally {
            connection.disconnect()
        }

        if (sources.isEmpty()) {
            publish(onUpdate, q, "done", emptyList())
            return "इस खोज के लिए कोई वेब परिणाम नहीं मिला।"
        }

        publish(onUpdate, q, "reading", sources)
        val research = StringBuilder("Live web search results for: ").append(q).append("\n")
        sources.forEachIndexed { index, source ->
            if (index < 3) {
                source.status = "reading"
                publish(onUpdate, q, "reading", sources)
                val page = readPage(source.url)
                if (!page.isNullOrBlank()) {
                    val pageTitle = Regex("(?is)<title[^>]*>(.*?)</title>").find(page)?.groupValues?.get(1)?.let(::clean).orEmpty()
                    val metaDescription = Regex("(?is)<meta[^>]+(?:name|property)=[\\\"'](?:description|og:description)[\\\"'][^>]+content=[\\\"'](.*?)[\\\"'][^>]*>")
                        .find(page)?.groupValues?.get(1)?.let(::clean).orEmpty()
                    val body = page
                        .replace(Regex("(?is)<(script|style|noscript|svg|nav|footer|header)[^>]*>.*?</\\1>"), " ")
                        .replace(Regex("(?is)<[^>]+>"), " ")
                        .let(::clean)
                    if (source.title.isBlank() && pageTitle.isNotBlank()) source.title = pageTitle
                    if (metaDescription.isNotBlank()) source.description = metaDescription.take(320)
                    source.excerpt = body.take(1800)
                    source.status = if (source.excerpt.length > 80) "analyzed" else "read"
                } else {
                    source.status = "unavailable"
                }
                publish(onUpdate, q, "reading", sources)
            }
            research.append("\nSITE: ").append(source.title)
                .append("\nURL: ").append(source.url)
                .append("\nDESC: ").append(source.description)
            if (source.excerpt.isNotBlank()) research.append("\nPAGE CONTENT: ").append(source.excerpt)
            else research.append("\nPAGE CONTENT: Page content could not be fetched; use only the search-result description.")
            research.append("\n")
        }
        publish(onUpdate, q, "done", sources)
        val analyzed = sources.count { it.status == "analyzed" || it.status == "read" }
        research.append("\nPages actually opened and read: ").append(analyzed)
            .append(" of ").append(minOf(3, sources.size)).append(". Do not claim to have read pages marked unavailable.")
        return research.toString()
    }

    private fun readPage(link: String): String? {
        val connection = try { URL(link).openConnection() as HttpURLConnection } catch (_: Exception) { return null }
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 6500
            connection.readTimeout = 6500
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            if (connection.responseCode !in 200..299) return null
            val type = connection.contentType.orEmpty()
            if (type.isNotBlank() && !type.contains("html", true) && !type.contains("text/plain", true)) return null
            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(8192)
                while (out.length < 600_000) {
                    val count = reader.read(buffer, 0, minOf(buffer.size, 600_000 - out.length))
                    if (count <= 0) break
                    out.append(buffer, 0, count)
                }
                out.toString()
            }
        } catch (_: Exception) { null }
        finally { connection.disconnect() }
    }

    private fun publish(callback: (String) -> Unit, query: String, status: String, sources: List<Source>) {
        val array = JSONArray()
        sources.forEach { array.put(it.json()) }
        val event = JSONObject().put("query", query).put("status", status)
            .put("sources", array)
            .put("analyzed", sources.count { it.status == "analyzed" || it.status == "read" })
        try { callback(event.toString()) } catch (_: Exception) {}
    }

    private fun clean(value: String): String = value
        .replace(Regex("(?is)<script.*?</script>|<style.*?</style>"), " ")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("\\s+"), " ").trim()
}
