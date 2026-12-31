package io.github.stivengjekaj.moekoma.ui

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.SearchHit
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
}
