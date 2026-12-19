package com.rinku.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class RinkuWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val action = inputData.getString("action") ?: return Result.failure()
        val extra = inputData.getString("extra").orEmpty()

        when (action) {
            "open_whatsapp" -> openWhatsApp(extra)
            "open_app" -> openApp(extra)
        }

        return Result.success()
    }

    private fun openWhatsApp(message: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message.ifBlank { "Hello" })
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        if (shareIntent.resolveActivity(applicationContext.packageManager) != null) {
            postActionNotification(
                "Ruhi WhatsApp action",
                "Tap to send: ${message.ifBlank { "Hello" }}",
                shareIntent
            )
        }
    }

    private fun openApp(appName: String) {
        val intent = when (appName) {
            "YouTube" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"))
            "Google" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
            "Camera" -> Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
            "Phone" -> Intent(Intent.ACTION_DIAL)
            "Browser" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
            else -> null
        } ?: return

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        postActionNotification(
            "Ruhi app action",
            "$appName kholne ke liye tap karein",
            intent
        )
    }

    private fun postActionNotification(title: String, text: String, intent: Intent) {
        val channelId = "ruhi_background_actions"
        val manager = applicationContext.getSystemService(NotificationManager::class.java)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Ruhi background actions",
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            System.currentTimeMillis().toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(applicationContext).notify(
            System.currentTimeMillis().toInt(),
            notification
        )
    }
}
