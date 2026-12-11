package com.xnappi.vision.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class PushAlertManager(private val context: Context) {

    companion object {
        private const val CHANNEL_ID = "xnappi_motion_alerts"
        private const val CHANNEL_NAME = "CamShield Motion & Target Alerts"
    }

    init {
        ensureChannel()
    }

    private fun ensureChannel() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Instant push notifications when Person, Car, or Animal enters an ROI"
            enableVibration(true)
            enableLights(true)
        }
        nm.createNotificationChannel(channel)
    }

    fun sendLocalNotification(
        box: DetectionBox,
        roiName: String,
        snapshot: Bitmap?
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            101,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "${box.category.label} detected in $roiName"
        val body = "${box.rawLabel} · ${(box.confidence * 100).toInt()}% confidence · ~${box.estimatedMeters}m away"

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pending)

        if (snapshot != null) {
            builder.setLargeIcon(snapshot)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(snapshot)
                    .setSummaryText(body)
            )
        }

        try {
            NotificationManagerCompat.from(context)
                .notify((System.currentTimeMillis() % 100000).toInt(), builder.build())
        } catch (_: SecurityException) {
        }
    }

    suspend fun dispatchRemotePush(
        settings: PushSettings,
        box: DetectionBox,
        roiName: String,
        jpegBytes: ByteArray?
    ) = withContext(Dispatchers.IO) {
        val topic = settings.remoteNtfyTopic.trim().trimStart('/')
        if (topic.isNotEmpty()) {
            sendNtfyPush(topic, box, roiName, jpegBytes)
        }
        val webhook = settings.customWebhookUrl.trim()
        if (webhook.startsWith("http://") || webhook.startsWith("https://")) {
            sendWebhookJson(webhook, box, roiName)
        }
    }

    private fun sendNtfyPush(
        topic: String,
        box: DetectionBox,
        roiName: String,
        jpegBytes: ByteArray?
    ) {
        try {
            val endpoint = if (topic.startsWith("http://") || topic.startsWith("https://")) {
                topic
            } else {
                "https://ntfy.sh/$topic"
            }
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                connectTimeout = 5000
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Title", "CamShield: ${box.category.label} in $roiName")
                setRequestProperty(
                    "X-Message",
                    "${box.rawLabel} (${(box.confidence * 100).toInt()}%) ~${box.estimatedMeters}m"
                )
                setRequestProperty("Priority", "high")
                setRequestProperty("Tags", "rotating_light,camera")
                setRequestProperty("Filename", "camshield_alert.jpg")
            }
            if (jpegBytes != null && jpegBytes.isNotEmpty()) {
                conn.outputStream.use { it.write(jpegBytes) }
            }
            conn.responseCode
            conn.disconnect()
        } catch (_: Throwable) {
        }
    }

    private fun sendWebhookJson(url: String, box: DetectionBox, roiName: String) {
        try {
            val payload = JSONObject().apply {
                put("app", "CamShield")
                put("category", box.category.name)
                put("label", box.rawLabel)
                put("confidence", box.confidence)
                put("roi", roiName)
                put("estimatedMeters", box.estimatedMeters)
                put("timestampMs", System.currentTimeMillis())
            }.toString().toByteArray(Charsets.UTF_8)

            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(payload) }
            conn.responseCode
            conn.disconnect()
        } catch (_: Throwable) {
        }
    }
}
