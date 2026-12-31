package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EpubImporterTest {
    @Test fun readsTheSpineTheTitlesOfTheNavAndTheCover() {
        val work = temporaryFolder()
        val file = File(work, "book.epub")
        val opf = """
            <?xml version="1.0"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>The Quiet Library</dc:title><dc:creator>A. Writer</dc:creator><dc:creator>B. Writer</dc:creator>
                <dc:language>en</dc:language><dc:description>&lt;p&gt;A calm &lt;b&gt;story&lt;/b&gt;.&lt;/p&gt;</dc:description>
              </metadata>
              <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="c2" href="text/two%20b.xhtml" media-type="application/xhtml+xml"/>
                <item id="c1" href="text/one.xhtml" media-type="application/xhtml+xml"/>
                <item id="img" href="images/cover.png" media-type="image/png" properties="cover-image"/>
              </manifest>
              <spine page-progression-direction="rtl"><itemref idref="c1"/><itemref idref="c2"/></spine>
            </package>
        """.trimIndent()
        val nav = """
            <?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
            <nav epub:type="landmarks"><ol><li><a href="text/two%20b.xhtml">Wrong</a></li></ol></nav>
            <nav epub:type="toc"><ol><li><a href="text/one.xhtml#start">One&nbsp;Morning</a></li><li><a href="text/two%20b.xhtml">Two</a></li></ol></nav>
            </body></html>
        """.trimIndent().toByteArray()
        writeZip(file, epub(opf, listOf(
            "OEBPS/nav.xhtml" to nav, "OEBPS/text/one.xhtml" to chapter("one"), "OEBPS/text/two b.xhtml" to chapter("two"),
            "OEBPS/images/cover.png" to page(1), "../escape.txt" to "x".toByteArray(),
        )))
        val folder = File(work, "book")

        val result = BookImporter.importBook(FileSource(file), folder)

        assertEquals(BookFormat.Novel, result.format)
        assertEquals("The Quiet Library", result.title)
        assertEquals("A. Writer, B. Writer", result.author)
        assertEquals("A calm story .", result.summary)
        assertEquals(2, result.pageCount)
        val novel = Novel.load(folder)
        assertTrue(novel.rightToLeft)
        assertEquals("en", novel.language)
        assertEquals(
            listOf(Novel.Chapter("One Morning", "content/OEBPS/text/one.xhtml"), Novel.Chapter("Two", "content/OEBPS/text/two b.xhtml")),
            novel.chapters,
        )
        assertTrue(File(folder, "content/OEBPS/text/two b.xhtml").exists())
        assertEquals(File(folder, "content/OEBPS/images/cover.png"), result.cover)
        assertFalse(File(work, "escape.txt").exists())
    }

    @Test fun readsTheTitlesOfAnNcxInAnEpub2() {
        val work = temporaryFolder()
        val file = File(work, "old.epub")
        val opf = """
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:title>Old</dc:title><meta name="cover" content="cv"/></metadata>
            <manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
            <item id="a" href="a.html" media-type="application/xhtml+xml"/><item id="cv" href="c.jpg" media-type="image/jpeg"/></manifest>
            <spine toc="ncx"><itemref idref="a"/></spine></package>
        """.trimIndent()
        val ncx = """
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap><navPoint id="p"><navLabel><text>First</text></navLabel>
            <content src="a.html"/></navPoint></navMap></ncx>
        """.trimIndent().toByteArray()
        writeZip(file, epub(opf, listOf("toc.ncx" to ncx, "a.html" to chapter("a")), opfPath = "content.opf"))
        BookImporter.importBook(FileSource(file), File(work, "b"))
        val novel = Novel.load(File(work, "b"))
        assertEquals(listOf(Novel.Chapter("First", "content/a.html")), novel.chapters)
        assertFalse(novel.rightToLeft)
    }

    @Test fun refusesAnEpubWithEncryptedChapters() {
        val work = temporaryFolder()
        val file = File(work, "drm.epub")
        val encryption = """
            <encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#">
            <enc:EncryptedData><enc:CipherData><enc:CipherReference URI="OEBPS/a.xhtml"/></enc:CipherData></enc:EncryptedData></encryption>
        """.trimIndent().toByteArray()
        writeZip(file, epub("<package/>", listOf("META-INF/encryption.xml" to encryption)))
        val folder = File(work, "b")
        assertThrows(NovelException.Encrypted::class.java) { BookImporter.importBook(FileSource(file), folder) }
        assertFalse(folder.exists())
    }

    @Test fun normalizesThePaths() {
        assertEquals("OEBPS/images/a.png", EpubImporter.normalize("OEBPS/text/../images/./a.png"))
        assertNull(EpubImporter.safePath("a/../../b"))
        assertNull(EpubImporter.safePath("/etc/passwd"))
        assertEquals("OEBPS/a.xhtml", EpubImporter.safePath("OEBPS/a.xhtml"))
    }

    @Test fun doesNotLoadAnExternalEntityOfABook() {
        val secret = File(temporaryFolder(), "secret.txt").apply { writeText("secret") }
        val root = XmlElement.parse("<?xml version=\"1.0\"?><!DOCTYPE p [<!ENTITY x SYSTEM \"${secret.toURI()}\">]><p>&x;</p>".toByteArray())
        assertFalse((root?.allText ?: "").contains("secret"))
    }

    /** The chapters of an EPUB with these items and files, and its folder. The last chapter of the spine is "a.xhtml". */
    private fun chapters(items: String, spine: String = "", type: String = "application/xhtml+xml", files: List<Pair<String, ByteArray>> = emptyList(), opfPath: String = "content.opf"): Pair<List<Novel.Chapter>, File> {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf"><metadata/>
            <manifest>$items<item id="a" href="a.xhtml" media-type="$type"/></manifest>
            <spine>$spine<itemref idref="a"/></spine></package>"""
        val folder = importZip("a.epub", epub(opf, listOf("a.xhtml" to chapter("x")) + files, opfPath)).second
        return Novel.load(folder).chapters to folder
    }

    @Test fun findsAnNcxThatTheSpineDoesNotName() {
        val ncx = "<ncx><navMap><navPoint><navLabel><text>First</text></navLabel><content src=\"a.xhtml\"/></navPoint></navMap></ncx>"
        val (chapters, _) = chapters("<item id=\"n\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>", files = listOf("toc.ncx" to ncx.toByteArray()))
        assertEquals("First", chapters.single().title)
    }

    @Test fun readsAChapterWithTheOldTypeOfEpub2() {
        assertEquals(1, chapters("", type = "text/x-oeb1-document").first.size)
    }

    @Test fun findsTheFileOfALinkThatIsNotExact() {
        fun item(id: String, href: String) = "<item id=\"$id\" href=\"$href\" media-type=\"application/xhtml+xml\"/>"
        val nav = "<html><body><nav type=\"toc\"><a href=\"Two.xhtml\">Two</a><a href=\"part%20three.xhtml\">Three</a></nav></body></html>"
        val (chapters, folder) = chapters(
            item("two", "Two.xhtml") + item("three", "part%20three.xhtml") + item("four", "four.xhtml") +
                "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>",
            "<itemref idref=\"two\"/><itemref idref=\"three\"/><itemref idref=\"four\"/>",
            files = listOf("two.xhtml" to chapter("2"), "part%20three.xhtml" to chapter("3"), "nav.xhtml" to nav.toByteArray()),
        )
        // The fourth chapter has no file in the archive, so it cannot open.
        assertEquals(listOf("Two" to "content/two.xhtml", "Three" to "content/part%20three.xhtml", null to "content/a.xhtml"), chapters.map { it.title to it.path })
        assertTrue(File(folder, "content").list()!!.contains("two.xhtml"))
    }

    @Test fun findsAPackageWithAnotherCase() {
        val files = epub("""<package><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/></manifest>
            <spine><itemref idref="a"/></spine></package>""", listOf("oebps/a.xhtml" to chapter("x")), "OEBPS/content.opf")
            .map { (name, data) -> name.replace("OEBPS", "oebps") to data }
        assertEquals("content/oebps/a.xhtml", Novel.load(importZip("a.epub", files).second).chapters.single().path)
    }

    @Test fun refusesAnEncryptedChapterWithAnyName() {
        fun files(link: String) = listOf("a.xml" to ByteArray(50) { 7 }, "font.otf" to ByteArray(50), "META-INF/encryption.xml" to
            "<encryption><EncryptedData><CipherData><CipherReference URI=\"$link\"/></CipherData></EncryptedData></encryption>".toByteArray())
        val item = "<item id=\"x\" href=\"a.xml\" media-type=\"application/xhtml+xml\"/>"
        assertThrows(NovelException.Encrypted::class.java) { chapters(item, "<itemref idref=\"x\"/>", files = files("a.xml")) }
        assertEquals(2, chapters(item, "<itemref idref=\"x\"/>", files = files("font.otf")).first.size)
    }
}
