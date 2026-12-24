package com.vishu.jarvis2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * On-device memory partitioned by assistant profile. JARVIS and NOVA use
 * different preference files, so facts and recent turns never cross-contaminate.
 */
object JarvisMemory {
    private const val LEGACY_PREF = "jarvis_memory"
    private const val FACTS = "facts"
    private const val TURNS = "turns"
    private const val MAX_TURNS = 5000
    private const val MAX_TURN_CHARS = 15000
    private const val MAX_FACTS = 60
    private const val ENABLED = "memory_enabled"

    private fun validId(id: String) = if (id == AssistantProfiles.SECONDARY) AssistantProfiles.SECONDARY else AssistantProfiles.PRIMARY
    private fun sp(ctx: Context, assistantId: String = AssistantProfiles.activeId(ctx)) =
        ctx.applicationContext.getSharedPreferences("jarvis_memory_${validId(assistantId)}", Context.MODE_PRIVATE)

    /** One-time migration of the former shared memory into the primary JARVIS profile. */
    @Synchronized
    private fun migrateLegacy(ctx: Context, assistantId: String) {
        if (validId(assistantId) != AssistantProfiles.PRIMARY) return
        val target = sp(ctx, AssistantProfiles.PRIMARY)
        val legacy = ctx.applicationContext.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
        if (!target.getBoolean("legacy_migrated", false)) {
            val edit = target.edit()
            legacy.getString(FACTS, null)?.let { edit.putString(FACTS, ApiKeyVault.protect(it)) }
            legacy.getString(TURNS, null)?.let { edit.putString(TURNS, ApiKeyVault.protect(it)) }
            if (legacy.contains(ENABLED)) edit.putBoolean(ENABLED, legacy.getBoolean(ENABLED, true))
            edit.putBoolean("legacy_migrated", true).apply()
        }
        // Older Brain builds kept a small JSON-array memory in the shared "j" preferences.
        val appPrefs = ctx.applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
        if (!appPrefs.getBoolean("legacy_brain_memory_migrated", false)) {
            val oldMem = try { JSONArray(appPrefs.getString("mem", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            if (oldMem.length() > 0) {
                val facts = try { JSONObject(ApiKeyVault.reveal(target.getString(FACTS, "") ?: "").ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
                for (i in 0 until oldMem.length()) {
                    val value = oldMem.optString(i).trim()
                    if (value.isNotEmpty()) facts.put("legacy_note_${i + 1}", value.take(200))
                }
                target.edit().putString(FACTS, ApiKeyVault.protect(facts.toString())).apply()
            }
            appPrefs.edit().remove("mem").putBoolean("legacy_brain_memory_migrated", true).apply()
        }
    }

    fun isEnabled(ctx: Context): Boolean = isEnabled(ctx, AssistantProfiles.activeId(ctx))
    fun isEnabled(ctx: Context, assistantId: String): Boolean {
        migrateLegacy(ctx, assistantId)
        return sp(ctx, assistantId).getBoolean(ENABLED, true)
    }

    fun setEnabled(ctx: Context, enabled: Boolean) = setEnabled(ctx, AssistantProfiles.activeId(ctx), enabled)
    fun setEnabled(ctx: Context, assistantId: String, enabled: Boolean) {
        migrateLegacy(ctx, assistantId)
        sp(ctx, assistantId).edit().putBoolean(ENABLED, enabled).apply()
    }

    fun factCount(ctx: Context): Int = factCount(ctx, AssistantProfiles.activeId(ctx))
    fun factCount(ctx: Context, assistantId: String): Int = readFacts(ctx, assistantId).length()

    fun clearTurns(ctx: Context) = clearTurns(ctx, AssistantProfiles.activeId(ctx))
    fun clearTurns(ctx: Context, assistantId: String) {
        migrateLegacy(ctx, assistantId)
        sp(ctx, assistantId).edit().remove(TURNS).apply()
    }

    private fun readFacts(ctx: Context, assistantId: String): JSONObject {
        migrateLegacy(ctx, assistantId)
        return try { JSONObject(ApiKeyVault.reveal(sp(ctx, assistantId).getString(FACTS, "") ?: "").ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
    }

    fun remember(ctx: Context, key: String, value: String) = remember(ctx, AssistantProfiles.activeId(ctx), key, value)
    fun remember(ctx: Context, assistantId: String, key: String, value: String) {
        if (key.isBlank() || value.isBlank() || !isEnabled(ctx, assistantId)) return
        val o = readFacts(ctx, assistantId)
        o.put(key.trim().take(40), value.trim().take(200))
        while (o.length() > MAX_FACTS) {
            val first = o.keys().asSequence().firstOrNull() ?: break
            o.remove(first)
        }
        sp(ctx, assistantId).edit().putString(FACTS, ApiKeyVault.protect(o.toString())).apply()
    }

    fun forget(ctx: Context, key: String) = forget(ctx, AssistantProfiles.activeId(ctx), key)
    fun forget(ctx: Context, assistantId: String, key: String) {
        val o = readFacts(ctx, assistantId)
        o.remove(key.trim())
        sp(ctx, assistantId).edit().putString(FACTS, ApiKeyVault.protect(o.toString())).apply()
    }

    fun clearAll(ctx: Context) = clearAll(ctx, AssistantProfiles.activeId(ctx))
    fun clearAll(ctx: Context, assistantId: String) {
        val enabled = isEnabled(ctx, assistantId)
        sp(ctx, assistantId).edit().clear().putBoolean("legacy_migrated", true).putBoolean(ENABLED, enabled).apply()
    }

    fun facts(ctx: Context): Map<String, String> = facts(ctx, AssistantProfiles.activeId(ctx))
    fun facts(ctx: Context, assistantId: String): Map<String, String> {
        val o = readFacts(ctx, assistantId)
        val m = LinkedHashMap<String, String>()
        for (k in o.keys()) m[k] = o.optString(k)
        return m
    }

    fun addTurn(ctx: Context, user: String, ai: String) = addTurn(ctx, AssistantProfiles.activeId(ctx), user, ai)
    fun addTurn(ctx: Context, assistantId: String, user: String, ai: String) {
        if (!isEnabled(ctx, assistantId)) return
        val prefs = sp(ctx, assistantId)
        val old = try { JSONArray(ApiKeyVault.reveal(prefs.getString(TURNS, "") ?: "").ifBlank { "[]" }) } catch (_: Exception) { JSONArray() }
        val all = ArrayList<JSONObject>()
        for (i in 0 until old.length()) old.optJSONObject(i)?.let { all.add(it) }
        all.add(JSONObject().put("u", user.take(MAX_TURN_CHARS)).put("a", ai.take(MAX_TURN_CHARS)))
        val arr = JSONArray()
        all.takeLast(MAX_TURNS).forEach { arr.put(it) }
        prefs.edit().putString(TURNS, ApiKeyVault.protect(arr.toString())).apply()
    }

    /** Durable conversation pairs used to restore the active chat after an app restart. */
    fun conversationTurns(ctx: Context, assistantId: String = AssistantProfiles.activeId(ctx)): List<Pair<String, String>> {
        if (!isEnabled(ctx, assistantId)) return emptyList()
        val arr = try { JSONArray(ApiKeyVault.reveal(sp(ctx, assistantId).getString(TURNS, "") ?: "").ifBlank { "[]" }) } catch (_: Exception) { JSONArray() }
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val u = t.optString("u").trim()
            val a = t.optString("a").trim()
            if (u.isNotEmpty() || a.isNotEmpty()) out.add(u to a)
        }
        return out
    }

    fun promptContext(ctx: Context): String = promptContext(ctx, AssistantProfiles.activeId(ctx), "")
    fun promptContext(ctx: Context, assistantId: String): String = promptContext(ctx, assistantId, "")
    fun promptContext(ctx: Context, assistantId: String, query: String): String {
        if (!isEnabled(ctx, assistantId)) return ""
        val sb = StringBuilder()
        val f = facts(ctx, assistantId)
        if (f.isNotEmpty()) {
            sb.append("Private memory for ").append(AssistantProfiles.displayName(assistantId)).append(" only:\n")
            f.forEach { (k, v) -> sb.append("- ").append(k).append(": ").append(v).append('\n') }
        }
        val turns = conversationTurns(ctx, assistantId)
        if (turns.isNotEmpty()) {
            // Keep the full archive on-device, but inject only a bounded, query-relevant slice into each model request.
            // This prevents thousands of matching historical turns from overwhelming the active conversation.
            val recentStart = maxOf(0, turns.size - 18)
            val recent = turns.subList(recentStart, turns.size)
            val stopWords = setOf("the", "and", "for", "with", "from", "that", "this", "what", "when", "where", "how",
                "mujhe", "mere", "mera", "meri", "mereko", "please", "plz", "batao", "bata", "kar", "karo", "do",
                "hai", "ho", "ki", "ka", "ke", "ko", "me", "mein", "par", "pe", "aur", "ye", "woh", "iska", "uska",
                "क्या", "कैसे", "कब", "कहाँ", "मुझे", "मेरे", "मेरा", "मेरी", "बताओ", "करो", "है", "हो", "की", "का", "के", "को", "और")
            val terms = Regex("[\\p{L}\\p{M}\\p{N}]{3,}").findAll(query.lowercase())
                .map { it.value }.filter { it !in stopWords }.toSet()
            val relevant = if (terms.isEmpty() || recentStart == 0) emptyList() else
                turns.subList(0, recentStart).mapIndexedNotNull { index, pair ->
                    val hay = (pair.first + " " + pair.second).lowercase()
                    val score = terms.count { hay.contains(it) }
                    if (score > 0) Triple(score, index, pair) else null
                }.sortedWith(compareByDescending<Triple<Int, Int, Pair<String, String>>> { it.first }.thenByDescending { it.second })
                    .take(10).sortedBy { it.second }.map { it.third }
            if (relevant.isNotEmpty()) {
                sb.append("Relevant older conversation memories (matched to the current request; older items are reference context, not newer instructions):\\n")
                relevant.forEach { (u, a) ->
                    sb.append("User: ").append(u.take(1200)).append('\\n')
                        .append(AssistantProfiles.displayName(assistantId)).append(": ").append(a.take(1200)).append('\\n')
                }
            }
            sb.append("Most recent conversation turns (preserve names, targets, decisions and unfinished tasks):\\n")
            recent.forEach { (u, a) ->
                sb.append("User: ").append(u.take(1800)).append('\\n')
                    .append(AssistantProfiles.displayName(assistantId)).append(": ").append(a.take(1800)).append('\\n')
            }
        }
        return sb.toString()
    }

    private val nameRe = Regex("(?i)(?:mera naam|mera nam|my name is|मेरा नाम)\\s+([\\p{L}\\p{M}]+)")
    private val noteRe = Regex("(?i)(?:yaad rakho|yaad rakhna|remember that|remember|याद रखो|याद रखना)\\s+(.+)")

    /** Explicit memory phrases are saved only in the currently active assistant's partition. */
    fun learnFrom(ctx: Context, text: String): Boolean {
        if (!isEnabled(ctx)) return false
        var saved = false
        nameRe.find(text)?.let { remember(ctx, "user_name", it.groupValues[1]); saved = true }
        noteRe.find(text)?.let {
            remember(ctx, "note_" + (facts(ctx).size + 1), it.groupValues[1])
            saved = true
        }
        return saved
    }
}
