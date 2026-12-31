package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.stivengjekaj.moekoma.core.Opds
import io.github.stivengjekaj.moekoma.core.OpdsPublication
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** The screens of an OPDS catalog, with a server on this machine. */
class CatalogScreensTest : ScreenTest() {
    private fun feed(title: String, entries: String, links: String = "") =
        """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><id>f</id><title>$title</title>$links$entries</feed>""".toByteArray()

    private fun entry(title: String, file: String = "/book.txt") =
        """<entry><id>$title</id><title>$title</title><link rel="http://opds-spec.org/acquisition" type="text/plain" href="$file"/></entry>"""

    private val searchLink = """<link rel="search" type="application/atom+xml" href="/search?q={searchTerms}"/>"""

    private fun open(base: String) {
        val link = SourceLink(id = list, url = "$base/feed", kind = SourceKind.Opds)
        show { OpdsFeedScreen(container, link, link.url, "Shelf", {}, {}) }
        waitFor("the feed") { has("First") }
    }

    private fun search(text: String) = rule.onNode(hasSetTextAction()).run {
        performTextReplacement(text)
        performImeAction()
    }

    @Test fun aNewSearchStopsTheSearchBeforeIt() {
        val slow = CountDownLatch(1)
        open(serve(
            "/feed" to { _ -> feed("Shelf", entry("First"), searchLink) },
            "/search" to { call ->
                if ("slow" in call.requestURI.query) slow.await()
                feed("Results", entry("Result ${call.requestURI.query}"))
            },
        ))
        search("slow")
        search("fast")
        waitFor("the results") { has("Result q=fast") }
        slow.countDown()
        rest(700)
        assertTrue(has("Result q=fast"))
        assertFalse(has("Result q=slow"))
    }

    @Test fun aFaultOfASearchShowsAndTheSearchRunsAgain() {
        val calls = AtomicInteger()
        open(serve(
            "/feed" to { _ -> feed("Shelf", entry("First"), searchLink) },
            "/search" to { _ -> if (calls.incrementAndGet() == 1) throw IOException() else feed("Results", entry("Tea")) },
        ))
        search("tea")
        waitFor("the fault") { has("The server answered 500.") }
        rule.onNode(hasSetTextAction()).assertExists()
        rule.onNodeWithText("Try again").performClick()
        waitFor("the results") { has("Tea") }
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        waitFor("the catalog") { has("First") }
    }

    @Test fun aFaultOfTheNextPageKeepsThePagesBeforeIt() {
        val calls = AtomicInteger()
        open(serve(
            "/feed" to { _ -> feed("Shelf", entry("First"), """<link rel="next" type="application/atom+xml" href="/more"/>""") },
            "/more" to { _ -> if (calls.incrementAndGet() == 1) throw IOException() else feed("Shelf", entry("Second")) },
        ))
        rule.onNodeWithText("Load more").performClick()
        waitFor("the fault") { has("The server answered 500.") }
        assertTrue(has("First"))
        rule.onNodeWithText("Try again").performClick()
        waitFor("the next page") { has("Second") }
        assertTrue(has("First"))
    }

    @Test fun aDownloadGoesOnWhenTheUserLeavesTheBook() {
        val asked = CountDownLatch(1)
        val go = CountDownLatch(1)
        val base = serve("/book.txt" to { _ -> asked.countDown(); go.await(); "Some text.".toByteArray() })
        val book = Opds.parse(feed("Shelf", entry("Tea")), "$base/feed").publications.single()
        val link = SourceLink(id = list, url = "$base/feed", kind = SourceKind.Opds)
        var visible by mutableStateOf(true)
        show { if (visible) PublicationScreen(container, link, book, {}, {}) }
        rule.onNodeWithText("Download").performClick()
        waitFor("the request") { asked.count == 0L }
        rule.runOnIdle { visible = false }
        pause(300)
        rule.runOnIdle { visible = true }
        waitFor("the state of the download") { has("Downloading") }
        go.countDown()
        until("the book") { container.model.library.value.books.any { it.title == "Tea" } }
        assertEquals(null, container.model.fault.value)
    }

    @Test fun aBookOfTheLibraryDoesNotDownloadAgain() {
        val calls = AtomicInteger()
        val base = serve("/book.txt" to { _ -> calls.incrementAndGet(); "Some text.".toByteArray() })
        val (tea, milk) = Opds.parse(feed("Shelf", entry("Tea") + entry("Milk")), "$base/feed").publications
        val link = SourceLink(id = list, url = "$base/feed", kind = SourceKind.Opds)
        var shown by mutableStateOf<OpdsPublication?>(tea)
        show { shown?.let { PublicationScreen(container, link, it, {}, {}) } }
        rule.onNodeWithText("Download").performClick()
        waitFor("the book") { has("In the library") }
        rule.runOnIdle { shown = null }
        rule.waitForIdle()
        rule.runOnIdle { shown = tea }
        rule.waitForIdle()
        assertTrue("The screen has ${texts()}", has("In the library"))
        assertEquals(1, calls.get())
        rule.runOnIdle { shown = null }
        rule.waitForIdle()
        rule.runOnIdle { shown = milk }
        rule.waitForIdle()
        assertTrue("A different entry with the same file can download.", has("Download"))
        rule.runOnIdle { shown = null; container.model.library.value.books.forEach(container.model::delete) }
        rule.waitForIdle()
        rule.runOnIdle { shown = tea }
        waitFor("the button") { has("Download") }
    }
}
