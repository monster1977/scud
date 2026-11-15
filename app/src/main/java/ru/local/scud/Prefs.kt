package ru.local.scud

import android.content.Context
import android.content.SharedPreferences

/** App-wide settings persisted in SharedPreferences. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** Display threshold as percent 30..90 (raw cosine = thresholdPct / 100). */
    var thresholdPct: Int
        get() = sp.getInt(KEY_THRESHOLD, DEFAULT_THRESHOLD)
        set(v) = sp.edit().putInt(KEY_THRESHOLD, v.coerceIn(30, 90)).apply()

    /** Calibration coefficient mapping raw cosine -> displayed percent: pct = sim / calCoef * 100. */
    var calCoef: Float
        get() = sp.getFloat(KEY_CAL, 1.0f)
        set(v) = sp.edit().putFloat(KEY_CAL, v.coerceIn(0.5f, 1.5f)).apply()

    /** Speak the recognized name; toggled by the icon in the top bar of MainActivity. */
    var voiceEnabled: Boolean
        get() = sp.getBoolean(KEY_VOICE, true)
        set(v) = sp.edit().putBoolean(KEY_VOICE, v).apply()

    /** TTS engine package to bind to; empty means the system default engine. */
    var voiceEnginePackage: String
        get() = sp.getString(KEY_VOICE_ENGINE, "") ?: ""
        set(v) = sp.edit().putString(KEY_VOICE_ENGINE, v).apply()

    /** Voice offered by the chosen engine; empty means "best offline voice of the engine". */
    var voiceName: String
        get() = sp.getString(KEY_VOICE_NAME, "") ?: ""
        set(v) = sp.edit().putString(KEY_VOICE_NAME, v).apply()

    /** POST an HTML message to [pushUrl] whenever a person is recognized. */
    var pushEnabled: Boolean
        get() = sp.getBoolean(KEY_PUSH_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_PUSH_ENABLED, v).apply()

    /** Webhook address; empty means "nowhere" (no message is sent even when enabled). */
    var pushUrl: String
        get() = sp.getString(KEY_PUSH_URL, "") ?: ""
        set(v) = sp.edit().putString(KEY_PUSH_URL, v.trim()).apply()

    val rawThreshold: Float get() = thresholdPct / 100f

    companion object {
        const val DEFAULT_THRESHOLD = 65
        const val HYSTERESIS_MARGIN = 0.08f
        private const val NAME = "scud"
        private const val KEY_THRESHOLD = "threshold_pct"
        private const val KEY_CAL = "cal_coef"
        private const val KEY_VOICE = "voice_enabled"
        private const val KEY_VOICE_ENGINE = "voice_engine_package"
        private const val KEY_VOICE_NAME = "voice_name"
        private const val KEY_PUSH_ENABLED = "push_enabled"
        private const val KEY_PUSH_URL = "push_url"
    }
}
