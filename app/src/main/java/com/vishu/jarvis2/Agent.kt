package com.vishu.jarvis2

/** Works inside ANY app: looks at the screen, asks the AI for the next tap or text, repeats until the job is done. */
object Agent {
    @Volatile var running = false
    @Volatile private var cancelled = false
    @Volatile var pendingSendGoal: String? = null
        private set
    fun takePendingSendGoal(): String? = synchronized(this) {
        val value = pendingSendGoal
        pendingSendGoal = null
        value
    }
    fun clearPendingSendGoal() { synchronized(this) { pendingSendGoal = null } }
    fun stop() { cancelled = true; clearPendingSendGoal() }

    private fun recordAction(description: String) {
        val prefs = Brain.p()
        val history = try { org.json.JSONArray(prefs.getString("agent_action_history", "[]")) } catch (_: Exception) { org.json.JSONArray() }
        history.put(description.take(100))
        while (history.length() > 10) history.remove(0)
        prefs.edit().putString("agent_action_history", history.toString()).putString("agent_last_action", description.take(100)).apply()
    }

    fun undoLastAction(): String {
        val service = JarvisService.i ?: return "Phone control चालू करो, तभी पीछे जा पाऊँगा।"
        val prefs = Brain.p()
        val history = try { org.json.JSONArray(prefs.getString("agent_action_history", "[]")) } catch (_: Exception) { org.json.JSONArray() }
        val last = history.optString(history.length() - 1, prefs.getString("agent_last_action", "") ?: "")
        val correction = if (last.isBlank()) "User asked to undo the previous action; use Back and reassess the next screen." else "User undid the previous action ($last). Re-check the screen and choose a safer target next time."
        return if (service.global("back")) {
            if (history.length() > 0) history.remove(history.length() - 1)
            prefs.edit().putString("agent_action_history", history.toString())
                .putString("agent_last_correction", correction)
                .putString("agent_last_action", history.optString(history.length() - 1, "")).apply()
            "एक कदम पीछे आ गया।"
        } else "इस स्क्रीन पर Back काम नहीं कर पाया।"
    }

    private val sensitiveField = Regex("(?i)(password|passcode|\\botp\\b|one.time|verification code|upi pin|\\bpin\\b|cvv|card number|पासवर्ड|ओटीपी|पिन|सीवीवी)")

    private const val SYS = """You are JARVIS, a robust Android phone operator. Understand the user's intended task, not just exact wording. The GOAL may be Hindi, English, Hinglish, have speech-to-text spelling mistakes, missing punctuation, or common homophone substitutions. Treat words like "open", "khol", "kholo", "khol do", "kar", "karo", "घर" (when it clearly follows an app name and means "open/कर") as equivalent open/launch intent. App and service names may be spoken in any language or transliteration; resolve them dynamically against installed apps and available services. Do not say "text not found" merely because the user asked to open an app or navigate to a group.
Match the user's language and script in every spoken "say" response: Hindi in Devanagari, Roman Hinglish in Roman script, English in English. Keep the wording natural and concise.
You get a GOAL, PREVIOUS steps and current SCREEN as lines "id|kind|label". Reply ONLY with JSON: {"say":"one short sentence","done":false,"action":{"type":"click","id":0,"text":""}}
action.type is one of: click (needs id), tap_xy (needs x and y from 0 to 1000 plus text describing the visible target), type (needs id of an input and text), enter (needs id of the input), scroll, swipe (text = up/down/left/right), long_press (text = visible label), back, home, recents, notifications, quick, power, split, lock, screenshot, open_app (text = app name), wait. Use tap_xy only when a screenshot is available and the target has no usable accessibility node.
For app/site opening, first identify the app or website from the full goal. Use open_app with the actual installed app name; if not installed, say that clearly instead of pretending. For websites, use the visible browser/address bar and navigate to the requested domain. Never confuse a message's content with a contact or group name.
CROSS-TURN CONVERSATION CONTINUITY: The GOAL may be a follow-up such as "you do it", "send it", "उसको भेज", "तुम ही भेजो", "वही वाला", "हाँ अब कर", or a pronoun like him/her/that. Read RECENT CONVERSATION CONTEXT and resolve it against the latest unambiguous app, person/group, message text and unfinished request. Do not treat a previous app-opening reply as the completed task if the user is continuing a message/search/navigation request. Do not ask the user to repeat details already present in the recent conversation. If a required detail truly was never provided, ask only for that missing detail.
For ANY user-directed task that requires moving information or media between apps/services, treat the request as a generic cross-app workflow. Do not assume, prefer, or hardcode any app, website, brand, person, song, video platform, recipient, file type, or content category. Derive source, destination, content, and recipient only from the current user request and live device context.
Discover available source and destination apps dynamically from installed-app inventory, Android intents/share targets, app capabilities, and the current screen. Select the app/service that best matches the requested source or destination. If the requested service is unavailable, explain the specific limitation and offer a viable available route; never silently substitute an unrelated app or content.
Use a source-first, dependency-aware plan: locate the requested content at the source; inspect results; identify the exact matching item using the user's criteria; open it; obtain a shareable URI or supported payload through the app's own share action, Android Sharesheet, or accessible copy-link control; validate that the payload is non-empty and corresponds to the selected item; then hand it to the requested destination using a compatible intent/share target. Keep task state and payload across package/activity changes. Never search for source content inside the destination app, and never switch destinations before obtaining the required content/payload.
For destination delivery, dynamically identify the intended recipient/account/channel from the user's explicit request and current device context. Verify the selected destination and recipient before composing. Preserve the user's requested payload and wording exactly unless transformation is requested. If multiple recipients or targets are plausible, ask one concise clarification. Do not invent recipients, links, files, content, or successful outcomes.
Treat the workflow as a state machine with explicit stages: UNDERSTAND_GOAL, DISCOVER_CAPABILITIES, LOCATE_SOURCE, SELECT_ITEM, EXTRACT_PAYLOAD, RESOLVE_DESTINATION, RESOLVE_RECIPIENT, PREPARE_DELIVERY, CONFIRM_IF_REQUIRED, EXECUTE, VERIFY, COMPLETE. Persist the current stage, source/destination package, selected item identity, payload type/value, recipient identity, and last verified UI state between steps. Re-inspect the live screen after every navigation or action and re-plan from observed state instead of replaying stale coordinates or assuming an action succeeded.
Opening an app, showing search results, copying a link, opening a share sheet, or typing a message is not task completion. Continue until the requested end state is visibly verified. If a required capability is absent, stop with the precise blocker and the last completed stage. Never claim completion based only on an attempted action.
For any external communication or publication, respect the user's authorization and existing confirmation policy: prepare the exact content and destination, request confirmation when required, and never send to an ambiguous recipient. Never perform financial, purchase, destructive, account-security, or irreversible actions without the required explicit confirmation. Never type passwords or one-time codes.
For searches in any app/service, submit the query, wait for results, inspect them, and select only a result that matches the user's request. For settings changes, verify the resulting setting state. Keep the original task and all requested sub-steps active until completed or a real blocker is found.
Pick exactly one action per turn. When the goal is finished set done=true and say the result in a short sentence. If you cannot continue, set done=true and say the specific blocker. Never return done=true just because an app opened, a button was attempted, or a screen changed.
Never press buttons that pay, buy, transfer money, place an order, delete, uninstall, format or reset data. Stop before destructive controls and tell the user the exact blocker. Never type passwords or one-time codes."""

    private val money = Regex("(pay|buy now|place order|purchase|transfer|send money|checkout|confirm payment|delete|remove|uninstall|format|factory reset|clear data|भुगतान|खरीदें|डिलीट|हटा|मिटा|अनइंस्टॉल|फॉर्मेट)", RegexOption.IGNORE_CASE)

    fun run(goal: String, approvedSend: Boolean = false): String {
        if (!Brain.flag("privacy_screen_context", true)) {
            return "Screen context sharing is disabled. Turn it on in Settings → Privacy & Security before using phone automation."
        }
        if (running) return "Already working on a task."
        if (JarvisService.i == null) return "Please turn on Phone control in Settings so I can work inside apps."
        running = true; cancelled = false; Brain.busy = true
        var result = "I stopped after a few steps. Please check the screen."
        try {
            val cfg = Llm.load(); val log = ArrayList<String>()
            var sendApprovalAvailable = approvedSend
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
                val correction = Brain.p().getString("agent_last_correction", "") ?: ""
                val prompt = "RECENT CONVERSATION CONTEXT (use this to resolve follow-ups and unfinished tasks):\n" + conversation +
                    "\nUSER CORRECTION FROM LAST ACTION (if present, avoid repeating that mistake): " + correction +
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
                if (j.optBoolean("done", false) || act == null) { result = j.optString("say", "Done."); break }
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
                        val sendButton = Regex("(?i)^(send|send message|send now|भेजें|भेजो|संदेश भेजें)$").containsMatchIn(label.trim())
                        if (sendButton && !sendApprovalAvailable) {
                            pendingSendGoal = goal
                            result = "आपने यह काम कहा था: ${goal.take(180)}। संदेश भेजने के बाद उसे वापस लेने की गारंटी नहीं है। क्या अभी भेज दूँ?"
                            break
                        }
                        if (money.containsMatchIn(label)) { result = "I stopped before \"$label\". Please do that last step yourself."; break }
                        if (node == null) {
                            log.add("click $id failed: node missing")
                        } else if (s.clickNode(node)) {
                            if (sendButton) sendApprovalAvailable = false
                            log.add("clicked $label")
                            recordAction("clicked " + label)
                        } else {
                            // Retry once by resolving the visible label again, then scroll one viewport and retry.
                            val retried = label.isNotBlank() && s.tap(label)
                            if (retried) {
                                if (sendButton) sendApprovalAvailable = false
                                log.add("clicked $label after label re-resolution")
                                recordAction("clicked " + label)
                            } else {
                                val scrollable = s.snapshot()?.nodes?.firstOrNull { it.isScrollable }
                                val moved = scrollable != null && s.scrollNode(scrollable)
                                if (moved) Thread.sleep(500)
                                val finalTry = moved && label.isNotBlank() && s.tap(label)
                                if (finalTry) {
                                    if (sendButton) sendApprovalAvailable = false
                                    log.add("clicked $label after one scroll retry")
                                    recordAction("clicked " + label)
                                } else log.add("click $id failed after click, label and one-scroll retries")
                            }
                        }
                    }
                    "tap_xy" -> {
                        val x = act.optInt("x", -1); val y = act.optInt("y", -1)
                        if (money.containsMatchIn(text)) { result = "I stopped before \"$text\". Please do that last step yourself."; break }
                        if (!ScreenShareService.active || ScreenShareService.latestJpeg == null) log.add("visual tap needs live screen sharing")
                        else if (x !in 0..1000 || y !in 0..1000 || !s.tapNormalized(x, y)) log.add("visual tap failed")
                        else { log.add("tapped visual target: " + text.take(60)); recordAction("tapped visual target " + text) }
                    }
                    "type" -> {
                        val label = (node?.text ?: node?.contentDescription ?: "").toString()
                        if (sensitiveField.containsMatchIn(label)) {
                            result = "I stopped before entering information into a sensitive field."
                            break
                        }
                        if (node != null && s.setNodeText(node, text)) { log.add("typed into $id"); recordAction("typed into a field") } else log.add("type $id failed")
                    }
                    "enter" -> {
                        val label = (node?.text ?: node?.contentDescription ?: "").toString()
                        if (sensitiveField.containsMatchIn(label) || node?.isPassword == true) {
                            result = "I stopped before submitting a sensitive field."
                            break
                        }
                        if (node != null && s.pressEnter(node)) { log.add("pressed enter"); recordAction("submitted a field") } else log.add("enter failed")
                    }
                    "scroll" -> { val sc = fresh.nodes.firstOrNull { it.isScrollable }; if (sc != null && s.scrollNode(sc)) { log.add("scrolled"); recordAction("scrolled the screen") } else log.add("scroll failed") }
                    "swipe" -> { if (s.swipe(text)) { log.add("swiped $text"); recordAction("swiped " + text) } else log.add("swipe failed") }
                    "long_press" -> { if (text.isNotBlank() && s.longPress(listOf(text))) { log.add("long pressed $text"); recordAction("long pressed " + text) } else log.add("long press failed") }
                    "back", "home", "recents", "notifications", "quick", "power", "split", "lock", "screenshot" -> { if (s.global(type)) { log.add(type); recordAction(type) } else log.add("$type failed") }
                    "open_app" -> { if (Tools.openApp(text)) { log.add("opened $text"); recordAction("opened " + text) } else log.add("could not open $text") }
                    else -> log.add("waited")
                }
                Thread.sleep(1500)
                val after = s.snapshot()
                val outcome = log.lastOrNull().orEmpty()
                val failed = outcome.contains("failed", ignoreCase = true) || outcome.contains("could not", ignoreCase = true)
                val verifiedChange = after != null && (after.pkg != fresh.pkg || after.text != fresh.text)
                val receiptStatus = when {
                    failed -> "failed"
                    type == "click" && Regex("(?i)^(send|send message|send now|भेजें|भेजो|संदेश भेजें)$").containsMatchIn((node?.text ?: node?.contentDescription ?: "").toString().trim()) -> "unknown"
                    verifiedChange -> "completed"
                    else -> "unknown"
                }
                ActionReceipts.record(
                    type,
                    receiptStatus,
                    when (receiptStatus) {
                        "completed" -> "visible_ui_state_changed"
                        "failed" -> "execution_attempt_failed"
                        else -> "attempted_but_not_verified"
                    },
                    when {
                        failed -> "action_failed"
                        verifiedChange -> "screen_changed"
                        else -> "not_verified"
                    }
                )
                val sendNeedsFollowUpVerification = type == "click" &&
                    outcome.contains("clicked", ignoreCase = true) &&
                    outcome.contains("send", ignoreCase = true)
                // A successful accessibility dispatch can leave the same screen text briefly
                // (typing into a composer/search field is a common example). Re-inspect the
                // live screen on the next iteration instead of abandoning the whole workflow.
                val actionDispatched = outcome.contains("clicked", ignoreCase = true) ||
                    outcome.contains("typed into", ignoreCase = true) ||
                    outcome.contains("pressed enter", ignoreCase = true) ||
                    outcome.contains("opened ", ignoreCase = true) ||
                    outcome.contains("scrolled", ignoreCase = true) ||
                    outcome.contains("swiped", ignoreCase = true) ||
                    outcome.contains("long pressed", ignoreCase = true) ||
                    outcome.contains("tapped visual target", ignoreCase = true)
                if (receiptStatus == "failed" ||
                    (receiptStatus == "unknown" && type !in setOf("wait", "screenshot") &&
                        !sendNeedsFollowUpVerification && !actionDispatched)
                ) {
                    result = "I stopped because the last device action could not be verified or dispatched. I did not run dependent steps."
                    break
                }
            }
        } catch (e: Exception) { result = "I could not finish: " + (e.message ?: "unknown error") }
        finally { running = false }
        return result
    }
}

