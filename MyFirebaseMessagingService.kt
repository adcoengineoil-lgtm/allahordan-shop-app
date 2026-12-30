package com.allahordan.shop

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class MyFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        FirebaseMessaging.getInstance().subscribeToTopic("all")
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data["type"] != "voice_call") return
        val title = data["title"] ?: getString(R.string.app_name)
        val url = data["audio_url"]?.takeIf { it.startsWith("https://") }
        showCall(title, data["message"] ?: title, url)
    }

    private fun showCall(title: String, text: String, url: String?) {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 1000, 1000)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)

        fun open(request: Int, accept: Boolean, decline: Boolean = false) = PendingIntent.getActivity(
            this, request,
            Intent(this, CallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("title", title)
                .putExtra("message", text)
                .putExtra("audio_url", url)
                .putExtra("accept", accept)
                .putExtra("decline", decline),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val ring = open(0, false)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(title)
            .setContentText(getString(R.string.incoming))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setTimeoutAfter(TIMEOUT_MS)
            .setContentIntent(ring)
            .setFullScreenIntent(ring, true)
            .addAction(0, getString(R.string.decline), open(2, false, true))
            .addAction(0, getString(R.string.accept), open(1, true))
            .build()
        // Loops the ringtone and vibration until the notification is cancelled
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        manager.notify(ID, notification)
    }

    companion object {
        const val CHANNEL = "voice_calls"
        const val ID = 1001
        const val TIMEOUT_MS = 45_000L
    }
}
