package ru.local.scud.notify

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Posts an HTML message about a recognized person to the user's own server/webhook.
 *
 * The request is `POST` with `Content-Type: text/html; charset=utf-8`, the body is HTML and the
 * same facts are repeated in ASCII safe `X-Scud-*` headers (see [HtmlMessage]).
 *
 * Reporting follows [VisitPolicy]: one message per sighting, a repeat of the same name only
 * after the cooldown, and [personLost] re-arms the next visit — the same rule the voice
 * announcer uses. Sending runs on its own single thread, so recognition is never slowed down,
 * and a problem is reported to [onProblem] once until a message gets through again.
 */
class HtmlPush(
    initialUrl: String,
    private val appName: String,
    private val versionName: String,
    private val onProblem: (String) -> Unit = {},
    private val onSent: (VisitInfo, Int) -> Unit = { _, _ -> },
) {

    /** Where messages are posted; may be repointed from Settings without rebuilding this object. */
    @Volatile
    var url: String = Webhook.normalize(initialUrl)
        private set

    /** Messages accepted / rejected since this pusher was created (shown in Settings). */
    @Volatile
    var sentCount: Int = 0
        private set

    @Volatile
    var errorCount: Int = 0
        private set

    private val visits = VisitPolicy()
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val pending = AtomicInteger(0)
    private val problemReported = AtomicBoolean(false)
    private var stopped = false

    /** Repoints the webhook; returns false when the new address cannot be used. */
    fun updateUrl(newUrl: String): Boolean {
        val normalized = Webhook.normalize(newUrl)
        if (Webhook.problem(normalized) != null) return false
        url = normalized
        problemReported.set(false)
        return true
    }

    /** Reports one recognized sighting unless it was already reported during this visit. */
    fun push(info: VisitInfo) {
        if (info.name.isBlank()) return
        if (!visits.shouldReport(info.name)) return
        visits.reported(info.name)
        submit(info)
    }

    /** Sends immediately, ignoring the visit cooldown (Settings «Отправить проверку»). */
    fun sendTest(info: VisitInfo) = submit(info.copy(test = true))

    /** Nobody is recognized: the next person produces a new message at once. */
    fun personLost() = visits.personLost()

    private fun submit(info: VisitInfo) {
        if (stopped) return
        if (pending.get() >= MAX_IN_FLIGHT) {
            Log.w(TAG, "push queue is full, dropping '${info.name}'")
            return
        }
        pending.incrementAndGet()
        try {
            executor.execute {
                try {
                    sendNow(info)
                } finally {
                    pending.decrementAndGet()
                }
            }
        } catch (t: Throwable) {
            pending.decrementAndGet()
            Log.w(TAG, "cannot queue the push", t)
        }
    }

    private fun sendNow(info: VisitInfo) {
        val target = url
        Webhook.problem(target)?.let { problem ->
            errorCount++
            report(problem)
            return
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(target).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                doOutput = true
                setRequestProperty("Content-Type", "text/html; charset=utf-8")
                setRequestProperty("Accept", "text/html, */*")
                setRequestProperty("User-Agent", "$appName/$versionName")
                HtmlMessage.headers(info, appName, versionName).forEach { (key, value) ->
                    setRequestProperty(key, value)
                }
            }

            val body = HtmlMessage.body(info, appName, versionName).toByteArray(StandardCharsets.UTF_8)
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }

            val code = conn.responseCode
            val snippet = readSnippet(conn)
            if (code in 200..299) {
                sentCount++
                problemReported.set(false)
                Log.i(TAG, "'${info.name}' accepted: HTTP $code from $target")
                onSent(info, code)
            } else {
                errorCount++
                val suffix = if (snippet.isEmpty()) "" else " · $snippet"
                report("сервер ответил HTTP $code$suffix")
            }
        } catch (t: UnknownHostException) {
            errorCount++
            report("сервер не найден: ${URL(target).host}")
        } catch (t: SocketTimeoutException) {
            errorCount++
            report("сервер не отвечает (таймаут)")
        } catch (t: IOException) {
            errorCount++
            report("сервер не принял соединение: ${t.message ?: t.javaClass.simpleName}")
        } catch (t: Throwable) {
            errorCount++
            report("ошибка отправки: ${t.message ?: t.javaClass.simpleName}")
            Log.w(TAG, "push failed", t)
        } finally {
            conn?.disconnect()
        }
    }

    /** Short server answer, so a 404/500 reason is visible in the Settings hint. */
    private fun readSnippet(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode >= 400) conn.errorStream ?: conn.inputStream else conn.inputStream
        if (stream == null) return ""
        return try {
            val buffer = ByteArrayOutputStream()
            stream.use { input ->
                val chunk = ByteArray(512)
                while (buffer.size() < SNIPPET_BYTES) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    buffer.write(chunk, 0, minOf(read, SNIPPET_BYTES - buffer.size()))
                }
            }
            String(buffer.toByteArray(), StandardCharsets.UTF_8)
                .replace(Regex("\\s+"), " ")
                .trim()
        } catch (t: Throwable) {
            ""
        }
    }

    private fun report(reason: String) {
        Log.w(TAG, "push failed: $reason")
        // One toast/hint per outage: a webhook that stays down must not spam every frame.
        if (problemReported.compareAndSet(false, true)) onProblem(reason)
    }

    fun shutdown() {
        stopped = true
        executor.shutdownNow()
    }

    private companion object {
        const val TAG = "HtmlPush"
        const val CONNECT_TIMEOUT_MS = 6_000
        const val READ_TIMEOUT_MS = 8_000
        /** Recognition keeps running: a stalled webhook must not build up a queue. */
        const val MAX_IN_FLIGHT = 3
        const val SNIPPET_BYTES = 160
    }
}
