package ru.local.scud.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WebhookTest {

    @Test
    fun bareHostAndPortBecomesHttp() {
        assertEquals("http://192.168.1.10:8080/scud", Webhook.normalize("192.168.1.10:8080/scud"))
        assertEquals("http://server.local/webhook", Webhook.normalize("  server.local/webhook  "))
    }

    @Test
    fun givenSchemeIsKept() {
        assertEquals("https://example.ru/hook", Webhook.normalize("https://example.ru/hook"))
        assertEquals("", Webhook.normalize(null))
        assertEquals("", Webhook.normalize("   "))
    }

    @Test
    fun usableAddressesHaveNoProblem() {
        assertNull(Webhook.problem("192.168.1.10:8080/scud"))
        assertNull(Webhook.problem("https://example.ru/hook"))
        assertNotNull(Webhook.problem(""))
        assertNotNull(Webhook.problem(null))
        assertNotNull(Webhook.problem("ftp://example.ru/hook"))
        assertNotNull(Webhook.problem("http://"))
    }
}
