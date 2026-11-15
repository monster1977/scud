package ru.local.scud.notify

import java.net.URL

/**
 * Webhook address handling shared by the Settings screen and [HtmlPush].
 * A bare "192.168.1.10:8080/scud" is understood as "http://192.168.1.10:8080/scud".
 */
object Webhook {

    private val SUPPORTED = setOf("http", "https")

    /** Trimmed address with a scheme added when the user left it out; "" stays "". */
    fun normalize(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val hasScheme = trimmed.matches(Regex("^[A-Za-z][A-Za-z0-9+.-]*://.*"))
        return if (hasScheme) trimmed else "http://$trimmed"
    }

    /** Null when the address can be posted to, otherwise a Russian reason why it cannot. */
    fun problem(raw: String?): String? {
        val url = normalize(raw)
        if (url.isEmpty()) return "адрес не указан"
        val parsed = try {
            URL(url)
        } catch (t: Throwable) {
            return "адрес разобрать не удалось: $url"
        }
        if (parsed.protocol.lowercase() !in SUPPORTED) {
            return "нужен http:// или https://, а не ${parsed.protocol}://"
        }
        if (parsed.host.isNullOrBlank()) return "в адресе нет сервера: $url"
        return null
    }
}
