package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLink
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
}
