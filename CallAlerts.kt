package com.allahordan.shop

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.lang.ref.WeakReference

data class CallData(
    val id: String,
    val title: String,
    val body: String,
    val url: String,
    val deadline: Long
) {
    fun putInto(intent: Intent): Intent = intent
        .putExtra("call_id", id)
        .putExtra("call_title", title)
        .putExtra("call_body", body)
        .putExtra("call_url", url)
        .putExtra("call_deadline", deadline)

    companion object {
        const val RING_MILLIS = 60_000L

        fun from(intent: Intent): CallData? {
            val id = intent.getStringExtra("call_id") ?: return null
            return CallData(
                id,
                intent.getStringExtra("call_title").orEmpty(),
                intent.getStringExtra("call_body").orEmpty(),
                intent.getStringExtra("call_url").orEmpty(),
                intent.getLongExtra("call_deadline", 0L)
            )
        }

        fun create(id: String, title: String, body: String, url: String) =
            CallData(id, title, body, url, SystemClock.elapsedRealtime() + RING_MILLIS)
    }
}

/** Notification channels and the life cycle of one ringing alert. */
object CallAlerts {
    const val ACTION_DISMISS = "com.allahordan.shop.DISMISS"
    const val ACTION_TIMEOUT = "com.allahordan.shop.TIMEOUT"
    const val ACTION_ANSWER = "com.allahordan.shop.ANSWER"

    private const val RINGING_CHANNEL = "calls_ringing_v1"
    private const val ONGOING_CHANNEL = "calls_ongoing_v1"
    private const val CALL_NOTIFICATION_ID = 1001
    private const val PREFS = "call_alerts"
    private const val KEY_ACTIVE = "active_id"

    /** The alert screen, if one is open. */
    var screen: WeakReference<CallActivity>? = null

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)

        val general = NotificationChannel(
            context.getString(R.string.channel_general_id),
            context.getString(R.string.channel_general_name),
            NotificationManager.IMPORTANCE_HIGH
        )

        val ringing = NotificationChannel(
            RINGING_CHANNEL,
            context.getString(R.string.channel_calls_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 600, 800)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val ongoing = NotificationChannel(
            ONGOING_CHANNEL,
            context.getString(R.string.channel_ongoing_name),
            NotificationManager.IMPORTANCE_LOW
        )

        manager.createNotificationChannels(listOf(general, ringing, ongoing))
    }

    fun ring(context: Context, call: CallData) {
        createChannels(context)
        val previous = prefs(context).getString(KEY_ACTIVE, null)
        prefs(context).edit().putString(KEY_ACTIVE, call.id).apply()

        val notification = build(context, call, RINGING_CHANNEL)
        // Keep the alarm sound looping until the notification is cancelled.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID)
        post(context, CALL_NOTIFICATION_ID, notification)

        // Inexact alarm: records a missed alert even if the alert screen never opened.
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            call.deadline,
            timeoutIntent(context, call)
        )
        if (previous != null && previous != call.id) {
            showMessage(context, context.getString(R.string.missed_alert), context.getString(R.string.replaced_alert), "")
        }
        screen?.get()?.let { activity -> activity.runOnUiThread { activity.replaceWith(call) } }
    }

    /** The alert screen is visible and plays its own audio, so swap to a silent notification. */
    fun showOngoing(context: Context, call: CallData) {
        if (!isActive(context, call)) return
        NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID)
        post(context, CALL_NOTIFICATION_ID, build(context, call, ONGOING_CHANNEL))
    }

    fun isActive(context: Context, call: CallData): Boolean =
        prefs(context).getString(KEY_ACTIVE, null) == call.id

    /** Ends the alert. Returns false if it had already ended or been replaced. */
    fun end(context: Context, call: CallData): Boolean {
        if (!isActive(context, call)) return false
        prefs(context).edit().remove(KEY_ACTIVE).apply()
        NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID)
        context.getSystemService(AlarmManager::class.java).cancel(timeoutIntent(context, call))
        return true
    }

    fun expire(context: Context, call: CallData) {
        if (end(context, call)) {
            showMessage(context, context.getString(R.string.missed_alert), "${call.title}\n${call.body}", call.url)
        }
    }

    /** Ends whatever is ringing, for example when the server sends "cancel_call". */
    fun cancelRemote(context: Context, id: String?) {
        val active = prefs(context).getString(KEY_ACTIVE, null) ?: return
        if (!id.isNullOrEmpty() && id != active) return
        end(context, CallData(active, "", "", "", 0L))
        screen?.get()?.let { activity -> activity.runOnUiThread { activity.finishAndRemoveTask() } }
    }

    fun showMessage(context: Context, title: String, body: String, url: String) {
        createChannels(context)
        val id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_URL, url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val notification = NotificationCompat.Builder(context, context.getString(R.string.channel_general_id))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, id, intent, FLAGS))
            .build()
        post(context, id, notification)
    }

    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun build(context: Context, call: CallData, channel: String): Notification {
        fun screenIntent(requestCode: Int, action: String?): PendingIntent {
            val intent = call.putInto(Intent(context, CallActivity::class.java))
                .setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(context, requestCode, intent, FLAGS)
        }

        val open = screenIntent(1, null)
        val dismiss = PendingIntent.getBroadcast(
            context,
            3,
            call.putInto(Intent(context, CallActionReceiver::class.java)).setAction(ACTION_DISMISS),
            FLAGS
        )
        val remaining = (call.deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1_000L)

        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(call.title)
            .setContentText(call.body)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setTimeoutAfter(remaining + 2_000L)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.answer), screenIntent(2, ACTION_ANSWER))
            .addAction(0, context.getString(R.string.dismiss), dismiss)

        if (channel == RINGING_CHANNEL) {
            builder.setPriority(NotificationCompat.PRIORITY_MAX)
                .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), android.media.AudioManager.STREAM_ALARM)
                .setVibrate(longArrayOf(0, 800, 600, 800))
                .setFullScreenIntent(open, true)
        }
        return builder.build()
    }

    private fun timeoutIntent(context: Context, call: CallData): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            4,
            call.putInto(Intent(context, CallActionReceiver::class.java)).setAction(ACTION_TIMEOUT),
            FLAGS
        )

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, notification: Notification) {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (allowed) NotificationManagerCompat.from(context).notify(id, notification)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Handles the Dismiss button and the ring timeout. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val call = CallData.from(intent) ?: return
        when (intent.action) {
            CallAlerts.ACTION_DISMISS -> CallAlerts.end(context, call)
            CallAlerts.ACTION_TIMEOUT -> CallAlerts.expire(context, call)
            else -> return
        }
        CallAlerts.screen?.get()?.takeIf { it.callId == call.id }?.finishAndRemoveTask()
    }
}
