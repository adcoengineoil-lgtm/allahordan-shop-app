package com.allahordan.shop

import android.app.NotificationManager
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity

class CallActivity : ComponentActivity() {
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val missed = Runnable { endCall() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(call: Intent) {
        handler.removeCallbacks(missed)
        if (call.getBooleanExtra("decline", false)) return endCall()
        releasePlayer()

        val status = text(getString(R.string.incoming), 18f)
        val accept = button(R.string.accept, Color.rgb(46, 125, 50))
        val decline = button(R.string.decline, Color.rgb(198, 40, 40))
        val url = call.getStringExtra("audio_url") ?: return endCall()

        fun answer() {
            handler.removeCallbacks(missed)
            stopRinging()
            accept.isEnabled = false
            accept.alpha = 0.4f
            decline.setText(R.string.end)
            status.setText(R.string.playing)
            play(url, status)
        }
        accept.setOnClickListener { answer() }
        decline.setOnClickListener { endCall() }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(18, 18, 18))
            setPadding(64, 64, 64, 64)
            addView(text(call.getStringExtra("title") ?: getString(R.string.app_name), 30f))
            addView(status)
            addView(accept)
            addView(decline)
        })

        if (call.getBooleanExtra("accept", false)) answer()
        else handler.postDelayed(missed, MyFirebaseMessagingService.TIMEOUT_MS)
    }

    private fun text(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(0, 0, 0, 48)
    }

    private fun button(label: Int, color: Int) = Button(this).apply {
        setText(label)
        setTextColor(Color.WHITE)
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 }
    }

    private fun play(url: String, status: TextView) {
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                setOnPreparedListener { it.start() }
                setOnCompletionListener { endCall() }
                setOnErrorListener { _, _, _ -> status.setText(R.string.audio_error); true }
                setDataSource(url)
                prepareAsync()
            }
        } catch (e: Exception) {
            status.setText(R.string.audio_error)
        }
    }

    private fun stopRinging() =
        getSystemService(NotificationManager::class.java).cancel(MyFirebaseMessagingService.ID)

    private fun releasePlayer() {
        player?.release()
        player = null
    }

    private fun endCall() {
        stopRinging()
        releasePlayer()
        finishAndRemoveTask()
    }

    override fun onDestroy() {
        handler.removeCallbacks(missed)
        releasePlayer()
        super.onDestroy()
    }
}
