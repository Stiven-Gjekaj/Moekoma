package io.github.stivengjekaj.moekoma.ui

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.chapters
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.SearchHit
import io.github.stivengjekaj.moekoma.data.BrowserChecks
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
}
