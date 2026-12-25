package com.vishu.jarvis2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Opt-in system events; battery and charging state are handled locally, never sent to cloud. */
class EventTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val enabled = try { Brain.flag("event_triggers", false) && Brain.on } catch (_: UninitializedPropertyAccessException) { false }
        if (!enabled) return
        when (intent?.action) {
            Intent.ACTION_BATTERY_LOW -> Brain.say("Phone की battery low है।")
            Intent.ACTION_POWER_CONNECTED -> Brain.say("Phone charging पर लग गया है।")
            Intent.ACTION_POWER_DISCONNECTED -> Brain.say("Phone charging से हट गया है।")
        }
    }
}
