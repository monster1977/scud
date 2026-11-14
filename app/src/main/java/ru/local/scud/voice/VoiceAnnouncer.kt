package ru.local.scud.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Speaks the recognized person's name through the system TTS engine.
 *
 * Announcement policy: a name is spoken once; the same name is repeated only after
 * [REPEAT_COOLDOWN_MS], while [personLost] (nobody recognized) arms the next sighting
 * immediately. A new name interrupts the previous utterance (QUEUE_FLUSH).
 */
class VoiceAnnouncer(
    context: Context,
    private val onProblem: (String) -> Unit = {},
) {

    private val appContext = context.applicationContext

    private var engine: TextToSpeech? = null
    private var ready = false
    private var engineError: String? = null
    private var language: Locale? = null
    private var voiceName: String? = null

    private var lastSpoken: String? = null
    private var lastSpokenAt = 0L

    private var lastErrorCode = 0
    private var problemReported = false
    private var pendingSay: String? = null

    init {
        engine = TextToSpeech(appContext) { status ->
            if (status != TextToSpeech.SUCCESS) {
                engineError = "голосовой движок не подключен (status $status)"
                Log.w(TAG, engineError!!)
                return@TextToSpeech
            }
            val tts = engine ?: return@TextToSpeech
            pickLanguage(tts)
            if (language != null) pickVoice(tts)
            tts.setSpeechRate(1.0f)
            tts.setPitch(1.0f)
            tts.setOnUtteranceProgressListener(progressListener())
            ready = language != null
            if (language == null) engineError = "у движка нет русской озвучки"
            Log.i(TAG, "TTS ready, language=$language, voice=$voiceName")
            flushPendingSay(tts)
        }
    }

    /**
     * speak() only queues the text, so a broken voice data / network is only visible
     * through this listener (the engine reports ERROR_NETWORK_TIMEOUT when it has no
     * offline voice and cannot reach its server).
     */
    private fun progressListener() = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            Log.d(TAG, "utterance $utteranceId started")
        }

        override fun onDone(utteranceId: String?) {
            Log.d(TAG, "utterance $utteranceId done")
            problemReported = false
        }

        @Deprecated("kept for engines that only call the legacy overload")
        override fun onError(utteranceId: String?) {
            noteError(utteranceId, TextToSpeech.ERROR)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            noteError(utteranceId, errorCode)
        }
    }

    private fun noteError(utteranceId: String?, errorCode: Int) {
        lastErrorCode = errorCode
        Log.w(TAG, "utterance $utteranceId failed: $errorCode ${errorName(errorCode)}")
        if (!problemReported) {
            problemReported = true
            onProblem("Голос недоступен: ${errorName(errorCode)}")
        }
    }

    private fun errorName(code: Int): String = when (code) {
        TextToSpeech.ERROR_SYNTHESIS -> "синтез не удался (-3)"
        TextToSpeech.ERROR_SERVICE -> "сбой движка (-4)"
        TextToSpeech.ERROR_OUTPUT -> "нет вывода звука (-5)"
        TextToSpeech.ERROR_NETWORK -> "нет сети для голосовых данных (-6)"
        TextToSpeech.ERROR_NETWORK_TIMEOUT -> "голос скачивается из интернета, а сети нет (-7)"
        TextToSpeech.ERROR_INVALID_REQUEST -> "движок отверг текст (-8)"
        TextToSpeech.ERROR_NOT_INSTALLED_YET -> "голос ещё не установлен на устройстве (-9)"
        else -> "ошибка $code"
    }

    private fun pickLanguage(tts: TextToSpeech) {
        for (candidate in listOf(RUSSIAN, Locale("ru"), Locale.getDefault())) {
            val available = tts.isLanguageAvailable(candidate)
            val set = tts.setLanguage(candidate)
            Log.i(TAG, "locale $candidate: available=$available setLanguage=$set")
            // Google TTS answers LANG_COUNTRY_AVAILABLE(1) / LANG_COUNTRY_VARIED(2)
            // instead of LANG_AVAILABLE(0) for a usable voice, so anything >= 0 works.
            if (set >= 0) {
                language = candidate
                return
            }
        }
    }

    /** Prefer an offline voice: server voices fail synthesis when the network is down. */
    private fun pickVoice(tts: TextToSpeech) {
        val locale = language ?: return
        val candidates = try {
            tts.voices.filter { it.locale.language == locale.language && !it.isNetworkConnectionRequired }
        } catch (t: Throwable) {
            Log.w(TAG, "cannot list voices", t)
            return
        }
        if (candidates.isEmpty()) {
            Log.w(TAG, "no offline voice for ${locale.language}; engine default is used")
            return
        }
        val best = candidates.minByOrNull { it.latency }
        if (best != null && tts.setVoice(best) == TextToSpeech.SUCCESS) {
            voiceName = best.name
        } else {
            Log.w(TAG, "setVoice(${best?.name}) rejected, engine default is used")
        }
    }

    /** Announce [name] unless it was already spoken recently or the engine is not usable. */
    fun announce(name: String?) {
        if (name.isNullOrBlank()) return
        val tts = engine ?: return
        if (!ready) return

        val now = System.currentTimeMillis()
        if (name == lastSpoken && now - lastSpokenAt < REPEAT_COOLDOWN_MS) return

        val text = speechText(name)
        if (text.isBlank()) {
            Log.w(TAG, "name '$name' has nothing speakable")
            return
        }
        lastSpoken = name
        lastSpokenAt = now

        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "scud-$now")
        if (result != TextToSpeech.SUCCESS) {
            Log.w(TAG, "speak('$text') failed with code $result")
        } else {
            Log.i(TAG, "announced '$text'")
        }
    }

    /** Speak immediately, ignoring the name cooldown (used to confirm the toggle). */
    fun sayNow(text: String) {
        if (text.isBlank()) return
        val tts = engine
        if (tts == null || !ready) {
            pendingSay = text // spoken as soon as the engine finishes binding
            return
        }
        lastSpoken = null
        speakNow(tts, text)
    }

    private fun flushPendingSay(tts: TextToSpeech) {
        val text = pendingSay ?: return
        pendingSay = null
        if (ready) speakNow(tts, text)
    }

    private fun speakNow(tts: TextToSpeech, text: String) {
        val result = tts.speak(
            speechText(text),
            TextToSpeech.QUEUE_FLUSH,
            null,
            "scud-say-${System.currentTimeMillis()}",
        )
        if (result != TextToSpeech.SUCCESS) Log.w(TAG, "sayNow failed with code $result")
    }

    /** Nobody is recognized now: the next recognized person is announced at once. */
    fun personLost() {
        lastSpoken = null
        lastSpokenAt = 0L
    }

    /** Null when voice output works; otherwise a human readable reason. */
    fun availabilityError(): String? {
        engineError?.let { return it }
        if (lastErrorCode != 0) return errorName(lastErrorCode)
        return null
    }

    /** Language and voice actually used, e.g. "ru-RU · ru-RU-language"; "…" while binding. */
    fun engineLanguage(): String {
        engineError?.let { return "нет движка" }
        val locale = language ?: return "…"
        val tag = if (locale.country.isEmpty()) locale.language else "${locale.language}-${locale.country}"
        return voiceName?.let { "$tag · $it" } ?: tag
    }

    fun stopSpeaking() {
        engine?.stop()
        lastSpoken = null
        lastSpokenAt = 0L
    }

    fun shutdown() {
        engine?.stop()
        engine?.shutdown()
        engine = null
        ready = false
    }

    private companion object {
        const val TAG = "VoiceAnnouncer"
        const val REPEAT_COOLDOWN_MS = 45_000L
        val RUSSIAN = Locale("ru", "RU")
    }
}
