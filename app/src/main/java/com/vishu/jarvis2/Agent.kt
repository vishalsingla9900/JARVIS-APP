package com.vishu.jarvis2

/** Works inside ANY app: looks at the screen, asks the AI for the next tap or text, repeats until the job is done. */
object Agent {
    @Volatile var running = false
    @Volatile private var cancelled = false
    fun stop() { cancelled = true }

    private const val SYS = """You are JARVIS, a universal Android task operator. Understand the user's intent and conversation context rather than matching fixed phrases or app-specific templates. Requests may be multilingual, incomplete, or phrased differently from earlier turns. Resolve references from recent conversation when their meaning is clear; ask only for a genuinely missing or ambiguous detail.
Match the user's language and writing script. Keep progress updates natural and concise.
You receive the complete goal, recent conversation context, the runtime catalogue of installed launchable apps, previous steps, and the current screen as lines "id|kind|label". Reply only with JSON shaped as {"say":"short status","done":false,"action":{"type":"click","id":0,"text":""}}. When done, use {"say":"verified result","done":true}. The action type must be one of: click, tap_xy, type, enter, scroll, swipe, long_press, back, home, open_app, wait. Use only one action at a time. Use tap_xy only when a live screenshot is available and no usable accessibility node identifies the target.
Resolve requested apps against the runtime installed-app catalogue. Do not assume an app is installed, invent package names, or rely on a hardcoded list. For a task inside an app, inspect its current interface and discover available controls before deciding what to do. Apply the same reasoning process to every installed app; do not assume that two apps expose the same controls or workflow.
Complete the entire requested task when safe and technically possible. Opening an app is an intermediate step, not proof that the task is complete. Preserve exact user-provided content. Use recent conversation context to resolve follow-ups and unfinished work without asking the user to repeat known details. Re-read the screen after each action, reject stale targets, and verify the visible outcome before reporting success.
Stop and explain the blocker if the screen is protected, the required capability is unavailable, the target cannot be identified safely, or Android denies an action. Never claim an action succeeded unless the resulting state is verified.
Never execute payments, purchases, money transfers, account deletion, or other consequential financial actions. Never enter passwords, PINs, OTPs, or other authentication secrets. Ask for confirmation before consequential actions that cannot safely be reversed."""

    private val money = Regex("(?i)(\\bpay\\b|payment|buy|place order|purchase|transfer|send money|checkout|confirm payment|delete account|पेमेंट|भुगतान|खरीद|ऑर्डर|ट्रांसफर|पैसे भेज|खाता हटाओ|डिलीट)")
    private val sensitiveScreen = Regex("(?i)(payment|checkout|upi|bank account|card details|payment method|पेमेंट|भुगतान|यूपीआई|बैंक खाता|कार्ड विवरण)")
    private val sensitiveField = Regex("(?i)(password|passcode|\\botp\\b|one.time|verification code|upi pin|\\bpin\\b|cvv|card number|पासवर्ड|ओटीपी|पिन|सीवीवी)")

    fun run(goal: String): String {
        if (!Brain.flag("privacy_screen_context", true)) {
            return "Screen context sharing is disabled. Turn it on in Settings → Privacy & Security before using phone automation."
        }
        if (running) return "Already working on a task."
        if (JarvisService.i == null) return "Please turn on Phone control in Settings so I can work inside apps."
        running = true; cancelled = false; Brain.busy = true
        var result = "I stopped after a few steps. Please check the screen."
        try {
            val cfg = Llm.load()
            val log = ArrayList<String>()
            val appCatalogue = InstalledAppRegistry.promptContext(Brain.app, query = goal)
            val communicationPolicy = if (AgentSafetyPolicy.autoSendEnabled(Brain.flag("autosend", false)))
                "Auto-send is enabled. Complete messages and calls only when the user clearly requested them, then verify the visible result."
            else
                "Ask for confirmation before sending a message or placing a call. Do not activate Send or Call until confirmation is present in the current request or recent conversation."
            for (step in 0 until 24) {
                if (cancelled) { result = "Okay, stopped."; break }
                val s = JarvisService.i ?: break
                val snap = s.snapshot()
                if (snap != null && s.isPrivateScreen()) {
                    result = "For privacy, I cannot inspect or operate this protected screen. Open a non-sensitive screen and try again."
                    break
                }
                val screen = if (snap == null) "(screen not available)" else snap.text.ifEmpty { "(no readable controls on this screen)" }
                val conversation = Brain.mem().take(12000)
                val prompt = "RUNTIME INSTALLED-APP CATALOGUE:\n" + appCatalogue +
                    "\nEXECUTION POLICY:\n" + communicationPolicy +
                    "\nRECENT CONVERSATION CONTEXT (use this to resolve follow-ups and unfinished tasks):\n" + conversation +
                    "\nCURRENT GOAL: $goal\nPREVIOUS AGENT STEPS: " + log.takeLast(8).joinToString(" | ") +
                    "\nAPP: " + (snap?.pkg ?: "") + "\nSCREEN:\n" + screen
                val frame = if (ScreenShareService.active && !s.isPrivateScreen()) ScreenShareService.latestJpeg?.copyOf() else null
                val response = if (frame != null) Llm.askWithImage(cfg, SYS, prompt + "\nA live screenshot is attached. Use both the accessibility labels and the image to understand the current display.", frame)
                    else Llm.askWith(cfg, SYS, prompt)
                var j = Llm.parse(response)
                if (j == null) {
                    log.add("AI response was not valid JSON; requesting a structured retry")
                    val repaired = Llm.askWith(cfg, SYS, "Return one valid JSON object only. No markdown or extra text. Required shape: {\"say\":\"\",\"done\":false,\"action\":{\"type\":\"wait\",\"text\":\"\"}}. Goal: $goal. Previous response: " + response.take(1200))
                    j = Llm.parse(repaired)
                }
                if (j == null) { result = "The AI returned an unreadable action plan. Try another model or repeat the command."; break }
                val act = j.optJSONObject("action")
                if (j.optBoolean("done", false)) {
                    val current = s.snapshot()
                    if (!AgentSafetyPolicy.hasVisibleCompletionEvidence(true, current?.text) ||
                        current?.pkg != snap?.pkg || s.isPrivateScreen()) {
                        result = "JARVIS ने काम पूरा होने का संकेत पाया, लेकिन वर्तमान स्क्रीन से उसकी पुष्टि नहीं हो सकी। कृपया स्क्रीन जाँच लें।"
                        break
                    }
                    result = verifyCompletion(cfg, goal, log, s)
                        ?: "काम पूरा होने का दावा मिला, लेकिन स्क्रीन पर पर्याप्त प्रमाण नहीं मिला। कृपया एक बार जाँच लें।"
                    break
                }
                if (act == null) {
                    result = "AI ने अगला सुरक्षित कदम नहीं बताया। काम पूरा होने की पुष्टि नहीं हुई।"
                    break
                }
                val type = act.optString("type"); val id = act.optInt("id", -1); val text = act.optString("text")
                // Nodes from the pre-network snapshot can be stale. Re-read and validate before acting.
                val fresh = s.snapshot()
                if (fresh == null || fresh.pkg != snap?.pkg) {
                    log.add("screen changed while planning; refreshing")
                    Thread.sleep(500)
                    continue
                }
                val oldLabel = if (id >= 0 && snap != null && id < snap.nodes.size) (snap.nodes[id].text ?: snap.nodes[id].contentDescription ?: "").toString().trim() else ""
                val node = if (id >= 0 && id < fresh.nodes.size) fresh.nodes[id] else null
                val freshLabel = (node?.text ?: node?.contentDescription ?: "").toString().trim()
                if (id >= 0 && oldLabel.isNotEmpty() && freshLabel != oldLabel) {
                    log.add("target changed while planning; refreshing instead of tapping a different control")
                    continue
                }
                when (type) {
                    "click" -> {
                        val label = (node?.text ?: node?.contentDescription ?: "").toString()
                        if (sensitiveScreen.containsMatchIn(screen) || money.containsMatchIn(label)) { result = "I stopped before \"$label\". Please do that last step yourself."; break }
                        if (node == null || !s.clickNode(node)) log.add("click $id failed") else log.add("clicked $label")
                    }
                    "tap_xy" -> {
                        val x = act.optInt("x", -1); val y = act.optInt("y", -1)
                        if (sensitiveScreen.containsMatchIn(screen) || money.containsMatchIn(text)) { result = "I stopped before \"$text\". Please do that last step yourself."; break }
                        val currentFrame = ScreenShareService.latestJpeg
                        val beforeTap = s.snapshot()
                        val sameScreen = beforeTap != null && beforeTap.pkg == fresh.pkg && beforeTap.text == fresh.text
                        if (!ScreenShareService.active || !AgentSafetyPolicy.isCurrentScreenshot(frame, currentFrame)) {
                            log.add("screenshot changed after planning; refusing stale coordinate tap and refreshing")
                        } else if (!sameScreen) {
                            log.add("accessibility screen changed after planning; refusing stale coordinate tap")
                        } else if (x !in 0..1000 || y !in 0..1000 || !s.tapNormalized(x, y)) {
                            log.add("visual tap failed")
                        } else log.add("tapped visual target: " + text.take(60))
                    }
                    "type" -> {
                        val label = (node?.text ?: node?.contentDescription ?: "").toString()
                        if (node == null) log.add("type $id failed")
                        else if (node.isPassword || sensitiveField.containsMatchIn(label) || sensitiveScreen.containsMatchIn(screen)) {
                            result = "For security, I stopped before entering a password, PIN, OTP or card detail."
                            break
                        } else if (s.setNodeText(node, text)) log.add("typed into $id") else log.add("type $id failed")
                    }
                    "enter" -> {
                        val label = (node?.text ?: node?.contentDescription ?: "").toString()
                        if (node == null) log.add("enter failed")
                        else if (node.isPassword || sensitiveField.containsMatchIn(label) || sensitiveScreen.containsMatchIn(screen)) {
                            result = "For security, I stopped before submitting a password, PIN, OTP or card detail."
                            break
                        } else if (s.pressEnter(node)) log.add("pressed enter") else log.add("enter failed")
                    }
                    "scroll" -> { val sc = fresh.nodes.firstOrNull { it.isScrollable }; if (sc != null && s.scrollNode(sc)) log.add("scrolled") else log.add("scroll failed") }
                    "swipe" -> { if (s.swipe(text)) log.add("swiped $text") else log.add("swipe failed") }
                    "long_press" -> { if (text.isNotBlank() && s.longPress(listOf(text))) log.add("long pressed $text") else log.add("long press failed") }
                    "back", "home" -> { s.global(type); log.add(type) }
                    "open_app" -> { log.add(if (Tools.openApp(text)) "opened $text" else "could not open $text") }
                    else -> log.add("waited")
                }
                Thread.sleep(1400)
            }
        } catch (e: Exception) { result = "I could not finish: " + (e.message ?: "unknown error") }
        finally { running = false }
        return result
    }

    /** Require an independent, evidence-based check of the final visible state. */
    private fun verifyCompletion(
        cfg: Cfg,
        goal: String,
        steps: List<String>,
        service: JarvisService
    ): String? {
        if (service.isPrivateScreen()) return null
        val current = service.snapshot() ?: return null
        if (!AgentSafetyPolicy.hasVisibleCompletionEvidence(true, current.text)) return null
        val prompt = """VERIFICATION ONLY. Do not perform any action.
Check whether the requested goal is demonstrably complete from the CURRENT screen and recorded actions.
A task is NOT complete merely because an app opened, a button was tapped, text was typed, or the previous model claimed success.
Require visible evidence in the current screen that directly supports the requested outcome.
Return JSON only: {"verified":true,"evidence":"short exact visible evidence","say":"short result"}.
If evidence is missing, ambiguous, or contradicts the goal, return {"verified":false,"evidence":"","say":""}.
GOAL: $goal
RECORDED ACTIONS: ${steps.takeLast(12).joinToString(" | ")}
CURRENT APP: ${current.pkg}
CURRENT SCREEN:
${current.text.take(9000)}"""
        return try {
            val raw = Llm.askWith(cfg, "You are a strict read-only task verifier. Do not plan or execute actions. Judge only the supplied current screen. Return JSON only with verified, evidence, and say fields.", prompt)
            val parsed = Llm.parse(raw) ?: return null
            val evidence = parsed.optString("evidence", "").trim()
            if (parsed.optBoolean("verified", false) && evidence.isNotBlank()) {
                parsed.optString("say", "").trim().ifBlank { "काम पूरा होने की पुष्टि हुई: $evidence" }
            } else null
        } catch (_: Exception) {
            null
        }
    }
}

