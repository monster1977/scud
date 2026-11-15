package ru.local.scud.notify

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One recognized sighting, described for the server. */
data class VisitInfo(
    val name: String,
    val percent: Int,
    val similarity: Float,
    val altName: String? = null,
    val altSimilarity: Float = 0f,
    val dbPersons: Int = 0,
    val dbImages: Int = 0,
    val at: Date = Date(),
    /** true for the "Отправить проверку" message from Settings. */
    val test: Boolean = false,
)

/**
 * Builds the message body and headers. The body is HTML (Content-Type: text/html),
 * the headers carry the same facts in a machine readable, ASCII safe form.
 */
object HtmlMessage {

    /** Stable, log friendly timestamp; headers use the ISO form. */
    private val LOCAL_TIME = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val ISO_TIME = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)

    fun body(info: VisitInfo, appName: String, versionName: String): String {
        val name = escapeHtml(info.name)
        return buildString {
            append("<!DOCTYPE html>\n")
            append("<html lang=\"ru\">\n<head>\n")
            append("<meta charset=\"utf-8\">\n")
            append("<title>").append(appName).append(": ").append(name).append("</title>\n")
            append("</head>\n<body>\n")
            append("<div class=\"scud-visit\">\n")
            if (info.test) {
                append("<p><b>").append(name).append("</b> — проверочное сообщение.</p>\n")
            } else {
                append("<p><b>").append(name).append("</b> опознан, уверенность ")
                append(info.percent).append(" %.</p>\n")
            }
            append("<p>Время: ").append(LOCAL_TIME.format(info.at))
            append(" · сходство: ").append(num(info.similarity))
            if (!info.altName.isNullOrBlank()) {
                append(" · следующий кандидат: ").append(escapeHtml(info.altName))
                append(" (").append(num(info.altSimilarity)).append(")")
            }
            append("</p>\n")
            append("<p>База: ").append(info.dbPersons).append(" чел. / ")
            append(info.dbImages).append(" эталонных фото.</p>\n")
            append("<p>").append(appName).append(" ").append(versionName).append("</p>\n")
            append("</div>\n</body>\n</html>\n")
        }
    }

    /** Header names/values safe for HTTP: the Russian name is percent encoded. */
    fun headers(info: VisitInfo, appName: String, versionName: String): Map<String, String> = linkedMapOf(
        "X-Scud-Event" to if (info.test) "test" else "visit",
        "X-Scud-Name" to encodeHeader(info.name),
        "X-Scud-Percent" to info.percent.toString(),
        "X-Scud-Similarity" to num(info.similarity),
        "X-Scud-Alt-Name" to encodeHeader(info.altName.orEmpty()),
        "X-Scud-Alt-Similarity" to num(info.altSimilarity),
        "X-Scud-Time" to ISO_TIME.format(info.at),
        "X-Scud-Persons" to info.dbPersons.toString(),
        "X-Scud-Images" to info.dbImages.toString(),
        "X-Scud-App" to "$appName $versionName",
    )

    /** HTML escaping so a person's name can never inject markup into the page. */
    fun escapeHtml(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    /** Percent encoding keeps non-ASCII names readable in a header. */
    fun encodeHeader(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    /** Dot decimal separator regardless of the device locale. */
    private fun num(value: Float): String = "%.2f".format(Locale.US, value)
}
