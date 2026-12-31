package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.SourceInfo
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.OptionValue
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.core.SourceOption
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun tryAgainAsksForThePageThatFailedAndKeepsTheOthers() {
        val source = FakeSource("a")
        val made = install(source)
        val asked = Collections.synchronizedList(mutableListOf<Int>())
        source.onPopular = { page ->
            asked += page
            if (page == 2 && asked.count { it == 2 } == 1) throw IOException("a short fault")
            OnlinePage(listOf(OnlineSeries("p$page", "Title $page")), true)
        }
        show { OnlineSourceScreen(container, made, {}, {}, {}) }
        waitFor("page 1") { has("Title 1") }
        rule.onNodeWithText("Load more").performClick()
        waitFor("the fault") { has("Try again") }
        assertTrue(has("Title 1"))
        assertFalse(has("Load more"))
        rule.onNodeWithText("Try again").performClick()
        waitFor("page 2") { has("Title 2") }
        assertTrue(has("Title 1"))
        assertEquals(listOf(1, 2, 2), asked.toList())
    }

    @Test fun backFromATitleShowsTheSamePagesAndTheSameSearch() {
        val source = FakeSource("a")
        val made = install(source)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        source.onSearch = { query, page ->
            asked += "$query $page"
            OnlinePage(listOf(OnlineSeries("p$page", "Title $page")), page < 3)
        }
        var stack by mutableStateOf(listOf<SettingsRoute>(SettingsRoute.Source(made)))
        show { SettingsScreen(container, null, stack, { stack = it }, {}, {}) }
        waitFor("the field") { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).run { performTextReplacement("tea"); performImeAction() }
        waitFor("page 1") { has("Title 1") }
        rule.onNodeWithText("Load more").performClick()
        waitFor("page 2") { has("Title 2") }
        rule.onNodeWithText("Title 2").performClick()
        waitFor("the title page") { stack.size == 2 }
        rule.runOnIdle { stack = stack.dropLast(1) }
        rest(300)
        assertTrue(has("Title 1") && has("Title 2") && has("tea"))
        assertEquals(listOf("tea 1", "tea 2"), asked.toList())
    }

    @Test fun anInstallGoesOnWhenTheUserLeavesTheList() {
        val asked = CountDownLatch(1)
        val go = CountDownLatch(1)
        lateinit var base: String
        base = serve(
            "/list.json" to { _ -> """[{"id":"quiet","name":"Quiet","site":"http://x.test/","lang":"English","version":"1.0.0","url":"$base/c.js","iconUrl":""}]""".toByteArray() },
            "/c.js" to { _ -> asked.countDown(); go.await(); "module.exports = {}".toByteArray() },
        )
        val link = SourceLink(id = list, url = "$base/list.json", kind = SourceKind.LnReader)
        container.model.change { it.copy(sources = listOf(link)) }
        var visible by mutableStateOf(true)
        show { if (visible) SourceListScreen(container, link) {} }
        waitFor("the source") { has("Quiet") }
        rule.onNodeWithText("Install").performClick()
        waitFor("the request") { asked.count == 0L }
        visible = false
        waitFor("the end of the screen") { texts().isEmpty() }
        go.countDown()
        until("the source in the library") { container.model.library.value.installed.any { it.info.id == "quiet" } }
        assertEquals(null, container.model.fault.value)
    }

    @Test fun aRowShowsTheInstalledVersionAndUpdatesIt() {
        lateinit var base: String
        base = serve(
            "/list.json" to { _ -> """[{"id":"quiet","name":"Quiet","site":"http://x.test/","lang":"English","version":"1.0.1","url":"$base/c.js","iconUrl":""}]""".toByteArray() },
            "/c.js" to { _ -> "exports.default = { id: 'quiet', name: 'Quiet', site: 'http://x.test/', version: '1.0.1', popularNovels: async () => [] }".toByteArray() },
        )
        val link = SourceLink(id = list, url = "$base/list.json", kind = SourceKind.LnReader)
        val info = SourceInfo("quiet", "Quiet", "English", "1.0.0", code = "$base/c.js", novels = true)
        container.model.change { it.copy(sources = listOf(link), installed = listOf(InstalledSource(list, info))) }
        show { SourceListScreen(container, link) {} }
        waitFor("the new version") { has("Version 1.0.1 is available") }
        assertTrue(has("Version 1.0.0") && has("Remove"))
        rule.onNodeWithText("Update").performClick()
        waitFor("the end of the update") { container.model.fault.value != null || texts().none { it == "Update" } && has("Remove") }
        assertEquals(null, container.model.fault.value)
        assertEquals(listOf("1.0.1"), container.model.library.value.installed.map { it.info.version })
        assertTrue(!has("is available"))
    }

    @Test fun aListThatDidNotLoadLoadsAgain() {
        val calls = AtomicInteger()
        val row = """{"id":"quiet","name":"Quiet","site":"http://x.test/","lang":"English","version":"1.0.0","url":"http://127.0.0.1:9/c.js","iconUrl":""}"""
        val base = serve("/list.json" to { _ -> if (calls.incrementAndGet() == 1) throw IOException() else "[$row]".toByteArray() })
        show { SourceListScreen(container, SourceLink(id = list, url = "$base/list.json", kind = SourceKind.LnReader)) {} }
        waitFor("the fault") { has("The list did not load") }
        rule.onNodeWithText("Try again").performClick()
        waitFor("the source") { has("Quiet") }
    }

    @Test fun aListWithNoKnownKindInstallsItsSourcesAndOpens() {
        lateinit var base: String
        base = serve(
            "/plugins" to { _ -> """[{"id":"quiet","name":"Quiet","site":"http://x.test/","lang":"English","version":"1.0.0","url":"$base/c.js","iconUrl":""}]""".toByteArray() },
            "/c.js" to { _ -> "module.exports = {}".toByteArray() },
        )
        val link = SourceLink(id = list, url = "$base/plugins")
        container.model.change { it.copy(sources = listOf(link)) }
        var opened: SettingsRoute? = null
        show { DetectScreen(container, link, { opened = it }, {}) }
        until("the list") { opened == SettingsRoute.SourceList(link.copy(kind = SourceKind.LnReader)) }
        until("the source") { container.model.library.value.installed.any { it.info.id == "quiet" } }
    }

    @Test fun aPaperbackRepositoryCanBeAFolder() {
        val base = serve(
            "/repo/versioning.json" to { _ -> """{"repository":{"name":"Ink"},"sources":[{"id":"One","name":"One","language":"en","capabilities":65}]}""".toByteArray() },
            "/repo/One/index.js" to { _ -> "var source = {}".toByteArray() },
        )
        val link = SourceLink(id = list, url = "$base/repo")
        container.model.change { it.copy(sources = listOf(link)) }
        var opened: SettingsRoute? = null
        show { DetectScreen(container, link, { opened = it }, {}) }
        until("the list") { opened == SettingsRoute.SourceList(link.copy(kind = SourceKind.Paperback)) }
        until("the source") { container.model.library.value.installed.any { it.info.id == "One" } }
    }

    @Test fun aUrlWithNoAnswerShowsItsOwnFault() {
        val base = serve("/repo" to { _ -> throw IOException("off") })
        val link = SourceLink(id = list, url = "$base/repo")
        container.model.change { it.copy(sources = listOf(link)) }
        show { DetectScreen(container, link, {}, {}) }
        waitFor("the fault") { has("The server answered 500.") }
    }
}
