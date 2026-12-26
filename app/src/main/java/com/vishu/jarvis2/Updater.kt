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

/** Self-update from a tiny raw-GitHub manifest, plus remote.json for prompts and skills. */
object Updater {
    const val OWNER = "vishalsingla9900"
    const val REPO = "JARVIS-APP"
    @Volatile var newVersion = 0L
    @Volatile var apkUrl = ""
    @Volatile var notes = ""
    @Volatile private var apkSha256 = ""

    private fun get(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "jarvis-app")
        c.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (c.responseCode !in 200..299) throw Exception("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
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

    /** Read a cache-busted manifest from raw.githubusercontent.com; no GitHub API/rate limit required. */
    fun check(ctx: Context): Boolean {
        val manifestUrl = "https://raw.githubusercontent.com/$OWNER/$REPO/main/update.json?ts=" + System.currentTimeMillis()
        val j = JSONObject(get(manifestUrl))
        val version = j.optLong("version", 0L)
        val url = j.optString("apkUrl", "")
        val digest = j.optString("sha256", "").lowercase()
        if (version <= 0L) throw Exception("Update manifest has an invalid build number.")
        val expectedPrefix = "https://github.com/$OWNER/$REPO/releases/download/build-$version/"
        if (!url.startsWith(expectedPrefix) || !url.endsWith("/app-debug.apk")) {
            throw Exception("Update manifest contains an invalid APK URL.")
        }
        if (!digest.matches(Regex("[0-9a-f]{64}"))) {
            throw Exception("Update manifest has an invalid APK checksum.")
        }
        newVersion = version
        apkUrl = url
        apkSha256 = digest
        notes = j.optString("notes", "JARVIS build $version")
        return version > current(ctx)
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
        val partial = File(ctx.cacheDir, "update.apk.part")
        var conn: HttpURLConnection? = null
        try {
            progress("Downloading update…")
            partial.delete()
            var downloadUrl = url
            var redirects = 0
            var expected = -1L
            while (true) {
                conn = URL(downloadUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 25000
                conn.readTimeout = 120000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "JARVIS-Android-Updater")
                conn.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.connect()
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")
                        ?: throw Exception("Download redirect did not include a destination.")
                    if (++redirects > 6) throw Exception("Too many APK download redirects.")
                    val next = URL(URL(downloadUrl), location)
                    if (next.protocol != "https") throw Exception("APK download redirected to an insecure URL.")
                    conn.disconnect()
                    conn = null
                    downloadUrl = next.toString()
                    continue
                }
                if (code !in 200..299) throw Exception("Download server returned HTTP $code")
                expected = conn.contentLengthLong
                val mime = conn.contentType.orEmpty().lowercase()
                if (mime.contains("text/html")) throw Exception("Download server returned a web page instead of the APK.")
                conn.inputStream.use { input ->
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > 0) output.write(buffer, 0, count)
                        }
                        output.flush()
                    }
                }
                break
            }
            if (!partial.exists() || partial.length() < 500_000L || (expected > 0 && partial.length() != expected)) {
                throw Exception("APK download incomplete (${partial.length()} bytes; expected ${expected}). Please retry on a stable connection.")
            }
            if (f.exists()) f.delete()
            if (!partial.renameTo(f)) throw Exception("Could not finalize the downloaded APK file.")
            val digest = MessageDigest.getInstance("SHA-256")
            f.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) digest.update(buffer, 0, count)
                }
            }
            val actualDigest = digest.digest().joinToString("") { "%02x".format(it) }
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
            partial.delete()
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
