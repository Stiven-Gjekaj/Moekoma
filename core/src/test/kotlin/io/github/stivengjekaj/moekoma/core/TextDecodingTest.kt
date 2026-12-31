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

    @Test fun findsTheEncodingOfAText() {
        val texts = listOf(
            "windows-1251" to "Глава первая. Мой дядя самых честных правил, когда не в шутку занемог.",
            "windows-1251" to "Її сім'я жила біля лісу, і він їв хліб.",
            "koi8-r" to "Глава первая. Мой дядя самых честных правил.",
            "windows-1250" to "Zażółć gęślą jaźń, źdźbło.",
            "windows-1250" to "Kapitola první. Byl jednou jeden král, který měl tři dcery a žil šťastně.",
            "euc-kr" to "제일장 안녕하세요 세계 여러분, 오늘은 날씨가 좋습니다.",
            "big5" to "第一章 少女在早晨讀書，天氣很好。",
            "euc-jp" to "第一章 こんにちは、世界。今日はとても良い天気です。",
            "shift_jis" to "第一章 彼は学校へ行った。今日はとても良い天気です。",
            "gb18030" to "第一章 出发。他走了很久，终于看到了一座城市。",
            "utf-16le" to "Hello there",
            "utf-16be" to "Белые ночи и тихое утро",
            "windows-1252" to "El niño comió una manzana y la señora habló con él.",
            "windows-1252" to "Þetta er íslenskur texti með ð og þ.",
            "windows-1252" to "Der Fluß fließt über die Brücke. Größe, Mädchen, schön.",
            "windows-1252" to "Où était l’élève ? Le cœur a ses raisons, à Noël, français.",
            "windows-1252" to "Era uma vez uma menina que não sabia as canções. Então, ele pôs a mão no coração.",
            "windows-1252" to "It’s a “quiet” morning.",
            "windows-1252" to "The café was closed.",
            "windows-1252" to "Müller",
        )
        for ((name, words) in texts) {
            assertEquals(name, words, TextDecoding.decode(data(words, name)))
            if (name.startsWith("utf-16")) continue
            // A long text in English comes first.
            val long = "The plain words go on and on.\n".repeat(5_000) + "$words\n".repeat(20)
            assertEquals(name, long, TextDecoding.decode(data(long, name)))
        }
    }

    @Test fun readsTheEncodingThatAFileNames() {
        for (meta in listOf("<meta charset=\"windows-1251\">", "<meta http-equiv='Content-Type' content='text/html; charset=windows-1251'>")) {
            // Two Russian words in an English text are too few to find the encoding with no help.
            val html = "<html><head>$meta<title>Белые ночи</title></head><body>A long text in English comes here.</body></html>"
            assertEquals("Белые ночи", importFile("p.html", data(html, "windows-1251")).first.title)
        }
        // XML does not know the entity, so the parser reads the document again.
        val xml = "<?xml version=\"1.0\" encoding=\"windows-1251\"?><p>Глава&nbsp;первая, a long text in English comes here</p>"
        assertTrue(XmlElement.parse(data(xml, "windows-1251"))!!.text.startsWith("Глава"))
    }

    @Test fun aWrongNameOfTheEncodingDoesNotChangeUnicode() {
        val html = "<meta charset=\"utf-16\"><title>Белые ночи</title>"
        assertEquals(html, TextDecoding.decodeMarkup(html.toByteArray()))
        val marked = "<meta charset=\"windows-1251\"><title>Белые ночи</title>"
        assertEquals(marked, TextDecoding.decodeMarkup(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + marked.toByteArray(Charsets.UTF_16LE)))
    }

    @Test fun oneWrongByteKeepsAnAsianText() {
        for (name in listOf("shift_jis", "gb18030", "euc-kr", "big5", "euc-jp")) {
            val words = when (name) {
                "euc-kr" -> "안녕하세요 세계 여러분.\n"
                "gb18030" -> "第一章 他走了很久。\n"
                "big5" -> "少女在早晨讀書，天氣很好。\n"
                else -> "第一章 日本の本です。\n"
            }.repeat(20)
            assertTrue(name, TextDecoding.decode(data(words, name) + 0xFF.toByte()).startsWith(words))
        }
    }

    @Test fun theMarkOfUnicodeComesBeforeTheNameOfTheEncoding() {
        val mark = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val html = "<meta charset=\"windows-1251\"><title>Белые ночи</title>"
        assertEquals(html, TextDecoding.decodeMarkup(mark + html.toByteArray()))
        val xml = "<?xml version=\"1.0\" encoding=\"iso-8859-1\"?><p>Un café</p>"
        assertEquals("Un café", XmlElement.parse(mark + xml.toByteArray())?.text)
    }
}
