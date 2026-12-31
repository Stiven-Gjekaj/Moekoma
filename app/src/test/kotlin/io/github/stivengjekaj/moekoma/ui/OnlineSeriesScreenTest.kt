package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.chapters
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.DownloadQueue
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.SearchHit
import io.github.stivengjekaj.moekoma.data.BrowserChecks
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of a title. */
class OnlineSeriesScreenTest : ScreenTest() {
    private val series = OnlineSeries("1", "Tea")

    private fun route(vararg sources: String) = TitleRoute(sources.map { SearchHit(it, series) }, findOthers = false)

    @Test fun anErrorOfASourceShowsAFault() {
        val source = FakeSource("a")
        val made = install(source)
        source.onDetails = { throw StackOverflowError() }
        show { OnlineSeriesScreen(container, route(made.id), {}, {}) }
        waitFor("the fault") { has("The source did not answer") }
    }

    @Test fun aLoadThatStopsForABrowserCheckLeavesNoFault() {
        val source = FakeSource("a")
        val made = install(source)
        val calls = AtomicInteger()
        source.onDetails = {
            if (calls.incrementAndGet() == 1) withContext(Dispatchers.IO) { Thread.sleep(700); OnlineDetails(it) } else OnlineDetails(it, chapters = chapters("c1", "c2"))
        }
        show { OnlineSeriesScreen(container, route(made.id), {}, {}) }
        waitFor("the first call") { calls.get() == 1 }
        rule.runOnIdle { BrowserChecks.markPassed("other.test") }
        waitFor("the second call") { calls.get() >= 2 }
        rest(2_000)
        assertTrue(has("2 chapters"))
        assertFalse(has("The source did not answer"))
    }

    @Test fun aTitleOfASourceThatIsNotInstalledSaysSo() {
        show { OnlineSeriesScreen(container, route("gone"), {}, {}) }
        waitFor("the fault") { has("is not installed") }
    }

    private fun place(book: Book): String? {
        val now = container.model.library.value.book(book.id)!!
        return container.model.novel(now)!!.chapters[now.page].remote
    }

    @Test fun aTapOnAChapterThatTheBookDoesNotHaveOpensThatChapter() {
        val source = FakeSource("a")
        val made = install(source)
        source.onDetails = { OnlineDetails(it, chapters = chapters("c0", "c1", "c2", "c3")) }
        var read: UUID? = null
        show { OnlineSeriesScreen(container, route(made.id), { read = it }, {}) }
        waitFor("the chapters") { has("4 chapters") }
        // The book comes after the answer, and with fewer chapters.
        val book = runBlocking { container.sources.add(OnlineDetails(series, chapters = chapters("c1", "c2", "c3")), made, true) }
        rule.waitForIdle()
        rule.onAllNodesWithText("Chapter 0").onFirst().performClick()
        waitFor("the reader") { read != null }
        assertEquals("c0", place(book))
    }

    @Test fun theBookOfATitleGetsItsNewChaptersFromOneQuestion() {
        val source = FakeSource("a")
        val made = install(source)
        val calls = AtomicInteger()
        source.onDetails = { calls.incrementAndGet(); OnlineDetails(it, chapters = chapters("c1", "c2")) }
        val book = runBlocking { container.sources.add(OnlineDetails(series, chapters = chapters("c1")), made, true) }
        show { OnlineSeriesScreen(container, route(made.id), {}, {}) }
        waitFor("the new chapter") { container.model.library.value.book(book.id)!!.pageCount == 2 }
        rest(500)
        assertEquals(1, calls.get())
    }

    @Test fun theMarkOfThePlaceIsAtTheChapterThatTheUserReads() {
        val source = FakeSource("a")
        val made = install(source)
        source.onDetails = { OnlineDetails(it, chapters = chapters("c0", "c1", "c2", "c3")) }
        // The book gets the new first chapter at its end.
        val book = runBlocking { container.sources.add(OnlineDetails(series, chapters = chapters("c1", "c2", "c3")), made, true) }
        container.model.update(book.id) { it.read(chapter = 1, position = 0.5) }
        show { OnlineSeriesScreen(container, route(made.id), {}, {}) }
        waitFor("the chapters") { has("4 chapters") }
        rest(500)
        val row = rule.onNode(hasContentDescription("You read here")).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertTrue("$row", "Chapter 2" in row)
    }

    @Test fun aChapterThatDidNotDownloadShowsTheReason() {
        val source = FakeSource("a", novels = true)
        source.onDetails = { OnlineDetails(it, chapters = chapters("c1", "c2")) }
        source.onContent = { throw IOException("the server is off") }
        val made = install(source)
        val book = addSeries(made, 2, series = series.id, title = series.title)
        container.downloads.enqueue(listOf(DownloadQueue.Job(book.id, 1)))
        main { container.downloads.run { _, _, _ -> } }
        show { OnlineSeriesScreen(container, route(made.id), {}, {}) }
        waitFor("the reason") { has("the server is off") }
    }

    @Test fun theMarksOfTheChaptersStayWhenTheSourceChangesTheirMemo() {
        val source = FakeSource("a")
        val made = install(source)
        fun list(memo: Int) = chapters("c1", "c2", "c3").map { it.copy(id = it.id + "\n{\"v\":$memo}") }
        val book = runBlocking { container.sources.add(OnlineDetails(series, chapters = list(1)), made, true) }
        container.model.update(book.id) { it.read(chapter = 1, position = 0.0) }
        source.onDetails = { OnlineDetails(it, chapters = list(2)) }
        show { OnlineSeriesScreen(container, route(made.id), {}, {}) }
        waitFor("the chapters") { has("3 chapters") }
        rest(500)
        assertEquals(1, rule.onAllNodes(hasContentDescription("You read here"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
