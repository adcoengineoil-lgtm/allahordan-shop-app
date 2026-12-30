package com.allahordan.shop

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MyFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        saveToken(applicationContext, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val type = data["type"]?.lowercase().orEmpty()
        val title = data["title"] ?: message.notification?.title ?: getString(R.string.app_name)
        val body = data["body"] ?: message.notification?.body.orEmpty()
        val url = data["url"].orEmpty()
        val id = data["order_id"] ?: message.messageId ?: System.currentTimeMillis().toString()

        when (type) {
            "urgent_order", "call" -> {
                val age = System.currentTimeMillis() - message.sentTime
                if (message.sentTime > 0 && age > STALE_MILLIS) {
                    CallAlerts.showMessage(this, getString(R.string.missed_alert), "$title\n$body", url)
                    return
                }
                val call = CallData.create(id, title, body, url)
                CallAlerts.ring(this, call)
                // Android only allows a direct launch while the app is on screen.
                // Otherwise the full-screen intent on the notification opens CallActivity.
                if (MainActivity.isVisible) {
                    startActivity(
                        call.putInto(Intent(this, CallActivity::class.java))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }

            "cancel_call" -> CallAlerts.cancelRemote(this, data["order_id"])

            else -> if (body.isNotEmpty() || data.containsKey("title") || message.notification != null) {
                CallAlerts.showMessage(this, title, body, url)
            }
        }
    }

    companion object {
        private const val TAG = "ShopMessaging"
        private const val STALE_MILLIS = 2 * 60_000L

        fun savedToken(context: Context): String? =
            context.getSharedPreferences("fcm", Context.MODE_PRIVATE).getString("token", null)

        fun saveToken(context: Context, token: String) {
            context.getSharedPreferences("fcm", Context.MODE_PRIVATE).edit().putString("token", token).apply()
            if (BuildConfig.DEBUG) Log.d(TAG, "FCM token: $token")

            val endpoint = context.getString(R.string.token_register_url)
            if (!endpoint.startsWith("https://")) return
            thread {
                try {
                    val connection = URL(endpoint).openConnection() as HttpURLConnection
                    try {
                        connection.requestMethod = "POST"
                        connection.connectTimeout = 10_000
                        connection.readTimeout = 10_000
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", "application/json")
                        val payload = JSONObject().put("token", token).put("platform", "android")
                        connection.outputStream.use { it.write(payload.toString().toByteArray()) }
                        Log.i(TAG, "Token registration returned HTTP ${connection.responseCode}")
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Token registration failed", e)
                }
            }
        }
    }
}
