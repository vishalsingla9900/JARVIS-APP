package com.vishu.jarvis2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager

class VoiceService : Service() {
    companion object {
        const val ACTION_STOP = "com.vishu.jarvis2.VOICE_STOP"
    }

    private var wm: WindowManager? = null
    private var orb: OrbView? = null
    private var wl: PowerManager.WakeLock? = null
    private val ui: (String) -> Unit = { s -> orb?.amp = when (s) { "Speaking" -> 0.12f; "Listening" -> 0.07f; "Thinking" -> 0.1f; else -> 0.04f } }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == ACTION_STOP) {
            Brain.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        Brain.init(this)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("jarvis", "JARVIS", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, VoiceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, "jarvis").setContentTitle("JARVIS Live Conversation")
            .setContentText("Listening for your next command · Tap Stop to end")
            .setSmallIcon(R.drawable.ic_launcher).setContentIntent(open).setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stop).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
        if (wl == null) { wl = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:live"); wl?.acquire() }
        Brain.start()
        if (Brain.flag("orb", false) && Settings.canDrawOverlays(this) && orb == null) addOrb()
        return START_STICKY
    }

    private fun addOrb() {
        val size = (110 * resources.displayMetrics.density).toInt()
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.START; lp.x = 20; lp.y = 300
        val v = OrbView(this); orb = v
        var dx = 0f; var dy = 0f; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX - lp.x; dy = e.rawY - lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawX - dx - lp.x) > 12 || Math.abs(e.rawY - dy - lp.y) > 12) moved = true
                    lp.x = (e.rawX - dx).toInt(); lp.y = (e.rawY - dy).toInt(); wm?.updateViewLayout(v, lp)
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    if (Brain.speaking) Brain.interrupt()
                    else startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            true
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        wm?.addView(v, lp); Brain.listeners.add(ui)
    }

    override fun onDestroy() {
        Brain.listeners.remove(ui); orb?.let { wm?.removeView(it) }; orb = null
        Brain.stop(); try { wl?.release() } catch (e: Exception) {}; wl = null; super.onDestroy()
    }
}
