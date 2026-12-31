package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.data.BrowserChecks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** The titles that Discover shows. */
class DiscoverScreenTest : ScreenTest() {
    @Test fun aSeriesThatComesTwoTimesInOnePageShows() {
        for (id in listOf("a", "b")) {
            val source = FakeSource(id)
            install(source)
            source.onPopular = { OnlinePage(listOf(OnlineSeries("1", "Tea $id"), OnlineSeries("1", "Tea $id")), false) }
        }
        show { DiscoverScreen(container, {}, {}) }
        waitFor("the row of each source") { has("Popular on a") && has("Popular on b") }
    }

    @Test fun aLoadWithNoAnswerShowsTheTitlesAndTheFault() {
        val source = FakeSource("a")
        install(source)
        source.onPopular = { OnlinePage(listOf(OnlineSeries("1", "Tea")), false) }
        show { DiscoverScreen(container, {}, {}) }
        waitFor("the title") { has("Popular comics") }
        source.onPopular = { throw java.io.IOException("no network") }
        container.discover.load(force = true)
        waitFor("the fault") { has("No source answered") && has("Try again") }
        assertTrue(has("Popular comics"))
    }

    @Test fun aPassedCheckAsksTheSourcesOneTimeAndNotAtEachVisit() {
        val source = FakeSource("a")
        install(source)
        val calls = AtomicInteger()
        source.onPopular = { calls.incrementAndGet(); OnlinePage(listOf(OnlineSeries("1", "Tea")), false) }
        var visible by mutableStateOf(true)
        show { if (visible) DiscoverScreen(container, {}, {}) }
        waitFor("the title") { has("Popular comics") && !container.discover.loading.value }
        BrowserChecks.markPassed("other.test")
        waitFor("the second question") { calls.get() == 2 && !container.discover.loading.value }
        repeat(3) {
            visible = false
            waitFor("the end of the screen") { texts().isEmpty() }
            visible = true
            waitFor("the screen") { has("Popular comics") }
            rest(200)
        }
        assertEquals(2, calls.get())
    }
}
