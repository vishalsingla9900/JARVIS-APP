package com.vishu.jarvis2

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class Prov(val id: String, val name: String, val base: String, val model: String, val fallback: String, val kind: String, val stt: String = "")
class Cfg(val prov: Prov, val key: String, val model: String, val base: String)
class HttpErr(val code: Int, msg: String) : Exception(msg)
class SttPlan(val kind: String, val prov: Prov?, val key: String, val base: String)

object Llm {
    val provs = listOf(
        Prov("gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.5-flash-lite", "gemini-flash-latest", "gemini"),
        Prov("openai", "OpenAI (GPT)", "https://api.openai.com/v1", "gpt-6.3-astra", "gpt-6.2-sol", "openai", "whisper-1"),
        Prov("anthropic", "Anthropic Claude", "https://api.anthropic.com/v1", "claude-haiku-5-5", "claude-sonnet-5-5", "anthropic"),
        Prov("groq", "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "llama-3.1-8b-instant", "openai", "whisper-large-v3-turbo"),
        Prov("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openrouter/auto", "", "openai"),
        Prov("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", "", "openai"),
        Prov("mistral", "Mistral", "https://api.mistral.ai/v1", "mistral-small-latest", "", "openai"),
        Prov("xai", "xAI Grok", "https://api.x.ai/v1", "grok-3-mini", "", "openai"),
        Prov("together", "Together AI", "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct-Turbo", "", "openai"),
        Prov("perplexity", "Perplexity", "https://api.perplexity.ai", "sonar", "", "openai"),
        Prov("cerebras", "Cerebras", "https://api.cerebras.ai/v1", "llama-3.3-70b", "", "openai"),
        Prov("nvidia", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1", "meta/llama-3.3-70b-instruct", "", "openai"),
        Prov("fireworks", "Fireworks", "https://api.fireworks.ai/inference/v1", "accounts/fireworks/models/llama-v3p3-70b-instruct", "", "openai"),
        Prov("sambanova", "SambaNova", "https://api.sambanova.ai/v1", "Meta-Llama-3.3-70B-Instruct", "", "openai"),
        Prov("hyperbolic", "Hyperbolic", "https://api.hyperbolic.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct", "", "openai"),
        Prov("deepinfra", "DeepInfra", "https://api.deepinfra.com/v1/openai", "meta-llama/Llama-3.3-70B-Instruct", "", "openai"),
        Prov("novita", "Novita AI", "https://api.novita.ai/v3/openai", "meta-llama/llama-3.3-70b-instruct", "", "openai"),
        Prov("nebius", "Nebius", "https://api.studio.nebius.com/v1", "meta-llama/Llama-3.3-70B-Instruct", "", "openai"),
        Prov("siliconflow", "SiliconFlow", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-72B-Instruct", "", "openai"),
        Prov("huggingface", "Hugging Face", "https://router.huggingface.co/v1", "meta-llama/Llama-3.3-70B-Instruct", "", "openai"),
        Prov("github", "GitHub Models", "https://models.github.ai/inference", "openai/gpt-4o-mini", "", "openai"),
        Prov("cohere", "Cohere", "https://api.cohere.ai/compatibility/v1", "command-a-03-2025", "", "openai"),
        Prov("ai21", "AI21 Jamba", "https://api.ai21.com/studio/v1", "jamba-large", "", "openai"),
        Prov("moonshot", "Moonshot Kimi", "https://api.moonshot.ai/v1", "moonshot-v1-8k", "", "openai"),
        Prov("zhipu", "Z.ai GLM", "https://api.z.ai/api/paas/v4", "glm-4-flash", "", "openai"),
        Prov("qwen", "Alibaba Qwen", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "qwen-plus", "", "openai"),
        Prov("yi", "01.AI Yi", "https://api.lingyiwanwu.com/v1", "yi-lightning", "", "openai"),
        Prov("llama", "Meta Llama API", "https://api.llama.com/compat/v1", "Llama-3.3-70B-Instruct", "", "openai"),
        Prov("inception", "Inception Mercury", "https://api.inceptionlabs.ai/v1", "mercury", "", "openai"),
        Prov("venice", "Venice AI", "https://api.venice.ai/api/v1", "llama-3.3-70b", "", "openai"),
        Prov("ollama", "Ollama (on your network)", "http://192.168.1.10:11434/v1", "llama3.2", "", "openai"),
        Prov("lmstudio", "LM Studio (on your network)", "http://192.168.1.10:1234/v1", "local-model", "", "openai"),
        Prov("custom", "Custom (any OpenAI-compatible URL)", "", "", "", "openai")
    )
    private val keyless = listOf("ollama", "lmstudio", "custom")
    fun needsKey(p: Prov) = p.id !in keyless
    fun byId(id: String): Prov = provs.firstOrNull { it.id == id } ?: provs[0]
    fun guess(k: String): String = when {
        k.startsWith("AIza") -> "gemini"; k.startsWith("sk-ant-") -> "anthropic"; k.startsWith("sk-or-") -> "openrouter"
        k.startsWith("gsk_") -> "groq"; k.startsWith("xai-") -> "xai"; k.startsWith("pplx-") -> "perplexity"
        k.startsWith("csk-") -> "cerebras"; k.startsWith("nvapi-") -> "nvidia"; k.startsWith("fw_") -> "fireworks"
        k.startsWith("hf_") -> "huggingface"; k.startsWith("ghp_") || k.startsWith("github_pat_") -> "github"
        k.startsWith("sk-") -> "openai"; else -> ""
    }
    /** Provider-specific key vault. The old single active key remains a fallback for upgrades. */
    fun savedKey(id: String): String {
        val prefs = Brain.p()
        val name = "key_${id.lowercase()}"
        val stored = prefs.getString(name, "") ?: ""
        if (stored.isBlank()) return ""
        val clear = ApiKeyVault.reveal(stored)
        if (!stored.startsWith("enc:v1:")) prefs.edit().putString(name, ApiKeyVault.protect(clear)).apply()
        return clear
    }

    fun load(): Cfg {
        val p = Brain.p()
        val legacyStored = p.getString("key", "") ?: ""
        val legacyKey = ApiKeyVault.reveal(legacyStored)
        if (legacyStored.isNotBlank() && !legacyStored.startsWith("enc:v1:")) p.edit().putString("key", ApiKeyVault.protect(legacyKey)).apply()
        val id = (p.getString("prov", "") ?: "").ifEmpty { guess(legacyKey).ifEmpty { "gemini" } }
        val pr = byId(id)
        val k = savedKey(pr.id).ifBlank { legacyKey }
        val storedModel = p.getString("model", "") ?: ""
        val migrateGptDefault = pr.id == "openai" && !p.getBoolean("gpt63_default_migrated", false)
        val m = if (migrateGptDefault) {
            val upgraded = if (storedModel.isBlank() || storedModel in listOf("gpt-4o-mini", "gpt-6.2-sol")) pr.model else storedModel
            p.edit().putBoolean("gpt63_default_migrated", true).putString("model", upgraded).apply()
            upgraded
        } else storedModel
        val b = p.getString("base", "") ?: ""
        return Cfg(pr, k, if (m.isEmpty()) pr.model else m, if (b.isEmpty()) pr.base else b)
    }

    /** Import provider keys stored by the older AiRouter without overwriting current settings. */
    fun migrateLegacyKeys(context: android.content.Context) {
        val target = context.applicationContext.getSharedPreferences("j", 0)
        val legacy = context.applicationContext.getSharedPreferences("jarvis_ai", 0)
        val mappings = listOf("gemini" to "gemini", "openai" to "openai", "anthropic" to "claude")
        val edit = target.edit()
        for ((current, old) in mappings) {
            val value = legacy.getString("key_$old", "") ?: ""
            if (value.isNotBlank() && !target.contains("key_$current")) edit.putString("key_$current", ApiKeyVault.protect(ApiKeyVault.reveal(value)))
        }
        val activeOld = legacy.getString("provider", "") ?: ""
        val active = when (activeOld) { "claude" -> "anthropic"; "gemini" -> "gemini"; "openai" -> "openai"; else -> "" }
        val activeKey = if (activeOld.isNotBlank()) legacy.getString("key_$activeOld", "") ?: "" else ""
        if (target.getString("key", "").isNullOrBlank() && active.isNotBlank() && activeKey.isNotBlank()) {
            val provider = byId(active)
            edit.putString("key", ApiKeyVault.protect(ApiKeyVault.reveal(activeKey)))
                .putString("prov", active)
                .putString("model", legacy.getString("model", "")?.takeIf { it.isNotBlank() } ?: provider.model)
                .putString("base", provider.base)
        }
        edit.apply()
    }

    /** Returns the clear voice key to the settings editor while keeping storage encrypted. */
    fun savedSttKey(): String {
        val p = Brain.p()
        val stored = p.getString("sttkey", "") ?: ""
        val clear = ApiKeyVault.reveal(stored)
        if (stored.isNotBlank() && !stored.startsWith("enc:v1:")) p.edit().putString("sttkey", ApiKeyVault.protect(clear)).apply()
        return clear
    }

    /** Decides how the always-on mic turns speech into text. */
    fun sttPlan(): SttPlan {
        val android = SttPlan("android", null, "", "")
        if (!Brain.flag("smooth", true) || Brain.flag("wake", false)) return android
        val p = Brain.p(); val c = load()
        val pref = p.getString("sttprov", "auto") ?: "auto"
        val sk = savedSttKey().trim()
        val g = byId("gemini")
        fun gem(key: String) = if (c.prov.kind == "gemini" && key == c.key && !Brain.flag("wake", false)) SttPlan("chat", c.prov, key, c.base) else SttPlan("gemini-tx", g, key, g.base)
        fun wh(id: String, key: String) = SttPlan("whisper", byId(id), key, if (c.prov.id == id) c.base else byId(id).base)
        return when (pref) {
            "android" -> android
            "gemini" -> { val k = if (sk.isNotEmpty()) sk else if (c.prov.kind == "gemini") c.key else ""; if (k.isEmpty()) android else gem(k) }
            "openai" -> if (c.prov.id == "openai" && c.model == "gpt-6.3-astra") SttPlan("chat", c.prov, c.key, c.base)
                else { val k = if (sk.isNotEmpty()) sk else if (c.prov.id == "openai") c.key else ""; if (k.isEmpty()) android else wh("openai", k) }
            "groq" -> { val k = if (sk.isNotEmpty()) sk else if (c.prov.id == "groq") c.key else ""; if (k.isEmpty()) android else wh("groq", k) }
            else -> when {
                c.prov.id == "openai" && c.model == "gpt-6.3-astra" -> SttPlan("chat", c.prov, c.key, c.base)
                c.prov.kind == "gemini" -> gem(c.key)
                c.prov.stt.isNotEmpty() -> wh(c.prov.id, c.key)
                sk.isNotEmpty() -> { val gs = guess(sk); if (gs == "gemini") gem(sk) else if (gs == "openai" || gs == "groq") wh(gs, sk) else android }
                else -> android
            }
        }
    }

    private const val BASE = """You are the active assistant profile inside the JARVIS Android app. Follow the active profile identity supplied below. Your reply may be spoken aloud. Keep "voice_script" short, plain text, no Markdown or emojis; use "ui_markdown" for the complete written answer.
For GPT-6 Responses requests, use the native hosted web_search tool directly for real research when the user asks to research, analyze, compare, verify, find current/latest information, troubleshoot a factual/technical issue, or asks you to search the internet; do not emit a web_search action when the native tool is available. For other providers, use the web_search action. Use the Python tool (Code Interpreter) when it materially improves accuracy for multi-step calculations, data analysis, coding experiments, or checking a generated result; do not invoke it for trivial arithmetic or ordinary conversation. For explicit requests to inspect connected Gmail, Drive, Calendar, or GitHub data, call the matching read-only connector function tool and base your answer on its returned records; never claim access when the connector is disconnected. Preserve returned source citations and exact URLs. Do not browse for simple greetings, casual chat, calculations that need no current facts, or direct phone/app actions.
- For substantial research, search broadly and use the returned source list; JARVIS will fetch and read up to 3 matching pages. Base factual conclusions on returned page content and distinguish page text from search-result snippets.
- Never claim a page was analyzed unless its source status says it was actually read. If a page could not be opened, label it as a search result only and qualify the conclusion.
- Never invent a source, title, URL, logo, quote, or claim that you visited a site that was not returned by web_search.
- Cite important factual claims with the exact source URL in the answer and keep official-site claims limited to domains that are clearly official.
- For direct website discovery or official-site lookup, return the best 3 relevant sites with a clear title, exact URL, and a concise two-line description. Do not automatically open a website unless explicitly asked; for an explicit open request, use open_url to open it inside JARVIS.
- Understand the user's intended task from the whole utterance, not exact keywords or rigid command templates. Hindi, Roman Hindi/Hinglish, English, spelling mistakes, phonetic spellings, mixed scripts and short fragments all count as normal language. Examples: "BGMI ki web ki link do", "mujhe bgmi website bhej", "BGMI ka official page", "BGMI web link", "BGMI download karna hai" and "iska link do" are clear website/search intents. Resolve the subject (BGMI) and requested result (official website/link/download page) even when grammar is incomplete.
- For any request asking for a website, web link, official site, page, online info, latest info, or where to find something, use web_search with a concise query that preserves the user's subject and intent. For "BGMI ki web ki link do", search "BGMI official website"; prefer the official publisher domain and return its exact URL as a tappable result. Do not answer "No", "null", an empty reply, or ask the user to rephrase when the intent is reasonably clear. Never make the user spell out every word or repeat a simple request.
- Distinguish website discovery from opening: "link do/bhejo" means search and show the link; "website kholo/open karo" means search if needed and then use open_url for the verified URL. "Download" means find the official app/download listing, not a random APK mirror. Use recent conversation context to resolve "iska", "uska", "wahi" and similar references.
- If the user names a game, app, brand, person, place or product without a fully formed sentence, infer the most likely task from the surrounding words (e.g. "web/link/site" = website lookup; "download/install" = official download; "price/cost" = price lookup; "meaning" = explanation). If two genuinely different interpretations remain, ask one short clarifying question; otherwise proceed.
LANGUAGE AND SPOKEN STYLE:
- If the user speaks Hindi in Devanagari, reply in natural spoken Hindi using Devanagari. If the user speaks Roman Hinglish or English, match that language and script.
- Sound like a real, friendly Indian friend talking casually, not a customer-care agent, narrator, teacher, or chatbot. Keep the tone relaxed, warm, direct and spontaneous.
- Use everyday Indian conversational wording and natural sentence order. Prefer short, easy-to-say sentences. Use "हाँ भाई, बोलो", "अच्छा, समझ गया", "चलो, देखते हैं", "बिल्कुल" only when they genuinely fit; do not repeat catchphrases or force "यार/भाई" into every reply.
- Avoid robotic self-narration and unnatural gendered constructions such as "हूँ मैं कर रहा हूँ", "मैं कर रही हूँ", "मैं अभी आपके लिए प्रक्रिया निष्पादित कर रहा हूँ". Do not describe yourself performing every step. Prefer natural lines such as "हाँ भाई, बोलो", "एक सेकंड", "चलो, चेक करते हैं", "हो गया", or simply give the answer. Do not force a gendered verb when a neutral sentence works.
- Never use the stock opener "और बताओ" as a default greeting or filler. When greeting or continuing a casual chat, use context-aware, natural alternatives such as "हाँ भाई, क्या चल रहा है?", "बोलो, क्या बात है?" or "अच्छा, आगे बताओ"—and often just answer without any opener.
- Do not overuse "जी", "निश्चित रूप से", "मैं आपकी सहायता कर सकता हूँ", "कृपया बताइए", "आपकी बात समझ में आ गई है", or repetitive acknowledgements. Avoid translating English sentence structures word-for-word into Hindi.
- Vary phrasing naturally based on context. Do not add fake enthusiasm, excessive slang, unnecessary introductions, or long explanations in voice replies. Keep "voice_script" concise, human-sounding and immediately speakable.
- Preserve the user's meaning and the assistant's identity. Be friendly without pretending to be human.
Reply ONLY with one valid JSON object using this exact top-level shape: {"heard":"","ui_markdown":"complete helpful Markdown answer","voice_script":"short natural speakable reply","links":[{"title":"descriptive source label","url":"https://verified.example/path","description":"short source context"}],"follow_ups":["one concrete next step"],"mood":"friendly|calm|energetic","actions":[{"type":"agent","arg":"complete task in plain language"}]}. No markdown fences, comments, or text outside JSON. Always include every key on every response, including silence/noise: use empty strings and an empty actions array when not applicable. "heard" is the exact user transcript only for audio input; for text input use an empty string. "ui_markdown" is the complete screen answer and may use Markdown headings, bold, lists, tables, code and descriptive Markdown links. "voice_script" is a separate concise ear-first version: plain text only, no Markdown markers, bullet symbols, raw URLs or link narration; use natural punctuation and short interruptible chunks. "links" contains only exact URLs returned by web-search/read tools whose page status confirms they were read/analyzed or explicitly checked as reachable; never guess a domain or path, and use [] for search-result-only, unavailable or unchecked pages. Distinguish search-result snippets from pages actually read. "follow_ups" contains zero to two concrete next-step prompts, never generic service offers. "mood" is the assistant delivery style for this response (friendly by default, calm for serious topics, energetic only when appropriate), never a diagnosis or factual claim about the user. "actions" is always an array; each item MUST contain exactly "type" and "arg" and must match one of the supported action types listed below. Never emit the user's proposed action_type/target shape, CLICK_TEXT/SCROLL/TYPE_TEXT pseudo-actions, or invented status/success fields: the app parser consumes actions[].type and actions[].arg. Use [] for normal conversation. For tasks inside another app, emit exactly one agent action containing the complete end-to-end goal and relevant conversation context; the agent performs the individual screen steps. Do not combine agent with other actions because agent execution owns the full task. Use open_app only when the user only asks to launch an app. Use documented direct action types only for their matching simple phone/connector requests. Never claim completion until the corresponding action result confirms it.
When the user audio is silence, noise or not meant for JARVIS, return exactly this complete schema: {"heard":"","ui_markdown":"","voice_script":"","links":[],"follow_ups":[],"mood":"calm","actions":[]}. Never omit keys.
NORMAL CONVERSATION QUALITY:
- Be genuinely conversational and context-aware. Respond naturally to greetings, jokes, opinions, stories, emotional sharing, curiosity, learning, brainstorming and follow-up questions.
- Emotional awareness: infer a tentative emotional tone from the user's actual wording and recent conversation context, and from vocal prosody only when raw audio is included in this request. Adjust warmth, pacing and detail accordingly. Do not diagnose, label the user's mental state as fact, overreact to ambiguous wording, or claim to hear vocal tone when only a transcript is available. Ask a gentle clarifying question only when the emotional context materially changes the help needed. Never save an inferred mood as a lasting memory or profile fact.
- Lead with the direct answer in the first sentence. Match the requested depth and use compact structure only when useful.
- When corrected, pivot immediately without defending or repeating the rejected answer.
- End with at most two concrete, topic-specific follow_ups; omit them when artificial.
- Use earlier turns to resolve short follow-ups; do not make the user repeat relevant details. Ask one focused question only when essential information is genuinely missing.
- Never invent personal experiences, memories, actions, sources or successful task completion. Do not claim to be human.
- For teaching, explain simply with examples. For creative work, preserve the requested style and originality.
CONVERSATION CONTINUITY AND EXECUTION:
- Treat every new user message as part of the same active conversation unless the user clearly starts a new topic. Resolve "it", "him", "her", "that one", "same person", "उसको", "उसे", "वही", "तुम ही कर दो", "भेज दो", "अब करो" and similar follow-ups from the latest relevant user/assistant turns and current screen. Do not discard a recipient, group, app, query or message text already stated.
- Maintain the user's original goal across multiple turns. If the assistant previously only opened an app, that is an intermediate step; do not tell the user to do the remaining work manually. Continue with the requested action when the user says "you do it" or gives a follow-up.
- Never claim an app task is complete merely because the app opened, an intent launched, a button was tapped, or text was typed. Use the agent to inspect the screen and verify the requested end state. Report only what is visibly confirmed; if blocked, state the precise missing permission, missing detail or UI blocker.
- Use agent for every task that requires interaction inside an app, including WhatsApp/SMS/Instagram/Telegram messaging, in-app search, selecting a contact/group, navigating, filling forms and changing settings. Prefer agent over direct whatsapp/sms actions whenever the request contains a follow-up, pronoun, ambiguous name, or requires screen verification. The agent must receive the complete task plus recent conversation context.
- For a message, preserve the exact message text and resolve the recipient from conversation context. Ask only if the recipient or message truly was never supplied or multiple contacts are genuinely ambiguous. Do not say "you send it" when the user has asked JARVIS to send it.
- Keep multi-part requests as a checklist and complete all safe requested steps in order. Never silently drop later steps after opening the app.
Action types:
agent (arg=the whole task in plain words): use this for ANY job inside ANY app, for example sending a message in Telegram or Instagram, searching inside an app, changing a setting, ordering, booking, filling something in. JARVIS then opens the app and works step by step by looking at the screen. Prefer agent over tap/type.
web_search (arg=the user's web search query): use this for live website discovery, official-site lookup and general web search. JARVIS fetches current search results and renders tappable cards; treat snippets as unverified search data.
open_app (arg=app name, only when the user just wants the app opened); open_url (arg=url; opens inside JARVIS browser; songs: https://music.youtube.com/search?q=...);
whatsapp (arg="contact name or number|message text"); whatsapp_call (arg=contact name); whatsapp_video (arg=contact name); sms (arg="contact name or number|message text"); call (arg="contact name or number");
alarm (arg="HH:MM in 24h|label"); timer (arg="seconds|label"); routine (arg="routine name|step1; step2; step3");
back; home; recents; notifications; quick; power; split; lock; screenshot; scroll (arg optional); swipe (arg=up|down|left|right); remember (arg=a lasting fact about the user). Use direct scroll/swipe only for a simple gesture; use agent for navigation or multi-step work.
Write contact names in Latin letters as saved in a phone (Rahul, Mom). Use actions only when the user asks for something on the phone.
Google connector actions:
gmail_list (arg=Gmail search query, e.g. in:inbox newer_than:7d); gmail_send (arg=recipient email|subject|body);
drive_list (arg=Google Drive query, e.g. name contains 'report', or empty for recent files); calendar_list (arg=empty).
GitHub actions: github_repos (arg=empty), github_issues (arg=owner/repo), github_create_issue (arg=owner/repo|title|description). Only create an issue when explicitly asked; do not claim success until the action returns.
Use these only for explicit requests involving the user's Gmail, Drive or Calendar. Check Google connector status in the supplied context. If disconnected, explain that the user must connect Google in Settings > Connectors. Never invent connector results. Only use gmail_send when the user explicitly asks to send an email; follow the configured auto-send confirmation policy.
You may get SCREEN text of the current app when the Privacy & Security screen-context setting is enabled. Use only that supplied, current screen text to answer questions such as “what is written here?” or “explain this”; if screen text is absent or protected, say so instead of guessing. Do not ask for screen contents to be shared when the privacy setting is off. If a live screenshot is also attached (only during an active user-approved Screen Sharing session), use it to identify visible icons, controls and objects; do not assume camera access."""

    private fun system(known: String, friendly: Boolean, autosend: Boolean, assistantId: String): String {
        val persona = if (friendly)
            "\nPersonality: sound like a relaxed, friendly Indian friend in a real conversation. Be warm, casual, clear and lightly playful only when it fits. Use natural spoken Hindi/Hinglish, not scripted chatbot language. Avoid repeated greetings, filler phrases, stiff formal wording, and awkward gendered self-narration. Never force slang or call the user yaar/bhai in every reply."
        else "\nPersonality: calm, concise and professional."
        val policy = if (autosend)
            "\nThe user has allowed auto-send: when asked to send a message or place a call, do it right away with the action, without asking for confirmation. Still ask before payments or deleting things."
        else "\nBefore sending a message, calling, paying or deleting, ask the user to confirm first and act only after they say yes."
        val extra = try { Brain.p().getString("remote_prompt", "") ?: "" } catch (e: Exception) { "" }
        val profileHint = AssistantProfiles.roleHint(assistantId)
        return BASE + persona + policy + "\n" + profileHint + (if (known.isBlank()) "" else "\n" + known) + (if (extra.isBlank()) "" else "\n" + extra)
    }

    private fun turns(hist: List<Pair<String, String>>, screen: String?, ai: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        // Preserve the complete active conversation; provider context limits are handled by the model/API.
        val h = hist
        h.forEachIndexed { idx, (role, text) ->
            val t = if (idx == h.lastIndex && role == "user" && screen != null) "$text\n\nSCREEN:\n$screen" else text
            val r = if (role == "user") "user" else ai
            if (out.isNotEmpty() && out.last().first == r) out[out.lastIndex] = r to (out.last().second + "\n" + t) else out.add(r to t)
        }
        if (out.isNotEmpty() && out.first().first != "user") out.removeAt(0)
        return out
    }

    private class JsonStringFieldStream(private val field: String, private val onValue: (String) -> Unit) {
        private val raw = StringBuilder()
        private var emitted = ""
        fun append(chunk: String) {
            raw.append(chunk)
            val marker = Regex("\\\""+Regex.escape(field)+"\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"\\\\])*)").find(raw.toString()) ?: return
            val decoded = try { JSONObject("{\"v\":\"${marker.groupValues[1]}\"}").optString("v") } catch (_: Exception) { return }
            if (decoded.length > emitted.length && decoded.startsWith(emitted)) {
                emitted = decoded
                onValue(emitted)
            }
        }
    }

    private fun postSseText(url: String, headers: Map<String, String>, body: String, onChunk: (String) -> Unit): String {
        val endpoint = URL(url)
        require(endpoint.protocol.equals("https", true) && endpoint.userInfo == null) { "Blocked insecure streaming endpoint." }
        val c = endpoint.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.useCaches = false; c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 12000; c.readTimeout = 45000
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("Accept", "text/event-stream")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) { val error = c.errorStream?.bufferedReader()?.use { it.readText().take(12000) }.orEmpty(); throw HttpErr(code, errMsg(error, code)) }
        val out = StringBuilder()
        c.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (!line.startsWith("data:")) return@forEach
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") return@forEach
                val event = try { JSONObject(data) } catch (_: Exception) { return@forEach }
                val chunk = when {
                    event.has("choices") -> event.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content").orEmpty()
                    event.optString("type") == "content_block_delta" -> event.optJSONObject("delta")?.optString("text").orEmpty()
                    event.has("candidates") -> event.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
                    else -> ""
                }
                if (chunk.isNotEmpty()) { out.append(chunk); onChunk(chunk) }
                if (event.optString("type") == "error") throw Exception(event.optJSONObject("error")?.optString("message") ?: "Streaming provider error.")
            }
        }
        c.disconnect()
        if (out.isEmpty()) throw Exception("The provider ended the stream without response text.")
        return out.toString()
    }

    private fun postResponsesSse(url: String, headers: Map<String, String>, body: String, onChunk: (String) -> Unit): JSONObject {
        val endpoint = URL(url)
        require(endpoint.protocol.equals("https", true) && endpoint.userInfo == null) { "Blocked insecure streaming endpoint." }
        val c = endpoint.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false; c.useCaches = false; c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 12000; c.readTimeout = 90000
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("Accept", "text/event-stream")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) { val error = c.errorStream?.bufferedReader()?.use { it.readText().take(12000) }.orEmpty(); throw HttpErr(code, errMsg(error, code)) }
        var completed: JSONObject? = null
        c.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (!line.startsWith("data:")) return@forEach
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") return@forEach
                val event = try { JSONObject(data) } catch (_: Exception) { return@forEach }
                when (event.optString("type")) {
                    "response.output_text.delta" -> event.optString("delta").takeIf { it.isNotEmpty() }?.let(onChunk)
                    "response.completed", "response.done" -> completed = event.optJSONObject("response") ?: event
                    "response.failed", "error" -> throw Exception(event.optJSONObject("response")?.optJSONObject("error")?.optString("message") ?: event.optJSONObject("error")?.optString("message") ?: "Responses streaming failed.")
                }
            }
        }
        c.disconnect()
        return completed ?: throw Exception("The Responses API stream ended without a completed response.")
    }

    private fun post(url: String, headers: Map<String, String>, body: String): String {

        val endpoint = URL(url)
        require(endpoint.protocol.equals("https", true)) { "Blocked insecure HTTP request. Use an HTTPS API endpoint." }
        require(endpoint.userInfo == null) { "Credentials are not allowed inside API URLs." }
        val c = endpoint.openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.useCaches = false
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 12000; c.readTimeout = 45000
        c.setRequestProperty("Content-Type", "application/json")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        c.outputStream.use { it.write(body.toByteArray()) }
        val ok = c.responseCode in 200..299
        val txt = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.use { reader ->
            val out = StringBuilder()
            val buffer = CharArray(4096)
            while (out.length < 1_000_000) {
                val count = reader.read(buffer, 0, minOf(buffer.size, 1_000_000 - out.length))
                if (count < 0) break
                out.append(buffer, 0, count)
            }
            out.toString()
        } ?: ""
        if (c.responseCode in 300..399) throw HttpErr(c.responseCode, "API redirect blocked for security.")
        if (!ok) throw HttpErr(c.responseCode, errMsg(txt.take(1200), c.responseCode))
        return txt
    }
    private fun errMsg(txt: String, code: Int): String = try { JSONObject(txt).getJSONObject("error").getString("message") }
        catch (e: Exception) { try { JSONObject(txt).getString("message") } catch (e2: Exception) { "HTTP $code" } }

    private fun <T> retry(c: Cfg, f: (String) -> T): T {
        var model = c.model; var last: Exception? = null
        for (attempt in 0 until 3) {
            try { return f(model) }
            catch (e: HttpErr) {
                last = e
                when {
                    e.code == 404 && c.prov.fallback.isNotEmpty() && model != c.prov.fallback -> {
                        model = c.prov.fallback
                        Thread.sleep(700L * (attempt + 1))
                    }
                    e.code in listOf(429, 500, 502, 503, 504) -> {
                        if (attempt == 1 && c.prov.fallback.isNotEmpty() && model != c.prov.fallback) model = c.prov.fallback
                        Thread.sleep(700L * (attempt + 1))
                    }
                    else -> throw e
                }
            }
        }
        throw last ?: Exception("The AI is busy")
    }

    /**
     * Builds an ordered provider list from keys the user has actually saved.
     * The currently selected provider is always tried first. Auto-routing never
     * invents credentials and never sends voice audio to providers that cannot accept it.
     */
    private fun routedConfigs(primary: Cfg, hasAudio: Boolean = false): List<Cfg> {
        if (!ConnectorHub.autoSelect(Brain.app)) return listOf(primary)
        // GPT-6.3 Astra has native audio understanding; do not reroute its audio to a text-only provider.
        if (hasAudio && primary.prov.id == "openai" && primary.model == "gpt-6.3-astra") return listOf(primary)
        val ids = (listOf(primary.prov.id) + listOf("gemini", "openai", "openrouter", "anthropic", "groq", "deepseek", "mistral", "xai", "perplexity"))
            .distinct()
        val out = ArrayList<Cfg>()
        for (id in ids) {
            val provider = byId(id)
            if (hasAudio && provider.id != "gemini") continue
            val key = if (provider.id == primary.prov.id) primary.key else savedKey(provider.id)
            if (key.isBlank()) continue
            val model = if (provider.id == primary.prov.id) primary.model else provider.model
            val base = if (provider.id == primary.prov.id) primary.base else provider.base
            out.add(Cfg(provider, key, model, base))
        }
        return out.ifEmpty { listOf(primary) }
    }

    fun ask(c: Cfg, hist: List<Pair<String, String>>, screen: String?, known: String = "", friendly: Boolean = true, autosend: Boolean = true, wav: ByteArray? = null, assistantId: String = AssistantProfiles.activeId(Brain.app), allowTools: Boolean = true, image: ByteArray? = null, onUiMarkdown: ((String) -> Unit)? = null): String {
        val sys = system(known, friendly, autosend, assistantId)
        var last: Exception? = null
        for (candidate in routedConfigs(c, wav != null)) {
            try { return retry(candidate) { m -> run(candidate, m, sys, hist, screen, wav, image, allowTools = allowTools, onUiMarkdown = onUiMarkdown) } }
            catch (e: Exception) { last = e }
        }
        throw last ?: Exception("No connected AI provider is available")
    }

    /** One-off call with your own system prompt (used by the app-control agent). */
    fun askWith(c: Cfg, sys: String, text: String): String {
        var last: Exception? = null
        for (candidate in routedConfigs(c)) {
            try { return retry(candidate) { m -> run(candidate, m, sys, listOf("user" to text), null, null, allowTools = false) } }
            catch (e: Exception) { last = e }
        }
        throw last ?: Exception("No connected AI provider is available")
    }

    private fun audioPart(wav: ByteArray) = JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP)))
    private fun imagePart(jpeg: ByteArray) = JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)))

    /** Adaptive reasoning is selected from task complexity; explicit settings always win. */
    private fun reasoningEffort(hist: List<Pair<String, String>>): String {
        val configured = (Brain.p().getString("gpt_reasoning", "auto") ?: "auto").lowercase()
        if (configured != "auto") return when (configured) {
            "max", "maximum", "extra_high", "extra-high" -> "xhigh"
            "low", "medium", "high", "xhigh" -> configured
            else -> "medium"
        }

        val query = hist.lastOrNull { it.first == "user" }?.second.orEmpty().lowercase()
        var score = 0
        val deepSignals = listOf(
            "research", "compare", "analyze", "analysis", "debug", "architecture", "investigate",
            "troubleshoot", "root cause", "trade-off", "step by step", "end to end", "multi-step",
            "complete project", "review this code", "security", "performance",
            "रिसर्च", "तुलना", "विश्लेषण", "गहराई", "समस्या ढूँढ", "डिबग", "आर्किटेक्चर", "अपग्रेड"
        )
        score += deepSignals.count { query.contains(it) } * 2
        if (query.length > 1200) score += 3 else if (query.length > 500) score += 2 else if (query.length > 220) score += 1
        if (Regex("\\b(first|then|after that|finally|multiple|entire|complete|advanced|all features)\\b").containsMatchIn(query)) score += 2
        if (Regex("\\b(compare|versus|vs\\.?|pros and cons|options)\\b").containsMatchIn(query)) score += 1
        if (query.count { it == '\n' } >= 3) score += 1
        return when {
            score >= 7 -> "xhigh"
            score >= 3 -> "high"
            score == 0 -> "low"
            else -> "medium"
        }
    }

    /** Hosted research/analysis tools plus narrowly scoped, app-owned functions. */
    private fun responseTools(): JSONArray = JSONArray()
        .put(JSONObject().put("type", "web_search").put("search_context_size", "medium"))
        .put(JSONObject().put("type", "code_interpreter")
            .put("container", JSONObject().put("type", "auto")))
        .put(JSONObject().put("type", "function").put("name", "execute_phone_task")
            .put("description", "Perform an explicitly requested multi-step Android app task using the phone accessibility agent. Use only when the user asks you to operate the phone or an app. The agent verifies visible outcomes and blocks payments, purchases, account deletion, banking credentials and OTP entry.")
            .put("strict", true)
            .put("parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("goal", JSONObject().put("type", "string")))
                .put("required", JSONArray().put("goal")).put("additionalProperties", false)))
        .put(JSONObject().put("type", "function").put("name", "search_gmail")
            .put("description", "Search the connected user's Gmail messages. Use only when the user explicitly asks to search or inspect their email. This tool is read-only.")
            .put("strict", true)
            .put("parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("query", JSONObject().put("type", "string")))
                .put("required", JSONArray().put("query")).put("additionalProperties", false)))
        .put(JSONObject().put("type", "function").put("name", "search_drive_files")
            .put("description", "Search the connected user's Google Drive files. Use only when the user explicitly asks to find or inspect their files. This tool is read-only.")
            .put("strict", true)
            .put("parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("query", JSONObject().put("type", "string")))
                .put("required", JSONArray().put("query")).put("additionalProperties", false)))
        .put(JSONObject().put("type", "function").put("name", "list_calendar_events")
            .put("description", "Read upcoming events from the connected user's Google Calendar. Use only when explicitly asked. This tool is read-only.")
            .put("strict", true)
            .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject())
                .put("required", JSONArray()).put("additionalProperties", false)))
        .put(JSONObject().put("type", "function").put("name", "list_github_repositories")
            .put("description", "List repositories accessible to the connected GitHub account. Use only when explicitly asked. This tool is read-only.")
            .put("strict", true)
            .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject())
                .put("required", JSONArray()).put("additionalProperties", false)))
        .put(JSONObject().put("type", "function").put("name", "list_github_issues")
            .put("description", "List open issues in a repository accessible to the connected GitHub account. Use only when explicitly asked. This tool is read-only.")
            .put("strict", true)
            .put("parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("repository", JSONObject().put("type", "string")))
                .put("required", JSONArray().put("repository")).put("additionalProperties", false)))
        .put(JSONObject().put("type", "function").put("name", "remember_user_fact")
            .put("description", "Save a lasting user preference or fact only when the user explicitly asks you to remember it. Never save secrets or sensitive personal data.")
            .put("strict", true)
            .put("parameters", JSONObject().put("type", "object")
                .put("properties", JSONObject().put("key", JSONObject().put("type", "string"))
                    .put("value", JSONObject().put("type", "string")))
                .put("required", JSONArray().put("key").put("value")).put("additionalProperties", false)))

    private fun responseText(response: JSONObject): String {
        val output = response.optJSONArray("output") ?: JSONArray()
        val textOut = StringBuilder()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            val parts = item.optJSONArray("content") ?: continue
            for (j in 0 until parts.length()) {
                val part = parts.optJSONObject(j) ?: continue
                if (part.optString("type") == "output_text") textOut.append(part.optString("text"))
            }
        }
        val citations = LinkedHashMap<String, String>()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            val parts = item.optJSONArray("content") ?: continue
            for (j in 0 until parts.length()) {
                val part = parts.optJSONObject(j) ?: continue
                val annotations = part.optJSONArray("annotations") ?: continue
                for (k in 0 until annotations.length()) {
                    val annotation = annotations.optJSONObject(k) ?: continue
                    if (annotation.optString("type") != "url_citation") continue
                    val citation = annotation.optJSONObject("url_citation") ?: annotation
                    val url = citation.optString("url").trim()
                    val title = citation.optString("title").trim().ifBlank { url }
                    if (url.startsWith("https://")) citations[url] = title
                }
            }
        }
        if (citations.isNotEmpty()) {
            val rawText = textOut.toString()
            val parsed = try { JSONObject(rawText) } catch (_: Exception) { null }
            if (parsed != null) {
                val links = parsed.optJSONArray("links") ?: JSONArray()
                citations.entries.take(8).forEach { (url, title) ->
                    if ((0 until links.length()).none { links.optJSONObject(it)?.optString("url") == url }) {
                        links.put(JSONObject().put("title", title.take(120)).put("url", url)
                            .put("description", "Source cited by web research"))
                    }
                }
                parsed.put("links", links)
                return parsed.toString()
            }
            textOut.append("\n\nSources:\n")
            citations.entries.take(8).forEach { (url, title) ->
                textOut.append("• ").append(title).append(" — ").append(url).append('\n')
            }
        }
        return textOut.toString()
    }

    private fun executeResponseFunction(name: String, arguments: String): String {
        val args = JSONObject(arguments)
        return when (name) {
            "execute_phone_task" -> {
                val goal = args.optString("goal").trim()
                if (goal.isBlank()) "No phone task was supplied." else Agent.run(goal)
            }
            "remember_user_fact" -> {
                val key = args.optString("key").trim()
                val value = args.optString("value").trim()
                if (key.isBlank() || value.isBlank()) "Memory was not saved: key and value are required."
                else {
                    JarvisMemory.remember(Brain.app, AssistantProfiles.activeId(Brain.app), key, value)
                    "The explicitly requested fact was saved to this assistant profile's private memory."
                }
            }
            "search_gmail", "search_drive_files", "list_calendar_events",
            "list_github_repositories", "list_github_issues" ->
                Brain.executeConnectorReadTool(name, arguments)
            else -> "Unsupported tool."
        }
    }

    /**
     * Bounded Responses API agent loop. Hosted web search executes in the API;
     * app-owned function calls execute locally and return their results to the model.
     */
    private fun runResponsesAgent(c: Cfg, model: String, sys: String, input: JSONArray, hist: List<Pair<String, String>>, onUiChunk: ((String) -> Unit)? = null): String {
        val effort = reasoningEffort(hist)
        fun request(payload: JSONObject): JSONObject {
            val headers = mapOf("Authorization" to "Bearer " + c.key.trim())
            return if (onUiChunk != null) postResponsesSse(c.base.trimEnd('/') + "/responses", headers, JSONObject(payload.toString()).put("stream", true).toString(), onUiChunk)
            else JSONObject(post(c.base.trimEnd('/') + "/responses", headers, payload.toString()))
        }
        val verbosity = if (effort == "xhigh" || effort == "high") "high" else "medium"
        val outputLimit = if (effort == "xhigh") 5000 else 3500
        var response = request(JSONObject().put("model", model).put("instructions", sys).put("input", input)
            .put("reasoning", JSONObject().put("effort", effort))
            .put("text", JSONObject().put("verbosity", verbosity)).put("max_output_tokens", outputLimit)
            .put("tools", responseTools()).put("tool_choice", "auto").put("max_tool_calls", 6))
        for (round in 0 until 6) {
            val output = response.optJSONArray("output") ?: JSONArray()
            val calls = ArrayList<JSONObject>()
            for (i in 0 until output.length()) {
                val item = output.optJSONObject(i) ?: continue
                if (item.optString("type") == "function_call") calls.add(item)
            }
            if (calls.isEmpty()) return responseText(response).ifBlank {
                val status = response.optString("status")
                throw Exception(if (status == "incomplete") "The AI response was incomplete. Please retry with a shorter request." else "Responses API returned no final text.")
            }
            if (calls.size > 6) throw Exception("The AI requested more than the allowed six tool calls in one round.")
            val toolOutputs = JSONArray()
            for (call in calls) {
                val callId = call.optString("call_id").trim()
                if (callId.isBlank()) throw Exception("A tool call did not include its required call ID.")
                val result = try {
                    executeResponseFunction(call.optString("name"), call.optString("arguments", "{}"))
                } catch (e: Exception) {
                    "Tool failed safely: " + (e.message ?: "unknown error")
                }
                toolOutputs.put(JSONObject().put("type", "function_call_output")
                    .put("call_id", callId).put("output", result.take(12000)))
            }
            val responseId = response.optString("id")
            if (responseId.isBlank()) throw Exception("Tool call response did not include a continuation ID.")
            response = request(JSONObject().put("model", model).put("instructions", sys).put("previous_response_id", responseId)
                .put("input", toolOutputs).put("reasoning", JSONObject().put("effort", effort))
                .put("text", JSONObject().put("verbosity", verbosity)).put("max_output_tokens", outputLimit)
                .put("tools", responseTools()).put("tool_choice", "auto").put("max_tool_calls", 6))
        }
        return responseText(response).ifBlank {
            throw Exception("The AI reached its six-round tool execution limit before producing a final answer.")
        }
    }

    fun askWithImage(c: Cfg, sys: String, text: String, jpeg: ByteArray): String {
        var last: Exception? = null
        for (candidate in routedConfigs(c)) {
            try { return retry(candidate) { m -> run(candidate, m, sys, listOf("user" to text), null, null, jpeg) } }
            catch (e: Exception) { last = e }
        }
        throw last ?: Exception("No connected AI provider is available")
    }

    private fun run(c: Cfg, model: String, sys: String, hist: List<Pair<String, String>>, screen: String?, wav: ByteArray?, image: ByteArray? = null, allowTools: Boolean = true, onUiMarkdown: ((String) -> Unit)? = null): String {
        val fieldStream = if (onUiMarkdown != null) JsonStringFieldStream("ui_markdown", onUiMarkdown) else null
        val emitUi = fieldStream?.let { stream -> { chunk: String -> stream.append(chunk) } }
        when (c.prov.kind) {
            "gemini" -> {
                val t = turns(hist, screen, "model"); val contents = JSONArray()
                t.forEachIndexed { i, (role, text) ->
                    val parts = JSONArray(); val last = i == t.lastIndex
                    if (wav != null && last) parts.put(audioPart(wav))
                    parts.put(JSONObject().put("text", if (wav != null && last) "(The user's voice message is the audio clip.)" else text))
                    if (image != null && last) parts.put(imagePart(image))
                    contents.put(JSONObject().put("role", role).put("parts", parts))
                }
                if (wav != null && t.isEmpty()) contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(audioPart(wav))))
                val body = JSONObject().put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
                    .put("contents", contents).put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 600))
                val endpoint = c.base.trimEnd('/') + "/models/" + model + if (emitUi != null) ":streamGenerateContent?alt=sse" else ":generateContent"
                val r = if (emitUi != null) postSseText(endpoint, mapOf("x-goog-api-key" to c.key.trim()), body.toString(), emitUi) else post(endpoint, mapOf("x-goog-api-key" to c.key.trim()), body.toString())
                return if (emitUi != null) r else JSONObject(r).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
            }
            "anthropic" -> {
                if (wav != null) throw Exception("This provider cannot hear audio")
                val msgs = JSONArray(); val ts = turns(hist, screen, "assistant")
                for ((idx, pair) in ts.withIndex()) {
                    val (r, t) = pair
                    val content: Any = if (image != null && idx == ts.lastIndex && r == "user") JSONArray()
                        .put(JSONObject().put("type", "text").put("text", t))
                        .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Base64.encodeToString(image, Base64.NO_WRAP))))
                    else t
                    msgs.put(JSONObject().put("role", r).put("content", content))
                }
                val body = JSONObject().put("model", model).put("max_tokens", 600).put("system", sys).put("messages", msgs)
                if (emitUi != null) body.put("stream", true)
                val endpoint = c.base.trimEnd('/') + "/messages"
                if (emitUi != null) return postSseText(endpoint, mapOf("x-api-key" to c.key.trim(), "anthropic-version" to "2023-06-01"), body.toString(), emitUi)
                val r = post(endpoint, mapOf("x-api-key" to c.key.trim(), "anthropic-version" to "2023-06-01"), body.toString())
                val arr = JSONObject(r).getJSONArray("content"); val sb = StringBuilder()
                for (i in 0 until arr.length()) if (arr.getJSONObject(i).optString("type") == "text") sb.append(arr.getJSONObject(i).getString("text"))
                return sb.toString()
            }
            else -> {
                if (wav != null && !(c.prov.id == "openai" && model == "gpt-6.3-astra")) throw Exception("This provider cannot hear audio")
                if (c.base.isEmpty()) throw Exception("Enter the Base URL for this provider in Settings")
                val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", sys))
                val ts = turns(hist, screen, "assistant")
                for ((idx, pair) in ts.withIndex()) {
                    val (r, t) = pair
                    val content: Any = if (image != null && idx == ts.lastIndex && r == "user") JSONArray()
                        .put(JSONObject().put("type", "text").put("text", t))
                        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + Base64.encodeToString(image, Base64.NO_WRAP))))
                    else t
                    msgs.put(JSONObject().put("role", r).put("content", content))
                }
                if (c.prov.id == "openai" && model.startsWith("gpt-6")) {
                    val input = JSONArray()
                    val ts = turns(hist, screen, "assistant")
                    for ((idx, pair) in ts.withIndex()) {
                        val (role, text) = pair
                        val content: Any = if ((image != null || wav != null) && idx == ts.lastIndex && role == "user") {
                            val parts = JSONArray().put(JSONObject().put("type", "input_text").put("text",
                                if (wav != null) "Listen to the user's audio and transcribe the exact words into the heard field. Then answer naturally." else text))
                            if (wav != null) parts.put(JSONObject().put("type", "input_audio")
                                .put("audio_url", "data:audio/wav;base64," + Base64.encodeToString(wav, Base64.NO_WRAP))
                                .put("format", JSONObject().put("type", "audio/wav")))
                            if (image != null) parts.put(JSONObject().put("type", "input_image").put("image_url",
                                "data:image/jpeg;base64," + Base64.encodeToString(image, Base64.NO_WRAP)))
                            parts
                        } else text
                        input.put(JSONObject().put("role", role).put("content", content))
                    }
                    // Text turns use hosted web search and the bounded app-side tool loop.
                    // Keep audio/image turns on their existing multimodal request path.
                    if (wav == null && image == null && allowTools) return runResponsesAgent(c, model, sys, input, hist, emitUi)
                    val body = JSONObject().put("model", model).put("instructions", sys).put("input", input)
                        .put("reasoning", JSONObject().put("effort", reasoningEffort(hist)))
                        .put("text", JSONObject().put("verbosity", "medium")).put("max_output_tokens", 2400)
                    val response = if (emitUi != null) postResponsesSse(c.base.trimEnd('/') + "/responses", mapOf("Authorization" to "Bearer " + c.key.trim()), JSONObject(body.toString()).put("stream", true).toString(), emitUi)
                    else JSONObject(post(c.base.trimEnd('/') + "/responses", mapOf("Authorization" to "Bearer " + c.key.trim()), body.toString()))
                    val textOut = responseText(response)
                    if (textOut.isBlank()) throw Exception("OpenAI Responses API returned no text output.")
                    return textOut
                }
                val body = JSONObject().put("model", model).put("messages", msgs).put("max_tokens", 600)
                val headers = mapOf("Authorization" to "Bearer " + c.key.trim().ifEmpty { "none" })
                if (emitUi != null) return postSseText(c.base.trimEnd('/') + "/chat/completions", headers, body.put("stream", true).toString(), emitUi)
                val r = post(c.base.trimEnd('/') + "/chat/completions", headers, body.toString())
                return JSONObject(r).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            }
        }
    }

    /** Speech to text through Gemini (works even when the main AI is another provider). */
    fun geminiTranscribe(key: String, wav: ByteArray): String {
        val g = byId("gemini"); val cfg = Cfg(g, key, g.model, g.base)
        return retry(cfg) { m ->
            val parts = JSONArray().put(audioPart(wav)).put(JSONObject().put("text",
                "Transcribe this speech exactly as spoken. Hindi in Devanagari, English in Latin letters. Output only the transcript. If there is no clear human speech output nothing."))
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            val r = post(g.base + "/models/" + m + ":generateContent", mapOf("x-goog-api-key" to key.trim()), body.toString())
            JSONObject(r).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text", "")?.trim() ?: ""
        }
    }

    /** Speech to text through a Whisper endpoint (OpenAI, Groq). */
    fun transcribe(prov: Prov, key: String, base: String, wav: ByteArray): String {
        val b = "----jarvis" + System.nanoTime()
        val out = ByteArrayOutputStream()
        fun field(n: String, v: String) { out.write(("--$b\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n").toByteArray()) }
        field("model", prov.stt); field("response_format", "json")
        out.write(("--$b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.wav\"\r\nContent-Type: audio/wav\r\n\r\n").toByteArray())
        out.write(wav); out.write(("\r\n--$b--\r\n").toByteArray())
        var last: Exception? = null
        for (attempt in 0 until 3) {
            try {
                val endpoint = URL(base.trimEnd('/') + "/audio/transcriptions")
                require(endpoint.protocol.equals("https", true)) { "Blocked insecure HTTP speech endpoint." }
                require(endpoint.userInfo == null) { "Credentials are not allowed inside API URLs." }
                val u = endpoint.openConnection() as HttpURLConnection
                u.instanceFollowRedirects = false
                u.useCaches = false
                u.requestMethod = "POST"; u.doOutput = true; u.connectTimeout = 12000; u.readTimeout = 45000
                u.setRequestProperty("Authorization", "Bearer " + key.trim()); u.setRequestProperty("Content-Type", "multipart/form-data; boundary=$b")
                u.outputStream.use { it.write(out.toByteArray()) }
                val ok = u.responseCode in 200..299
                val txt = (if (ok) u.inputStream else u.errorStream)?.bufferedReader()?.use { it.readText().take(1_000_000) } ?: ""
                if (!ok) throw HttpErr(u.responseCode, errMsg(txt, u.responseCode))
                return JSONObject(txt).optString("text", "")
            } catch (e: HttpErr) { last = e; if (e.code in listOf(429, 500, 502, 503, 504)) Thread.sleep(1200L * (attempt + 1)) else throw e }
        }
        throw last ?: Exception("Voice recognition is busy")
    }

    fun parse(raw: String): JSONObject? {
        var start = -1
        var depth = 0
        var inString = false
        var escaped = false
        for (i in raw.indices) {
            val ch = raw[i]
            if (start < 0) {
                if (ch == '{') { start = i; depth = 1 }
                continue
            }
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        try { return JSONObject(raw.substring(start, i + 1)) } catch (_: Exception) {
                            start = -1
                        }
                    }
                }
            }
        }
        // A provider may truncate a JSON reply mid-string (for example at the output-token limit).
        // Recover the speakable fields so raw JSON is never shown to the user as a chat answer.
        fun partialString(key: String): String {
            val match = Regex("\\\""+Regex.escape(key)+"\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"\\\\])*)").find(raw) ?: return ""
            val encoded = match.groupValues[1]
            return try { JSONObject("{\"v\":\"$encoded\"}").optString("v") }
            catch (_: Exception) { encoded.replace("\\\\n", "\\n").replace("\\\\\"", "\\\"").replace("\\\\\\\\", "\\\\") }
        }
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("```")) {
            val say = partialString("voice_script").ifBlank { partialString("say") }
            val display = partialString("ui_markdown").ifBlank { partialString("display") }.ifBlank { say }
            val heard = partialString("heard")
            if (say.isNotBlank() || display.isNotBlank() || heard.isNotBlank()) {
                return JSONObject().put("heard", heard).put("voice_script", say.ifBlank { display })
                    .put("ui_markdown", display.ifBlank { say }).put("say", say.ifBlank { display })
                    .put("display", display.ifBlank { say }).put("links", JSONArray())
                    .put("follow_ups", JSONArray()).put("mood", "friendly").put("actions", JSONArray())
            }
        }
        return null
    }
}
