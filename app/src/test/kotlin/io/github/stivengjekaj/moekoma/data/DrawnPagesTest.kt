package io.github.stivengjekaj.moekoma.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The files of the pages that a source drew. */
class DrawnPagesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun thePagesOfOlderChaptersLeaveTheCache() {
        val pages = DrawnPages(temp.root)
        val chapters = (1..6).map { n ->
            pages.folder("a", "s", "c$n").also { pages.write(it, 0, byteArrayOf(n.toByte())); it.setLastModified(System.currentTimeMillis() - (10 - n) * 3_600_000L) }
        }
        pages.folder("a", "s", "c7")
        // The new chapter and the three newest ones stay.
        assertEquals(listOf(false, false, false, true, true, true), chapters.map(File::exists))
    }

    @Test fun manyChaptersOfTheLastHourStay() {
        val pages = DrawnPages(temp.root)
        val chapters = (1..9).map { pages.folder("a", "s", "c$it") }
        assertTrue(chapters.all(File::exists))
    }

    @Test fun thePagesOfTheLastRunLeaveTheCache() {
        val file = DrawnPages(temp.root).run { write(folder("a", "s", "c1"), 0, byteArrayOf(1)) }
        DrawnPages(temp.root)
        assertFalse(file.exists())
    }

    @Test fun aPageThatChangedHasANewName() {
        val pages = DrawnPages(temp.root)
        val folder = pages.folder("a", "s", "c1")
        val first = pages.write(folder, 0, byteArrayOf(1))
        assertEquals(first, pages.write(folder, 0, byteArrayOf(1)))
        assertNotEquals(first, pages.write(folder, 0, byteArrayOf(2)))
    }

    @Test fun eachSourceHasItsOwnFolderInTheCache() {
        val root = temp.newFolder("pages")
        val pages = DrawnPages(root)
        val folders = listOf("a/b", "a_b", "..", ".", "").map { pages.folder(it, "s", "c1") }
        assertEquals(folders.size, folders.map { it.canonicalPath }.distinct().size)
        assertTrue(folders.all { it.canonicalFile.parentFile!!.parentFile == root.canonicalFile })
    }
}
