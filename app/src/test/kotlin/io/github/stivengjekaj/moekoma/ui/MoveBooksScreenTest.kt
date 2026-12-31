package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.chapters
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.OnlineChapter
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The move of many books to another source. */
class MoveBooksScreenTest : ScreenTest() {
    private fun books(source: FakeSource, count: Int): List<Book> {
        val made = install(source)
        val books = (1..count).map { n ->
            runBlocking { container.sources.add(OnlineDetails(OnlineSeries("s$n", "Tea $n"), chapters = chapters("c1")), made, true) }
        }
        for (book in books) File(container.model.folder(book), container.model.novel(book)!!.chapters[0].path).apply { parentFile!!.mkdirs(); writeText("<p>x</p>") }
        return books
    }

    private fun now(book: Book) = container.model.library.value.book(book.id)!!

    private val button = hasText("Move ", substring = true) and hasClickAction()

    private fun findTitles(count: Int, source: String) {
        (1..count).forEach { rule.onNodeWithText("Tea $it").performClick() }
        rule.onNodeWithText("Choose a source").performClick()
        rule.onNodeWithText(source).performClick()
        rule.onNodeWithText("Find the titles").performClick()
    }

    @Test fun aMoveGoesOnWhenTheUserLeavesTheScreen() {
        val books = books(FakeSource("old", novels = true), 3)
        val new = FakeSource("new", novels = true)
        install(new)
        new.onPopular = { OnlinePage((1..3).map { OnlineSeries("n$it", "Tea $it") }, false) }
        val many = (1..40_000).map { OnlineChapter("n$it", "Chapter $it", it.toDouble()) }
        new.onDetails = { OnlineDetails(it, chapters = many) }
        var visible by mutableStateOf(true)
        show { if (visible) MoveBooksScreen(container) { } }
        findTitles(3, "new")
        waitFor("the matches") { rule.onAllNodes(button).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(button).performClick()
        rule.runOnIdle { visible = false }
        until("the moves") { books.all { now(it).origin!!.source == "new" } }
        assertEquals(null, container.model.fault.value)
    }

    @Test fun aTitleWithNoChaptersIsNoMatch() {
        books(FakeSource("old", novels = true), 1)
        val new = FakeSource("new", novels = true)
        install(new)
        new.onPopular = { OnlinePage(listOf(OnlineSeries("n1", "Tea 1")), false) }
        new.onDetails = { OnlineDetails(it) }
        show { MoveBooksScreen(container) { } }
        findTitles(1, "new")
        waitFor("the answer") { has("Not found in this source") }
    }

    @Test fun aSearchForTheOldTargetShowsNoMatch() {
        books(FakeSource("old", novels = true), 1)
        val slow = FakeSource("slow", novels = true)
        val other = FakeSource("other", novels = true)
        install(slow)
        install(other)
        val answer = CompletableDeferred<Unit>()
        slow.onPopular = { answer.await(); OnlinePage(listOf(OnlineSeries("n1", "Tea 1")), false) }
        slow.onDetails = { OnlineDetails(it, chapters = chapters("c1", "c2")) }
        show { MoveBooksScreen(container) { } }
        findTitles(1, "slow")
        waitFor("the search") { has("Searching") }
        rule.onNode(hasText("slow") and hasClickAction()).performClick()
        rule.onNode(hasText("other") and hasClickAction()).performClick()
        answer.complete(Unit)
        rest(300)
        assertFalse(has("2 chapters"))
        assertFalse(has("Searching"))
        assertTrue(has("Find the titles"))
    }
}
