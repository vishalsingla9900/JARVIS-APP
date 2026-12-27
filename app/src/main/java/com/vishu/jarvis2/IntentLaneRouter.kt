package com.vishu.jarvis2

import org.json.JSONArray

enum class IntentLane {
    ANSWER_DIRECT,
    WEB_NAVIGATE,
    DEVICE_ACTION,
    HYBRID_CHAIN
}

/** Explicitly classifies the tool plan before sequential execution. */
object IntentLaneRouter {
    fun classify(actions: JSONArray?): IntentLane {
        if (actions == null || actions.length() == 0) return IntentLane.ANSWER_DIRECT
        var hasWeb = false
        var hasDevice = false
        for (i in 0 until actions.length()) {
            val type = actions.optJSONObject(i)?.optString("type")?.trim()?.lowercase().orEmpty()
            if (type.isBlank()) continue
            if (type == "web_search" || type == "open_url") hasWeb = true else hasDevice = true
        }
        return when {
            hasWeb && hasDevice -> IntentLane.HYBRID_CHAIN
            hasWeb -> IntentLane.WEB_NAVIGATE
            hasDevice -> IntentLane.DEVICE_ACTION
            else -> IntentLane.ANSWER_DIRECT
        }
    }
}
