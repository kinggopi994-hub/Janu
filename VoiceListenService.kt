package ai.janu.app.voice

import ai.janu.app.engine.Notifier
import ai.janu.app.services
import ai.janu.core.lang.LanguageDetector
import ai.janu.core.lang.WakePhrase
import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** What the orb shows. Real values from the microphone, not an animation loop. */
object VoiceState {
    enum class Mode { OFF, IDLE, LISTENING, THINKING, SPEAKING, PAUSED }
    val mode = MutableStateFlow(Mode.OFF)
    val level = MutableStateFlow(0f)
}

/**
 * Hands-free "Hey Janu". Runs only after the user turns it on in the app, as a foreground service with an
 * ongoing notification (Pause / Stop). START_NOT_STICKY: Android will never silently restart the microphone.
 *
 * Wake detection here uses the system speech recognizer in a loop. It works, but it costs battery, may beep on some
 * devices, and Android shows the microphone indicator while it runs. A dedicated on-device keyword spotter is the
 * production-grade replacement; see README.
 */
class VoiceListenService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recognizer: SpeechRecognizer? = null
    private lateinit var speech: SpeechOutput
    private var paused = false
    private var awaitingCommand = false
    private var errorStreak = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); speech = SpeechOutput(this) }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_PAUSE -> { paused = true; main.removeCallbacksAndMessages(null); recognizer?.cancel(); VoiceState.mode.value = VoiceState.Mode.PAUSED; refreshNotification() }
            ACTION_RESUME -> { paused = false; refreshNotification(); listen() }
            else -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED || !enterForeground()) {
                    stopSelf(); return START_NOT_STICKY
                }
                paused = false; listen()
            }
        }
        return START_NOT_STICKY
    }

    private fun enterForeground(): Boolean = try {
        ServiceCompat.startForeground(
            this, Notifier.ID_VOICE, notification(),
            if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        ); true
    } catch (e: Exception) { false } // Android 12+/14+ refuse a microphone service started from the background

    private fun listen() {
        if (paused) return
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isPowerSaveMode) {
            VoiceState.mode.value = VoiceState.Mode.PAUSED
            refreshNotification("Waiting: battery saver is on")
            main.postDelayed({ listen() }, 15_000); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { stopSelf(); return }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(listener); recognizer = it }
        VoiceState.mode.value = if (awaitingCommand) VoiceState.Mode.LISTENING else VoiceState.Mode.IDLE
        refreshNotification()
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "te-IN")
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf("en-IN"))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        })
    }

    private fun restart(delayMs: Long) { main.postDelayed({ listen() }, delayMs) }

    private fun handle(text: String) {
        if (text.isBlank()) return
        if (speech.isSpeaking && isStopWord(text)) { speech.stop(); VoiceState.mode.value = VoiceState.Mode.IDLE; return }
        if (awaitingCommand) { awaitingCommand = false; process(text); return }
        val m = WakePhrase.match(text) ?: return
        if (speech.isSpeaking) speech.stop() // barge-in: calling JANU interrupts it
        if (m.command.isBlank()) {
            awaitingCommand = true
            speech.speak("Cheppandi", "te-IN")
        } else process(m.command)
    }

    private fun process(text: String) {
        VoiceState.mode.value = VoiceState.Mode.THINKING
        scope.launch {
            val reply = application.services.assistant.respond(text, voice = true)
            VoiceState.mode.value = VoiceState.Mode.SPEAKING
            val spoke = speech.speak(reply.spoken, LanguageDetector.speechLocale(LanguageDetector.detect(reply.spoken))) {
                main.post { if (VoiceState.mode.value == VoiceState.Mode.SPEAKING) VoiceState.mode.value = VoiceState.Mode.IDLE }
            }
            if (!spoke) VoiceState.mode.value = VoiceState.Mode.IDLE // voice not installed: the answer is in the chat
        }
    }

    private fun isStopWord(text: String): Boolean {
        val words = text.lowercase().split(Regex("[^\\p{L}\\p{M}]+")).filter { it.isNotEmpty() }
        return words.size <= 3 && words.any { it in setOf("stop", "cancel", "quiet", "aapu", "aagu", "ఆపు", "ఆగు") }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) { VoiceState.level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { VoiceState.level.value = 0f }
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            // Only used for barge-in while JANU is talking: the wake phrase or "stop" cuts it off.
            if (!speech.isSpeaking) return
            val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (isStopWord(t) || WakePhrase.match(t) != null) { speech.stop(); VoiceState.mode.value = VoiceState.Mode.IDLE }
        }

        override fun onResults(results: Bundle?) {
            errorStreak = 0
            handle(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
            restart(250)
        }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { stopSelf(); return }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> recognizer?.cancel()
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { if (awaitingCommand) awaitingCommand = false }
                else -> errorStreak++
            }
            if (errorStreak > 8) { refreshNotification("Stopped: speech recognition keeps failing"); stopSelf(); return }
            restart(if (errorStreak > 2) minOf(5_000L, 500L * errorStreak) else 250L)
        }
    }

    private fun servicePi(action: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, Intent(this, VoiceListenService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    private fun notification(text: String? = null): Notification =
        Notifier.builder(this, Notifier.CH_VOICE)
            .setContentTitle("JANU")
            .setContentText(text ?: if (paused) "Listening is paused" else "Listening for \"Hey Janu\"")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Notifier.openApp(this))
            .addAction(0, if (paused) "Resume" else "Pause", servicePi(if (paused) ACTION_RESUME else ACTION_PAUSE, 1))
            .addAction(0, "Stop", servicePi(ACTION_STOP, 2))
            .build()

    private fun refreshNotification(text: String? = null) { Notifier.post(this, Notifier.ID_VOICE, notification(text)) }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy(); recognizer = null
        speech.shutdown(); scope.cancel()
        VoiceState.mode.value = VoiceState.Mode.OFF; VoiceState.level.value = 0f
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "ai.janu.app.voice.STOP"
        const val ACTION_PAUSE = "ai.janu.app.voice.PAUSE"
        const val ACTION_RESUME = "ai.janu.app.voice.RESUME"
        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, VoiceListenService::class.java))
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, VoiceListenService::class.java)) }
    }
}
