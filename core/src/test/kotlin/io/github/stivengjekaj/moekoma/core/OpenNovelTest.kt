package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenNovelTest {
    private fun novel(vararg paths: String) = Novel("x", chapters = paths.map { Novel.Chapter(it, it) })

    /** An open reader has the copy of the novel from before the new chapters. */
    @Test fun findsTheChapterOfAnOlderCopy() {
        val old = novel("a", "b")
        val new = novel("first", "a", "a5", "b")
        assertEquals(listOf(1, 3), old.chapters.indices.map { new.place(it, old) })
        assertEquals(null, new.place(2, old))
        assertEquals(null, novel("a").place(1, old))
    }

    @Test fun keepsThePlaceOfTwoChaptersWithOneFile() {
        val file = novel("a.xhtml", "a.xhtml")
        assertEquals(1, file.place(1, file))
    }
}
