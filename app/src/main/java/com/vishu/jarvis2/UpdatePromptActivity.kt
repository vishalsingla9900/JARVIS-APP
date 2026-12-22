package com.vishu.jarvis2

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Modern update confirmation shown directly from the update notification. */
class UpdatePromptActivity : Activity() {
    private val bg = Color.rgb(13, 18, 31)
    private val panel = Color.rgb(22, 29, 46)
    private val muted = Color.rgb(157, 170, 193)
    private val accent = Color.rgb(91, 141, 255)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setDimAmount(0.72f)
        setFinishOnTouchOutside(true)

        val version = intent.getLongExtra(EXTRA_VERSION, 0L)
        val versionText = if (version > 0L) "BUILD $version  •  READY TO INSTALL" else "NEW VERSION  •  READY TO INSTALL"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(25), dp(24), dp(22))
            background = rounded(bg, 28)
        }

        val icon = TextView(this).apply {
            text = "↓"
            textSize = 35f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = rounded(Color.rgb(42, 76, 139), 22)
        }
        root.addView(icon, LinearLayout.LayoutParams(dp(68), dp(68)).apply { bottomMargin = dp(18) })

        val eyebrow = TextView(this).apply {
            text = "J A R V I S   •   S Y S T E M   U P D A T E"
            textSize = 10f
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(126, 165, 255))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        root.addView(eyebrow, matchWrap().apply { bottomMargin = dp(10) })

        val title = TextView(this).apply {
            text = "A new version is here"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        root.addView(title, matchWrap().apply { bottomMargin = dp(10) })

        val versionBadge = TextView(this).apply {
            text = versionText
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(178, 199, 255))
            letterSpacing = 0.04f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(Color.rgb(34, 48, 76), 30)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        root.addView(versionBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(15) })

        val message = TextView(this).apply {
            text = "Update JARVIS to get the latest improvements and fixes. Your app will download and verify the update before installation."
            textSize = 14f
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(muted)
        }
        root.addView(message, matchWrap().apply { bottomMargin = dp(24) })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val cancel = TextView(this).apply {
            text = "Cancel"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(205, 214, 230))
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = rounded(panel, 16, Color.rgb(54, 65, 87), dp(1))
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { finish() }
        }
        val update = TextView(this).apply {
            text = "Update now  →"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = rounded(accent, 16)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { startUpdate() }
        }
        actions.addView(cancel, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(8) })
        actions.addView(update, LinearLayout.LayoutParams(0, dp(52), 1.35f).apply { leftMargin = dp(8) })
        root.addView(actions, matchWrap())

        setContentView(root)
        window?.setLayout((resources.displayMetrics.widthPixels * 0.90f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
    }

    private fun startUpdate() {
        Toast.makeText(this, "Checking update…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                if (Updater.check(applicationContext)) {
                    Updater.install(applicationContext) { message ->
                        runOnUiThread {
                            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                        }
                    }
                } else {
                    runOnUiThread {
                        Toast.makeText(applicationContext, "JARVIS is already up to date.", Toast.LENGTH_LONG).show()
                        finish()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(applicationContext, "Update failed: ${e.message ?: "Connection error"}", Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }.start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun rounded(color: Int, radius: Int, strokeColor: Int? = null, strokeWidth: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (strokeColor != null && strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }

    companion object {
        const val EXTRA_VERSION = "jarvis.update.version"
    }
}
