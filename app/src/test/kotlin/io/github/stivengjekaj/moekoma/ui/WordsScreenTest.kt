package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.core.SourceForm
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** The language of the device changes while a screen is open. */
class WordsScreenTest : ScreenTest() {
    @After fun english() { Words.use(container.app, Locale.ENGLISH) }

    /** It has no values, so Compose draws it again only when a state that it reads changes. */
    @Composable private fun Page() = Text("Settings")

    @Test fun anOpenScreenGetsTheWordsOfTheNewLanguage() {
        var language by mutableStateOf(Locale.ENGLISH)
        show {
            // MoekomaRoot sets the language in this way.
            remember(language) { Words.use(container.app, language) }
            Page()
        }
        waitFor("the English word") { has("Settings") }
        rule.runOnUiThread { language = Locale.JAPAN }
        waitFor("the Japanese word", 3_000) { has("設定") }
        rule.runOnUiThread { language = Locale.SIMPLIFIED_CHINESE }
        waitFor("the Chinese word", 3_000) { has("设置") }
    }

    /** The locale of a device names its country, and only sometimes its script. */
    @Test fun aDeviceInSimplifiedChineseGetsChinese() {
        fun word(locale: String): String {
            Words.use(container.app, Locale.forLanguageTag(locale))
            return tr("Settings")
        }
        for (locale in listOf("zh", "zh-CN", "zh-SG", "zh-Hans", "zh-Hans-CN", "zh-Hans-HK")) assertEquals(locale, "设置", word(locale))
        for (locale in listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant", "zh-Hant-TW", "zh-Hant-CN")) assertEquals(locale, "Settings", word(locale))
    }

    /** TalkBack says what a tap does. These words are not on the screen. */
    @Test fun theLabelsOfATapHaveTheWordsOfTheLanguage() {
        container.model.change { it.copy(books = listOf(Book(title = "Tea", format = BookFormat.Novel, fileName = "f", pageCount = 5))) }
        Words.use(container.app, Locale.JAPAN)
        show { LibraryScreen(container.model, container.settings, container.sources, container.downloads) {} }
        val book = SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
        waitFor("the book") { rule.onAllNodes(book).fetchSemanticsNodes().isNotEmpty() }
        val actions = rule.onAllNodes(book).onFirst().fetchSemanticsNode().config
        assertEquals(listOf("読む", "メニューを開く"), listOf(actions[SemanticsActions.OnClick].label, actions[SemanticsActions.OnLongClick].label))
    }

    @Test fun theButtonsOfANumberNameTheNumber() {
        val row = SourceForm.Row("1", "stepperRow", "Pages", number = 3.0)
        val made = install(object : FakeSource("a") {
            override suspend fun settingsForm() = SourceForm("root", sections = listOf(SourceForm.Section("s", rows = listOf(row))))
        })
        Words.use(container.app, Locale.JAPAN)
        show { SourceFormScreen(container, made, ROOT_FORM, "Settings", {}, {}) }
        waitFor("the number") { has("Pages") }
        rule.onNodeWithContentDescription("Pages を減らす").assertExists()
        rule.onNodeWithContentDescription("Pages を増やす").assertExists()
    }
}
