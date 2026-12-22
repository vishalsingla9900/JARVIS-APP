package com.vishu.jarvis2

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.net.HttpURLConnection
import java.net.URL

/** Durable, authenticated sync of the current chat snapshot to the JARVIS Cloudflare archive. */
class ConversationSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(KEY_SESSION_ID).orEmpty()
        if (sessionId.isBlank()) return Result.failure()
        val prefs = applicationContext.getSharedPreferences("j", Context.MODE_PRIVATE)
        val payloadKey = "chat_sync_payload_" + sessionId
        val payload = prefs.getString(payloadKey, null) ?: return Result.success()
        val token = GoogleOAuth.sessionToken(applicationContext)
        if (token.isBlank()) return Result.retry()
        return try {
            val connection = (URL("$BASE/chat/sync").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $token")
            }
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            connection.disconnect()
            if (status in 200..299) {
                if (prefs.getString(payloadKey, null) == payload) prefs.edit().remove(payloadKey).apply()
                Result.success()
            } else if (status >= 500 || status == 429 || status == 401 || status == 404) {
                Result.retry()
            } else {
                Result.failure()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val KEY_SESSION_ID = "session_id"
        private const val BASE = "https://jarvis-auth-api.vishal1604422.workers.dev"

        fun enqueue(context: Context, sessionId: String) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<ConversationSyncWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_SESSION_ID to sessionId))
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("jarvis_chat_sync_" + sessionId, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
