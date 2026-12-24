package com.vishu.jarvis2

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Multi-step phone agent. Loop: read screen -> ask AI for ONE action -> do it -> repeat.
 *
 * `ask` is YOUR existing function that sends a text prompt to the AI and returns the reply text.
 * It is called on a background thread, so a blocking network call is fine.
 */
class JarvisAgent(
    private val ctx: Context,
    private val ask: (String) -> String,
    private val status: (String) -> Unit = {}
) {
    @Volatile private var cancelled = false
    @Volatile private var blockedReason = ""
    fun cancel() { cancelled = true }

    private val sensitiveAction = Regex("(?i)(pay|payment|buy|purchase|checkout|place order|transfer|withdraw|delete account|remove account|subscribe|confirm payment|भुगतान|पेमेंट|खरीद|ऑर्डर|ट्रांसफर|पैसे भेज|खाता हटाओ|डिलीट)")
    private val sensitiveField = Regex("(?i)(password|passcode|\\botp\\b|one.time|verification code|upi pin|\\bpin\\b|cvv|card number|पासवर्ड|ओटीपी|पिन|सीवीवी)")

    private val noGo = listOf(
        "bank", "upi", "paytm", "phonepe", "gpay", "paisa", "wallet", "password", "authenticator"
    )

    /** Execute a multi-step task through the screen-inspection loop. */
    fun run(task: String, maxSteps: Int = 15, onDone: (String) -> Unit) {
        if (!Brain.flag("privacy_screen_context", true)) {
            onDone("Privacy setting में screen sharing बंद है। Phone automation से पहले Settings → Privacy & Security में इसे चालू करें।")
            return
        }
        cancelled = false
        Thread {
            val history = ArrayList<String>()
            var result = "काम पूरा नहीं हो पाया, दोबारा बोलो"
            var emptyCount = 0
            var repeat = 0
            var lastLine = ""

            loop@ for (step in 1..maxSteps.coerceIn(1, 20)) {
                if (cancelled) { result = "रोक दिया"; break@loop }
                val svc = JarvisService.i
                if (svc == null) { result = "Accessibility सेवा चालू नहीं है"; break@loop }

                val snap = svc.snapshot()
                if (snap == null || snap.nodes.isEmpty()) {
                    emptyCount++
                    if (emptyCount >= 3) {
                        result = "इस स्क्रीन को मैं पढ़ नहीं सकता (सुरक्षित ऐप हो सकता है)"
                        break@loop
                    }
                    Thread.sleep(800)
                    continue@loop
                }
                emptyCount = 0
                if (noGo.any { snap.pkg.lowercase().contains(it) }) {
                    result = "सुरक्षा के लिए बैंकिंग, UPI, wallet या authenticator ऐप में automation रोक दिया।"
                    break@loop
                }

                status("स्टेप $step...")
                val reply = try {
                    ask(buildPrompt(task, snap, history))
                } catch (e: Exception) {
                    result = "AI से जवाब नहीं मिला"
                    break@loop
                }

                val line = reply.lineSequence().map { it.trim().trim('`') }.firstOrNull { it.isNotEmpty() }
                if (line == null) { Thread.sleep(500); continue@loop }

                val cmd = line.substringBefore(' ').lowercase()
                val arg = line.substringAfter(' ', "").trim()

                if (cmd == "done") { result = arg.ifEmpty { "हो गया" }; break@loop }

                repeat = if (line == lastLine) repeat + 1 else 0
                lastLine = line
                if (repeat >= 2) { result = "एक ही काम बार-बार हो रहा है, रोक दिया"; break@loop }

                // Re-read the UI after the model response. Never act on a stale node index.
                val fresh = svc.snapshot()
                if (fresh == null || fresh.pkg != snap.pkg) {
                    history.add("screen changed while planning; refreshed before action")
                    Thread.sleep(400)
                    continue@loop
                }
                val targetIndex = when (cmd) {
                    "click", "enter" -> arg.trim().toIntOrNull()
                    "type" -> arg.substringBefore("|").trim().toIntOrNull()
                    else -> null
                }
                if (targetIndex != null) {
                    val before = snap.nodes.getOrNull(targetIndex)
                    val now = fresh.nodes.getOrNull(targetIndex)
                    val beforeLabel = (before?.text ?: before?.contentDescription ?: "").toString().trim()
                    val nowLabel = (now?.text ?: now?.contentDescription ?: "").toString().trim()
                    if (beforeLabel.isNotEmpty() && beforeLabel != nowLabel) {
                        history.add("target changed; refused stale action and refreshed")
                        Thread.sleep(400)
                        continue@loop
                    }
                }
                blockedReason = ""
                val ok = try { act(svc, fresh, cmd, arg) } catch (e: Exception) { false }
                if (blockedReason.isNotBlank()) { result = blockedReason; break@loop }
                history.add(line + " -> " + if (ok) "ok" else "FAILED")
                Thread.sleep(1000)
            }
            onDone(result)
        }.start()
    }

    /** "Is screen par kya hai?" - reads and summarizes the current screen. */
    fun describeScreen(onDone: (String) -> Unit) {
        if (!Brain.flag("privacy_screen_context", true)) {
            onDone("Screen context sharing is disabled in Privacy & Security.")
            return
        }
        Thread {
            val text = JarvisService.i?.screenText()
            if (text.isNullOrBlank()) {
                onDone("स्क्रीन पर कुछ पढ़ने लायक नहीं मिला")
                return@Thread
            }
            val reply = try {
                ask("Summarize what is on this phone screen in 2-3 short sentences, in the user's language:\n$text")
            } catch (e: Exception) { "AI से जवाब नहीं मिला" }
            onDone(reply)
        }.start()
    }

    // ---------- actions ----------

    private fun act(svc: JarvisService, snap: JarvisService.Snap, cmd: String, arg: String): Boolean =
        when (cmd) {
            "click" -> nodeAt(snap, arg)?.let { node ->
                val label = (node.text ?: node.contentDescription ?: "").toString()
                if (sensitiveAction.containsMatchIn(label)) {
                    blockedReason = "सुरक्षा के लिए भुगतान, खरीद या खाता हटाने वाला बटन दबाने से पहले रोक दिया। यह अंतिम कदम आप खुद जाँचकर करें।"
                    false
                } else svc.clickNode(node)
            } ?: false
            "type" -> {
                val i = arg.substringBefore('|').trim()
                val t = arg.substringAfter('|', "")
                nodeAt(snap, i)?.let { node ->
                    val label = (node.text ?: node.contentDescription ?: "").toString()
                    if (sensitiveField.containsMatchIn(label) || sensitiveField.containsMatchIn(t)) {
                        blockedReason = "सुरक्षा के लिए password, OTP, PIN या card details भरने से रोक दिया।"
                        false
                    } else svc.setNodeText(node, t)
                } ?: false
            }
            "scroll" -> nodeAt(snap, arg)?.let { svc.scrollNode(it) } ?: svc.scroll()
            "swipe" -> svc.swipe(arg)
            "enter" -> nodeAt(snap, arg)?.let { node ->
                val label = (node.text ?: node.contentDescription ?: "").toString()
                if (sensitiveField.containsMatchIn(label)) {
                    blockedReason = "सुरक्षा के लिए password, OTP, PIN या card details वाले field को submit करने से रोक दिया।"
                    false
                } else svc.pressEnter(node)
            } ?: false
            "global" -> svc.global(arg.lowercase())
            "open" -> openApp(arg)
            "call" -> callContact(arg)
            "remember" -> {
                JarvisMemory.remember(ctx, arg.substringBefore('|').trim(), arg.substringAfter('|', "").trim())
                true
            }
            "wait" -> true
            else -> false
        }

    private fun nodeAt(snap: JarvisService.Snap, s: String) =
        s.trim().toIntOrNull()?.let { snap.nodes.getOrNull(it) }

    private fun openApp(name: String): Boolean {
        val q = name.lowercase().trim()
        if (q.isEmpty() || noGo.any { q.contains(it) }) return false
        val pm = ctx.packageManager
        val list = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val hit = list.firstOrNull { it.loadLabel(pm).toString().lowercase() == q }
            ?: list.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            ?: return false
        val label = hit.loadLabel(pm).toString().lowercase()
        if (noGo.any { label.contains(it) }) return false
        val intent = pm.getLaunchIntentForPackage(hit.activityInfo.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return true
    }

    private fun callContact(name: String): Boolean {
        val c = ContactResolver.find(ctx, name) ?: return false
        val canCall = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + c.number))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return true
    }

    // ---------- prompt ----------

    private fun buildPrompt(task: String, snap: JarvisService.Snap, history: List<String>): String =
        buildString {
            append(AssistantProfiles.roleHint(AssistantProfiles.activeId(ctx))).append("\n")
            append("You control an Android phone through accessibility. ")
            append("Reply with EXACTLY ONE line: a single action and nothing else.\n")
            append("Actions:\n")
            append("click N | type N|text | enter N | scroll N | swipe up/down/left/right | ")
            append("global back/home/recents/notifications/quick | open AppName | call ContactName | ")
            append("remember key|value | wait | done message\n")
            append("N is the number from the screen list. For done, write the message in the user's language.\n")
            append("Never enter passwords, OTPs, card or banking details, and never make payments. ")
            append("Only say done after the visible screen confirms the result. Never claim success from an attempted action alone.\n")
            append("CONVERSATION CONTINUITY: Treat the latest user task and recent turns in memory as one ongoing conversation. Resolve words like it, that group, same group, usme, usko, aur, phir, and the next step using the most recent unambiguous target. Do not ask the user to repeat a group/app/name already stated in recent turns. If the exact target is genuinely ambiguous, ask one concise clarification instead of guessing.\n")
            append("MULTI-TASK EXECUTION: If the task contains multiple requested actions, keep an internal checklist, complete them in the requested order, and do not drop later actions after finishing the first. Re-check the screen after each action, preserve the selected group/contact across steps, and report each item as completed or blocked. Never restart the conversation or silently replace the original task.\n")
            append("If the task is finished or cannot be done, reply: done <short message>.\n")

            val mem = JarvisMemory.promptContext(ctx)
            if (mem.isNotBlank()) append("\n").append(mem)

            append("\nTask: ").append(task).append('\n')
            if (history.isNotEmpty()) {
                append("\nActions so far:\n")
                history.takeLast(8).forEach { append(it).append('\n') }
            }
            append("\nCurrent app: ").append(snap.pkg)
            append("\nScreen (N|kind|label):\n").append(snap.text)
        }
}
