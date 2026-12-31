package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.height
import io.github.stivengjekaj.moekoma.ContinueReadingWidget
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.chapters
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookCategory
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.core.ChapterUpdate
import io.github.stivengjekaj.moekoma.core.HistoryEntry
import io.github.stivengjekaj.moekoma.core.Library
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/** The Library screen, and the screens that it opens. */
class LocalScreensTest : ScreenTest() {
    private fun add(book: Book): Book = book.also { container.model.change { library -> library.copy(books = library.books + it) } }

    private fun now(book: Book) = container.model.library.value.book(book.id)!!

    private fun tap(text: String) = rule.onAllNodes(hasText(text)).onFirst().performSemanticsAction(SemanticsActions.OnClick)

    private fun showLibrary(scale: Float = 1f) = show {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            LibraryScreen(container.model, container.settings, container.sources, container.downloads) {}
        }
    }

    /** The menu of a book in the read list. */
    private fun menu(title: String) {
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick) and hasAnyDescendant(hasText(title))).onFirst().performSemanticsAction(SemanticsActions.OnLongClick)
        waitFor("the menu") { has("Delete") }
    }

    private fun readingNovel() = add(Book(title = "Tea", format = BookFormat.Novel, fileName = "f", pageCount = 5, page = 2, position = 0.7))

    @Test
    fun theHistoryKeepsThePlaceInTheOpenChapter() {
        val book = readingNovel()
        container.model.change { it.copy(history = listOf(HistoryEntry(book = book.id, place = 2, date = Instant.now()), HistoryEntry(book = book.id, place = 1, date = Instant.now()))) }
        show { HistoryScreen(container.model, onRead = {}) {} }
        tap("Chapter 3")
        assertEquals(2 to 0.7, now(book).let { it.page to it.position })
        tap("Chapter 2")
        assertEquals(1 to 0.0, now(book).let { it.page to it.position })
    }

    @Test
    fun theUpdatesKeepThePlaceInTheOpenChapter() {
        val book = readingNovel()
        container.model.change { it.copy(updates = listOf(2, 4).map { place -> ChapterUpdate(book = book.id, chapter = place, found = Instant.now()) }) }
        show { UpdatesScreen(container.model, container.downloads, onRead = {}) {} }
        tap("Chapter 3")
        assertEquals(2 to 0.7, now(book).let { it.page to it.position })
        tap("Chapter 5")
        assertEquals(4 to 0.0, now(book).let { it.page to it.position })
    }

    @Test
    fun aDayHasTheFormOfItsLanguage() {
        val day = LocalDate.of(2026, 12, 31)
        assertEquals("Thursday, December 31", dayName(day, Locale.US))
        assertEquals("12月31日木曜日", dayName(day, Locale.JAPAN))
    }

    @Test
    fun onlyABookWithChaptersHasTrackInItsMenu() {
        for (format in listOf(BookFormat.Comic, BookFormat.Pdf, BookFormat.Novel, BookFormat.Series)) {
            add(Book(title = "Book $format", format = format, fileName = "f", pageCount = 5))
        }
        showLibrary()
        val tracked = BookFormat.entries.filter { format ->
            menu("Book $format")
            has("Track").also {
                tap("Mark as read")
                waitFor("the end of the menu") { !has("Delete") }
            }
        }
        assertEquals(listOf(BookFormat.Novel, BookFormat.Series).toSet(), tracked.toSet())
    }

    @Test
    fun aDeletedCategoryShowsAllBooks() {
        val category = BookCategory(name = "Evening")
        container.model.change { it.copy(categories = listOf(category)) }
        add(Book(title = "Coffee", format = BookFormat.Novel, fileName = "f", pageCount = 5, categories = listOf(category.id)))
        add(Book(title = "Tea", format = BookFormat.Novel, fileName = "f", pageCount = 5))
        showLibrary()
        tap("Evening")
        waitFor("the books of the category") { !has("Tea") }
        container.model.change { library -> library.copy(categories = emptyList(), books = library.books.map { it.copy(categories = emptyList()) }) }
        waitFor("all books") { has("Tea") && has("Coffee") }
    }

    /** Only the native graphics measure the width of a text. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun theCardOfContinueReadingGrowsWithTheText() {
        add(Book(title = "The long evening of the tea house at the sea", format = BookFormat.Comic, fileName = "f", pageCount = 20, page = 2, lastRead = Instant.now()))
        showLibrary(scale = 2f)
        fun height(text: String) = rule.onNode(hasText(text), useUnmergedTree = true).getUnclippedBoundsInRoot().height
        // A line of bodySmall has at least its font size of 12 sp.
        assertTrue("The place has a height of ${height("Page 3 of 20")}.", height("Page 3 of 20").value >= 24f)
    }

    private fun slowSource(id: String, gate: CompletableDeferred<Unit>?, count: Int = 1) = FakeSource(id).also { source ->
        source.onSearch = { _, _ -> gate?.await(); OnlinePage(listOf(OnlineSeries("$id-1", "Tea")), false) }
        source.onDetails = { OnlineDetails(it, chapters = chapters(*Array(count) { n -> "c${n + 1}" })) }
    }

    private fun choose(source: String) {
        tap(if (has("Choose a source")) "Choose a source" else "first")
        waitFor("the sources") { has(source) }
        rule.onAllNodes(hasText(source)).let { it[it.fetchSemanticsNodes().size - 1] }.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun aNewSourceStopsTheSearchForTheTitles() {
        val gate = CompletableDeferred<Unit>()
        val old = install(FakeSource("old"))
        install(slowSource("first", gate))
        install(slowSource("second", null, count = 2))
        addSeries(old, 1)
        show { MoveBooksScreen(container) {} }
        tap("Tea")
        choose("first")
        tap("Find the titles")
        waitFor("the search") { has("Searching") }
        choose("second")
        gate.complete(Unit)
        rest(500)
        assertFalse("The matches of the first source show: ${texts()}", has("Matches"))
        tap("Find the titles")
        waitFor("the matches of the second source") { has("Tea · 2 chapters") }
    }

    @Test
    fun aTitleWithNoChaptersIsNoMatch() {
        val old = install(FakeSource("old"))
        install(slowSource("first", null, count = 0))
        addSeries(old, 1)
        show { MoveBooksScreen(container) {} }
        tap("Tea")
        choose("first")
        tap("Find the titles")
        waitFor("the matches") { has("Matches") }
        assertTrue("${texts()}", has("Not found in this source"))
    }

    @Test
    fun oneChapterHasASingular() {
        val old = install(FakeSource("old"))
        install(slowSource("first", null))
        addSeries(old, 1)
        show { MoveBooksScreen(container) {} }
        tap("Tea")
        choose("first")
        tap("Find the titles")
        waitFor("the matches") { has("Matches") }
        assertTrue("${texts()}", "Tea · 1 chapter" in texts())
    }

    @Test
    fun theSheetOfATrackerScrolls() {
        val book = readingNovel()
        show { TrackSheet(container, book.id) {} }
        assertTrue(rule.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText("Track"))).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theWidgetDrawsAgainWhenABookGetsANewChapter() {
        val book = Book(title = "Tea", format = BookFormat.Novel, fileName = "f", pageCount = 5, page = 2, lastRead = Instant.now())
        assertNotEquals(ContinueReadingWidget.shown(Library(books = listOf(book))), ContinueReadingWidget.shown(Library(books = listOf(book.copy(pageCount = 6)))))
    }
}
