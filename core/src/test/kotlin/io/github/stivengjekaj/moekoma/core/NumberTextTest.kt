package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumberTextTest {
    @Test fun aNumberShowsWithNoEmptyDecimalsAndNoExponent() {
        assertEquals("0", NumberText.format(0.0))
        assertEquals("100", NumberText.format(100.0))
        assertEquals("-2.5", NumberText.format(-2.5))
        assertEquals("100000000000000000000", NumberText.format(1e20))
    }

    @Test fun aCommaIsADecimalSign() {
        assertEquals(1.5, NumberText.parse("1,5", decimal = true)!!, 0.0)
        assertEquals(1.0, NumberText.parse("1.", decimal = true)!!, 0.0)
        assertNull(NumberText.parse("1,5", decimal = false))
    }

    @Test fun aTextThatIsNoNumberGivesNull() {
        for (text in listOf("", "-", ".", "1.2.3", "NaN", "Infinity", "2f")) assertNull(text, NumberText.parse(text, decimal = true))
    }
}
