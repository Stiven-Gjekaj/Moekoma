package io.github.stivengjekaj.moekoma.ui

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.OptionValue
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.core.SourceOption
import org.junit.Test

/** The lists of one source, and the sources of one list. */
class OnlineSourceScreenTest : ScreenTest() {
    @Test fun aPageShowsItsSeries() {
        val source = FakeSource("a")
        val made = install(source)
        source.onPopular = { OnlinePage(listOf(OnlineSeries("1", "Tea"), OnlineSeries("2", "Cake")), false) }
        show { OnlineSourceScreen(container, made, {}, {}, {}) }
        waitFor("the two series") { has("Tea") && has("Cake") }
    }

    @Test fun aSeriesThatComesTwoTimesInOnePageShows() {
        val source = FakeSource("a")
        val made = install(source)
        source.onPopular = { OnlinePage(listOf(OnlineSeries("1", "Tea"), OnlineSeries("1", "Tea")), false) }
        show { OnlineSourceScreen(container, made, {}, {}, {}) }
        waitFor("the series") { has("Tea") }
    }

    @Test fun aSourceThatComesTwoTimesInOneListShows() {
        val row = """{"id":"quiet","name":"Quiet","site":"http://x.test/","lang":"English","version":"1.0.0","url":"http://127.0.0.1:9/c.js","iconUrl":""}"""
        val base = serve("/list.json" to { _ -> "[$row,$row]".toByteArray() })
        show { SourceListScreen(container, SourceLink(id = list, url = "$base/list.json", kind = SourceKind.LnReader)) {} }
        waitFor("the source") { has("Quiet") }
    }

    @Test fun anErrorOfASourceShowsAFault() {
        val source = FakeSource("a")
        val made = install(source)
        source.onPopular = { throw NotImplementedError("An operation is not implemented.") }
        show { OnlineSourceScreen(container, made, {}, {}, {}) }
        waitFor("the fault") { has("The source did not answer") }
    }

    @Test fun twoFiltersWithTheSameIdShow() {
        val option = SourceOption("genre", "Genre", SourceOption.Kind.Toggle, OptionValue.Toggle(false))
        show { FilterSheet(listOf(option, option.copy(title = "Other genre")), emptyMap()) {} }
        waitFor("the second filter") { has("Other genre") }
    }
}
