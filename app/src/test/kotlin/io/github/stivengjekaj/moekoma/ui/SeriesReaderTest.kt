package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.Novel
import io.github.stivengjekaj.moekoma.data.BrowserChecks
import io.github.stivengjekaj.moekoma.data.ChapterContent
import io.github.stivengjekaj.moekoma.data.RemoteImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/** The reader of a series, with a source that the test makes. */
@Config(qualifiers = "w400dp-h800dp")
class SeriesReaderTest : ScreenTest() {
    private val source = FakeSource("series")
    private var closed = 0

    private fun pages(count: Int) = ChapterContent.Pages(List(count) { RemoteImage.cover("series", "http://127.0.0.1:9/$it.png") })

    private fun open(chapters: Int, place: (Book) -> Book = { it }): Book {
        val book = addSeries(install(source), chapters)
        container.model.update(book.id, place)
        show { SeriesReaderScreen(container, book.id) { closed++ } }
        return book
    }

    private fun now(book: Book) = container.model.library.value.book(book.id)!!

    private fun tap(text: String) = rule.onNode(hasText(text)).performSemanticsAction(SemanticsActions.OnClick)

    private fun back() {
        val dispatcher = rule.activity.onBackPressedDispatcher
        assertTrue("The reader takes Back.", dispatcher.hasEnabledCallbacks())
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun chooseInTheList(title: String) {
        rule.onNode(hasContentDescription("Chapters")).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the list") { has("Title or number") }
        tap(title)
        rule.waitForIdle()
    }

    @Test
    fun backClosesTheReaderWhileAChapterLoadsAndAfterAFault() {
        val gate = CompletableDeferred<Unit>()
        source.onContent = { gate.await(); throw IllegalStateException("The site is down.") }
        open(2)
        rest(200)
        back()
        assertEquals(1, closed)
        gate.complete(Unit)
        waitFor("the fault") { has("The site is down.") }
        back()
        assertEquals(2, closed)
    }

    /** The book already has the place, so the reader opens at it, also after "Try again". */
    @Test
    fun opensAtThePlaceAfterTryAgain() {
        var broken = true
        source.onContent = { if (broken) throw IllegalStateException("The site is down.") else pages(5) }
        val book = open(2) { it.copy(position = 0.5) }
        waitFor("the fault") { has("The site is down.") }
        assertEquals(null, now(book).lastRead)
        broken = false
        tap("Try again")
        waitFor("the third page") { has("3 of 5") }
        assertEquals(0.5, now(book).position, 0.0)
        assertNotNull(now(book).lastRead)
    }

    /** Some sources do not stop at once. After a browser check, the reader loads the chapter again. */
    @Test
    fun aLoadThatStoppedShowsNoFaultForTheNextLoad() {
        val gate = CountDownLatch(1)
        var loads = 0
        source.onContent = { if (loads++ == 0) withContext(Dispatchers.IO) { gate.await() }; pages(2) }
        open(1)
        rest(200)
        rule.runOnUiThread { BrowserChecks.markPassed("example.com") }
        waitFor("the pages") { has("1 of 2") }
        gate.countDown()
        rest(300)
        assertEquals(2, loads)
        assertTrue("The stopped load gave a fault: ${texts()}", has("1 of 2"))
    }

    @Test
    fun theNextChapterStartsAtItsStartWhenItDoesNotLoad() {
        source.onContent = { if (it.id == "c2") throw IllegalStateException("The site is down.") else pages(3) }
        val book = open(2) { it.copy(position = 1.0) }
        waitFor("the last page") { has("3 of 3") }
        tap("Next chapter")
        waitFor("the fault") { has("The site is down.") }
        assertEquals(1, now(book).page)
        assertEquals(0.0, now(book).position, 0.0)
        assertEquals("The user did not read the last chapter.", false, now(book).finished)
    }

    @Test
    fun theOpenChapterInTheListOpensAtItsStart() {
        source.onContent = { pages(3) }
        val book = open(2) { it.copy(position = 1.0) }
        waitFor("the last page") { has("3 of 3") }
        chooseInTheList("Chapter 1")
        waitFor("the first page") { has("1 of 3") }
        assertEquals(0.0, now(book).position, 0.0)
    }

    @Test
    fun theReaderStaysAtItsChapterWhenANewChapterComesBeforeIt() {
        val asked = mutableListOf<String>()
        source.onContent = { asked += it.id; pages(3) }
        val book = open(2) { it.copy(page = 1, position = 1.0) }
        waitFor("the last page") { has("3 of 3") }
        val folder = container.model.folder(book)
        val old = Novel.load(folder)
        old.copy(chapters = listOf(Novel.Chapter("Chapter 0", "chapters/00003.html", "c0")) + old.chapters).save(folder)
        rule.runOnUiThread { container.model.update(book.id) { it.copy(pageCount = 3, page = 2) } }
        rest(300)
        assertTrue(texts().toString(), has("Chapter 2"))
        assertTrue(has("3 of 3"))
        tap("Previous chapter")
        waitFor("the chapter before it") { has("1 of 3") }
        assertEquals(1, now(book).page)
        assertEquals(listOf("c2", "c1"), asked)
    }
}
