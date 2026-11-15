package ru.local.scud.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class HtmlMessageTest {

    private val info = VisitInfo(
        name = "Жуков Андрей",
        percent = 87,
        similarity = 0.81f,
        altName = "Иванова Мария",
        altSimilarity = 0.62f,
        dbPersons = 34,
        dbImages = 139,
        at = Date(0L),
    )

    @Test
    fun nameCannotInjectMarkup() {
        assertEquals("&lt;b&gt;&amp;&quot;&#39;&lt;/b&gt;", HtmlMessage.escapeHtml("<b>&\"'</b>"))

        val hostile = VisitInfo(name = "<script>alert(1)</script>", percent = 90, similarity = 0.9f)
        val body = HtmlMessage.body(hostile, "scud", "0.7")
        assertFalse(body.contains("<script>"))
        assertTrue(body.contains("&lt;script&gt;"))
    }

    @Test
    fun bodyIsHtmlWithTheRecognizedPerson() {
        val body = HtmlMessage.body(info, "scud", "0.7")
        assertTrue(body.startsWith("<!DOCTYPE html>"))
        assertTrue(body.contains("charset=\"utf-8\""))
        assertTrue(body.contains("<b>Жуков Андрей</b>"))
        assertTrue(body.contains("87 %"))
        assertTrue(body.contains("Иванова Мария"))
        assertTrue(body.contains("34 чел. / 139"))
        // A fixed epoch keeps the assertion independent of the machine locale for the digits.
        assertTrue(body.contains("сходство: 0.81"))
    }

    @Test
    fun headersCarryTheSameFactsInAscii() {
        val headers = HtmlMessage.headers(info, "scud", "0.7")
        assertEquals("visit", headers["X-Scud-Event"])
        assertEquals("87", headers["X-Scud-Percent"])
        assertEquals("0.81", headers["X-Scud-Similarity"])
        assertEquals("34", headers["X-Scud-Persons"])
        assertEquals("139", headers["X-Scud-Images"])
        assertEquals("scud 0.7", headers["X-Scud-App"])
        assertEquals("%D0%96%D1%83%D0%BA%D0%BE%D0%B2%20%D0%90%D0%BD%D0%B4%D1%80%D0%B5%D0%B9", headers["X-Scud-Name"])
        assertTrue(headers["X-Scud-Time"]!!.matches(Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}[+-]\\d{4}")))
        for ((key, value) in headers) {
            assertTrue("$key must be header safe", value.all { it.code in 32..126 })
        }
    }

    @Test
    fun testMessageIsMarkedInEventAndBody() {
        val headers = HtmlMessage.headers(info.copy(test = true), "scud", "0.7")
        assertEquals("test", headers["X-Scud-Event"])
        assertTrue(HtmlMessage.body(info.copy(test = true), "scud", "0.7").contains("проверочное сообщение"))
    }

    @Test
    fun missingAlternativeLeavesNoEmptyCandidate() {
        val headers = HtmlMessage.headers(info.copy(altName = null), "scud", "0.7")
        assertEquals("", headers["X-Scud-Alt-Name"])
        assertFalse(HtmlMessage.body(info.copy(altName = null), "scud", "0.7").contains("следующий кандидат"))
    }
}
