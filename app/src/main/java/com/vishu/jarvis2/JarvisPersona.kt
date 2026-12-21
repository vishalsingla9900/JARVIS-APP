package com.vishu.jarvis2

import android.content.Context

object JarvisPersona {
    @Volatile var assistantName: String = "JARVIS"
    @Volatile var nickName: String = "बॉस"
    @Volatile var styleIndex = 0
    @Volatile var langStyle = "auto"

    private const val PREFS = "jarvis_persona"
    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun style(ctx: Context): String = prefs(ctx).getString("style", "normal") ?: "normal"
    fun setStyle(ctx: Context, value: String) { prefs(ctx).edit().putString("style", value).apply() }

    fun langStyle(ctx: Context): String = prefs(ctx).getString("lang_style", "match") ?: "match"
    fun setLangStyle(ctx: Context, value: String) { prefs(ctx).edit().putString("lang_style", value).apply() }

    fun assistantName(ctx: Context): String = prefs(ctx).getString("assistant_name", "JARVIS") ?: "JARVIS"
    fun setAssistantName(ctx: Context, value: String) {
        prefs(ctx).edit().putString("assistant_name", value.trim().take(30)).apply()
    }

    fun nick(ctx: Context): String = prefs(ctx).getString("nick", "बॉस") ?: "बॉस"
    fun setNick(ctx: Context, value: String) {
        prefs(ctx).edit().putString("nick", value.trim().take(30)).apply()
    }
    
    fun system(ctx: Context, assistantId: String = AssistantProfiles.PRIMARY): String {
        val name = if (assistantId == AssistantProfiles.SECONDARY) AssistantProfiles.displayName(assistantId) else assistantName(ctx)
        val nick = nick(ctx)
        val tone = when (style(ctx).lowercase()) {
            "friendly" -> "Be warm, friendly and conversational."
            "professional" -> "Be clear, respectful and professional."
            "funny" -> "Use light, appropriate humor when it fits."
            else -> "Be natural, helpful and concise."
        }
        val language = when (langStyle(ctx).lowercase()) {
            "hindi" -> "Reply in Hindi."
            "english" -> "Reply in English."
            else -> "Reply in the language used by the user."
        }
        return "You are $name, a helpful phone assistant. Address the user as $nick when natural. $tone $language Be honest about limitations and never claim an action succeeded unless it did."
    }
}
