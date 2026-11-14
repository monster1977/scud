package ru.local.scud.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/** A voice offered by a TTS engine, for the picker in Settings. */
data class TtsVoice(
    val name: String,
    val offline: Boolean,
    val quality: Int,
    val latency: Int,
) {
    override fun toString(): String = name
}

/**
 * Enumerates the voices of one engine without keeping a lasting connection: binds a temporary
 * TextToSpeech to [enginePackage], switches it to Russian and reads [TextToSpeech.voices].
 *
 * Callbacks arrive on an engine thread, so the caller must marshal them to the UI thread itself.
 */
internal fun probeEngineVoices(
    context: Context,
    enginePackage: String?,
    onVoices: (List<TtsVoice>) -> Unit,
    onError: (String) -> Unit,
) {
    var tts: TextToSpeech? = null
    val listener = TextToSpeech.OnInitListener { status ->
        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "probe: engine $enginePackage failed to bind (status $status)")
            onError("движок не подключился (status $status)")
            return@OnInitListener
        }
        val engine = tts ?: return@OnInitListener
        var locale: Locale? = null
        for (candidate in listOf(Locale("ru", "RU"), Locale("ru"), Locale.getDefault())) {
            if (engine.setLanguage(candidate) >= 0) {
                locale = candidate
                break
            }
        }
        if (locale == null) {
            Log.w(TAG, "probe: engine $enginePackage has no Russian voice")
            onError("у движка нет русской озвучки")
            engine.shutdown()
            return@OnInitListener
        }
        val voices = try {
            engine.voices
                .filter { it.locale.language == locale.language }
                .map { TtsVoice(it.name, !it.isNetworkConnectionRequired, it.quality, it.latency) }
                .sortedWith(
                    compareByDescending<TtsVoice> { if (it.offline) 1 else 0 }
                        .thenByDescending { it.quality }
                        .thenBy { it.name },
                )
        } catch (t: Throwable) {
            Log.w(TAG, "probe: cannot list voices of $enginePackage", t)
            emptyList()
        }
        Log.i(TAG, "probe: ${enginePackage ?: "системный"} offers ${voices.size} russian voice(s)")
        engine.shutdown() // probing must not leave a second engine instance bound
        onVoices(voices)
    }
    tts = if (enginePackage.isNullOrEmpty()) {
        TextToSpeech(context.applicationContext, listener)
    } else {
        TextToSpeech(context.applicationContext, listener, enginePackage)
    }
}

private const val TAG = "VoiceProbe"
