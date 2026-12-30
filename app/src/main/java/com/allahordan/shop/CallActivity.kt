package com.allahordan.shop

import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.allahordan.shop.databinding.ActivityCallBinding

class CallActivity : AppCompatActivity() {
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

        val binding = ActivityCallBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.title.text = call.getStringExtra("title") ?: getString(R.string.app_name)
        val status = binding.status
        val accept = binding.accept
        val decline = binding.decline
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

        if (call.getBooleanExtra("accept", false)) answer()
        else handler.postDelayed(missed, MyFirebaseMessagingService.TIMEOUT_MS)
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
