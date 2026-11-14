package ru.local.scud.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextTest {

    @Test
    fun combiningBreveBecomesShortI() {
        assertEquals("Жуков Андрей", speechText("Жуков Андреи\u0306"))
        assertEquals("Берегивский Дмитрий", speechText("Берегивскии\u0306 Дмитрии\u0306"))
        assertEquals("Алексей", speechText("Алексеи\u0306"))
    }

    @Test
    fun uppercaseBreveIsMappedToo() {
        assertEquals("ЖУКОВ АНДРЕЙ", speechText("ЖУКОВ АНДРЕИ\u0306"))
    }

    @Test
    fun otherCombiningMarksAreDropped() {
        // Cyrillic е + combining acute -> plain е
        assertEquals("Сергей", speechText("Серг\u0435\u0301\u0439"))
    }

    @Test
    fun precomposedNamesAreUntouched() {
        assertEquals("Смирнова Лариса", speechText("Смирнова Лариса"))
        assertEquals("Шакиров Амир Ильдарович", speechText("Шакиров Амир Ильдарович"))
        assertEquals("Андрей", speechText("Андрей"))
    }
}
