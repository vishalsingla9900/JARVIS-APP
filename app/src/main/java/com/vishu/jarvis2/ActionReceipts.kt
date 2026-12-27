package com.vishu.jarvis2

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Small privacy-preserving action ledger. It stores outcomes, never message bodies or secrets. */
object ActionReceipts {
    private const val KEY = "action_receipts"
    private const val MAX_ITEMS = 40

    @Synchronized
    fun record(type: String, status: String, verification: String, evidence: String = "") {
        val prefs = try { Brain.p() } catch (_: UninitializedPropertyAccessException) { return }
        val items = try { JSONArray(prefs.getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        items.put(
            JSONObject()
                .put("action_id", UUID.randomUUID().toString())
                .put("type", type.take(40))
                .put("status", status.take(20))
                .put("verification", verification.take(60))
                .put("evidence", evidence.take(180))
                .put("timestamp", System.currentTimeMillis())
        )
        while (items.length() > MAX_ITEMS) items.remove(0)
        prefs.edit().putString(KEY, items.toString()).apply()
    }

    fun latest(): JSONObject? {
        val prefs = try { Brain.p() } catch (_: UninitializedPropertyAccessException) { return null }
        val items = try { JSONArray(prefs.getString(KEY, "[]")) } catch (_: Exception) { JSONArray() }
        return items.optJSONObject(items.length() - 1)
    }
}
