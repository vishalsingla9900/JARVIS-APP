package com.vishu.jarvis2

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.Toast

/** Small confirmation screen opened directly by the update notification. */
class UpdatePromptActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setFinishOnTouchOutside(true)
        val version = intent.getLongExtra(EXTRA_VERSION, 0L)
        val versionText = if (version > 0L) "Build $version is available." else "A newer JARVIS build is available."
        AlertDialog.Builder(this)
            .setTitle("JARVIS update available")
            .setMessage("$versionText\n\nDo you want to download and install it now?")
            .setPositiveButton("Update") { dialog, _ ->
                dialog.dismiss()
                startUpdate()
            }
            .setNegativeButton("Cancel") { dialog, _ ->
                dialog.dismiss()
                finish()
            }
            .setOnCancelListener { finish() }
            .show()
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

    companion object {
        const val EXTRA_VERSION = "jarvis.update.version"
    }
}
