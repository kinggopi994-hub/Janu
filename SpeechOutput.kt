package ai.janu.app.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class SpeechOutput(ctx: Context) {
    @Volatile private var ready = false
    @Volatile private var onDone: (() -> Unit)? = null
    private val tts = TextToSpeech(ctx.applicationContext) { ready = it == TextToSpeech.SUCCESS }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId?.endsWith("-last") == true) onDone?.invoke() }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { onDone?.invoke() }
        })
    }

    val isSpeaking: Boolean get() = ready && tts.isSpeaking

    /** Returns false if the voice for [localeTag] is not installed. The caller should then show text only, never read Telugu with an English voice. */
    fun speak(text: String, localeTag: String, done: (() -> Unit)? = null): Boolean {
        if (!ready || text.isBlank()) return false
        val r = tts.setLanguage(Locale.forLanguageTag(localeTag))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) return false
        onDone = done
        val chunks = text.chunked(3500) // engines reject very long inputs
        chunks.forEachIndexed { i, c ->
            tts.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null,
                "janu-${System.nanoTime()}" + if (i == chunks.lastIndex) "-last" else "")
        }
        return true
    }

    fun stop() { if (ready) tts.stop() }
    fun shutdown() { tts.stop(); tts.shutdown() }
}
