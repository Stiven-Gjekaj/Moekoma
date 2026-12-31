package io.github.stivengjekaj.moekoma.core

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelSearchTest {
    private val chapters = listOf(
        "<p>The <b>Harbor</b> lights came on.</p>",
        null,
        "<p>A café by the harbor, and a quiet sea.</p>",
    )

    private fun search(vararg pages: String?) = NovelSearch(pages.size) { pages[it] }

    private fun finds(words: String, page: String) = search(page).find(words).results.singleOrNull()

    @Test fun findsTheWordsWithNoTagsCaseOrAccents() {
        val search = search(*chapters.toTypedArray())
        val found = search.find("harbor")
        assertEquals(listOf(0, 2), found.results.map { it.chapter })
        assertEquals("One chapter is not on the device.", 1, found.missing)
        assertTrue(found.results[0].snippet, "Harbor lights" in found.results[0].snippet)
        assertEquals(listOf(2), search.find("CAFE").results.map { it.chapter })
    }

    @Test fun needsTwoLettersAndKeepsALimit() {
        val search = search(*chapters.toTypedArray())
        assertEquals(NovelSearch.Found(), search.find(" a "))
        assertEquals(1, search.find("the", limit = 1).results.size)
    }

    @Test fun findsTheTextThatThePageShows() {
        assertEquals("lanterns", finds("lanterns", "<p><b>l</b>anterns of the quay</p>")?.words)
        assertEquals("don’t", finds("don’t", "<p>I don&#8217;t know</p>")?.words)
        assertEquals(null, finds("color", "<style>p { color: red }</style><p>Text</p>"))
    }

    @Test fun givesTheWordsAndTheirPlaceInTheChapter() {
        val found = finds("cafe", "<p>One two.</p>\n<p>The Café is shut.</p>")
        assertEquals("Café", found?.words)
        assertEquals("One two. The ", found?.before)
        assertEquals(" is shut.", found?.after)
        assertEquals("One two.The".length - 1, found?.start)
        // The accent of this word is a character of its own.
        val parts = finds("cafe is", "<p>A cafe\u0301 is</p>")
        assertEquals("cafe\u0301 is", parts?.words)
        assertEquals(1, parts?.start)
    }

    @Test fun tellsTheLettersOfKoreanAndJapaneseApart() {
        assertEquals(null, finds("학교", "<p>호구</p>"))
        assertEquals("학교", finds("학교", "<p>학교</p>")?.words)
        assertEquals(null, finds("かき", "<p>かぎ</p>"))
    }

    @Test fun readsEachChapterOneTimeAndStops() {
        var reads = 0
        val search = NovelSearch(3) { reads++; "<p>words</p>" }
        search.find("wor")
        search.find("word")
        assertEquals(3, reads)
        assertThrows(CancellationException::class.java) { search.find("words") { throw CancellationException() } }
    }
}
