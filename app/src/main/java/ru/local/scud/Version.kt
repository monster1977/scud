package ru.local.scud

import android.util.Log

/**
 * Single place to read the app version. Values come from android.defaultConfig
 * in app/build.gradle (versionName / versionCode) via the generated BuildConfig.
 *
 * Release convention:
 *   versionName — user-visible 0.MINOR (0.5, 0.6, … 1.0), recorded in CHANGELOG.md
 *   versionCode — monotonic build number: 0.1 -> 1, 0.5 -> 5, 1.0 -> 10
 *   each release is also tagged in git as v<versionName>
 */
object Version {
    const val NAME: String = BuildConfig.VERSION_NAME
    const val CODE: Int = BuildConfig.VERSION_CODE

    private const val TAG = "ScudVersion"

    fun logStart() {
        Log.i(TAG, "scud $NAME (build $CODE) starting")
    }
}
