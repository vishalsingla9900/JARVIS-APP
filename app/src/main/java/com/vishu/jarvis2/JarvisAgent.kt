package com.vishu.jarvis2

import android.content.Context

/**
 * Compatibility adapter for older call sites.
 * All phone automation now runs through the shared Agent implementation.
 */
class JarvisAgent(
    private val ctx: Context,
    @Suppress("UNUSED_PARAMETER") private val ask: (String) -> String,
    private val status: (String) -> Unit = {}
) {
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        Agent.stop()
    }

    fun run(task: String, maxSteps: Int = 15, onDone: (String) -> Unit) {
        if (!Brain::app.isInitialized) Brain.init(ctx)
        cancelled = false
        Thread {
            val previousBusy = Brain.busy
            val result = try {
                status("काम शुरू कर रहा हूँ")
                if (cancelled) "रोक दिया" else Agent.run(task)
            } catch (error: Exception) {
                "काम पूरा नहीं हो पाया: " + (error.message ?: "unknown error")
            } finally {
                Brain.busy = previousBusy
            }
            onDone(result)
        }.start()
    }

    fun describeScreen(onDone: (String) -> Unit) {
        if (!Brain::app.isInitialized) Brain.init(ctx)
        Thread {
            val result = try {
                JarvisService.i?.screenText()?.takeIf { it.isNotBlank() }
                    ?: "स्क्रीन पर पढ़ने योग्य टेक्स्ट नहीं मिला।"
            } catch (error: Exception) {
                "स्क्रीन की जानकारी नहीं मिल पाई: " + (error.message ?: "unknown error")
            }
            onDone(result)
        }.start()
    }
}
