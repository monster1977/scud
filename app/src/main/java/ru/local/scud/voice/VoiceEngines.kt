package ru.local.scud.voice

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech

/** One system TTS engine: package name plus a human readable label. */
data class TtsEngine(val packageName: String, val label: String) {
    override fun toString(): String = label
}

/**
 * Engines the app may bind to. The manifest declares the TTS_SERVICE intent in
 * <queries>, otherwise Android 11+ hides these packages from us.
 */
internal fun availableTtsEngines(context: Context): List<TtsEngine> {
    val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
    val packageManager = context.packageManager
    return packageManager.queryIntentServices(intent, 0)
        .mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            TtsEngine(service.packageName, info.loadLabel(packageManager).toString())
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}
