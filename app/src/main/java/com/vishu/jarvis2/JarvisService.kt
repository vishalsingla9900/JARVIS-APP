package com.vishu.jarvis2

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class JarvisService : AccessibilityService() {
    companion object { var i: JarvisService? = null }
    private val blocked = listOf("bank", "upi", "paytm", "phonepe", "gpay", "paisa", "wallet", "password", "authenticator")
    @Volatile private var lastUiEventAt: Long = 0L
    @Volatile private var lastUiPackage: String = ""

    override fun onServiceConnected() { i = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { i = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val pkg = e.packageName?.toString()?.lowercase() ?: return
        // Keep only transient event metadata; never persist screen contents.
        if (blocked.any { pkg.contains(it) }) {
            lastUiPackage = ""
            lastUiEventAt = System.currentTimeMillis()
            return
        }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            lastUiPackage = pkg
            lastUiEventAt = System.currentTimeMillis()
        }
    }
    override fun onInterrupt() {}

    private fun safe(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val p = root?.packageName?.toString()?.lowercase() ?: return null
        return if (blocked.any { p.contains(it) }) null else root
    }

    fun isPrivateScreen(): Boolean = safe(rootInActiveWindow) == null

    /** Returns the foreground app's user-facing name, without retaining screen contents. */
    fun foregroundAppName(): String? {
        val root = safe(rootInActiveWindow) ?: return null
        val pkg = root.packageName?.toString() ?: return null
        return try {
            val app = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(app).toString()
        } catch (_: Exception) { pkg }
    }

    /** Find visible, non-password text on the current screen without activating it. */
    fun findOnScreen(label: String): Boolean {
        if (label.isBlank()) return false
        val root = safe(rootInActiveWindow) ?: return false
        return try {
            root.findAccessibilityNodeInfosByText(label).any { it.isVisibleToUser && !it.isPassword }
        } catch (_: Exception) { false }
    }

    fun lastScreenChangeAgeSeconds(): Long? {
        val at = lastUiEventAt
        if (at == 0L) return null
        return ((System.currentTimeMillis() - at) / 1000L).coerceAtLeast(0L)
    }

    fun screenText(): String? {
        val root = safe(rootInActiveWindow) ?: return null
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 25 || sb.length > 6000) return
            if (n.isPassword) return
            val t = n.text?.toString() ?: n.contentDescription?.toString()
            if (!t.isNullOrBlank()) sb.append(t.take(120)).append('\n')
            for (k in 0 until n.childCount) walk(n.getChild(k), d + 1)
        }
        walk(root, 0)
        return sb.toString()
    }

    fun tap(label: String): Boolean {
        if (label.isBlank()) return false
        val root = safe(rootInActiveWindow) ?: return false
        val direct = try { root.findAccessibilityNodeInfosByText(label).firstOrNull { it.isVisibleToUser && !it.isPassword } } catch (_: Exception) { null }
        if (direct != null && clickNode(direct)) return true
        // Fallback for minor label differences (case, punctuation, accessibility wording).
        val query = label.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
        if (query.isBlank()) return false
        val snap = snapshot() ?: return false
        val matches = snap.nodes.filter { node ->
            val value = (node.text ?: node.contentDescription ?: "").toString()
                .lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
            value.isNotBlank() && (value == query || value.contains(query) || query.contains(value))
        }
        if (matches.size != 1) return false
        return clickNode(matches.first())
    }

    class Snap(val text: String, val nodes: List<AccessibilityNodeInfo>, val pkg: String)

    /** A numbered list of what is on screen so the agent can say "click 7". */
    fun snapshot(): Snap? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString() ?: ""
        if (blocked.any { pkg.lowercase().contains(it) }) return Snap("", emptyList(), pkg)
        val nodes = ArrayList<AccessibilityNodeInfo>(); val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 30 || nodes.size >= 90) return
            if (n.isPassword) return
            val label = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").replace("\n", " ").take(80)
            val kind = if (n.isEditable) "input" else if (n.isClickable) "button" else if (n.isScrollable) "scroll" else ""
            if ((label.isNotBlank() || kind.isNotEmpty()) && n.isVisibleToUser) {
                sb.append(nodes.size).append('|').append(if (kind.isEmpty()) "text" else kind).append('|').append(label).append('\n')
                nodes.add(n)
            }
            for (k in 0 until n.childCount) walk(n.getChild(k), d + 1)
        }
        walk(root, 0)
        return Snap(sb.toString(), nodes, pkg)
    }

    fun clickNode(n: AccessibilityNodeInfo): Boolean {
        if (!n.isVisibleToUser || n.isPassword) return false
        var x: AccessibilityNodeInfo? = n
        while (x != null && !x.isClickable) x = x.parent
        if (x?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        // Last-resort coordinate fallback uses the live accessibility bounds, never guessed coordinates.
        if (Build.VERSION.SDK_INT < 24) return false
        val bounds = Rect()
        n.getBoundsInScreen(bounds)
        if (bounds.isEmpty || bounds.width() <= 0 || bounds.height() <= 0) return false
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val path = Path().apply { moveTo(cx, cy); lineTo(cx, cy) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 90L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun setNodeText(n: AccessibilityNodeInfo, text: String): Boolean {
        if (n.isPassword || !n.isVisibleToUser) return false
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return true
        return pasteNodeText(n, text)
    }

    /** Fallback for editors that reject ACTION_SET_TEXT. Restore the previous clipboard immediately. */
    private fun pasteNodeText(n: AccessibilityNodeInfo, text: String): Boolean {
        if (n.isPassword || !n.isVisibleToUser || !n.isEditable) return false
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return false
        val previous = if (clipboard.hasPrimaryClip()) clipboard.primaryClip else null
        return try {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("JARVIS text", text))
            n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val pasted = n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            if (previous != null) clipboard.setPrimaryClip(previous) else if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
            pasted
        } catch (_: Exception) {
            try { if (previous != null) clipboard.setPrimaryClip(previous) else if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", "")) } catch (_: Exception) {}
            false
        }
    }

    fun scrollNode(n: AccessibilityNodeInfo): Boolean = n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)

    /** First node whose text or description contains one of the labels (used for quick-settings tiles). */
    fun findNode(labels: List<String>): AccessibilityNodeInfo? {
        val root = safe(rootInActiveWindow) ?: return null
        for (l in labels) { val n = root.findAccessibilityNodeInfosByText(l).firstOrNull(); if (n != null) return n }
        return null
    }

    fun pressEnter(n: AccessibilityNodeInfo?): Boolean {
        if (n == null || Build.VERSION.SDK_INT < 30) return false
        return n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun tapAny(labels: List<String>): Boolean = labels.any { tap(it) }

    fun type(text: String): Boolean {
        val root = safe(rootInActiveWindow) ?: return false
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (f.isPassword) return false
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun scroll(): Boolean {
        val root = safe(rootInActiveWindow) ?: return false
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isScrollable) return n
            for (k in 0 until n.childCount) n.getChild(k)?.let { r -> find(r)?.let { return it } }
            return null
        }
        return find(root)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) ?: false
    }

    fun global(name: String) = when (name) {
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        "split" -> performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        "lock" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false
        "screenshot" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
        else -> false
    }

    /** Tap a point selected from the live screenshot. Coordinates are normalized to 0..1000. */
    fun tapNormalized(x: Int, y: Int): Boolean {
        if (Build.VERSION.SDK_INT < 24 || x !in 0..1000 || y !in 0..1000) return false
        if (safe(rootInActiveWindow) == null) return false
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val px = w * x / 1000f
        val py = h * y / 1000f
        val path = Path().apply { moveTo(px, py); lineTo(px, py) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 90L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    // Screen swipe
    fun swipe(direction: String): Boolean {
        if (Build.VERSION.SDK_INT < 24) return false
        if (safe(rootInActiveWindow) == null) return false

        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()

        val points = when (direction.lowercase()) {
            "up" -> floatArrayOf(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.22f)
            "down" -> floatArrayOf(w * 0.5f, h * 0.22f, w * 0.5f, h * 0.78f)
            "left" -> floatArrayOf(w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f)
            "right" -> floatArrayOf(w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f)
            else -> return false
        }

        val path = Path().apply {
            moveTo(points[0], points[1])
            lineTo(points[2], points[3])
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 350L))
            .build()

        return dispatchGesture(gesture, null, null)
    }

    // Long press
    fun longPress(labels: List<String>): Boolean {
        val root = safe(rootInActiveWindow) ?: return false

        for (label in labels) {
            val node = root.findAccessibilityNodeInfosByText(label).firstOrNull()
                ?: continue

            if (node.isPassword) continue

            if (node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                return true
            }

            if (Build.VERSION.SDK_INT >= 24) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)

                if (!bounds.isEmpty) {
                    val x = bounds.centerX().toFloat()
                    val y = bounds.centerY().toFloat()

                    val path = Path().apply {
                        moveTo(x, y)
                        lineTo(x, y)
                    }

                    val gesture = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(path, 0L, 800L))
                        .build()

                    if (dispatchGesture(gesture, null, null)) return true
                }
            }
        }

        return false
    }

    // Currently focused input field
    fun focused(): AccessibilityNodeInfo? {
        val root = safe(rootInActiveWindow) ?: return null
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        return if (node.isPassword) null else node
    }

    // Paste and other edit actions
    fun editAction(action: Int): Boolean {
        val node = focused() ?: return false
        return node.performAction(action)
    }
}
