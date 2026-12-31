package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.util.Base64
import org.junit.Assert.assertThrows

class TextImporterTest {
    @Test fun splitsAtTheHeadingsOfTheChapters() {
        val work = temporaryFolder()
        val file = File(work, "My_Web_Novel.txt").apply { writeText("Chapter 1: Dawn\nThe sun came up.\n\nShe read.\nChapter 2 - Noon\nLunch & tea <now>.\n") }
        val result = BookImporter.importBook(FileSource(file), File(work, "b"))
        assertEquals("My Web Novel", result.title)
        assertEquals(2, result.pageCount)
        val novel = Novel.load(File(work, "b"))
        assertEquals(listOf("Chapter 1: Dawn", "Chapter 2 - Noon"), novel.chapters.map { it.title })
        val second = File(work, "b/" + novel.chapters[1].path).readText()
        assertTrue(second, "<p>Lunch &amp; tea &lt;now&gt;.</p>" in second)
        val first = File(work, "b/" + novel.chapters[0].path).readText()
        assertTrue(first, "<p>The sun came up.</p>\n<p>She read.</p>" in first)
    }

    @Test fun leavesOutTheCharactersThatXmlDoesNotPermit() {
        assertEquals("A\tB\nC 😀 &lt;D&gt;", Xhtml.escape("A\tB\nC\u000C\u0000 😀\uFFFE\uFFFF\uDE00\uD83D <D>"))
        val (_, folder) = importFile("n.txt", "Page one.\nThe end.\u000CPage two.\nPage three.\n".toByteArray())
        assertNotNull(XmlElement.parse(File(folder, "chapters/0001.xhtml").readBytes()))
    }

    @Test fun findsChineseAndJapaneseHeadings() {
        assertEquals(listOf(null, "第一章 出发", "第二章 到达"), TextImporter.split("序\n第一章 出发\n内容\n第二章 到达\n内容\n").map { it.first })
    }

    @Test fun givesPartsToALongTextWithNoHeadings() {
        val paragraph = "word ".repeat(2_000)
        val parts = TextImporter.split(List(20) { paragraph }.joinToString("\n"))
        assertEquals(4, parts.size)
        assertEquals("Part 1", parts.first().first)
    }

    @Test fun readsShiftJis() {
        assertEquals("こんにちは、世界", TextDecoding.decode("こんにちは、世界".toByteArray(Charset.forName("Shift_JIS"))))
    }

    @Test fun readsGb18030() {
        assertEquals("第一章 少女在早晨读书。", TextDecoding.decode("第一章 少女在早晨读书。".toByteArray(Charset.forName("GB18030"))))
    }

    @Test fun readsUtf16WithAByteOrderMark() {
        assertEquals("Hello", TextDecoding.decode("Hello".toByteArray(Charsets.UTF_16)))
    }

    @Test fun readsWindows1252() {
        val text = "A café in the morning, with crème brûlée."
        assertEquals(text, TextDecoding.decode(text.toByteArray(Charset.forName("windows-1252"))))
    }

    @Test fun keepsAnHtmlFileAsOneChapter() {
        val work = temporaryFolder()
        val file = File(work, "page.html").apply { writeText("<html><head><title>A <b>Page</b></title></head><body><p>x</p></body></html>") }
        val result = BookImporter.importBook(FileSource(file), File(work, "b"))
        assertEquals("A Page", result.title)
        assertEquals(listOf(Novel.Chapter(path = "chapter.html")), Novel.load(File(work, "b")).chapters)
    }

    @Test fun readsTheSectionsTheAuthorAndTheImagesOfAnFb2() {
        val work = temporaryFolder()
        val file = File(work, "book.fb2")
        val image = Base64.getEncoder().encodeToString(page(7))
        file.writeText("""
            <?xml version="1.0" encoding="UTF-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
            <description><title-info><author><first-name>Anna</first-name><last-name>Petrova</last-name></author>
            <book-title>Белые ночи</book-title><lang>ru</lang><coverpage><image l:href="#cover"/></coverpage></title-info></description>
            <body><section><title><p>Part One</p></title>
              <section><title><p>Night 1</p></title><p>First &amp; quiet.</p><image l:href="#cover"/></section>
              <section><title><p>Night 2</p></title><p>Second.</p></section>
            </section></body>
            <body name="notes"><section><p>A note.</p></section></body>
            <binary id="cover" content-type="image/png">$image</binary>
            </FictionBook>
        """.trimIndent())
        val folder = File(work, "b")
        val result = BookImporter.importBook(FileSource(file), folder)
        assertEquals("Белые ночи", result.title)
        assertEquals("Anna Petrova", result.author)
        val novel = Novel.load(folder)
        assertEquals(listOf("Part One: Night 1", "Night 2"), novel.chapters.map { it.title })
        val first = File(folder, novel.chapters[0].path).readText()
        assertTrue(first, "<p>First &amp; quiet.</p>" in first)
        assertTrue(first, "<img src=\"images/0.png\"" in first)
        assertEquals(File(folder, "chapters/images/0.png"), result.cover)
    }

    @Test fun countsTheChaptersAndThePlaceInTheChapter() {
        var book = Book(title = "N", format = BookFormat.Novel, fileName = "n.epub", pageCount = 4)
        book = book.read(chapter = 1, position = 0.5)
        assertEquals(0.375, book.progress, 0.0)
        book = book.read(chapter = 3, position = 0.99)
        assertTrue(book.finished)
    }

    @Test fun readsTheEntitiesOfTheTitleOfAnHtmlFile() {
        val html = "<html><head><title>Tom &amp; Jerry\n  &#233;t&nbsp;caf&eacute; &unknown;</title></head><body>x</body></html>"
        assertEquals("Tom & Jerry ét café &unknown;", importFile("p.html", html.toByteArray()).first.title)
    }

    /** The texts of the chapters of an FB2 with this body, and an image with the ID "i". */
    private fun fb2(bodies: String): Pair<List<Novel.Chapter>, List<String>> {
        val image = Base64.getEncoder().encodeToString(page(7))
        val folder = importFile("b.fb2", """
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
            <description><title-info><book-title>T</book-title></title-info></description>$bodies
            <binary id="i" content-type="image/png">$image</binary></FictionBook>
        """.trimIndent().toByteArray()).second
        val chapters = Novel.load(folder).chapters
        return chapters to chapters.map { File(folder, it.path).readText() }
    }

    @Test fun keepsAllTheTextOfASectionOfAnFb2() {
        val (_, texts) = fb2("""<body><section><title><p>One</p></title>
            <poem><title><p>The poem</p></title><stanza><v>A line</v></stanza><text-author>A poet</text-author></poem>
            <p>In <image l:href="#i"/></p><p><image l:href="#i"/></p>
            <table><tr><th>Head</th><td>Cell <image l:href="#i"/></td></tr></table>
            <new-thing>Words of a new element</new-thing></section></body>""")
        val text = texts.single()
        for (part in listOf(
            "<h3>The poem</h3>", "<p>A line</p>", "<p>A poet</p>", "<p>In</p><p><img src=\"images/0.png\" alt=\"\"/></p>",
            "<table><tr><th>Head</th><td>Cell<p><img src=\"images/0.png\" alt=\"\"/></p></td></tr></table>", "<p>Words of a new element</p>",
        )) assertTrue(part + "\n" + text, part in text)
        assertTrue(text, "<p></p>" !in text)
    }

    @Test fun makesAChapterOfTheTextBeforeTheFirstSectionOfAnFb2() {
        val (chapters, texts) = fb2("""<body><title><p>The book</p></title><epigraph><p>A quote</p></epigraph>
            <section><p>Text.</p></section></body><body name="notes"><p>Notes</p><section><p>A note.</p></section></body>""")
        assertEquals(listOf("The book", null), chapters.map { it.title })
        assertTrue(texts[0], "<h2>The book</h2>\n<blockquote><p>A quote</p></blockquote>" in texts[0])
    }

    private fun chapterOf(name: String, text: String): String = File(importFile(name, text.toByteArray()).second, "chapters/0001.xhtml").readText()

    @Test fun keepsEachLineAsAParagraphWhenBlankLinesEndTheChapter() {
        val page = chapterOf("novel.txt", "Chapter 1\n\nThe sun came up.\nShe read.\nHe slept.\n\n\nChapter 2\n\nNoon.\nLunch.\n")
        assertTrue(page, "<p>The sun came up.</p>\n<p>She read.</p>\n<p>He slept.</p>" in page)
        assertEquals("<p>A b</p>\n<p>C</p>", Xhtml.paragraphs("\r\nA\r\nb\r\n\r\nC\r\n"))
    }

    @Test fun refusesATextFileWithNoText() {
        for (text in listOf("", " \n\t\r\n")) {
            assertThrows(NovelException.NoChapters::class.java) { importFile("e.txt", text.toByteArray()) }
        }
    }
}
