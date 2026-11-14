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

    val rawThreshold: Float get() = thresholdPct / 100f

    companion object {
        const val DEFAULT_THRESHOLD = 65
        const val HYSTERESIS_MARGIN = 0.08f
        private const val NAME = "scud"
        private const val KEY_THRESHOLD = "threshold_pct"
        private const val KEY_CAL = "cal_coef"
        private const val KEY_VOICE = "voice_enabled"
    }
}
