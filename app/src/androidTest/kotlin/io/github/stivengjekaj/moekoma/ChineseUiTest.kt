package io.github.stivengjekaj.moekoma

import android.app.Application
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.ui.MoekomaRoot
import io.github.stivengjekaj.moekoma.ui.Words
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.UUID

/** The app in Simplified Chinese: the words of the screens, the values in a template, and the labels for TalkBack. */
@RunWith(AndroidJUnit4::class)
class ChineseUiTest {
    @get:Rule val compose = createComposeRule()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val root = File(app.cacheDir, "chinese-${UUID.randomUUID()}")

    @After fun backToEnglish() {
        Words.use(app, Locale.ENGLISH)
        root.deleteRecursively()
    }

    private fun show(locale: String) {
        val container = AppContainer(app, root)
        val book = Book(title = "Night Harbor", format = BookFormat.Comic, fileName = "Night", pageCount = 20, page = 2, lastRead = Instant.now())
        container.model.change { it.copy(books = it.books + book) }
        compose.setContent {
            val chinese = Configuration(LocalConfiguration.current).apply { setLocales(LocaleList.forLanguageTags(locale)) }
            CompositionLocalProvider(LocalConfiguration provides chinese) { MoekomaRoot(container) }
        }
    }

    @Test fun showsTheLibraryInChinese() {
        show("zh-CN")
        compose.onNodeWithText("阅读列表").assertIsDisplayed()
        compose.onNodeWithText("设置").assertIsDisplayed()
        // "Page 3 of 20" goes through a template, and the title of the book stays as it is.
        compose.onNodeWithText("第 3 页 / 共 20 页").assertIsDisplayed()
        compose.onAllNodesWithText("Night Harbor").onFirst().assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索书库").assertExists()
    }

    /** The app has no texts in Traditional Chinese. */
    @Test fun showsEnglishInTraditionalChinese() {
        show("zh-TW")
        compose.onNodeWithText("Read list").assertIsDisplayed()
        compose.onNodeWithText("Settings").assertIsDisplayed()
    }

    @Test fun cutsNoTextOfATab() {
        show("zh-Hans-CN")
        for (tab in listOf("书库", "发现", "搜索", "设置")) {
            compose.onAllNodesWithText(tab, useUnmergedTree = true).onFirst().performClick()
            compose.waitForIdle()
            val cut = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().filter { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                // Compose gives a fresh layout for this question, so the size of the node tells what the screen shows.
                // That layout can be wider than the node, so a centered line counts by its width and not by its right edge.
                layouts.any { layout ->
                    layout.multiParagraph.didExceedMaxLines || layout.multiParagraph.height > node.size.height + 1 ||
                        (0 until layout.lineCount).any { layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > node.size.width + 1 }
                }
            }
            // The title of a book is not a text of the app, and a cover can cut it.
            val texts = cut.map { it.config[SemanticsProperties.Text].joinToString() }.filter { Regex("\\p{IsHan}").containsMatchIn(it) }
            assertEquals("The cut texts of $tab", emptyList<String>(), texts)
        }
    }
}
