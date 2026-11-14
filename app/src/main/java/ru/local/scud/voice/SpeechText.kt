package ru.local.scud.voice

import java.text.Normalizer

/**
 * Engine text preparation: reference names use combining diacritics («Андрей»),
 * which Google TTS refuses to synthesize (error -7). Combining marks are unfolded,
 * breve over и becomes й, the remaining marks are dropped.
 */
internal fun speechText(raw: String): String {
    val decomposed = try {
        Normalizer.normalize(raw, Normalizer.Form.NFD)
    } catch (t: Throwable) {
        raw
    }

    val out = StringBuilder(decomposed.length)
    var i = 0
    while (i < decomposed.length) {
        val base = decomposed[i]
        var j = i + 1
        var breve = false
        while (j < decomposed.length && isMark(decomposed[j])) {
            if (decomposed[j] == BREVE) breve = true
            j++
        }
        out.append(if (breve) withBreve(base) else base)
        i = j
    }
    return out.toString().trim()
}

private fun isMark(ch: Char): Boolean {
    val type = Character.getType(ch).toInt()
    return type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt()
}

private fun withBreve(base: Char): Char = when (base) {
    'и' -> 'й'
    'И' -> 'Й'
    else -> base
}

private const val BREVE = '̆'
