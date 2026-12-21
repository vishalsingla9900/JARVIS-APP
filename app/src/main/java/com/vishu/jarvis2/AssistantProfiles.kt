package com.vishu.jarvis2

import android.content.Context

/**
 * Two isolated assistant profiles sharing the same app/runtime but not their
 * persistent memories or voice preferences.
 */
object AssistantProfiles {
    const val PRIMARY = "jarvis"
    const val SECONDARY = "nova"
    private const val PREFS = "j"

    fun ids(): List<String> = listOf(PRIMARY, SECONDARY)

    fun activeId(ctx: Context): String {
        val id = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("active_assistant", PRIMARY) ?: PRIMARY
        return if (id in ids()) id else PRIMARY
    }

    fun setActive(ctx: Context, id: String): Boolean {
        if (id !in ids()) return false
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("active_assistant", id).apply()
        return true
    }

    fun displayName(id: String): String = when (id) {
        SECONDARY -> "NOVA"
        else -> "JARVIS"
    }

    fun roleHint(id: String): String = when (id) {
        SECONDARY -> "Your name is NOVA. You are the independent analytical co-assistant: prioritize research synthesis, careful reasoning, planning, checking assumptions, and explaining trade-offs. Use concise Hindi or the user's language. Do not pretend to have browsed or verified something unless a real tool result is supplied. You share no private memory with JARVIS."
        else -> "Your name is JARVIS. You are the primary phone assistant: concise, practical, voice-first, and focused on safely completing the user's requested phone tasks. You share no private memory with NOVA."
    }

    fun voiceKey(id: String) = "assistant_${id}_voice"
    fun rateKey(id: String) = "assistant_${id}_rate"
    fun pitchKey(id: String) = "assistant_${id}_pitch"

    fun voice(ctx: Context, id: String = activeId(ctx)): String {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString(voiceKey(id), if (id == PRIMARY) p.getString("voice", "") else "") ?: ""
    }

    fun setVoice(ctx: Context, id: String, name: String?) {
        val e = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (name.isNullOrBlank()) e.remove(voiceKey(id)) else e.putString(voiceKey(id), name)
        e.apply()
    }

    fun rate(ctx: Context, id: String = activeId(ctx)): Float {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getFloat(rateKey(id), if (id == PRIMARY) p.getFloat("rate", 1.05f) else 1.0f)
    }

    fun pitch(ctx: Context, id: String = activeId(ctx)): Float {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getFloat(pitchKey(id), if (id == PRIMARY) p.getFloat("pitch", 1.0f) else 1.0f)
    }
}
