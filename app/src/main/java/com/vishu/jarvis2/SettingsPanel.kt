package com.vishu.jarvis2

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.graphics.Typeface

/**
 * The full settings screen. It opens from the single gear icon on the home screen.
 * Only options that matter are here; everything else is by voice.
 */
class SettingsPanel(
    private val act: Activity,
    private val askPerms: (Array<String>) -> Unit,
    private val onLookChanged: () -> Unit
) {
    val view = FrameLayout(act)
    private val content = LinearLayout(act)
    private var editProvider = AiRouter.provider(act)
    private var confirmWipe = false

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()

    val isOpen: Boolean get() = view.visibility == View.VISIBLE

    init {
        view.setBackgroundColor(UiTheme.bg)
        view.visibility = View.GONE
        view.isClickable = true

        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.fitsSystemWindows = true

        val top = LinearLayout(act)
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(16), dp(8), dp(12), dp(8))
        val title = tv("SETTINGS", 16f, UiTheme.accent, true)
        title.letterSpacing = 0.2f
        top.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
        val close = IconBtn(act, IconBtn.CLOSE)
        close.setOnClickListener { close() }
        top.addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(14), dp(0), dp(14), dp(40))
        val scroll = ScrollView(act)
        scroll.addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        view.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun open() {
        rebuild()
        view.alpha = 0f
        view.translationY = dp(28).toFloat()
        view.visibility = View.VISIBLE
        view.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    fun close() {
        view.animate().alpha(0f).translationY(dp(28).toFloat()).setDuration(150).withEndAction {
            view.visibility = View.GONE
        }.start()
    }

    // ---------------------------------------------------------------- small building blocks

    private fun tv(text: String, sp: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(act)
        t.text = text
        t.textSize = sp
        t.setTextColor(color)
        t.typeface = if (bold) Typeface.create(UiTheme.mono, Typeface.BOLD) else UiTheme.mono
        return t
    }

    private fun toast(msg: String) {
        Toast.makeText(act, msg, Toast.LENGTH_SHORT).show()
    }

    private fun card(title: String, build: (LinearLayout) -> Unit) {
        val head = tv(title, 12f, UiTheme.accent, true)
        head.letterSpacing = 0.15f
        head.setPadding(dp(4), dp(18), 0, dp(6))
        content.addView(head)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.background = UiTheme.box(act, 22, 110)
        box.setPadding(dp(12), dp(6), dp(12), dp(8))
        build(box)
        content.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun note(b: LinearLayout, text: String) {
        val t = tv(text, 12f, UiTheme.dim)
        t.setPadding(0, dp(6), 0, dp(4))
        b.addView(t)
    }

    private fun switchRow(b: LinearLayout, text: String, checked: Boolean, cb: (Boolean) -> Unit) {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(6))
        row.addView(tv(text, 14f, UiTheme.text), LinearLayout.LayoutParams(0, WRAP, 1f))
        val sw = Switch(act)
        sw.isChecked = checked
        if (Build.VERSION.SDK_INT >= 23) {
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            sw.thumbTintList = ColorStateList(states, intArrayOf(UiTheme.accent, 0xFF8E86B5.toInt()))
            sw.trackTintList = ColorStateList(states, intArrayOf(UiTheme.alpha(UiTheme.accent, 120), 0x553A3560))
        }
        sw.setOnCheckedChangeListener { _, on -> cb(on) }
        row.addView(sw)
        b.addView(row)
    }

    private fun slider(
        b: LinearLayout, text: String, value: Float, min: Float, max: Float, cb: (Float) -> Unit
    ) {
        val label = tv("$text: ${"%.2f".format(value)}", 13f, UiTheme.text)
        label.setPadding(0, dp(8), 0, 0)
        b.addView(label)
        val sb = SeekBar(act)
        sb.max = 100
        sb.progress = ((value - min) / (max - min) * 100f).toInt().coerceIn(0, 100)
        sb.progressTintList = ColorStateList.valueOf(UiTheme.accent)
        sb.thumbTintList = ColorStateList.valueOf(UiTheme.accent)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) label.text = "$text: ${"%.2f".format(min + (max - min) * p / 100f)}"
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}

            override fun onStopTrackingTouch(s: SeekBar?) {
                cb(min + (max - min) * (s?.progress ?: 0) / 100f)
            }
        })
        b.addView(sb)
    }

    private fun chips(b: LinearLayout, options: List<String>, selected: Int, cb: (Int) -> Unit) {
        val hs = HorizontalScrollView(act)
        hs.isHorizontalScrollBarEnabled = false
        val row = LinearLayout(act)
        row.setPadding(0, dp(6), 0, dp(6))
        options.forEachIndexed { i, name ->
            val chip = tv(name, 13f, if (i == selected) UiTheme.text else UiTheme.dim, i == selected)
            chip.setPadding(dp(14), dp(8), dp(14), dp(8))
            chip.background = UiTheme.box(act, if (i == selected) 110 else 18, if (i == selected) 230 else 90, 18f)
            chip.setOnClickListener { cb(i) }
            val lp = LinearLayout.LayoutParams(WRAP, WRAP)
            lp.rightMargin = dp(8)
            row.addView(chip, lp)
        }
        hs.addView(row)
        b.addView(hs)
    }

    private fun input(b: LinearLayout, hint: String, value: String, secret: Boolean, onSave: (String) -> Unit) {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(6))
        val et = EditText(act)
        et.hint = hint
        et.setText(value)
        et.setSingleLine(true)
        et.textSize = 14f
        et.typeface = UiTheme.mono
        et.setTextColor(UiTheme.text)
        et.setHintTextColor(UiTheme.dim)
        et.background = UiTheme.box(act, 18, 100, 10f)
        et.setPadding(dp(12), dp(10), dp(12), dp(10))
        et.inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT
        row.addView(et, LinearLayout.LayoutParams(0, WRAP, 1f))
        val save = tv("सेव", 13f, UiTheme.text, true)
        save.setPadding(dp(14), dp(10), dp(14), dp(10))
        save.background = UiTheme.box(act, 90, 220, 10f)
        save.setOnClickListener { onSave(et.text.toString().trim()) }
        val lp = LinearLayout.LayoutParams(WRAP, WRAP)
        lp.leftMargin = dp(8)
        row.addView(save, lp)
        b.addView(row)
    }

    private fun action(b: LinearLayout, text: String, onClick: () -> Unit) {
        val t = tv(text, 14f, UiTheme.text, true)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(12), dp(11), dp(12), dp(11))
        t.background = UiTheme.box(act, 60, 200, 10f)
        t.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.topMargin = dp(6)
        lp.bottomMargin = dp(2)
        b.addView(t, lp)
    }

    private fun permRow(b: LinearLayout, label: String, granted: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(6))
        val mark = tv(if (granted) "✓" else "✗", 15f, if (granted) 0xFF34D399.toInt() else 0xFFFB7185.toInt(), true)
        row.addView(mark, LinearLayout.LayoutParams(dp(26), WRAP))
        row.addView(tv(label, 14f, UiTheme.text), LinearLayout.LayoutParams(0, WRAP, 1f))
        if (!granted) {
            val btn = tv("दें", 13f, UiTheme.text, true)
            btn.setPadding(dp(16), dp(8), dp(16), dp(8))
            btn.background = UiTheme.box(act, 90, 220, 14f)
            btn.setOnClickListener { onClick() }
            row.addView(btn)
        }
        b.addView(row)
    }

    private fun granted(p: String) = act.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun go(i: Intent) {
        try {
            act.startActivity(i)
        } catch (e: Exception) {
            toast("ये सेटिंग इस फोन में नहीं खुली")
        }
    }

    // ---------------------------------------------------------------- the screen

    fun rebuild() {
        val ctx: Context = act
        content.removeAllViews()
        JarvisVoice.load(act)
        UiTheme.load(act)

        // ---- AI
        card("AI") { b ->
            val provs = listOf("claude", "openai", "gemini")
            val names = listOf("Claude", "ChatGPT", "Gemini")
            val idx = provs.indexOf(editProvider).coerceAtLeast(0)
            chips(b, names.mapIndexed { i, n -> n + if (AiRouter.hasKeyFor(ctx, provs[i])) " ✓" else "" }, idx) { i ->
                editProvider = provs[i]
                if (AiRouter.hasKeyFor(ctx, editProvider)) AiRouter.setProvider(ctx, editProvider)
                rebuild()
            }
            note(b, "अभी चालू: ${AiRouter.provider(ctx)} · ${AiRouter.model(ctx)}")
            if (editProvider == "openai") {
                note(b, "GPT मॉडल चुनें")
                val gptModels = listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6-luna")
                chips(b, listOf("GPT-6.3 Astra", "GPT-6.2 Sol", "GPT-6 Luna"), gptModels.indexOf(AiRouter.model(ctx)).coerceAtLeast(0)) { i ->
                    AiRouter.setModel(ctx, gptModels[i])
                    rebuild()
                }
                note(b, "Reasoning effort · Auto आसान सवालों पर Medium और कठिन रिसर्च/कोड पर High या X-High चुनता है। ज्यादा effort से समय और API खर्च बढ़ सकता है।")
                val efforts = listOf("auto", "low", "medium", "high", "xhigh", "max")
                val labels = listOf("Auto", "Low", "Medium", "High", "X-High", "Max")
                val selected = efforts.indexOf(ctx.getSharedPreferences("j", Context.MODE_PRIVATE).getString("gpt_reasoning", "auto")).coerceAtLeast(0)
                chips(b, labels, selected) { i ->
                    ctx.getSharedPreferences("j", Context.MODE_PRIVATE).edit().putString("gpt_reasoning", efforts[i]).apply()
                    toast("GPT reasoning: ${labels[i]}")
                    rebuild()
                }
            }
            note(b, "सुरक्षा: API keys Android Keystore में AES-GCM से encrypted हैं। HTTP बंद है; API traffic के लिए HTTPS और system-trusted certificates अनिवार्य हैं।")
            input(b, "${names[idx]} की API key यहाँ डालो", "", true) { v ->
                if (v.isEmpty()) toast("पहले key डालो") else {
                    AiRouter.configure(ctx, editProvider, v)
                    toast("key सेव हो गई, ${names[idx]} चालू है")
                    rebuild()
                }
            }
            input(b, "मॉडल का नाम", AiRouter.model(ctx), false) { v ->
                AiRouter.setModel(ctx, v)
                toast("मॉडल सेव हो गया")
            }
            switchRow(b, "वेब सर्च से जवाब (सिर्फ़ Claude)", AiRouter.webSearch(ctx)) { AiRouter.setWebSearch(ctx, it) }
        }

        // ---- connectors and integrations
        card("CONNECTORS & INTEGRATIONS") { b ->
            note(b, "एक जगह से सेवाएँ जोड़ें। JARVIS केवल उन्हीं integrations को Connected बताएगा जिनका वास्तविक connection उपलब्ध है।")
            switchRow(b, "Auto connector selection", ConnectorHub.autoSelect(ctx)) { enabled ->
                ConnectorHub.setAutoSelect(ctx, enabled)
                toast(if (enabled) "Auto selection preference सेव हो गई" else "Auto selection बंद")
            }
            note(b, "Gmail, Drive और Calendar के लिए अपना Google अकाउंट कनेक्ट करें।")

            val groups = ConnectorHub.connectors.groupBy { it.category }
            for ((groupName, items) in groups) {
                note(b, groupName.uppercase())
                for (connector in items) {
                    val row = LinearLayout(act)
                    row.orientation = LinearLayout.HORIZONTAL
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.setPadding(0, dp(7), 0, dp(7))
                    val info = LinearLayout(act)
                    info.orientation = LinearLayout.VERTICAL
                    info.addView(tv(connector.name, 14f, UiTheme.text, true))
                    info.addView(tv(ConnectorHub.status(ctx, connector), 10.5f,
                        if (ConnectorHub.isConnected(ctx, connector)) 0xFF34D399.toInt() else UiTheme.dim))
                    row.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
                    val connect = tv(
                        if (ConnectorHub.isConnected(ctx, connector)) "CONNECTED" else "CONNECT",
                        11f, if (ConnectorHub.isConnected(ctx, connector)) 0xFF34D399.toInt() else UiTheme.accent, true
                    )
                    connect.setPadding(dp(10), dp(8), dp(10), dp(8))
                    connect.background = UiTheme.box(act, 90, 120, 10f)
                    connect.setOnClickListener {
                        if (connector.id == "github") {
                            val field = EditText(act).apply {
                                hint = "GitHub fine-grained personal access token"
                                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                                setSingleLine(true); setTextColor(UiTheme.text); setHintTextColor(UiTheme.dim)
                            }
                            AlertDialog.Builder(act).setTitle("Connect GitHub")
                                .setMessage("Fine-grained token में Metadata: Read और Issues: Read/Write दें। केवल चुने हुए repositories की access दें। Token फोन में Android Keystore encryption के साथ सेव होगा।")
                                .setView(field)
                                .setPositiveButton("Verify and connect") { _, _ ->
                                    val token = field.text.toString().trim()
                                    if (token.isBlank()) { toast("पहले GitHub token डालो"); return@setPositiveButton }
                                    toast("GitHub token verify हो रहा है…")
                                    GitHubConnectorApi.validate(act, token) { ok, login ->
                                        if (ok && ConnectorHub.saveGitHubToken(ctx, token)) {
                                            toast("GitHub connected: @$login")
                                            rebuild()
                                        } else toast("GitHub token सही नहीं है या access नहीं मिली।")
                                    }
                                }
                                .setNeutralButton(if (ConnectorHub.isConnected(ctx, connector)) "Disconnect" else "Cancel") { _, _ ->
                                    ConnectorHub.disconnectGitHub(ctx); rebuild()
                                }
                                .setNegativeButton("Close", null).show()
                            return@setOnClickListener
                        }
                        if (connector.id in listOf("gmail", "drive", "calendar")) {
                            try {
                                GoogleOAuth.start(act)
                            } catch (_: Exception) {
                                toast("Google sign-in नहीं खुला")
                            }
                            return@setOnClickListener
                        }
                        if (connector.providerId.isNotBlank()) {
                            val field = EditText(act).apply {
                                hint = "Paste " + connector.name + " API key"
                                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                                setSingleLine(true)
                                setTextColor(UiTheme.text)
                                setHintTextColor(UiTheme.dim)
                            }
                            AlertDialog.Builder(act)
                                .setTitle("Connect " + connector.name)
                                .setMessage("API key आपके फोन में Android Keystore encryption के साथ सेव होगी।")
                                .setView(field)
                                .setPositiveButton("Save and connect") { _, _ ->
                                    if (ConnectorHub.saveAiKey(ctx, connector.providerId, field.text.toString())) {
                                        toast(connector.name + " AI provider connected")
                                        rebuild()
                                    } else toast("Valid API key डालो")
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        } else {
                            AlertDialog.Builder(act)
                                .setTitle(connector.name + " setup")
                                .setMessage("इस सेवा के लिए OAuth/API credentials, callback और JARVIS backend adapter अभी configure करना बाकी है। इसलिए इसे अभी Connected नहीं दिखाया जाएगा।")
                                .setPositiveButton("Open developer setup") { _, _ ->
                                    if (connector.setupUrl.isNotBlank()) go(Intent(Intent.ACTION_VIEW, Uri.parse(connector.setupUrl)))
                                }
                                .setNegativeButton("Close", null)
                                .show()
                        }
                    }
                    row.addView(connect)
                    b.addView(row)
                }
            }
        }

        // ---- voice
        card("आवाज़") { b ->
            val v = JarvisVoice
            val livePrefs = act.getSharedPreferences("j", Context.MODE_PRIVATE)
            switchRow(b, "GPT-Live 1.2 · Full-duplex real-time voice", livePrefs.getBoolean("realtime_voice", false)) { enabled ->
                if (enabled && !GoogleOAuth.hasSession(ctx)) {
                    toast("पहले JARVIS account में sign in करो")
                    rebuild()
                } else {
                    livePrefs.edit().putBoolean("realtime_voice", enabled).apply()
                    if (Brain.on) Brain.stop()
                    toast(if (enabled) "GPT-Live अगली बार Start करने पर चालू होगा" else "Turn-based voice अगली बार Start करने पर चालू होगा")
                    rebuild()
                }
            }
            note(b, "यह live WebRTC audio, natural turn-taking और बीच में बोलकर रोकने के लिए है। इसे चलाने के लिए JARVIS sign-in और Cloudflare Worker में OPENAI_API_KEY secret चाहिए।")
            switchRow(b, "ऐप खोलते ही Live Conversation चालू करो", livePrefs.getBoolean("auto_live", false)) { enabled ->
                livePrefs.edit().putBoolean("auto_live", enabled).apply()
                toast(if (enabled) "अगली बार JARVIS खोलने पर Live Conversation अपने आप शुरू होगा" else "Auto Live बंद कर दिया")
            }
            note(b, "चालू होने पर JARVIS माइक्रोफोन और चलती हुई foreground notification के साथ सुनता रहेगा। notification से Stop कर सकते हो।")
            switchRow(b, "बोलकर जवाब दो", v.replyOn) { v.replyOn = it; v.save(act) }
            switchRow(b, "छोटे जवाब", v.shortReplies) { v.shortReplies = it; v.save(act) }
            slider(b, "बोलने की गति", v.rate, 0.5f, 2.0f) { v.rate = it; v.save(act) }
            slider(b, "आवाज़ की पिच", v.pitch, 0.5f, 2.0f) { v.pitch = it; v.save(act) }
            action(b, "आवाज़ बदलो (सुनकर देखो)") {
                JarvisVoice.speak(act, JarvisVoice.nextVoice(act, 1))
            }
            note(b, "JARVIS किस भाषा में बोले")
            chips(b, listOf("अपने आप", "हिंदी", "English"), listOf("auto", "hi", "en").indexOf(v.langMode).coerceAtLeast(0)) { i ->
                v.langMode = listOf("auto", "hi", "en")[i]; v.save(act); rebuild()
            }
            note(b, "JARVIS किस भाषा में सुने")
            chips(b, listOf("हिंदी", "English"), if (v.recogLang.startsWith("hi")) 0 else 1) { i ->
                v.recogLang = if (i == 0) "hi-IN" else "en-IN"; v.save(act); JarvisListener.restart(); rebuild()
            }
            switchRow(b, "Android 11+ ऑफलाइन पहचान प्राथमिकता", v.preferOfflineRecognition) { enabled ->
                v.preferOfflineRecognition = enabled; v.save(act); JarvisListener.restart()
            }
            note(b, "Android 11 पर सिस्टम recognizer को ऑफलाइन पहचान की प्राथमिकता भेजी जाती है। Android 12+ पर उपलब्ध होने पर dedicated on-device recognizer चलता है; सपोर्ट न होने पर सिस्टम recognizer fallback होता है।")
            switchRow(b, "रील / म्यूजिक आवाज़ से सुरक्षा", v.mediaPlaybackGuard) { enabled ->
                v.mediaPlaybackGuard = enabled
                v.save(act)
                act.getSharedPreferences("j", Context.MODE_PRIVATE).edit().putBoolean("media_guard", enabled).apply()
                JarvisListener.restart()
                toast(if (enabled) "मीडिया चलते समय voice commands pause रहेंगी" else "Media audio protection बंद")
            }
            note(b, "सुरक्षा चालू होने पर फोन में रील, वीडियो या म्यूजिक चलने के दौरान JARVIS माइक्रोफोन कमांड पहचानना रोक देगा और playback बंद होने पर अपने आप फिर सुनना शुरू करेगा। मीडिया चलते समय आवाज़ से कमांड नहीं दे पाएँगे।")
            input(b, "जगाने वाला शब्द", v.wakeWord, false) { w ->
                if (w.length < 3) toast("कम से कम 3 अक्षर") else {
                    v.wakeWord = w.lowercase(); v.save(act); toast("अब '$w' बोलकर जगाओ")
                }
            }
            switchRow(b, "सुनने वाली 'टिंग' बंद रखो", v.beepMute) { v.beepMute = it; v.save(act); JarvisListener.applyBeep() }
            note(b, "अपने आप सोना (कुछ न बोलो तो)")
            val mins = listOf(0, 2, 5, 10)
            chips(b, listOf("कभी नहीं", "2 मिनट", "5 मिनट", "10 मिनट"), mins.indexOf(v.idleSleepMin).coerceAtLeast(0)) { i ->
                v.idleSleepMin = mins[i]; v.save(act); rebuild()
            }
        }

        // ---- personality
        card("बात करने का अंदाज़") { b ->
            val keys = listOf("normal", "friend", "formal", "funny", "teacher", "coach", "blunt")
            chips(b, listOf("सामान्य", "दोस्त", "औपचारिक", "मज़ाकिया", "टीचर", "कोच", "सीधा"),
                keys.indexOf(JarvisPersona.style(ctx)).coerceAtLeast(0)) { i ->
                JarvisPersona.setStyle(ctx, keys[i]); rebuild()
            }
            note(b, "जवाब की भाषा")
            val lk = listOf("match", "hinglish", "hindi", "english")
            chips(b, listOf("जैसी बोलूँ", "Hinglish", "हिंदी", "English"), lk.indexOf(JarvisPersona.langStyle(ctx)).coerceAtLeast(0)) { i ->
                JarvisPersona.setLangStyle(ctx, lk[i]); rebuild()
            }
            input(b, "AI का नाम", JarvisPersona.assistantName(ctx), false) { n ->
                if (n.isNotEmpty()) { JarvisPersona.setAssistantName(ctx, n); toast("सेव हो गया") }
            }
            input(b, "मुझे क्या बुलाए (जैसे: बॉस)", JarvisPersona.nick(ctx), false) { n ->
                JarvisPersona.setNick(ctx, n); toast("सेव हो गया")
            }
        }

        // ---- look
        card("रूप") { b ->
            note(b, "अवतार")
            chips(b, listOf("ब्रेन", "ऑर्ब"), UiTheme.avatar) { i ->
                UiTheme.avatar = i; UiTheme.save(act); UiBus.uiChanged(); rebuild()
            }
            note(b, "रंग")
            chips(b, UiTheme.accentNames, UiTheme.accentIndex) { i ->
                UiTheme.accentIndex = i; UiTheme.save(act); onLookChanged()
            }
            switchRow(b, "ऐप बंद होने पर छोटा आइकन दिखाओ", UiTheme.bubbleOn) {
                UiTheme.bubbleOn = it; UiTheme.save(act); JarvisBubble.refresh(act)
            }
        }

        // ---- permissions
        card("Permission") { b ->
            val mic = Manifest.permission.RECORD_AUDIO
            permRow(b, "माइक (सुनने के लिए)", granted(mic)) { askPerms(arrayOf(mic)) }
            if (Build.VERSION.SDK_INT >= 33) {
                val pn = Manifest.permission.POST_NOTIFICATIONS
                permRow(b, "नोटिफिकेशन दिखाना", granted(pn)) { askPerms(arrayOf(pn)) }
            }
            val cc = Manifest.permission.READ_CONTACTS
            permRow(b, "Contacts (नाम से कॉल/मैसेज)", granted(cc)) { askPerms(arrayOf(cc)) }
            val cp = Manifest.permission.CALL_PHONE
            permRow(b, "सीधे कॉल लगाना", granted(cp)) { askPerms(arrayOf(cp)) }
            val cal = Manifest.permission.READ_CALENDAR
            permRow(b, "Calendar (आज का शेड्यूल)", granted(cal)) { askPerms(arrayOf(cal)) }
            val loc = Manifest.permission.ACCESS_FINE_LOCATION
            permRow(b, "Location", granted(loc)) { askPerms(arrayOf(loc)) }

            permRow(b, "फोन कंट्रोल (Accessibility)", JarvisService.i != null) {
                go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            val listeners = Settings.Secure.getString(act.contentResolver, "enabled_notification_listeners") ?: ""
            permRow(b, "नोटिफिकेशन पढ़ना", listeners.contains(act.packageName)) {
                go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            permRow(b, "दूसरे ऐप के ऊपर दिखाना (छोटा आइकन)", Settings.canDrawOverlays(act)) {
                go(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + act.packageName)))
            }
            permRow(b, "सिस्टम सेटिंग बदलना (ब्राइटनेस)", Settings.System.canWrite(act)) {
                go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + act.packageName)))
            }
            val nm = act.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            permRow(b, "Do Not Disturb बदलना", nm.isNotificationPolicyAccessGranted) {
                go(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
        }

        // ---- memory
        card("याददाश्त") { b ->
            switchRow(b, "बातचीत याद रखो", JarvisMemory.isEnabled(ctx)) { JarvisMemory.setEnabled(ctx, it) }
            note(b, "मुझे आपकी ${JarvisMemory.factCount(ctx)} बातें याद हैं")
            action(b, "बातचीत का इतिहास साफ़ करो") {
                JarvisMemory.clearTurns(ctx)
                UiBus.messages.clear()
                UiBus.addNote("बातचीत साफ़ कर दी")
                toast("साफ़ हो गया")
            }
            action(b, if (confirmWipe) "पक्का? सब भूलने के लिए दोबारा दबाओ" else "सब कुछ भूल जाओ") {
                if (confirmWipe) {
                    JarvisMemory.clearAll(ctx)
                    confirmWipe = false
                    toast("सब भूल गया")
                } else {
                    confirmWipe = true
                }
                rebuild()
            }
        }
    }
}
