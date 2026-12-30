package com.allahordan.shop

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import java.lang.ref.WeakReference
import java.util.Locale

class CallActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var call: CallData? = null
    private var player: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var started = false
    private var answerRequested = false

    val callId: String? get() = call?.id

    private val speakRunnable = object : Runnable {
        override fun run() {
            speak()
            handler.postDelayed(this, 8_000L)
        }
    }

    private val timeoutRunnable = Runnable {
        call?.let { CallAlerts.expire(this, it) }
        finishAndRemoveTask()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        setContentView(R.layout.activity_call)
        CallAlerts.screen = WeakReference(this)

        val root = findViewById<android.view.View>(R.id.callRoot)
        val padding = root.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(padding + bars.left, padding + bars.top, padding + bars.right, padding + bars.bottom)
            insets
        }

        findViewById<Button>(R.id.answerButton).setOnClickListener { answer() }
        findViewById<Button>(R.id.dismissButton).setOnClickListener { dismiss() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = dismiss()
        })

        tts = TextToSpeech(applicationContext) { status ->
            handler.post {
                ttsReady = status == TextToSpeech.SUCCESS && tts != null
                if (ttsReady) {
                    configureSpeech()
                    if (started) startSpeaking()
                }
            }
        }

        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
        if (started && !isFinishing) startAlert()
    }

    private fun handle(intent: Intent) {
        val incoming = CallData.from(intent)
        if (incoming == null || !CallAlerts.isActive(this, incoming)) {
            // Ignore an out-of-date intent while another alert is still ringing.
            if (call?.let { CallAlerts.isActive(this, it) } == true) return
            finishAndRemoveTask()
            return
        }
        call = incoming
        findViewById<TextView>(R.id.callTitle).text = incoming.title
        findViewById<TextView>(R.id.callBody).text = incoming.body

        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, (incoming.deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))

        // Answered from the notification: finish in onResume, once the window is visible.
        answerRequested = intent.action == CallAlerts.ACTION_ANSWER
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (!isFinishing) startAlert()
    }

    override fun onResume() {
        super.onResume()
        if (answerRequested && !isFinishing) {
            answerRequested = false
            answer()
        }
    }

    /** A newer alert arrived while this screen is open. */
    fun replaceWith(next: CallData) {
        val nextIntent = next.putInto(Intent(this, CallActivity::class.java))
        setIntent(nextIntent)
        handle(nextIntent)
        if (started && !isFinishing) startAlert()
    }

    override fun onStop() {
        started = false
        stopAlert()
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopAlert()
        tts?.shutdown()
        tts = null
        if (CallAlerts.screen?.get() === this) CallAlerts.screen = null
        super.onDestroy()
    }

    private fun answer() {
        val current = call ?: return
        stopAlert()
        if (!CallAlerts.end(this, current)) {
            finishAndRemoveTask()
            return
        }
        call = null

        val keyguard = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && keyguard.isKeyguardLocked) {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = openStore(current.url)
                override fun onDismissCancelled() = openStore(current.url)
                override fun onDismissError() = openStore(current.url)
            })
        } else {
            openStore(current.url)
        }
    }

    private fun openStore(url: String) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_URL, url)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
        finishAndRemoveTask()
    }

    private fun dismiss() {
        stopAlert()
        call?.let { CallAlerts.end(this, it) }
        finishAndRemoveTask()
    }

    private fun startAlert() {
        val current = call ?: return
        stopAlert()
        if (answerRequested) return
        CallAlerts.showOngoing(this, current)
        startRingtone()
        startVibration()
        if (ttsReady) startSpeaking()
    }

    private fun stopAlert() {
        handler.removeCallbacks(speakRunnable)
        tts?.stop()
        player?.release()
        player = null
        vibrator().cancel()
    }

    private fun alarmAttributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun startRingtone() {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        val mediaPlayer = MediaPlayer()
        try {
            mediaPlayer.setAudioAttributes(alarmAttributes())
            mediaPlayer.setDataSource(this, uri)
            mediaPlayer.isLooping = true
            mediaPlayer.prepare()
            mediaPlayer.start()
            player = mediaPlayer
        } catch (e: Exception) {
            // Speech and vibration still alert the user.
            mediaPlayer.release()
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrator() = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

    @Suppress("DEPRECATION")
    private fun startVibration() {
        val pattern = longArrayOf(0, 800, 600)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator().vibrate(VibrationEffect.createWaveform(pattern, 0), alarmAttributes())
        } else {
            vibrator().vibrate(pattern, 0, alarmAttributes())
        }
    }

    private fun configureSpeech() {
        tts?.setAudioAttributes(alarmAttributes())
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            // Lower the ringtone while the message is being spoken.
            override fun onStart(utteranceId: String?) = volume(0.15f)
            override fun onDone(utteranceId: String?) = volume(1f)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = volume(1f)
        })
    }

    private fun volume(level: Float) {
        handler.post { player?.setVolume(level, level) }
    }

    private fun startSpeaking() {
        handler.removeCallbacks(speakRunnable)
        handler.post(speakRunnable)
    }

    private fun speak() {
        val current = call ?: return
        val engine = tts ?: return
        val text = "${current.title}. ${current.body}".take(500)
        val bengali = text.any { it in '\u0980'..'\u09FF' }
        val wanted = if (bengali) Locale("bn", "BD") else Locale.US
        if (engine.isLanguageAvailable(wanted) >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = wanted
        }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "alert")
    }

    @Suppress("DEPRECATION")
    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
