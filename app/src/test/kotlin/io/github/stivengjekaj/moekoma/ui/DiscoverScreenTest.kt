package io.github.stivengjekaj.moekoma.ui

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import org.junit.Test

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
}
