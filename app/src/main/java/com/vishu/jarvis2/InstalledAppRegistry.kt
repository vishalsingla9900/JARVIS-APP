package com.vishu.jarvis2

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.Locale

/**
 * Runtime catalogue of launchable apps. Discovery uses Android launcher visibility,
 * not a maintained list of individual package names.
 */
object InstalledAppRegistry {
    data class InstalledApp(val label: String, val packageName: String)

    sealed class Match {
        data class Found(val app: InstalledApp) : Match()
        data class Ambiguous(val apps: List<InstalledApp>) : Match()
        object NotFound : Match()
    }

    data class OpenResult(val opened: Boolean, val message: String, val app: InstalledApp? = null)

    @Suppress("DEPRECATION")
    fun installed(context: Context): List<InstalledApp> {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentActivities(launcher, 0)
        }
        val byPackage = LinkedHashMap<String, InstalledApp>()
        for (resolved in activities) {
            val activity = resolved.activityInfo ?: continue
            if (!activity.exported) continue
            val packageName = activity.packageName ?: continue
            val label = try {
                resolved.loadLabel(pm)?.toString()?.trim().orEmpty()
            } catch (_: Exception) {
                ""
            }.ifBlank { packageName.substringAfterLast('.') }
            byPackage.putIfAbsent(packageName, InstalledApp(label, packageName))
        }
        return byPackage.values.sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    fun resolve(context: Context, spokenName: String): Match {
        val query = cleanQuery(spokenName)
        if (query.isBlank()) return Match.NotFound
        val ranked = installed(context).map { it to score(query, it) }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return Match.NotFound
        if (best.second < 0.62) return Match.NotFound
        val second = ranked.getOrNull(1)
        if (second != null && second.second >= 0.68 && best.second - second.second < 0.09) {
            return Match.Ambiguous(
                ranked.takeWhile { best.second - it.second < 0.09 }.take(4).map { it.first }
            )
        }
        return Match.Found(best.first)
    }

    fun open(context: Context, spokenName: String): OpenResult {
        val appContext = context.applicationContext
        return when (val match = resolve(appContext, spokenName)) {
            is Match.Found -> {
                val intent = appContext.packageManager.getLaunchIntentForPackage(match.app.packageName)
                    ?: return OpenResult(false, "This app has no launchable activity.", match.app)
                try {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(intent)
                    OpenResult(true, "Opening " + match.app.label + ".", match.app)
                } catch (error: Exception) {
                    OpenResult(
                        false,
                        "Android could not open " + match.app.label + ": " +
                            (error.message ?: "launch blocked"),
                        match.app
                    )
                }
            }
            is Match.Ambiguous -> OpenResult(
                false,
                "More than one installed app matches. Please specify: " +
                    match.apps.joinToString(", ") { it.label } + "."
            )
            Match.NotFound -> OpenResult(false, "No matching launchable app was found on this device.")
        }
    }

    fun bestMatchScore(apps: List<InstalledApp>, utterance: String): Double {
        val query = cleanQuery(utterance)
        if (query.isBlank()) return 0.0
        return apps.maxOfOrNull { score(query, it) } ?: 0.0
    }

    fun promptContext(context: Context, limit: Int = 160, query: String? = null): String {
        val apps = installed(context)
        if (apps.isEmpty()) return "Installed app discovery returned no launchable apps."
        val safeLimit = limit.coerceIn(1, 200)
        val rankedApps = if (query.isNullOrBlank()) apps else
            apps.sortedWith(
                compareByDescending<InstalledApp> { score(cleanQuery(query), it) }
                    .thenBy { it.label.lowercase(Locale.ROOT) }
            )
        val names = rankedApps.take(safeLimit).joinToString(", ") { it.label }
        val suffix = if (rankedApps.size > safeLimit) ", and " + (rankedApps.size - safeLimit) + " more" else ""
        return "Installed launchable apps discovered from this device: " + names + suffix +
            ". Resolve app names from this runtime catalogue; do not assume an app is installed."
    }

    private fun score(query: String, app: InstalledApp): Double {
        return maxOf(
            ContactResolver.similarity(query, app.label),
            ContactResolver.similarity(query, app.packageName)
        )
    }

    private fun cleanQuery(value: String): String {
        val commandWords = Regex(
            "(?i)\\b(?:please|open|launch|start|app|application|and|then|send|message|msg|call|video|voice|to|the|me|my|in|on|khol|kholo|kholna|khol\\s+do|karo|kar|bhejo|bhej|do|dikhao|खोलो|खोल|करो|कर|भेजो|भेज|दिखाओ)\\b"
        )
        return value.lowercase(Locale.ROOT)
            .replace(commandWords, " ")
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
