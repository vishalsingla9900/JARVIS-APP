package com.vishu.jarvis2
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.webkit.WebResourceRequest
import android.webkit.SslErrorHandler
import android.net.http.SslError
import android.app.NotificationManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.media.projection.MediaProjectionManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.SpannableStringBuilder
import android.text.style.StyleSpan
import android.text.style.ClickableSpan
import android.text.method.LinkMovementMethod
import android.text.TextPaint
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    companion object {
        @Volatile private var active: MainActivity? = null
        fun updateStreamingText(text: String) {
            val activity = active ?: return
            activity.runOnUiThread {
                activity.homeWeb?.evaluateJavascript("window.jarvisSetStreamingText && window.jarvisSetStreamingText(" + JSONObject.quote(text) + ")", null)
            }
        }

        fun openWebsite(url: String): Boolean {
            val uri = try { Uri.parse(url.trim()) } catch (_: Exception) { null } ?: return false
            if (uri.scheme !in listOf("https", "http") || uri.host.isNullOrBlank() || uri.userInfo != null) return false
            val activity = active ?: return false
            activity.runOnUiThread { activity.openInAppBrowser(uri.toString()) }
            return true
        }
    }

    private val screenShareRequest = 9201
    private val backupExportRequest = 9301
    private val backupImportRequest = 9302
    private var BG = 0xFF000000.toInt(); private var CY = 0xFF5EE7FF.toInt(); private var VI = 0xFFB07CFF.toInt()
    private val DIM = 0xFF9AB2C6.toInt(); private val LINE = 0x5578DCFF.toInt(); private val CARD = 0x220D1B30.toInt()
    private var tab = 0
    private var content: FrameLayout? = null
    private var hState: TextView? = null; private var hSub: TextView? = null; private var hud: TextView? = null
    private var hChat: LinearLayout? = null; private var hScroll: ScrollView? = null
    private var orbV: OrbView? = null; private var hudView: HudDashboardView? = null; private var liveB: TextView? = null
    private var homeMic: ImageButton? = null
    private var homeWeb: WebView? = null
    private val tapTone by lazy { ToneGenerator(AudioManager.STREAM_SYSTEM, 32) }
    private fun tapBeep() { try { tapTone.startTone(ToneGenerator.TONE_PROP_BEEP2, 65) } catch (_: Exception) {} }
    private val navs = ArrayList<TextView>()
    private var pendingLive = false
    private var autoLiveAttempted = false
    private var chatRenderKey = ""
    private val remoteRefreshHandler = Handler(Looper.getMainLooper())
    private val remoteRefreshTask = object : Runnable {
        override fun run() {
            if (content != null) {
                checkUpdates()
                remoteRefreshHandler.postDelayed(this, 90 * 1000L)
            }
        }
    }

    private val ui: (String) -> Unit = { s ->
        hState?.text = if (s == "Standby" && !Brain.on) (Brain.p().getString("ui_home_title", "STANDBY") ?: "STANDBY") else if (s == "Standby" && Brain.on) "Listening" else s
        hSub?.text = if (Brain.on) "Live · talk any time" else (Brain.p().getString("ui_home_subtitle", "Tap LIVE and just talk") ?: "Tap LIVE and just talk")
        orbV?.amp = when (s) { "Speaking" -> 0.12f; "Listening" -> 0.07f; "Thinking" -> 0.1f; else -> 0.04f }
        hudView?.stateLabel = if (Brain.on) s else "STANDBY"
        liveB?.text = if (Brain.on) "STOP" else "LIVE"
        homeMic?.background = shape(if (Brain.on) 0xFFFF7777.toInt() else CY, if (Brain.on) 0xFFFF7777.toInt() else CY, 24)
        homeMic?.contentDescription = if (Brain.on) "Stop voice conversation" else "Start voice conversation"
        hud?.text = hudText()
        homeWeb?.evaluateJavascript("window.jarvisSetState && window.jarvisSetState(" + org.json.JSONObject.quote(s) + ")", null)
        pushChatToWeb()
        fillChat()
    }
    private val researchUi: (String) -> Unit = { payload ->
        homeWeb?.evaluateJavascript("window.jarvisSetResearch && window.jarvisSetResearch(" + JSONObject.quote(payload) + ")", null)
    }

    // ---------- small UI helpers ----------
    private fun dp(i: Int) = (i * resources.displayMetrics.density).toInt()
    private fun shape(fill: Int, stroke: Int, r: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(r).toFloat()
        setStroke(dp(1).coerceAtLeast(1), if (stroke == Color.TRANSPARENT) stroke else (stroke and 0x00FFFFFF) or 0x88000000.toInt())
    }
    private fun tv(t: String, sz: Float, c: Int = Color.WHITE) = TextView(this).apply { text = t; textSize = sz; setTextColor(c) }
    private fun lp(w: Int, h: Int, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = LinearLayout.LayoutParams(w, h).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }
    private fun pill(t: String, filled: Boolean = false, f: () -> Unit): TextView = TextView(this).apply {
        text = t; textSize = 14f; letterSpacing = 0.06f; gravity = Gravity.CENTER
        setTextColor(if (filled) BG else CY); setPadding(dp(24), dp(12), dp(24), dp(12))
        background = shape(if (filled) CY else BG, CY, 40)
        layoutParams = lp(-2, -2, 6, 10, 6, 10)
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); tapBeep(); f() }
    }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x33172A42, 0x220A182C)).apply {
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), 0x5578DCFF)
        }
        elevation = dp(3).toFloat()
        setPadding(dp(20), dp(18), dp(20), dp(18)); layoutParams = lp(-1, -2, 0, 14, 0, 14)
    }
    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint; setHintTextColor(DIM); setTextColor(Color.WHITE); textSize = 14f
        inputType = InputType.TYPE_CLASS_TEXT; background = shape(0x221B3048, 0x5578DCFF, 16)
        setPadding(dp(16), dp(12), dp(16), dp(12)); layoutParams = lp(-1, -2, 0, 8, 0, 8)
    }
    private fun page(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(14), dp(22), dp(24)) }

    private fun scroll(v: View): ScrollView = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        addView(v)
    }

    private fun title(t: String, sub: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(8))
        addView(tv(t, 26f).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) })
        if (sub.isNotEmpty()) addView(tv(sub, 12f, DIM))
    }

    private fun open(i: Intent) { try { startActivity(i) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    private fun appInfo() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    private fun googleDeviceId(): String {
        val prefs = Brain.p()
        val existing = prefs.getString("google_device_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString("google_device_id", created).apply()
        return created
    }
    private fun googleStart() {
        val id = googleDeviceId()
        val url = "https://jarvis-auth-api.vishal1604422.workers.dev/oauth/google/start?device_id=" + Uri.encode(id)
        open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
    private fun googleStatus(target: TextView) {
        target.text = "Checking Google connection…"
        Thread {
            try {
                val url = URL("https://jarvis-auth-api.vishal1604422.workers.dev/google/status?device_id=" + Uri.encode(googleDeviceId()))
                val connection = (url.openConnection() as HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 10000; readTimeout = 10000 }
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val data = JSONObject(response)
                val message = if (data.optBoolean("connected")) "Connected: " + data.optString("email") else "Google is not connected yet."
                runOnUiThread { target.text = message }
            } catch (e: Exception) {
                runOnUiThread { target.text = "Could not check Google connection. Try again." }
            }
        }.start()
    }
    private fun refreshGoogleProfileForHome() {
        Thread {
            val profile = JSONObject()
            try {
                val url = URL("https://jarvis-auth-api.vishal1604422.workers.dev/google/status?device_id=" + Uri.encode(googleDeviceId()))
                val connection = (url.openConnection() as HttpURLConnection).apply { requestMethod = "GET"; connectTimeout = 10000; readTimeout = 10000 }
                val body = (if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream).bufferedReader().use { it.readText() }
                connection.disconnect()
                val data = JSONObject(body)
                profile.put("connected", data.optBoolean("connected", false))
                profile.put("email", data.optString("email", ""))
                profile.put("name", data.optString("name", ""))
                profile.put("picture", data.optString("picture", ""))
            } catch (_: Exception) { profile.put("connected", false) }
            runOnUiThread {
                homeWeb?.evaluateJavascript("window.jarvisSetGoogleProfile && window.jarvisSetGoogleProfile(" + JSONObject.quote(profile.toString()) + ")", null)
            }
        }.start()
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun hudText(): String {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) + "  ·  " + bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + "%"
    }

    // ---------- avatar photo ----------
    private fun avatar(): Bitmap? {
        if (Brain.p().getString("avatar", "") != "photo") return null
        val f = File(filesDir, "avatar.png"); return if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    }
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == screenShareRequest) {
            if (res == RESULT_OK && data != null) {
                val i = Intent(this, ScreenShareService::class.java).apply {
                    putExtra(ScreenShareService.EXTRA_RESULT, res)
                    putExtra(ScreenShareService.EXTRA_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                Tools.toast("Live screen sharing started. JARVIS can now view frames during tasks.")
            } else Tools.toast("Screen sharing was not started.")
            if (content != null) show(tab)
        } else if (req == backupExportRequest && res == RESULT_OK && data?.data != null) {
            exportBackup(data.data!!)
        } else if (req == backupImportRequest && res == RESULT_OK && data?.data != null) {
            importBackup(data.data!!)
        } else if (req == 77 && res == RESULT_OK && data?.data != null) {
            try {
                val o = BitmapFactory.Options().apply { inSampleSize = 2 }
                val bmp = contentResolver.openInputStream(data.data!!)?.use { BitmapFactory.decodeStream(it, null, o) }
                if (bmp != null) {
                    val k = 640f / maxOf(bmp.width, bmp.height); val sc = if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
                    File(filesDir, "avatar.png").outputStream().use { sc.compress(Bitmap.CompressFormat.PNG, 95, it) }
                    Brain.p().edit().putString("avatar", "photo").apply()
                }
            } catch (e: Exception) { Tools.toast("Could not use that photo") }
            if (content != null) show(tab)
        }
    }

    // ---------- lifecycle ----------
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); active = this; Brain.init(this); applyRemoteUi(); Brain.unmuteBeeps()
        UpdateCheckWorker.schedule(this)
        window.statusBarColor = BG; window.navigationBarColor = BG
        if (!GoogleOAuth.hasSession(this)) googleLoginScreen() else if (Brain.key().isEmpty()) onboarding() else {
            shell()
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !Brain.p().getBoolean("update_notification_permission_asked", false)) {
                Brain.p().edit().putBoolean("update_notification_permission_asked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 804)
            }
        }
        handleGoogleLoginIntent(intent)
    }
    private fun googleLoginScreen(message: String = "Sign in securely with your Google account.") {
        content = null
        val c = page().apply { setBackgroundColor(BG); setPadding(dp(28), dp(70), dp(28), dp(40)); gravity = Gravity.CENTER_HORIZONTAL }
        c.addView(tv("J A R V I S", 17f, CY).apply { letterSpacing = 0.35f; gravity = Gravity.CENTER })
        c.addView(tv("Welcome back", 30f).apply { gravity = Gravity.CENTER; setPadding(0, dp(30), 0, dp(8)) })
        c.addView(tv(message, 14f, DIM).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(28)) })
        c.addView(pill("Continue with Google", true) { try { GoogleOAuth.start(this) } catch (_: Exception) { Tools.toast("Google sign-in could not be opened.") } }.apply { gravity = Gravity.CENTER; layoutParams = lp(-1, -2, 0, 12, 0, 12) })
        c.addView(tv("Your Google email will be linked to your JARVIS account automatically.", 12f, DIM).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(18), dp(8), 0) })
        setContentView(scroll(c).apply { setBackgroundColor(BG) })
    }

    private fun handleGoogleLoginIntent(i: Intent?) {
        val u = i?.data ?: return
        if (u.scheme != "jarvis" || u.host != "auth" || u.path != "/google") return
        val code = u.getQueryParameter("code") ?: return googleLoginScreen("Login link is missing. Please try again.")
        setIntent(Intent(this, MainActivity::class.java))
        googleLoginScreen("Finishing Google sign-in…")
        GoogleOAuth.complete(this, code) { success, email ->
            if (success) { Tools.toast("Signed in as " + (email ?: "your Google account")); if (Brain.key().isEmpty()) onboarding() else shell() }
            else googleLoginScreen("Google sign-in could not be completed. Please try again.")
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleGoogleLoginIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val updatePrefs = getSharedPreferences("jarvis_update", Context.MODE_PRIVATE)
        if (updatePrefs.getBoolean("resume_after_install_permission", false)) {
            updatePrefs.edit().remove("resume_after_install_permission").apply()
            if (packageManager.canRequestPackageInstalls()) {
                Handler(Looper.getMainLooper()).post { doUpdate() }
            } else {
                Tools.toast("Install permission was not enabled. JARVIS update is waiting.")
            }
        }
        Brain.listeners.remove(ui); Brain.listeners.add(ui)
        Brain.researchListeners.remove(researchUi); Brain.researchListeners.add(researchUi)
        if (content != null) {
            show(tab)
            checkUpdates()
            remoteRefreshHandler.removeCallbacks(remoteRefreshTask)
            remoteRefreshHandler.postDelayed(remoteRefreshTask, 90 * 1000L)
        }
        maybeAutoStartLive()
    }
    override fun onPause() {
        remoteRefreshHandler.removeCallbacks(remoteRefreshTask)
        super.onPause(); Brain.listeners.remove(ui); Brain.researchListeners.remove(researchUi)
    }

    // Android edge-back from any in-app page returns to the JARVIS home screen.
    // The app is only allowed to finish when Back is pressed again from Home.
    @Deprecated("Use the platform back dispatcher when migrating to AndroidX Activity")
    override fun onBackPressed() {
        if (content != null && tab != 0) {
            show(0)
            return
        }
        super.onBackPressed()
    }

    private fun applyRemoteUi() {
        val p = Brain.p()
        fun color(key: String, fallback: Int): Int = try { Color.parseColor(p.getString(key, "") ?: "") } catch (_: Exception) { fallback }
        CY = color("ui_accent", 0xFF5EE7FF.toInt())
        VI = color("ui_secondary", 0xFFB07CFF.toInt())
    }

    private fun checkUpdates() {
        val p = Brain.p()
        if (System.currentTimeMillis() - p.getLong("upd_at", 0) < 90 * 1000) return
        p.edit().putLong("upd_at", System.currentTimeMillis()).apply()
        Thread {
            var remoteChanged = false
            try { Updater.remote(this); remoteChanged = true } catch (e: Exception) {}
            try {
                val updateAvailable = Updater.check(this)
                if (remoteChanged || updateAvailable) runOnUiThread {
                    applyRemoteUi()
                    if (tab == 0 || tab == 1 || tab == 4) show(tab)
                }
            } catch (e: Exception) {
                if (remoteChanged) runOnUiThread { applyRemoteUi(); if (tab == 0 || tab == 4) show(tab) }
            }
        }.start()
    }
    private fun doUpdate() {
        Tools.toast("Updating…")
        Thread { try { Updater.install(this) { m -> Tools.toast(m) } } catch (e: Exception) { Tools.toast("Update failed: " + e.message) } }.start()
    }

    // ---------- AI engine form (first screen and Settings) ----------
    private fun engineForm(c: LinearLayout, after: () -> Unit) {
        val cur = Llm.load()
        var pid = cur.prov.id
        val provB = pill("") {}
        val model = field("Model name"); val base = field("Base URL (only needed for Custom, Ollama, LM Studio)")
        val key = field("API key").apply { isSingleLine = true }
        val msg = tv("", 13f, DIM)
        fun setProv(id: String, reset: Boolean, restoreSavedKey: Boolean = false) {
            pid = id; val p = Llm.byId(id); provB.text = p.name + "  ▾"
            if (reset) { model.setText(p.model); base.setText(p.base) }
            if (restoreSavedKey) key.setText(Llm.savedKey(id))
        }
        model.setText(cur.model); base.setText(cur.base); key.setText(cur.key); setProv(pid, false)
        provB.setOnClickListener {
            AlertDialog.Builder(this).setTitle("AI provider").setItems(Llm.provs.map { it.name }.toTypedArray()) { _, w -> setProv(Llm.provs[w].id, true, true) }.show()
        }
        key.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
            override fun afterTextChanged(s: Editable?) { val g = Llm.guess(s?.toString()?.trim() ?: ""); if (g.isNotEmpty() && g != pid) setProv(g, true) }
        })

        fun cfgNow(): Cfg {
            val p = Llm.byId(pid)
            return Cfg(p, key.text.toString().trim(), model.text.toString().trim().ifEmpty { p.model }, base.text.toString().trim().ifEmpty { p.base })
        }

        fun save(cf: Cfg) {
            val edit = Brain.p().edit()
                .putString("key", cf.key.ifEmpty { "none" })
                .putString("prov", cf.prov.id)
                .putString("model", cf.model)
                .putString("base", cf.base)
            if (cf.key.isNotBlank()) edit.putString("key_${cf.prov.id}", cf.key.trim())
            else edit.remove("key_${cf.prov.id}")
            edit.apply()
            msg.text = "Saved"; after()
        }
        c.addView(provB); c.addView(model); c.addView(base); c.addView(key)
        c.addView(pill("Check and save", true) {
            val cf = cfgNow()
            if (cf.key.isEmpty() && Llm.needsKey(cf.prov)) { msg.text = "Enter the API key first." } else {
                msg.text = "Checking…"
                Thread {
                    try { Llm.ask(cf, listOf("user" to "hi"), null); runOnUiThread { save(cf) } }
                    catch (x: Exception) { runOnUiThread { msg.text = "Not working: " + x.message + "\nIf it only says busy, tap Save without checking." } }
                }.start()
            }
        })
        c.addView(pill("Save without checking") { val cf = cfgNow(); if (cf.key.isNotEmpty() || !Llm.needsKey(cf.prov)) save(cf) else msg.text = "Enter the API key first." })
        c.addView(msg)
    }

    private fun onboarding() {
        content = null
        val c = page().apply { setBackgroundColor(BG); setPadding(dp(28), dp(40), dp(28), dp(40)) }
        c.addView(tv("J A R V I S", 15f, CY).apply { letterSpacing = 0.3f })
        c.addView(title("Choose your AI", "Paste any API key. Gemini, OpenAI, Claude, Groq, OpenRouter, DeepSeek, Mistral, xAI and 20 more work. You can change it any time in Settings."))
        c.addView(pill("Get a free Gemini key") { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) })
        engineForm(c) { shell() }
        setContentView(scroll(c).apply { setBackgroundColor(BG) })
    }

    // ---------- shell: full-screen ChatGPT-style workspace; navigation lives in the top menu ----------
    private fun shell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF07111F.toInt())
        }
        val fl = FrameLayout(this)
        content = fl
        root.addView(fl, LinearLayout.LayoutParams(-1, 0, 1f))
        navs.clear()
        setContentView(root)
        if (!Brain.flag("setup", false)) Brain.p().edit().putBoolean("setup", true).apply()
        startNewChat()
        requestCorePermissionsOnLaunch()
        checkUpdates()
    }

    private fun requestCorePermissionsOnLaunch() {
        if (Brain.p().getBoolean("core_permissions_prompted", false)) return
        val wanted = arrayListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS)
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = wanted.filter { !granted(it) }
        Brain.p().edit().putBoolean("core_permissions_prompted", true).apply()
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 3)
    }

    private fun startNewChat() {
        val count = Brain.arr("act").length()
        Brain.p().edit().putInt("chat_start_index", count).apply()
        Brain.publishResearch("")
        Brain.resetConversation()
        show(0)
    }

    private fun show(i: Int) {
        val destination = if (i == 1) 0 else i
        val previousTab = tab
        if (previousTab == 0 && destination != 0) {
            // Do not leave a hidden WebView running behind Settings/Activity.
            homeWeb?.apply { onPause(); stopLoading(); destroy() }
            homeWeb = null
        }
        tab = destination; hState = null; hSub = null; hud = null; hChat = null; hScroll = null; orbV = null; hudView = null; homeMic = null
        val settingsColor = Color.rgb(33, 33, 33)
        window.statusBarColor = if (destination == 4) settingsColor else BG
        window.navigationBarColor = if (destination == 4) settingsColor else BG
        content?.removeAllViews()
        val v = when (destination) { 0 -> home(); 2 -> autos(); 3 -> activityTab(); 5 -> connectors(); else -> settings() }
        content?.addView(v)
        ui(Brain.state)
    }

    // ---------- live voice ----------
    private fun maybeAutoStartLive() {
        if (autoLiveAttempted || content == null || !GoogleOAuth.hasSession(this) || Brain.key().isEmpty()) return
        autoLiveAttempted = true
        if (Brain.p().getBoolean("auto_live", false) && !Brain.on) {
            window.decorView.post { if (!isFinishing && !Brain.on) startVoice() }
        }
    }
    private fun toggleLive() { if (Brain.on) { stopVoice(); return }; startVoice() }
    private fun startVoice() {
        val need = ArrayList<String>()
        if (!granted(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS))need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) { pendingLive = true; requestPermissions(need.toTypedArray(), 1); return }
        startForegroundService(Intent(this, VoiceService::class.java))
    }
    private fun stopVoice() { stopService(Intent(this, VoiceService::class.java)); Brain.stop() }
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) {
        if (pendingLive) { pendingLive = false; if (granted(Manifest.permission.RECORD_AUDIO)) startForegroundService(Intent(this, VoiceService::class.java)) }
        if (content != null) show(tab)
    }
    
    private fun showChatDrawer() {
        val items = arrayOf("New chat", "Home", "Automations", "Activity", "Settings", "Connectors")
        AlertDialog.Builder(this).setTitle("JARVIS").setItems(items) { _, which ->
            when (which) {
                0 -> startNewChat()
                1 -> show(0)
                2 -> show(2)
                3 -> show(3)
                4 -> show(4)
                else -> show(5)
            }
        }.show()
    }

    private fun showChatOptions(anchor: View) {
        val items = arrayOf("New chat", "Google Drive backup", "Restore backup", "Settings")
        AlertDialog.Builder(this).setTitle("More options").setItems(items) { _, which ->
            when (which) {
                0 -> startNewChat()
                1 -> createBackup()
                2 -> chooseBackup()
                else -> show(4)
            }
        }.show()
    }

    // Google Drive appears in Android's file picker when installed and signed in.
    private fun createBackup() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "JARVIS-backup.json")
        }
        startActivityForResult(i, backupExportRequest)
    }

    private fun chooseBackup() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
        }
        startActivityForResult(i, backupImportRequest)
    }

    private fun exportBackup(uri: Uri) {
        try {
            val data = JSONObject()
            for ((key, value) in Brain.p().all) {
                if (key == "key" || key == "sttkey" || key.startsWith("key_") || key.contains("token", true) || key.contains("secret", true)) continue
                when (value) {
                    is String -> data.put(key, value)
                    is Boolean -> data.put(key, value)
                    is Int -> data.put(key, value)
                    is Long -> data.put(key, value)
                    is Float -> data.put(key, value.toDouble())
                }
            }
            data.put("_format", "jarvis-backup-v1")
            contentResolver.openOutputStream(uri)?.use { it.write(data.toString(2).toByteArray(Charsets.UTF_8)) }
                ?: throw IllegalStateException("Could not open backup file")
            Tools.toast("Backup saved. API key was not included for safety.")
        } catch (e: Exception) { Tools.toast("Backup failed: " + (e.message ?: "unknown error")) }
    }

    private fun importBackup(uri: Uri) {
        try {
            val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IllegalStateException("Could not read backup file")
            val data = JSONObject(raw)
            if (data.optString("_format") != "jarvis-backup-v1") throw IllegalArgumentException("Not a JARVIS backup")
            val edit = Brain.p().edit()
            val keys = data.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.startsWith("_") || key == "key" || key == "sttkey" || key.startsWith("key_") || key.contains("token", true) || key.contains("secret", true)) continue
                when (val value = data.get(key)) {
                    is String -> edit.putString(key, value)
                    is Boolean -> edit.putBoolean(key, value)
                    is Int -> edit.putInt(key, value)
                    is Long -> edit.putLong(key, value)
                    is Double -> edit.putFloat(key, value.toFloat())
                }
            }
            edit.apply()
            Tools.toast("Backup restored. Existing API key was kept unchanged.")
            show(tab)
        } catch (e: Exception) { Tools.toast("Restore failed: " + (e.message ?: "unknown error")) }
    }


    private fun openInAppBrowser(rawUrl: String) {
        val uri = try { Uri.parse(rawUrl.trim()) } catch (_: Exception) { null }
        if (uri == null || uri.scheme !in listOf("https", "http") || uri.host.isNullOrBlank() || uri.userInfo != null) {
            Tools.toast("यह सुरक्षित वेबसाइट लिंक नहीं है।"); return
        }
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(6)); setBackgroundColor(0xFF111722.toInt()) }
        val back = tv("‹", 30f, Color.WHITE).apply { gravity = Gravity.CENTER }
        val title = tv(uri.host ?: "Website", 14f, Color.WHITE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        var mainFrameFailed = false
        val web = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    mainFrameFailed = false
                }
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val next = request?.url ?: return true
                    if (next.scheme !in listOf("https", "http") || next.host.isNullOrBlank() || next.userInfo != null) {
                        Tools.toast("यह लिंक JARVIS browser में समर्थित नहीं है।"); return true
                    }
                    return false
                }
                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    handler?.cancel()
                    mainFrameFailed = true
                    ActionReceipts.record("open_url", "failed", "ssl_verification_failed", "secure_connection_rejected")
                    Tools.toast("सुरक्षित कनेक्शन सत्यापित नहीं हुआ।")
                }
                override fun onReceivedError(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        mainFrameFailed = true
                        ActionReceipts.record("open_url", "failed", "main_frame_load_error", "network_error")
                        Tools.toast("वेबसाइट लोड नहीं हुई: " + (error?.description?.toString() ?: "network error"))
                    }
                }
                override fun onReceivedHttpError(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                    errorResponse: android.webkit.WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
                        mainFrameFailed = true
                        ActionReceipts.record("open_url", "failed", "http_error", "http_${errorResponse?.statusCode}")
                        Tools.toast("वेबसाइट ने HTTP " + errorResponse?.statusCode + " error दिया।")
                    }
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    val finalUri = try { Uri.parse(url) } catch (_: Exception) { null }
                    title.text = finalUri?.host ?: "Website"
                    val path = (finalUri?.path ?: "").lowercase()
                    val authWall = finalUri?.host?.contains("accounts.google.com", ignoreCase = true) == true ||
                        listOf("/login", "/signin", "/sign-in", "/oauth", "/authorize", "/account/login").any { path.contains(it) }
                    if (authWall) {
                        ActionReceipts.record("open_url", "blocked", "authentication_wall", "sign_in_required")
                        Tools.toast("इस वेबसाइट पर sign-in जरूरी है। खुद sign in करो; JARVIS credentials नहीं भरेगा।")
                    } else if (!mainFrameFailed &&
                        (finalUri?.scheme == "https" || finalUri?.scheme == "http") &&
                        !finalUri?.host.isNullOrBlank()
                    ) {
                        ActionReceipts.record("open_url", "completed", "webview_page_finished", "page_loaded")
                    }
                }
            }
        }
        back.setOnClickListener { if (web.canGoBack()) web.goBack() else dialog.dismiss() }
        bar.addView(back, LinearLayout.LayoutParams(dp(44), dp(46)))
        bar.addView(title, LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(tv("↻", 23f, Color.WHITE).apply { gravity = Gravity.CENTER; setOnClickListener { web.reload() } }, LinearLayout.LayoutParams(dp(42), dp(46)))
        bar.addView(tv("×", 25f, Color.WHITE).apply { gravity = Gravity.CENTER; setOnClickListener { web.stopLoading(); dialog.dismiss() } }, LinearLayout.LayoutParams(dp(42), dp(46)))
        root.addView(bar); root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(root)
        dialog.setOnDismissListener { try { web.stopLoading(); web.destroy() } catch (_: Exception) {} }
        dialog.show(); dialog.window?.setLayout(-1, -1)
        web.loadUrl(uri.toString())
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

// ---------- HOME: orb + chat ----------
    private fun bubble(text: String, mine: Boolean): View {
        val clean = text.trimEnd()
        if (!mine && clean.contains("URL:", true)) {
            val resultPattern = Regex("(?ms)^SITE:\\s*(.+?)\\nURL:\\s*(https?://[^\\s<>]+)\\nDESC:\\s*(.*?)(?=\\nSITE:|$)")
            val results = resultPattern.findAll(clean).take(5).toList()
            if (results.isNotEmpty()) {
                val stack = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(2), dp(7), dp(12), dp(7)) }
                }
                for (match in results) {
                    val title = match.groupValues[1].trim()
                    val url = match.groupValues[2].trim()
                    val desc = match.groupValues[3].trim()
                    val safe = try { Uri.parse(url).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } } catch (_: Exception) { false }
                    if (!safe) continue
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        background = GradientDrawable().apply {
                            setColor(0xFF101722.toInt()); cornerRadius = dp(16).toFloat()
                            setStroke(dp(1), 0x665EE7FF)
                        }
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(9)) }
                    }
                    val header = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    header.addView(tv(title, 15f, CY).apply {
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        isClickable = true
                        setOnClickListener { openInAppBrowser(url) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    val expand = tv("−", 18f, CY).apply {
                        gravity = Gravity.CENTER
                        isClickable = true
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                    }
                    header.addView(expand, LinearLayout.LayoutParams(dp(32), dp(32)))
                    card.addView(header)
                    details.addView(tv(url, 11f, 0xFF9BA9BC.toInt()).apply {
                        setPadding(dp(4), dp(3), 0, dp(4)); isClickable = true
                        setOnClickListener { openInAppBrowser(url) }
                    })
                    if (desc.isNotBlank()) details.addView(tv(desc, 12f, 0xFFD0D8E4.toInt()).apply {
                        maxLines = 2; setPadding(dp(4), dp(3), 0, 0)
                    })
                    card.addView(details)
                    expand.setOnClickListener {
                        val showDetails = details.visibility != View.VISIBLE
                        details.visibility = if (showDetails) View.VISIBLE else View.GONE
                        expand.text = if (showDetails) "−" else "+"
                    }
                    stack.addView(card)
                }
                if (stack.childCount > 0) return stack
            }
        }
        val view = tv(clean, if (mine) 15f else 16f, Color.WHITE).apply {
            setTextColor(Color.WHITE); setLineSpacing(dp(5).toFloat(), 1.0f)
            setPadding(if (mine) dp(14) else dp(2), dp(10), if (mine) dp(14) else dp(2), dp(10))
            if (mine) background = shape(0xFF242424.toInt(), 0xFF242424.toInt(), 20) else background = null
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                setMargins(if (mine) dp(44) else dp(2), dp(7), if (mine) dp(2) else dp(12), dp(7))
            }
        }
        if (!mine && clean.isNotEmpty()) {
            val end = clean.indexOf('\n').let { if (it < 0) clean.length else it }
            val styled = SpannableStringBuilder(clean)
            if (end > 0) styled.setSpan(StyleSpan(Typeface.BOLD), 0, end, 0)
            view.text = styled
            view.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            val urlPattern = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
            val links = urlPattern.findAll(clean).toList()
            if (links.isNotEmpty()) {
                val linked = SpannableStringBuilder(styled)
                for (m in links) {
                    val raw = m.value.trimEnd('.', ',', '!', '?', ';', ':', ')', ']')
                    if (raw.isBlank()) continue
                    val end = m.range.first + raw.length
                    linked.setSpan(object : ClickableSpan() {
                        override fun onClick(widget: View) { openInAppBrowser(raw) }
                        override fun updateDrawState(ds: TextPaint) {
                            ds.color = 0xFF8AB4FF.toInt()
                            ds.isUnderlineText = true
                        }
                    }, m.range.first, end, 0)
                }
                view.text = linked
                view.movementMethod = LinkMovementMethod.getInstance()
                view.highlightColor = Color.TRANSPARENT
            }
        }
        return view
    }
    private fun fillChat() {
        val box = hChat ?: return
        val a = Brain.arr("act")
        // Skip rebuilding chat rows for state-only callbacks.
        val start = Brain.p().getInt("chat_start_index", 0).coerceIn(0, a.length())
        // Render every message in the active session; do not silently hide older turns.
        val from = start
        val key = buildString {
            append(start).append('|').append(Brain.pending).append('|').append(Brain.lastA).append('|').append(a.length())
            for (i in from until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                append('|').append(o.optString("u")).append('\u0001').append(o.optString("a"))
            }
        }
        if (key == chatRenderKey) return
        chatRenderKey = key
        box.removeAllViews()
        for (i in from until a.length()) {
            val o = a.getJSONObject(i); box.addView(bubble(o.optString("u"), true)); box.addView(bubble(o.optString("a"), false))
        }
        if (Brain.pending.isNotEmpty()) { box.addView(bubble(Brain.pending, true)); box.addView(bubble("…", false)) }
        else if (Brain.lastA.isNotEmpty() && a.length() > start && a.getJSONObject(a.length() - 1).optString("a") != Brain.lastA) box.addView(bubble(Brain.lastA, false))
        if (box.childCount == 0) box.addView(tv("Say something or type below.", 13f, DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(20), 0, 0) })
        hScroll?.post { hScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------- HOME: transparent JARVIS live-conversation landing screen ----------
    private inner class HomeBridge {
        @JavascriptInterface fun openWebsite(url: String) { runOnUiThread { openInAppBrowser(url) } }
        @JavascriptInterface fun toggleLive() { runOnUiThread { this@MainActivity.toggleLive() } }
        @JavascriptInterface fun sendMessage(message: String) {
            runOnUiThread {
                val clean = message.trim()
                if (clean.isNotEmpty()) Brain.submit(clean)
            }
        }
        @JavascriptInterface fun speakText(message: String) {
            val clean = message.trim()
            if (clean.isNotEmpty()) Brain.speak(clean)
        }
        @JavascriptInterface fun copyText(message: String) {
            runOnUiThread {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("JARVIS reply", message))
                Tools.toast("Copied")
            }
        }
        @JavascriptInterface fun openTab(index: Int) {
            runOnUiThread { if (index in 0..5) show(index) else if (index == 6) startActivity(Intent(this@MainActivity, VideoCreatorActivity::class.java)) }
        }
        @JavascriptInterface fun newChat() {
            runOnUiThread {
                startNewChat()
            }
        }
        @JavascriptInterface fun setWakeEnabled(enabled: Boolean) {
            Brain.p().edit().putBoolean("wake", enabled).apply()
            runOnUiThread { Tools.toast(if (enabled) "Wake word enabled" else "Wake word disabled") }
        }
        @JavascriptInterface fun isWakeEnabled(): Boolean = Brain.flag("wake", false)
        @JavascriptInterface fun refreshGoogleProfile() { runOnUiThread { refreshGoogleProfileForHome() } }
        @JavascriptInterface fun connectGoogle() { runOnUiThread { googleStart() } }
        @JavascriptInterface fun openGoogleService(service: String) {
            runOnUiThread {
                val url = if (service == "drive") "https://drive.google.com/" else "https://mail.google.com/"
                open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
        @JavascriptInterface fun disconnectGoogle() {
            Thread {
                try {
                    val url = URL("https://jarvis-auth-api.vishal1604422.workers.dev/google/disconnect?device_id=" + Uri.encode(googleDeviceId()))
                    val connection = (url.openConnection() as HttpURLConnection).apply { requestMethod = "DELETE"; connectTimeout = 10000; readTimeout = 10000 }
                    val response = (if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream).bufferedReader().use { it.readText() }
                    connection.disconnect()
                    runOnUiThread { Tools.toast("Google disconnected"); refreshGoogleProfileForHome() }
                } catch (_: Exception) { runOnUiThread { Tools.toast("Google disconnect failed") } }
            }.start()
        }
    }

    private fun pushResearchToWeb() {
        val payload = Brain.researchSnapshot
        if (payload.isNotBlank()) homeWeb?.evaluateJavascript("window.jarvisSetResearch && window.jarvisSetResearch(" + JSONObject.quote(payload) + ")", null)
    }

    private fun pushChatToWeb() {
        val web = homeWeb ?: return
        val all = Brain.arr("act")
        val start = Brain.p().getInt("chat_start_index", 0).coerceIn(0, all.length())
        val items = JSONArray()
        for (i in start until all.length()) {
            val o = all.optJSONObject(i) ?: continue
            items.put(JSONObject().put("u", o.optString("u")).put("a", o.optString("a")).put("s", o.optString("s", o.optString("a"))).put("links", o.optJSONArray("links") ?: JSONArray()).put("follow_ups", o.optJSONArray("follow_ups") ?: JSONArray()))
        }
        if (Brain.pending.isNotBlank()) items.put(JSONObject().put("u", Brain.pending).put("a", "…"))
        else {
            val lastLogged = items.optJSONObject(items.length() - 1)
            val userChanged = Brain.lastU.isNotBlank() && lastLogged?.optString("u") != Brain.lastU
            val assistantChanged = Brain.lastA.isNotBlank() && lastLogged?.optString("a") != Brain.lastA
            if (userChanged || assistantChanged) {
                items.put(JSONObject().put("u", if (userChanged) Brain.lastU else "")
                    .put("a", if (assistantChanged) Brain.lastA else "")
                    .put("s", Brain.lastA).put("links", JSONArray()).put("follow_ups", JSONArray()))
            }
        }
        web.evaluateJavascript("window.jarvisSetMessages && window.jarvisSetMessages(" + JSONObject.quote(items.toString()) + ")", null)
    }

    private fun home(): View {
        val web = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            addJavascriptInterface(HomeBridge(), "JarvisNative")
            loadUrl("file:///android_asset/jarvis_home.html")
        }
        homeWeb = web
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                view?.evaluateJavascript("window.jarvisSetWake && window.jarvisSetWake(" + Brain.flag("wake", false) + ")", null)
                pushChatToWeb()
                pushResearchToWeb()
            }
        }
        return web
    }

    // Separate full-screen black chat workspace. No HUD/photo remains behind it.
    private fun chat(): View {
        chatRenderKey = ""
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val menu = tv("☰", 25f, Color.WHITE).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(4), dp(14), dp(4))
            setOnClickListener { showChatDrawer() }
        }
        head.addView(menu, LinearLayout.LayoutParams(dp(48), dp(52)))
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        titleBox.addView(tv(AssistantProfiles.displayName(AssistantProfiles.activeId(this)), 16f, Color.WHITE).apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) })
        titleBox.addView(tv("Independent AI profile", 11f, 0xFF929292.toInt()))
        head.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f))
        val overflow = tv("⋮", 25f, Color.WHITE).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), dp(4), dp(8), dp(4))
            setOnClickListener { showChatOptions(this) }
        }
        head.addView(overflow, LinearLayout.LayoutParams(dp(42), dp(48)))
        val live = tv(if (Brain.on) "● STOP" else "● LIVE", 12f, CY).apply {
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(9), dp(13), dp(9))
            background = shape(0xFF101010.toInt(), 0xFF303030.toInt(), 24)
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); tapBeep(); toggleLive() }
        }
        liveB = live
        head.addView(live)
        root.addView(head, lp(-1, dp(48)))
        if (Updater.newVersion > Updater.current(this)) {
            root.addView(pill("Update available · tap to install", true) { doUpdate() }, lp(-1, -2, 0, 4, 0, 6))
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        hChat = box
        val sc = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; setBackgroundColor(Color.BLACK); addView(box) }
        hScroll = sc
        root.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        val et = field("Message " + AssistantProfiles.displayName(AssistantProfiles.activeId(this)) + "…").apply { isSingleLine = true; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        row.addView(et)
        row.addView(pill("Send", true) {
            val t = et.text.toString().trim()
            if (t.isNotEmpty()) { et.setText(""); Brain.submit(t) }
        })
        root.addView(row)
        fillChat()
        return root
    }

    // ---------- AUTOMATIONS ----------
    private fun section(c: LinearLayout, name: String, badge: String, desc: String): LinearLayout {
        val k = card()
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv(name, 18f), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(tv(badge, 11f, CY).apply { setPadding(dp(12), dp(5), dp(12), dp(5)); background = shape(BG, CY, 20) })
        k.addView(head); if (desc.isNotEmpty()) k.addView(tv(desc, 12f, DIM).apply { setPadding(0, dp(4), 0, dp(10)) })
        c.addView(k); return k
    }
    private fun entry(k: LinearLayout, name: String, ex: String) { k.addView(tv(name, 15f).apply { setPadding(0, dp(12), 0, 0) }); k.addView(tv(ex, 12f, DIM)) }

    private fun autos(): View {
        val c = page()
        c.addView(title("Automations", "Say the command. English, Hindi and Hinglish."))
        val r = section(c, "Routines", "Yours", "Say a routine's name to run its steps. Make one by voice: \"make a routine called good night: alarm 6:30 am, battery\".")
        val rs = Brain.routines()
        for (i in 0 until rs.length()) {
            val o = rs.getJSONObject(i); entry(r, o.optString("name"), o.optString("steps"))
            r.addView(pill("Delete") { val n = JSONArray(); for (j in 0 until rs.length()) if (j != i) n.put(rs.get(j)); Brain.saveRoutines(n); show(2) })
        }
        val fn = field("Routine name (e.g. good night)"); val fs = field("Steps, separated by ;  (e.g. alarm 6:30 am; battery)")
        r.addView(fn); r.addView(fs)
        r.addView(pill("Add routine", true) {
            val a = fn.text.toString().trim(); val b = fs.text.toString().trim()
            if (a.isNotEmpty() && b.isNotEmpty()) { rs.put(JSONObject().put("name", a).put("steps", b)); Brain.saveRoutines(rs); show(2) }
        })
        val g = section(c, "Any app", "Agent", "JARVIS opens the app, looks at the screen and taps and types step by step. Needs Phone control.")
        entry(g, "Messages", "\"Instagram pe Rahul ko hi bhejo\" · \"Telegram me Mom ko good night likho\"")
        entry(g, "Search inside apps", "\"YouTube me lo-fi songs dhundo\" · \"Amazon pe earphones search karo\"")
        entry(g, "Anything else", "\"Spotify me meri liked songs chalao\" · \"Gmail me last mail padho\"")
        val t = section(c, "Calls and messages", "Auto", "Needs Contacts, Phone and Phone control permissions.")
        entry(t, "WhatsApp message", "\"WhatsApp Rahul ko bolo hi\" · types it and presses Send")
        entry(t, "WhatsApp call", "\"WhatsApp call Rahul\" · \"Rahul ko WhatsApp par video call karo\"")
        entry(t, "Phone call", "\"Call Mom\" · \"Mom ko call lagao\"")
        entry(t, "SMS", "\"Rahul ko SMS bhejo ki main late hoon\"")
        entry(t, "Movie tickets", "\"Book tickets for Pushpa\" · opens a ticket app; you pick seats and pay")
        val groups = Skills.list.groupBy { it.group }
        for ((name, items) in groups) {
            val k = section(c, name, "Local", "Works on the phone itself. No internet, no AI call.")
            for (s in items) entry(k, s.title, s.example)
        }
        val l = section(c, "On this phone", "Local", "Works without internet.")
        entry(l, "Volume", "\"Volume 30 percent kar do\" · \"volume badhao\" · \"phone mute karo\"")
        entry(l, "Music", "\"Music pause kar do\" · \"agla gaana\" · \"music resume\"")
        entry(l, "Flashlight", "\"Flashlight on karo\" · \"torch band karo\"")
        entry(l, "Open apps", "\"YouTube kholo\" · \"open Calendar\" · \"Camera chalu karo\"")
        entry(l, "Time, date, battery", "\"Kitne baje hai?\" · \"aaj ki date\" · \"kitni battery hai\"")
        entry(l, "Timers and alarms", "\"5 minute ka timer\" · \"subah 6:30 ka alarm\"")
        entry(l, "Stop", "\"Bas\" · \"stop\" · \"never mind\"")
        val m = section(c, "With AI", "AI", "Needs internet and your API key.")
        entry(m, "Songs", "\"Play Kesariya on YouTube Music\"")
        entry(m, "Your screen", "\"What's on my screen?\" · \"reply to this\" (needs Phone control)")
        entry(m, "Questions", "Weather, facts, explanations, translations, anything else")
        entry(m, "Reminders", "\"Remind me to call the bank at 5\"")
        return scroll(c)
    }

    // ---------- ACTIVITY ----------
    private fun activityTab(): View {
        val c = page(); c.addView(title("Activity", "What you asked and what JARVIS did."))
        val a = Brain.arr("act")
        if (a.length() == 0) c.addView(tv("Nothing yet.", 13f, DIM))
        else c.addView(pill("Clear") { Brain.p().edit().remove("act").apply(); show(3) })
        for (i in a.length() - 1 downTo 0) {
            val o = a.getJSONObject(i); val k = card()
            k.addView(tv(o.optString("t"), 11f, DIM)); k.addView(tv("You: " + o.optString("u"), 14f, CY).apply { setPadding(0, dp(4), 0, dp(4)) }); k.addView(tv(o.optString("a"), 14f))
            c.addView(k)
        }
        return scroll(c)
    }

    private fun connectors(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(10))
        }
        header.addView(tv("‹", 34f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setOnClickListener { show(0) }
        }, LinearLayout.LayoutParams(dp(42), dp(48)))
        header.addView(tv("Plugins", 20f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(tv("⌄", 24f, 0xFFBDBDBD.toInt()).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(32), dp(48)))
        root.addView(header)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(12))
        }
        val scroller = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            addView(body)
        }
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        // Connector websites stay inside JARVIS. The page can be closed or collapsed
        // into a compact bottom panel without leaving the Plugins screen.
        val host = FrameLayout(this)
        host.addView(root, FrameLayout.LayoutParams(-1, -1))
        fun openInlinePage(pageTitle: String, pageUrl: String) {
            if (pageUrl.isBlank()) return
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF10131B.toInt())
                elevation = dp(18).toFloat()
            }
            val bar = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(4), dp(10), dp(4))
                setBackgroundColor(0xFF191E29.toInt())
            }
            val label = tv(pageTitle, 14f, Color.WHITE).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            bar.addView(label, LinearLayout.LayoutParams(0, dp(48), 1f))
            val web = WebView(this).apply {
                setBackgroundColor(Color.WHITE)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadsImagesAutomatically = true
                webViewClient = WebViewClient()
            }
            fun actionButton(symbol: String, description: String, action: () -> Unit): TextView =
                tv(symbol, 25f, Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    contentDescription = description
                    isClickable = true
                    setPadding(dp(8), 0, dp(8), 0)
                    setOnClickListener { action() }
                }
            bar.addView(actionButton("×", "Close connector page") {
                web.stopLoading()
                web.destroy()
                host.removeView(panel)
            }, LinearLayout.LayoutParams(dp(44), dp(48)))
            val panelParams = FrameLayout.LayoutParams(-1, -1)
            panel.addView(bar, LinearLayout.LayoutParams(-1, dp(52)))
            panel.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
            bar.addView(actionButton("→", "Minimize or restore connector page") {
                val params = panel.layoutParams as FrameLayout.LayoutParams
                val minimized = params.height == dp(300)
                params.height = if (minimized) -1 else dp(300)
                params.gravity = if (minimized) Gravity.TOP else Gravity.BOTTOM
                panel.layoutParams = params
                label.text = if (minimized) pageTitle else "$pageTitle · minimized"
            }, LinearLayout.LayoutParams(dp(44), dp(48)))
            host.addView(panel, panelParams)
            web.loadUrl(pageUrl)
        }

        fun icon(name: String): String = when (name.lowercase()) {
            "google workspace" -> "G"
            "github" -> "●"
            "openai / chatgpt api" -> "◎"
            "google gemini" -> "✦"
            "anthropic claude" -> "✳"
            "openrouter" -> "◈"
            "dropbox" -> "◆"
            "hubspot" -> "☼"
            "stripe" -> "▰"
            "canva" -> "C"
            "gmail" -> "M"
            "google drive" -> "▲"
            "google calendar" -> "31"
            "microsoft outlook" -> "O"
            "notion" -> "N"
            "monday.com" -> "m"
            "figma" -> "F"
            "magnific" -> "✧"
            "runway" -> "R"
            "higgsfield" -> "H"
            "heygen" -> "H"
            "fal" -> "fal"
            "spotify" -> "≋"
            "suno" -> "S"
            "replit" -> "◉"
            "vercel" -> "▲"
            "cloudflare" -> "☁"
            "railway" -> "R"
            "supabase" -> "◆"
            "mongodb atlas" -> "M"
            "context7" -> "7"
            "tinyfish" -> "≈"
            "firecrawl" -> "F"
            "wizprompt studio" -> "W"
            else -> name.take(1).uppercase()
        }

        fun logo(name: String, website: String = ""): View {
            val key = name.lowercase().trim()
            val colors = mapOf(
                "google workspace" to 0xFF1A73E8.toInt(), "github" to 0xFF171515.toInt(),
                "openai / chatgpt api" to 0xFF10A37F.toInt(), "google gemini" to 0xFF5946D2.toInt(),
                "anthropic claude" to 0xFFD97757.toInt(), "openrouter" to 0xFF34313B.toInt(),
                "canva" to 0xFF00A6D6.toInt(), "figma" to 0xFF8B5CF6.toInt(),
                "spotify" to 0xFF1DB954.toInt(), "dropbox" to 0xFF0866FF.toInt(),
                "stripe" to 0xFF635BFF.toInt(), "microsoft outlook" to 0xFF0078D4.toInt(),
                "notion" to 0xFF202020.toInt(), "monday.com" to 0xFFFFCB00.toInt(),
                "magnific" to 0xFF6D4AFF.toInt(), "runway" to 0xFF202020.toInt(),
                "higgsfield" to 0xFF151515.toInt(), "heygen" to 0xFF1677FF.toInt(),
                "fal" to 0xFF171717.toInt(), "suno" to 0xFF5B4BFF.toInt(),
                "replit" to 0xFFF26207.toInt(), "vercel" to 0xFF111111.toInt(),
                "cloudflare" to 0xFFF38020.toInt(), "railway" to 0xFF6B5BFF.toInt(),
                "supabase" to 0xFF3ECF8E.toInt(), "mongodb atlas" to 0xFF00684A.toInt(),
                "context7" to 0xFF111827.toInt(), "tinyfish" to 0xFF13B8A6.toInt(),
                "firecrawl" to 0xFFFF6B35.toInt(), "wizprompt studio" to 0xFF7C3AED.toInt()
            )
            val domainMap = mapOf(
                "google workspace" to "workspace.google.com", "github" to "github.com",
                "openai / chatgpt api" to "openai.com", "google gemini" to "gemini.google.com",
                "anthropic claude" to "claude.ai", "openrouter" to "openrouter.ai",
                "dropbox" to "dropbox.com", "hubspot" to "hubspot.com", "stripe" to "stripe.com",
                "canva" to "canva.com", "gmail" to "mail.google.com", "google drive" to "drive.google.com",
                "google calendar" to "calendar.google.com", "microsoft outlook" to "outlook.com",
                "notion" to "notion.so", "monday.com" to "monday.com", "figma" to "figma.com",
                "magnific" to "magnific.ai", "runway" to "runwayml.com", "higgsfield" to "higgsfield.ai",
                "heygen" to "heygen.com", "fal" to "fal.ai", "spotify" to "spotify.com", "suno" to "suno.com",
                "replit" to "replit.com", "vercel" to "vercel.com", "cloudflare" to "cloudflare.com",
                "railway" to "railway.app", "supabase" to "supabase.com", "mongodb atlas" to "mongodb.com",
                "context7" to "context7.com", "tinyfish" to "tinyfish.ai", "firecrawl" to "firecrawl.dev",
                "wizprompt studio" to "wizprompt.studio"
            )
            val domain = domainMap[key] ?: try {
                Uri.parse(website).host.orEmpty().lowercase().removePrefix("www.")
                    .takeIf { it.contains(".") && !it.contains(" ") }
            } catch (_: Exception) { null }

            val fallback = tv(icon(name), 21f, if (key == "monday.com") Color.BLACK else Color.WHITE).apply {
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = GradientDrawable().apply {
                    setColor(colors[key] ?: 0xFF263247.toInt())
                    cornerRadius = dp(13).toFloat()
                }
            }
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply {
                    setColor(0xFF171B24.toInt())
                    cornerRadius = dp(13).toFloat()
                }
                contentDescription = "$name logo"
            }
            val frame = FrameLayout(this).apply {
                addView(fallback, FrameLayout.LayoutParams(-1, -1))
                addView(image, FrameLayout.LayoutParams(-1, -1))
            }
            if (!domain.isNullOrBlank()) {
                Thread {
                    try {
                        val cache = File(File(cacheDir, "plugin_logos").apply { mkdirs() }, domain.replace('.', '_') + ".png")
                        if (!cache.exists() || cache.length() < 128L) {
                            val url = URL("https://www.google.com/s2/favicons?domain=" + domain + "&sz=128")
                            val conn = (url.openConnection() as HttpURLConnection).apply {
                                connectTimeout = 8000
                                readTimeout = 8000
                                setRequestProperty("User-Agent", "JARVIS Android")
                            }
                            val bitmap = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                            conn.disconnect()
                            if (bitmap != null) cache.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }
                        val bitmap = if (cache.exists()) BitmapFactory.decodeFile(cache.path) else null
                        if (bitmap != null) runOnUiThread {
                            image.setImageBitmap(bitmap)
                            fallback.visibility = View.GONE
                        }
                    } catch (_: Exception) {
                        // The branded, readable fallback remains visible when offline or a logo host fails.
                    }
                }.start()
            }
            return frame
        }
        fun connectorRow(parent: LinearLayout, item: ConnectorHub.Connector) {
            val connected = ConnectorHub.isConnected(this, item)
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(12), dp(2), dp(12))
                isClickable = true
                setOnClickListener {
                    if (item.providerId.isNotBlank()) {
                        val input = EditText(this@MainActivity).apply {
                            hint = "Paste " + item.name + " API key"
                            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                            setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(DIM)
                        }
                        AlertDialog.Builder(this@MainActivity).setTitle("Connect " + item.name).setView(input)
                            .setPositiveButton("Save") { _, _ ->
                                if (ConnectorHub.saveAiKey(this@MainActivity, item.providerId, input.text.toString())) {
                                    Tools.toast(item.name + " key saved"); show(5)
                                } else Tools.toast("Valid API key डालो")
                            }.setNegativeButton("Cancel", null).show()
                    } else if (item.setupUrl.isNotBlank()) {
                        openInlinePage(item.name, item.setupUrl)
                    }
                }
            }
            row.addView(logo(item.name, item.setupUrl), LinearLayout.LayoutParams(dp(52), dp(52)))
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(8), 0)
            }
            info.addView(tv(item.name, 16f, Color.WHITE))
            info.addView(tv(item.detail, 12f, 0xFFB5B5B5.toInt()).apply { setPadding(0, dp(4), 0, dp(3)) })
            val accessInfo = item.freeInfo.ifBlank { "PLAN-BASED · free/paid tiers vary by provider" }
            info.addView(tv(accessInfo, 10f, if (item.freeInfo.isNotBlank()) 0xFF69D7A5.toInt() else 0xFFFFC46B.toInt()).apply { setPadding(0, dp(1), 0, dp(3)) })
            info.addView(tv(ConnectorHub.status(this@MainActivity, item), 11f, if (connected) 0xFF69D7A5.toInt() else 0xFF8B8B96.toInt()))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(tv(if (connected) "✓" else "+", 27f, if (connected) 0xFF69D7A5.toInt() else 0xFFBDBDBD.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), 0, dp(2), 0)
            }, LinearLayout.LayoutParams(dp(36), dp(48)))
            parent.addView(row)
        }

        fun featured(name: String, subtitle: String, status: String, connected: Boolean, action: () -> Unit) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(12), dp(14))
                background = GradientDrawable().apply {
                    setColor(0xFF080B13.toInt())
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), 0xFF172033.toInt())
                }
            }
            row.addView(logo(name), LinearLayout.LayoutParams(dp(52), dp(52)))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0) }
            info.addView(tv(name, 16f, Color.WHITE))
            info.addView(tv(subtitle, 12f, 0xFFB5B5B5.toInt()).apply { setPadding(0, dp(4), 0, dp(4)) })
            info.addView(tv(status, 11f, if (connected) 0xFF69D7A5.toInt() else 0xFF8B8B96.toInt()))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(tv("›", 28f, CY).apply { gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(4), 0) })
            row.setOnClickListener { action() }
            body.addView(row, lp(-1, -2, 0, 8, 0, 8))
        }

        featured("Google Workspace", "Gmail · Google Drive · Calendar",
            if (GoogleOAuth.connectedEmail(this).isNotBlank()) "Connected · " + GoogleOAuth.connectedEmail(this) else "Not connected",
            GoogleOAuth.connectedEmail(this).isNotBlank()) {
            try { GoogleOAuth.start(this) } catch (_: Exception) { Tools.toast("Google sign-in नहीं खुला") }
        }
        featured("GitHub", "Repositories · Open issues · Create issues",
            if (ConnectorHub.githubToken(this).isNotBlank()) "Connected · token stored securely" else "Not connected",
            ConnectorHub.githubToken(this).isNotBlank()) {
            val input = EditText(this).apply {
                hint = "GitHub fine-grained personal access token"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(DIM)
            }
            AlertDialog.Builder(this).setTitle("Connect GitHub")
                .setMessage("Token permissions: Metadata Read and Issues Read/Write. Select only the repositories JARVIS should access. Token stays encrypted on this phone.")
                .setView(input)
                .setPositiveButton("Verify and connect") { _, _ ->
                    val token = input.text.toString().trim()
                    if (token.isBlank()) { Tools.toast("GitHub token डालो"); return@setPositiveButton }
                    GitHubConnectorApi.validate(this, token) { ok, login ->
                        if (ok && ConnectorHub.saveGitHubToken(this, token)) {
                            Tools.toast("GitHub connected: @$login")
                            show(5)
                        } else Tools.toast("GitHub token verify नहीं हुआ।")
                    }
                }
                .setNeutralButton("Disconnect") { _, _ -> ConnectorHub.disconnectGitHub(this); show(5) }
                .setNegativeButton("Cancel", null).show()
        }

        val search = field("⌕  Search plugins").apply {
            textSize = 16f
            background = GradientDrawable().apply {
                setColor(0xFF242424.toInt())
                cornerRadius = dp(32).toFloat()
                setStroke(dp(1), 0xFF383838.toInt())
            }
            setPadding(dp(20), dp(13), dp(20), dp(13))
            layoutParams = lp(-1, -2, 0, 8, 0, 12)
        }

        fun renderPlugins(query: String) {
            while (body.childCount > 2) body.removeViewAt(2)
            val q = query.trim().lowercase()
            val all = ConnectorHub.connectors.filterNot { it.id in listOf("gmail", "drive", "calendar", "github") }
                .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.detail.lowercase().contains(q) || it.category.lowercase().contains(q) }
            val groups = all.groupBy { it.category }
            for ((group, items) in groups) {
                body.addView(tv(group, 16f, 0xFFBDBDBD.toInt()).apply {
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(dp(2), dp(20), 0, dp(8))
                })
                // Keep Free APIs first; alternate free-tier and plan-based entries below.
                val orderedItems = if (group == "Free APIs") items else {
                    val freeTier = items.filter { it.freeInfo.isNotBlank() }.toMutableList()
                    val planBased = items.filter { it.freeInfo.isBlank() }.toMutableList()
                    buildList {
                        while (freeTier.isNotEmpty() || planBased.isNotEmpty()) {
                            if (freeTier.isNotEmpty()) add(freeTier.removeAt(0))
                            if (planBased.isNotEmpty()) add(planBased.removeAt(0))
                        }
                    }
                }
                for (item in orderedItems) connectorRow(body, item)
            }
            if (all.isEmpty()) body.addView(tv("No plugins found.", 14f, DIM).apply { setPadding(dp(4), dp(24), 0, dp(24)) })
        }
        renderPlugins("")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderPlugins(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: Editable?) {}
        })
        root.addView(search, lp(-1, -2, 18, 8, 18, 10))
        return host
    }

    // ---------- SETTINGS ----------
    private fun settings(): View {
        val homeColor = Color.TRANSPARENT
        val c = page().apply {
            setBackgroundColor(homeColor)
            setPadding(dp(24), dp(20), dp(24), dp(24))
        }
        c.addView(title("Settings", "App version, updates and integrations"))

        val updateCard = card()
        updateCard.addView(tv("APP UPDATE", 12f, CY).apply { letterSpacing = 0.12f })
        val versionLabel = tv("Installed build: ${Updater.current(this)}", 13f, DIM).apply {
            setPadding(0, dp(8), 0, dp(8))
        }
        updateCard.addView(versionLabel)
        val updateStatus = tv("Check GitHub for the latest signed JARVIS release.", 13f, Color.LTGRAY).apply {
            setPadding(0, 0, 0, dp(8))
        }
        updateCard.addView(updateStatus)
        val installButton = pill("Install update", true) { doUpdate() }.apply { visibility = View.GONE }
        updateCard.addView(pill("Check for updates") {
            updateStatus.text = "Checking for the latest version…"
            Thread {
                try {
                    val available = Updater.check(this)
                    runOnUiThread {
                        if (available) {
                            updateStatus.text = "New build ${Updater.newVersion} is available."
                            installButton.visibility = View.VISIBLE
                        } else {
                            updateStatus.text = "JARVIS is up to date."
                            installButton.visibility = View.GONE
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        updateStatus.text = "Update check failed: ${e.message ?: "Connection error"}. Try again."
                        installButton.visibility = View.GONE
                    }
                }
            }.start()
        })
        updateCard.addView(installButton)
        c.addView(updateCard)

        return scroll(c).apply { setBackgroundColor(Color.TRANSPARENT); setFillViewport(true) }
    }
}
