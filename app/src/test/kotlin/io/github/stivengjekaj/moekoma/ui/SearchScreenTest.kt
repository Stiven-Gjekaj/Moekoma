package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException

/** The search in all sources. */
class SearchScreenTest : ScreenTest() {
    private val tea = OnlinePage(listOf(OnlineSeries("s", "Tea House")), false)

    @Test fun aSearchThatNoSourceAnswersSaysSoAndSearchesAgain() {
        val source = FakeSource("a")
        install(source)
        source.onSearch = { _, _ -> throw IOException("the server is off") }
        val model = SearchModel(container, container.scope)
        show { SearchScreen(container, model, {}, {}) }
        rule.runOnIdle { model.text = "tea"; model.search() }
        waitFor("the fault") { has("1 of 1 sources did not answer.") }
        assertFalse(has("Nothing found"))
        source.onSearch = { _, _ -> tea }
        rule.onNodeWithText("Try again").performClick()
        waitFor("the title") { has("Tea House") }
        assertFalse(has("did not answer"))
    }

    @Test fun theSameSearchAgainTakesNoAnswerOfTheSearchBeforeIt() {
        val source = FakeSource("a")
        install(source)
        var calls = 0
        source.onSearch = { _, _ -> if (calls++ == 0) withContext(Dispatchers.IO) { awaitCancellation() } else tea }
        val model = SearchModel(container, container.scope)
        model.text = "tea"
        model.search()
        until("the first question") { calls == 1 }
        model.search()
        until("the end of the search") { !model.searching }
        pause(200)
        assertEquals(1, model.answered)
        assertEquals(0, model.failed)
        assertEquals(1, model.groups.size)
    }
}
