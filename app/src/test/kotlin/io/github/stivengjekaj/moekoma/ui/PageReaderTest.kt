package io.github.stivengjekaj.moekoma.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import io.github.stivengjekaj.moekoma.VolumeKeys
import io.github.stivengjekaj.moekoma.core.ReadingMode
import io.github.stivengjekaj.moekoma.data.PageLayout
import io.github.stivengjekaj.moekoma.data.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The reader of pages, with files that the test makes. */
@Config(qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageReaderTest : ScreenTest() {
    /** Each page that the reader reported. */
    private val reported = mutableStateListOf<Int>()

    private fun image(name: String, width: Int = 60, height: Int = 90): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        return File(temp.root, "$name.png").apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    /** Opens a reader. A wide screen shows two pages side by side. */
    private fun open(pages: List<Any>, mode: ReadingMode, wide: Boolean = false, start: Int = 0) {
        show {
            val config = android.content.res.Configuration(LocalConfiguration.current).apply { if (wide) { screenWidthDp = 900; screenHeightDp = 420 } }
            CompositionLocalProvider(LocalConfiguration provides config) {
                PageReader("Book", pages, start, mode, Preferences(layout = PageLayout()), { reported += it }, {}, {})
            }
        }
        waitFor("the first page") { reported.isNotEmpty() }
    }

    private fun files(count: Int) = (1..count).map { image("p$it") }

    private fun key(forward: Boolean = true) {
        rule.runOnUiThread { VolumeKeys.handler!!(forward) }
        rule.waitForIdle()
    }

    private fun loaded(page: Int) = rule.onAllNodes(hasContentDescription("Page $page")).fetchSemanticsNodes()
        .any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Loaded" }

    @Test
    fun theEndOfAVerticalComicIsItsLastPage() {
        open(files(4), ReadingMode.Vertical)
        assertEquals(listOf(0), reported)
        repeat(8) { rule.onRoot().performTouchInput { swipeUp() }; rule.waitForIdle() }
        assertEquals(3, reported.last())
        // The slider can go back.
        rule.onNodeWithContentDescription("Page").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        rule.waitForIdle()
        assertEquals(0, reported.last())
    }

    @Test
    fun theLastPairIsTheEndOfTheBook() {
        open(files(5), ReadingMode.LeftToRight, wide = true)
        waitFor("the pages") { has("1 of 5") }
        key()
        assertEquals(1, reported.last())
        key()
        waitFor("the last pair") { has("4-5 of 5") }
        assertEquals(4, reported.last())
        key(forward = false)
        assertEquals(1, reported.last())
    }

    /** The last page is wide, so it is alone, and the page before it is not the end of the book. */
    @Test
    fun thePageBeforeAWideLastPageIsNotTheEnd() {
        open(files(4) + image("wide", 90, 60), ReadingMode.LeftToRight, wide = true, start = 3)
        waitFor("the page") { has("4 of 5") }
        rest(300)
        assertEquals(setOf(3), reported.toSet())
    }

    private fun swipesAfterAKey(zoom: Boolean): List<Int> {
        open(files(6), ReadingMode.LeftToRight)
        waitFor("page 1") { loaded(1) }
        if (zoom) rule.onNodeWithContentDescription("Page 1").performTouchInput { doubleClick(center) }
        rule.waitForIdle()
        key()
        val pages = mutableListOf(reported.last())
        repeat(3) { rule.onRoot().performTouchInput { swipeLeft() }; rule.waitForIdle(); pages += reported.last() }
        return pages
    }

    @Test fun aSwipeTurnsThePageAfterAKey() = assertEquals(listOf(1, 2, 3, 4), swipesAfterAKey(zoom = false))

    @Test fun aSwipeTurnsThePageAfterAZoomAndAKey() = assertEquals(listOf(1, 2, 3, 4), swipesAfterAKey(zoom = true))

    @Test
    fun theSliderOpensThePageThatItShows() {
        open(files(1).let { one -> List(42) { one[0] } }, ReadingMode.LeftToRight)
        val asked = listOf(1, 2, 4, 5, 8, 16, 32, 41)
        val opened = asked.map { page ->
            rule.onNodeWithContentDescription("Page").performSemanticsAction(SemanticsActions.SetProgress) { it(page.toFloat()) }
            rule.waitForIdle()
            reported.last()
        }
        assertEquals(asked, opened)
    }

    private fun faultWithTryAgain(mode: ReadingMode) {
        val image = image("remote").readBytes()
        var broken = true
        val address = serve("/" to { if (broken) throw IllegalStateException() else image })
        open(listOf(RemotePage("$address/1.png")), mode)
        waitFor("the fault") { has("The page did not load") }
        broken = false
        rule.onNode(hasText("Try again")).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("the page") { !has("The page did not load") }
        rest(500)
        assertTrue(!has("The page did not load"))
    }

    @Test fun aPageThatDidNotLoadHasTryAgain() = faultWithTryAgain(ReadingMode.LeftToRight)

    @Test fun aPageThatDidNotLoadHasTryAgainInTheVerticalReader() = faultWithTryAgain(ReadingMode.Vertical)
}
