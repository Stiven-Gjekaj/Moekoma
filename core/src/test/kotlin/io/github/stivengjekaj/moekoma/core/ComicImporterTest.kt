package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.util.Locale

class ComicImporterTest {
    @Test fun copiesThePagesInTheNaturalOrderAndSkipsTheFilesOfMacOSAndThePathsOut() {
        val work = temporaryFolder()
        val archive = File(work, "My_Comic_v01.cbz")
        writeZip(archive, listOf(
            "p10.png" to page(10),
            "__MACOSX/._p1.png" to "resource fork".toByteArray(),
            "p2.png" to page(2),
            "notes.txt" to "no page".toByteArray(),
            "p1.png" to page(1),
            "../../escape.png" to page(99),
        ))
        val book = File(work, "book")

        val result = ComicImporter.importComic(ZipFiles(archive), archive.name, book)

        assertEquals("My Comic v01", result.title)
        assertEquals(3, result.pageCount)
        val pages = ComicImporter.pages(book)
        assertEquals(listOf("0001.png", "0002.png", "0003.png"), pages.map { it.name })
        assertArrayEquals(page(1), pages[0].readBytes())
        assertArrayEquals(page(2), pages[1].readBytes())
        assertArrayEquals(page(10), pages[2].readBytes())
        assertFalse(File(work, "escape.png").exists())
        assertFalse(File(work.parentFile, "escape.png").exists())
        assertFalse(File(book, ".staging").exists())
    }

    @Test fun takesTheTitleAndTheDirectionFromComicInfo() {
        val work = temporaryFolder()
        val archive = File(work, "file.cbz")
        writeZip(archive, listOf(
            "Sub/ComicInfo.xml" to comicInfo(mapOf("Series" to "Berserk", "Number" to "1", "Manga" to "YesAndRightToLeft")),
            "001.png" to page(1),
        ))
        val result = ComicImporter.importComic(ZipFiles(archive), archive.name, File(work, "book"))
        assertEquals("Berserk 1", result.title)
        assertEquals(ReadingMode.RightToLeft, result.info?.readingMode)
    }

    @Test fun importsAFolderOfImagesWithChapters() {
        val work = temporaryFolder()
        val source = File(work, "Webtoon")
        for ((path, mark) in listOf("Ch 10/1.png" to 3, "Ch 2/1.png" to 2, "Ch 2/.hidden.png" to 9)) {
            File(source, path).apply { parentFile.mkdirs(); writeBytes(page(mark)) }
        }
        val book = File(work, "book")

        val result = ComicImporter.importComic(FolderFiles(source), source.name, book)

        assertEquals("Webtoon", result.title)
        assertEquals(2, result.pageCount)
        assertArrayEquals(page(2), ComicImporter.pages(book)[0].readBytes())
    }

    @Test fun failsAndLeavesNoFolderWhenTheArchiveHasNoImages() {
        val work = temporaryFolder()
        val archive = File(work, "empty.cbz")
        writeZip(archive, listOf("readme.txt" to "text".toByteArray()))
        val book = File(work, "book")
        assertThrows(ImportException.NoPages::class.java) { ComicImporter.importComic(ZipFiles(archive), archive.name, book) }
        assertFalse(book.exists())
    }

    @Test fun keepsTheNameOfAFileWithNoExtension() {
        assertEquals("README", ComicImporter.title("README"))
    }

    @Test fun aFaultOfTheMemoryLeavesNoFolder() {
        val files = ComicFiles { throw OutOfMemoryError("full") }
        for (import in listOf<(File) -> Unit>({ ComicImporter.importComic(files, "a.cbz", it) }, { EpubImporter.importBook(files, "a.epub", it) }, { guarded(it) { files.forEach { _, _ -> } } })) {
            val folder = File(temporaryFolder(), "book").apply { mkdirs() }
            assertThrows(OutOfMemoryError::class.java) { import(folder) }
            assertFalse(folder.exists())
        }
    }

    @Test fun keepsTheOrderOfMoreThan9999Pages() {
        val folder = temporaryFolder()
        for (index in listOf(0, 1000, 9998, 9999)) File(folder, ComicImporter.pageName(index, "png")).writeBytes(page(1))
        assertEquals(listOf("0001.png", "1001.png", "9999.png", "10000.png"), ComicImporter.pages(folder).map { it.name })
    }

    @Test fun takesTheComicInfoAtTheTopOfTheArchive() {
        val top = "ComicInfo.xml" to comicInfo(mapOf("Series" to "Good"))
        val second = comicInfo(mapOf("Series" to "Good", "Number" to "2"))
        fun title(vararg files: Pair<String, ByteArray>) = importZip("a.cbz", listOf("1.png" to page(1)) + files).first.title
        assertEquals("Good", title(top, "c2/ComicInfo.xml" to second))
        assertEquals("Good", title("c2/ComicInfo.xml" to second, top))
        assertEquals("Good", title(top, "c2/ComicInfo.xml" to "not XML".toByteArray()))
        assertEquals("Good 2", title("ComicInfo.xml" to "not XML".toByteArray(), "c2/ComicInfo.xml" to second))
    }

    @Test fun findsThePagesOfFoldersThatStartWithDots() {
        // The paths of a TAR of "." start with "./".
        assertEquals(2, importZip("a.cbz", listOf("./1.png" to page(1), "...and the sea/2.png" to page(2), ".hidden/3.png" to page(3), "../4.png" to page(4))).first.pageCount)
    }

    @Test fun keepsTheDotInTheNameOfAFolder() {
        val files = ComicFiles { body -> body("1.png") { page(1).inputStream() } }
        assertEquals("Dr. Stone", ComicImporter.importComic(files, "Dr. Stone", File(temporaryFolder(), "b"), isFolder = true).title)
        assertEquals("Chapter 10.5", ComicImporter.title("Chapter_10.5", isFolder = true))
        assertEquals("Chapter 10", ComicImporter.title("Chapter_10.cbz"))
    }

    @Test fun writesTheNamesOfTheFilesWithTheSameDigitsInEachLanguage() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        try {
            assertEquals("0001.png", ComicImporter.pageName(0, "png"))
            assertEquals("0002.png", ChapterDownload.pageName(1, "image/png", "u"))
            assertEquals("Moekoma backup 2026-10-23 09.30.05.json", Backup.fileName(java.time.LocalDateTime.of(2026, 10, 23, 9, 30, 5)))
            assertEquals("chapters/00001.html", Novel("x", chapters = emptyList()).merge(listOf(OnlineChapter("a", "A"))).novel.chapters.single().path)
        } finally {
            Locale.setDefault(before)
        }
    }
}
