package com.vishu.jarvis2
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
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

class MainActivity : Activity() {
    private val screenShareRequest = 9201
    private val backupExportRequest = 9301
    private val backupImportRequest = 9302
    private var BG = 0xFF000000.toInt(); private var CY = 0xFF5EE7FF.toInt(); private var VI = 0xFFB07CFF.toInt()
    private val DIM = 0xFF7D879C.toInt(); private val LINE = 0xFF16233A.toInt(); private val CARD = 0xFF05080F.toInt()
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
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x80172033.toInt(), 0x700A1020.toInt())).apply {
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), 0x225EE7FF)
        }
        elevation = dp(3).toFloat()
        setPadding(dp(20), dp(18), dp(20), dp(18)); layoutParams = lp(-1, -2, 0, 14, 0, 14)
    }
    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint; setHintTextColor(DIM); setTextColor(Color.WHITE); textSize = 14f
        inputType = InputType.TYPE_CLASS_TEXT; background = shape(0x55202B40, 0x335EE7FF, 16)
        setPadding(dp(16), dp(12), dp(16), dp(12)); layoutParams = lp(-1, -2, 0, 8, 0, 8)
    }
    private fun page(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(14), dp(22), dp(24)) }

    private fun scroll(v: View): View = ScrollView(this).apply {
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
        super.onCreate(b); Brain.init(this); applyRemoteUi(); Brain.unmuteBeeps()
        UpdateCheckWorker.schedule(this)
        window.statusBarColor = BG; window.navigationBarColor = BG
        if (Brain.key().isEmpty()) onboarding() else {
            shell()
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !Brain.p().getBoolean("update_notification_permission_asked", false)) {
                Brain.p().edit().putBoolean("update_notification_permission_asked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 804)
            }
        }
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
        if (content != null) {
            show(tab)
            checkUpdates()
            remoteRefreshHandler.removeCallbacks(remoteRefreshTask)
            remoteRefreshHandler.postDelayed(remoteRefreshTask, 90 * 1000L)
        }
    }
    override fun onPause() {
        remoteRefreshHandler.removeCallbacks(remoteRefreshTask)
        super.onPause(); Brain.listeners.remove(ui)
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
            setBackgroundColor(Color.BLACK)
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
        Brain.resetConversation()
        show(0)
    }

    private fun show(i: Int) {
        val destination = if (i == 1) 0 else i
        tab = destination; hState = null; hSub = null; hud = null; hChat = null; hScroll = null; orbV = null; hudView = null; homeMic = null
        content?.removeAllViews()
        val v = when (destination) { 0 -> home(); 2 -> autos(); 3 -> activityTab(); else -> settings() }
        v.alpha = 0f; content?.addView(v); v.animate().alpha(1f).setDuration(180).start()
        ui(Brain.state)
    }

    // ---------- live voice ----------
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
        val items = arrayOf("New chat", "Home", "Automations", "Activity", "Settings")
        AlertDialog.Builder(this).setTitle("JARVIS").setItems(items) { _, which ->
            when (which) {
                0 -> startNewChat()
                1 -> show(0)
                2 -> show(2)
                3 -> show(3)
                else -> show(4)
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

// ---------- HOME: orb + chat ----------
    private fun bubble(text: String, mine: Boolean): View {
        val clean = text.trimEnd()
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
        }
        return view
    }
    private fun fillChat() {
        val box = hChat ?: return
        val a = Brain.arr("act")
        // Skip rebuilding chat rows for state-only callbacks.
        val start = Brain.p().getInt("chat_start_index", 0).coerceIn(0, a.length())
        val from = maxOf(start, a.length() - 8)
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
            runOnUiThread { if (index in 0..4) show(index) }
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
    }

    private fun pushChatToWeb() {
        val web = homeWeb ?: return
        val all = Brain.arr("act")
        val start = Brain.p().getInt("chat_start_index", 0).coerceIn(0, all.length())
        val items = JSONArray()
        for (i in start until all.length()) {
            val o = all.optJSONObject(i) ?: continue
            items.put(JSONObject().put("u", o.optString("u")).put("a", o.optString("a")))
        }
        if (Brain.pending.isNotBlank()) items.put(JSONObject().put("u", Brain.pending).put("a", "…"))
        else if (Brain.lastA.isNotBlank() && (items.length() == 0 || items.optJSONObject(items.length()-1)?.optString("a") != Brain.lastA))
            items.put(JSONObject().put("u", "").put("a", Brain.lastA))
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

    // ---------- SETTINGS ----------
    private fun sec(c: LinearLayout, t: String): LinearLayout {
        c.addView(tv(t.uppercase(), 12f, CY).apply { letterSpacing = 0.2f; setPadding(dp(4), dp(22), 0, 0) })
        val k = card(); c.addView(k); return k
    }
    private fun item(k: LinearLayout, name: String, desc: String, right: View?) {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)) }
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        l.addView(tv(name, 15f)); if (desc.isNotEmpty()) l.addView(tv(desc, 12f, DIM))
        r.addView(l, LinearLayout.LayoutParams(0, -2, 1f)); if (right != null) r.addView(right)
        k.addView(r)
    }
    private fun sw(k: LinearLayout, name: String, desc: String, key: String, d: Boolean, onChange: (Boolean) -> Unit = {}) {
        val s = Switch(this).apply {
            isChecked = Brain.flag(key, d)
            setOnCheckedChangeListener { _, v -> Brain.p().edit().putBoolean(key, v).apply(); onChange(v) }
        }
        item(k, name, desc, s)
    }
    private fun perm(k: LinearLayout, name: String, desc: String, ok: Boolean, grant: () -> Unit) {
        item(k, name, desc, pill(if (ok) "Allowed" else "Allow", !ok) { if (!ok) grant() })
    }
    private fun ask(p: String) { requestPermissions(arrayOf(p), 2) }
    private fun choices(k: LinearLayout, label: String, key: String, def: Float, opts: List<Pair<String, Float>>) {
        k.addView(tv(label, 15f).apply { setPadding(0, dp(10), 0, 0) })
        val row = LinearLayout(this).apply { gravity = Gravity.START }
        val cur = Brain.p().getFloat(key, def)
        for ((n, v) in opts) row.addView(pill(n, Math.abs(cur - v) < 0.01f) { Brain.p().edit().putFloat(key, v).apply(); show(4) })
        k.addView(row)
    }

    private fun settings(): View {
        val c = page(); c.addView(title("Settings", ""))
        var k = sec(c, "AI engine")
        k.addView(tv("Gemini, OpenAI, Claude, Groq, OpenRouter, DeepSeek, Mistral, xAI, Together, Perplexity, Cerebras, NVIDIA, Fireworks, SambaNova, Cohere, Qwen, Kimi, GLM, Hugging Face, GitHub Models, Ollama and any OpenAI-compatible URL. Change it here if one is busy.", 12f, DIM).apply { setPadding(0, 0, 0, dp(8)) })
        engineForm(k) { show(4) }

        k = sec(c, "Microphone engine")
        val plan = Llm.sttPlan()
        k.addView(tv("Active: " + when (plan.kind) {
            "chat" -> "Gemini hears you directly (fastest). The mic stays steady."
            "gemini-tx" -> "Gemini speech to text. The mic stays steady."
            "whisper" -> "Whisper speech to text. The mic stays steady."
            else -> "the phone's own recognizer. The mic may blink. Use Gemini, OpenAI or Groq for a steady mic."
        }, 12f, DIM))
        val names = listOf("auto" to "Auto (best for your AI)", "gemini" to "Gemini", "openai" to "OpenAI Whisper", "groq" to "Groq Whisper", "android" to "Phone recognizer")
        val curS = Brain.p().getString("sttprov", "auto") ?: "auto"
        k.addView(pill("Engine: " + (names.firstOrNull { it.first == curS }?.second ?: "Auto") + "  ▾") {
            AlertDialog.Builder(this).setTitle("Microphone engine").setItems(names.map { it.second }.toTypedArray()) { _, w -> Brain.p().edit().putString("sttprov", names[w].first).apply(); show(4) }.show()
        })
        val sk = field("Voice key (only if different from the AI key)").apply { setText(Llm.savedSttKey()); isSingleLine = true }
        k.addView(sk); k.addView(pill("Save voice key") { Brain.p().edit().putString("sttkey", ApiKeyVault.protect(sk.text.toString().trim())).apply(); show(4) })

        k = sec(c, "Two independent assistants")
        val activeAssistant = AssistantProfiles.activeId(this)
        item(k, "Active assistant", AssistantProfiles.displayName(activeAssistant) + " · independent memory and voice profile", pill("Switch") {
            val ids = AssistantProfiles.ids()
            AlertDialog.Builder(this).setTitle("Choose assistant")
                .setItems(ids.map { AssistantProfiles.displayName(it) }.toTypedArray()) { _, which ->
                    AssistantProfiles.setActive(this, ids[which])
                    Brain.resetConversation()
                    Tools.toast(AssistantProfiles.displayName(ids[which]) + " is active")
                    show(4)
                }.show()
        })
        item(k, "Private memory", "${JarvisMemory.factCount(this, activeAssistant)} saved facts · isolated from the other assistant", null)

        k = sec(c, "Assistant voice · " + AssistantProfiles.displayName(activeAssistant))
        choices(k, "Speed", AssistantProfiles.rateKey(activeAssistant), AssistantProfiles.rate(this, activeAssistant), listOf("Slow" to 0.85f, "Normal" to 1.05f, "Fast" to 1.3f, "Faster" to 1.55f))
        choices(k, "Pitch", AssistantProfiles.pitchKey(activeAssistant), AssistantProfiles.pitch(this, activeAssistant), listOf("Deep" to 0.8f, "Normal" to 1.0f, "Bright" to 1.25f))
        k.addView(pill("Choose voice  ▾") {
            val vs = Brain.voices()
            if (vs.isEmpty()) Tools.toast("No voices yet. Open JARVIS again in a moment.") else
            AlertDialog.Builder(this).setTitle("Voice").setItems(vs.map { it.locale.displayName + " · " + it.name.takeLast(14) }.toTypedArray()) { _, w ->
                AssistantProfiles.setVoice(this, activeAssistant, vs[w].name); Brain.speak("Hello, this is my new voice.")
            }.show()
        })
        k.addView(pill("Default voice") { AssistantProfiles.setVoice(this, activeAssistant, null); Brain.speak("Back to the default voice.") })
        k.addView(pill("Test voice", true) { Brain.speak("Hello, I am " + AssistantProfiles.displayName(activeAssistant) + ". How does this sound?") })

        k = sec(c, "Appearance")
        item(k, "Face", if (Brain.p().getString("avatar", "") == "photo") "Your photo" else "Glowing orb", null)
        k.addView(pill("Choose a photo", true) { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 77) })
        k.addView(pill("Use the orb") { Brain.p().edit().putString("avatar", "orb").apply(); show(4) })

        k = sec(c, "Conversation")
        sw(k, "Friendly mode", "JARVIS talks like a close, cheerful friend.", "friendly", true)
        sw(k, "Smooth mic", "Keeps the mic open steadily so it never switches on and off. Works with Gemini, OpenAI and Groq voice. Applies on next Live.", "smooth", true)
        sw(k, "Wake word", "Only react after you say \"Jarvis\" or \"Hey Jarvis\". Every sentence is checked, so it uses more of your AI quota.", "wake", false)
        sw(k, "Talk over JARVIS", "Speak while it answers to cut it off. Turn off if it cuts itself off.", "talkover", false)
        sw(k, "Wave to interrupt", "Wave a hand over the top of the phone while JARVIS speaks to cut it off.", "wave", true)
        sw(k, "Listen in Hindi", "Phone recognizer only. On: Hindi and Hinglish. Off: English.", "hindi", true)
        sw(k, "Quiet listening", "Phone recognizer only: mutes its beep while live.", "quiet", true)
        sw(k, "Send and call right away", "WhatsApp messages and calls go out without asking. Off: JARVIS asks first.", "autosend", true)

        k = sec(c, "Floating orb")
        sw(k, "Use JARVIS over any app", "A small orb floats over your apps. Tap it to cut in. Applies on next Live.", "orb", false) { v ->
            if (v && !Settings.canDrawOverlays(this)) open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        k = sec(c, "Permissions & access")
        val core = arrayListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS)
        if (Build.VERSION.SDK_INT >= 33) core.add(Manifest.permission.POST_NOTIFICATIONS)
        val missingCore = core.filter { !granted(it) }
        item(k, "Main permissions", if (missingCore.isEmpty()) "Microphone, contacts, calls, messages and notifications are allowed." else "Allow the basic permissions together for voice, contacts, calls and messages.", pill(if (missingCore.isEmpty()) "Allowed" else "Allow", true) {
            if (missingCore.isNotEmpty()) requestPermissions(missingCore.toTypedArray(), 3)
        })
        item(k, "Phone control", "Enable only if you want JARVIS to tap and type inside other apps.", pill(if (JarvisService.i != null) "Enabled" else "Enable") {
            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        item(k, "Floating orb", "Show JARVIS over other apps.", pill(if (Settings.canDrawOverlays(this)) "Allowed" else "Allow") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        k = sec(c, "Updates")
        val cur = Updater.current(this)
        item(k, "Version", "Installed build $cur" + (if (Updater.newVersion > cur) ". New build ${Updater.newVersion} is ready." else ". You are up to date."), null)
        k.addView(pill("Check for update") {
            Tools.toast("Checking…")
            Thread {
                try { Updater.remote(this) } catch (e: Exception) {}
                try { val n = Updater.check(this); Tools.toast(if (n) "New build ready" else "You are up to date"); runOnUiThread { show(4) } } catch (e: Exception) { Tools.toast("Could not check: " + e.message) }
            }.start()
        })
        if (Updater.newVersion > cur) k.addView(pill("Update now", true) { doUpdate() })
        k.addView(tv("JARVIS looks for a new build every time you open it. Android always asks you to tap Install once. Rules and skills you add in remote.json on GitHub reach the app by themselves, with no install.", 12f, DIM))

        k = sec(c, "Assistant")
        item(k, "Default assistant", "Choose the phone's assistant app in system settings.", pill("Open") { open(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) })

        k = sec(c, "Privacy & security")
        Brain.p().edit().putBoolean("privacy_memory", JarvisMemory.isEnabled(this, activeAssistant)).apply()
        sw(k, "Save this assistant’s memory", "Controls memory for the active profile only. JARVIS and NOVA stay separate.", "privacy_memory", true) { enabled -> JarvisMemory.setEnabled(this, activeAssistant, enabled) }
        sw(k, "Share screen text with AI", "When off, screen text and screen-based automation are not shared with AI.", "privacy_screen_context", true)
        sw(k, "Save activity history", "When off, new voice/chat requests and replies are not added to the Activity tab.", "privacy_activity_log", true)
        item(k, "Current assistant memory", "${AssistantProfiles.displayName(activeAssistant)} · ${JarvisMemory.factCount(this, activeAssistant)} facts", pill("Clear") {
            AlertDialog.Builder(this).setTitle("Clear " + AssistantProfiles.displayName(activeAssistant) + " memory?")
                .setMessage("This deletes only this assistant’s saved facts and recent turns.")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ -> JarvisMemory.clearAll(this, activeAssistant); show(4) }.show()
        })
        item(k, "All assistant memories", "Clear JARVIS and NOVA memory partitions together.", pill("Clear all") {
            AlertDialog.Builder(this).setTitle("Delete both memories?")
                .setMessage("This cannot be undone. API keys and app settings are not deleted.")
                .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                    AssistantProfiles.ids().forEach { JarvisMemory.clearAll(this, it) }
                    Brain.resetConversation(); show(4)
                }.show()
        })
        item(k, "What is sent to your AI provider", "Your request is sent to the provider selected in AI engine. If enabled, screen text is included. Voice audio may be sent to the selected cloud transcription provider. JARVIS does not claim that cloud requests stay on-device.", null)
        item(k, "Screen images", "Images are shared only when you explicitly start Android screen sharing and run a visual phone-control task.", null)
        k.addView(tv("PRIVACY DOCUMENTS", 11f, DIM).apply { setPadding(0, dp(14), 0, dp(5)); typeface = Typeface.DEFAULT_BOLD })
        item(k, "Privacy Policy", "What JARVIS stores, what may leave the phone, and your privacy controls.", pill("Open") {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/vishalsingla9900/JARVIS-APP/blob/main/docs/PRIVACY_POLICY.md")))
        })
        item(k, "Security Architecture", "API-key encryption, network protections and automation safety boundaries.", pill("Open") {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/vishalsingla9900/JARVIS-APP/blob/main/docs/SECURITY_ARCHITECTURE.md")))
        })
        item(k, "AI Data Processing", "How text, voice, assistant memory and screen context are handled.", pill("Open") {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/vishalsingla9900/JARVIS-APP/blob/main/docs/AI_DATA_PROCESSING.md")))
        })
        item(k, "Privacy & module guide", "Technical modules, assistant separation, command safety and known limitations.", pill("Open") {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/vishalsingla9900/JARVIS-APP/blob/main/docs/PRIVACY_AND_MODULE_GUIDE.md")))
        })
        return scroll(c)
    }
}
