package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class TextDecodingTest {
    private fun data(words: String, name: String) = words.toByteArray(Charset.forName(name))

    @Test fun oneWrongByteChangesOnlyOneCharacter() {
        // The end of a file that did not copy fully: the last character has two of its three bytes.
        val chinese = "第一章 少女在早晨读书。\n".repeat(50)
        assertEquals(chinese + "\uFFFD", TextDecoding.decode(chinese.toByteArray() + byteArrayOf(0xE7.toByte(), 0xAC.toByte())))
        // 0x81 has no character in Windows-1252.
        val french = "Un café très élégant, voilà tout ce que je veux dire ici."
        assertTrue(TextDecoding.decode(data(french, "windows-1252") + 0x81.toByte()).startsWith(french))
    }
}
