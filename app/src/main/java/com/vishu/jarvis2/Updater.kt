package com.vishu.jarvis2

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Self-update from GitHub Releases, plus a small remote.json that changes prompts and skills with no reinstall. */
object Updater {
    const val OWNER = "vishalsingla9900"
    const val REPO = "JARVIS-APP"
    @Volatile var newVersion = 0L
    @Volatile var apkUrl = ""
    @Volatile var notes = ""
    @Volatile private var apkSha256 = ""

    private fun get(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000; c.setRequestProperty("User-Agent", "jarvis-app")
        if (c.responseCode !in 200..299) throw Exception("HTTP " + c.responseCode)
        return c.inputStream.bufferedReader().readText()
    }

    fun current(ctx: Context): Long = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    } catch (e: Exception) { 0L }

    /** Returns the signing certificates used by an installed or downloaded APK. */
    private fun signerSet(info: PackageInfo): Set<String> {
        return if (android.os.Build.VERSION.SDK_INT >= 28) {
            val signing = info.signingInfo ?: return emptySet()
            val signatures = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
            signatures.map { it.toCharsString() }.toSet()
        } else {
            @Suppress("DEPRECATION")
            (info.signatures ?: emptyArray()).map { it.toCharsString() }.toSet()
        }
    }

    /** True when a newer APK exists in the latest GitHub release. Call off the main thread. */
    fun check(ctx: Context): Boolean {
        // GitHub's /releases/latest can briefly point to an older build when
        // several Actions runs publish concurrently. Inspect recent releases
        // and select the highest numeric build tag instead of trusting publish order.
        val releases = JSONArray(get("https://api.github.com/repos/$OWNER/$REPO/releases?per_page=30"))
        var best: JSONObject? = null
        var bestVersion = 0L
        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) continue
            val tag = release.optString("tag_name", "")
            val version = Regex("(\\d+)$").find(tag)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            if (version > bestVersion) {
                val assets = release.optJSONArray("assets") ?: JSONArray()
                var hasApk = false
                for (aIndex in 0 until assets.length()) {
                    if (assets.optJSONObject(aIndex)?.optString("name") == "app-debug.apk") {
                        hasApk = true
                        break
                    }
                }
                if (hasApk) {
                    best = release
                    bestVersion = version
                }
            }
        }
        val j = best ?: throw Exception("No published JARVIS APK release found.")
        val assets = j.optJSONArray("assets") ?: JSONArray()
        var url = ""
        var digest = ""
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name") == "app-debug.apk") {
                url = a.optString("browser_download_url")
                digest = a.optString("digest").removePrefix("sha256:").lowercase()
                break
            }
        }
        newVersion = bestVersion; apkUrl = url; apkSha256 = digest; notes = j.optString("name", "")
        return url.isNotEmpty() && digest.matches(Regex("[0-9a-f]{64}")) && bestVersion > current(ctx)
    }

    /** Downloads the APK and hands it to Android's installer (Android always asks you to tap Install once). */
    fun install(ctx: Context, progress: (String) -> Unit) {
        val url = apkUrl
        if (url.isBlank()) { progress("Update link missing. Check for updates again."); return }
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.getSharedPreferences("jarvis_update", Context.MODE_PRIVATE).edit()
                .putBoolean("resume_after_install_permission", true).apply()
            progress("One-time Android permission needed. Return to JARVIS after allowing installs; the download will resume automatically.")
            Tools.launch(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + ctx.packageName)))
            return
        }
        val f = File(ctx.cacheDir, "update.apk")
        var conn: HttpURLConnection? = null
        try {
            progress("Downloading update…")
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 20000
            conn.readTimeout = 90000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "JARVIS-Android-Updater")
            conn.connect()
            val code = conn.responseCode
            if (code !in 200..299) throw Exception("Download server returned HTTP $code")
            val expected = conn.contentLengthLong
            conn.inputStream.use { input -> f.outputStream().use { output -> input.copyTo(output) } }
            if (!f.exists() || f.length() < 500_000L || (expected > 0 && f.length() != expected)) {
                throw Exception("APK download incomplete (${f.length()} bytes). Please retry on a stable connection.")
            }
            val actualDigest = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            if (apkSha256.isBlank() || !actualDigest.equals(apkSha256, true)) {
                throw Exception("Downloaded APK checksum does not match the GitHub release. Download cancelled for safety.")
            }
            val signingFlag = if (android.os.Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            @Suppress("DEPRECATION")
            val archive = ctx.packageManager.getPackageArchiveInfo(f.absolutePath, signingFlag)
                ?: throw Exception("Downloaded file is not a valid Android APK.")
            if (archive.packageName != ctx.packageName) throw Exception("This update belongs to a different app package.")
            val installedInfo = ctx.packageManager.getPackageInfo(ctx.packageName, signingFlag)
            val installedSigners = signerSet(installedInfo)
            val downloadedSigners = signerSet(archive)
            if (installedSigners.isNotEmpty() && downloadedSigners.isNotEmpty() && installedSigners != downloadedSigners) {
                throw Exception("Signing key mismatch. Android cannot update this installation with the downloaded APK. A matching original signing key is required.")
            }
            val downloadedCode = if (android.os.Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
            if (downloadedCode <= current(ctx)) {
                throw Exception("Downloaded build $downloadedCode is not newer than installed build ${current(ctx)}.")
            }
            progress("Download verified. Opening Android installer…")
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(ctx.packageName)
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                f.inputStream().use { input ->
                    session.openWrite("jarvis-update.apk", 0, f.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val intent = Intent(ctx, InstallReceiver::class.java).setAction("jarvis.INSTALL.$id")
                val pending = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                progress("Android installer is starting. Approve the Install prompt.")
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            f.delete()
            progress("Update failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    /** remote.json in the repo: {"prompt":"extra rules","skills":[{"name":"good night","steps":"time; battery"}],"notice":"text"} */
    fun remote(ctx: Context) {
        val p = ctx.getSharedPreferences("j", 0)
        if (System.currentTimeMillis() - p.getLong("remote_at", 0) < 90 * 1000) return
        val j = JSONObject(get("https://raw.githubusercontent.com/$OWNER/$REPO/main/remote.json"))
        val ui = j.optJSONObject("ui") ?: JSONObject()
        val editor = p.edit()
            .putString("remote_prompt", j.optString("prompt", ""))
            .putString("remote_skills", (j.optJSONArray("skills") ?: JSONArray()).toString())
            .putString("remote_notice", j.optString("notice", ""))
            .putString("ui_brand", ui.optString("brand", "J A R V I S"))
            .putString("ui_home_title", ui.optString("homeTitle", "STANDBY"))
            .putString("ui_home_subtitle", ui.optString("homeSubtitle", "Tap LIVE and just talk"))
            .putString("ui_accent", ui.optString("accent", "#5EE7FF"))
            .putString("ui_secondary", ui.optString("secondary", "#B07CFF"))
            .putString("ui_quick_actions", (ui.optJSONArray("quickActions") ?: JSONArray(listOf("torch", "battery", "time"))).toString())
            .putLong("remote_at", System.currentTimeMillis())
        editor.apply()
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val installIntent = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (installIntent != null) Tools.launch(installIntent)
            }
            PackageInstaller.STATUS_SUCCESS -> Tools.toast("JARVIS update installed. Reopen the app.")
            else -> {
                val detail = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                val message = when {
                    detail.contains("UPDATE_INCOMPATIBLE", true) || detail.contains("signatures", true) ->
                        "Update blocked: this APK was signed with a different key. A one-time reinstall with a stable signing key is required."
                    detail.isNotBlank() -> "Android could not install the update: $detail"
                    else -> "Android could not install the update (code $status)."
                }
                Tools.toast(message)
            }
        }
    }
}
