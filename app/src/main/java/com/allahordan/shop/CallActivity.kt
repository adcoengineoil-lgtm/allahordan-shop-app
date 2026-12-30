package com.allahordan.shop

import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.allahordan.shop.databinding.ActivityCallBinding
import java.util.Locale

class CallActivity : AppCompatActivity() {
    private var player: MediaPlayer? = null
    private var tts: TextToSpeech? = null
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
        releaseAudio()

        val binding = ActivityCallBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val title = call.getStringExtra("title") ?: getString(R.string.app_name)
        val message = call.getStringExtra("message") ?: title
        val url = call.getStringExtra("audio_url")
        binding.title.text = title

        fun answer() {
            handler.removeCallbacks(missed)
            stopRinging()
            binding.accept.isEnabled = false
            binding.accept.alpha = 0.4f
            binding.decline.setText(R.string.end)
            binding.status.setText(R.string.playing)
            if (url != null) play(url, binding.status) else speak(message, binding.status)
        }
        binding.accept.setOnClickListener { answer() }
        binding.decline.setOnClickListener { endCall() }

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

    private fun speak(message: String, status: TextView) {
        tts = TextToSpeech(this) { result ->
            val engine = tts ?: return@TextToSpeech
            val bangla = message.any { it in '\u0980'..'\u09FF' }
            val locale = Locale.forLanguageTag(if (bangla) "bn-BD" else "en-US")
            if (result != TextToSpeech.SUCCESS ||
                engine.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
                status.text = message
                return@TextToSpeech
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    runOnUiThread { endCall() }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    runOnUiThread { status.text = message }
                }
            })
            engine.speak(message, TextToSpeech.QUEUE_FLUSH, null, "alert")
        }
    }

    private fun stopRinging() =
        getSystemService(NotificationManager::class.java).cancel(MyFirebaseMessagingService.ID)

    private fun releaseAudio() {
        player?.release()
        player = null
        tts?.shutdown()
        tts = null
    }

    private fun endCall() {
        stopRinging()
        releaseAudio()
        finishAndRemoveTask()
    }

    override fun onDestroy() {
        handler.removeCallbacks(missed)
        releaseAudio()
        super.onDestroy()
    }
}
