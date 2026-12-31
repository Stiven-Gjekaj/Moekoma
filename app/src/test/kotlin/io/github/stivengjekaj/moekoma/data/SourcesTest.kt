package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.ModelTest
import io.github.stivengjekaj.moekoma.chapters
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Test

/** The sources of the lists, and the books that come from them. */
class SourcesTest : ModelTest() {
    private val moved = OnlineDetails(OnlineSeries("n", "Tea"), chapters = chapters("new1", "new2", "new3"))

    @Test fun aCheckThatEndsAfterAMoveAddsNoChapterOfTheOldSource() {
        val old = FakeSource("old")
        val book = addSeries(install(old), 2)
        val target = install(FakeSource("new"))
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        old.onDetails = { asked.complete(Unit); answer.await(); OnlineDetails(it, chapters = chapters("c1", "c2", "c3")) }
        val check = container.scope.async { container.sources.refresh(book) }
        until("the question") { asked.isCompleted }
        main { container.sources.move(book, target, moved) }
        answer.complete(Unit)
        until("the end of the check") { check.isCompleted }
        val now = container.model.library.value.book(book.id)!!
        assertEquals("new", now.origin!!.source)
        assertEquals(listOf("new1", "new2", "new3"), container.model.novel(now)!!.chapters.map { it.remote })
    }

    @Test fun aChapterThatComesAfterAMoveLeavesNoFile() {
        val old = FakeSource("old", novels = true)
        val book = addSeries(install(old), 2)
        val target = install(FakeSource("new", novels = true))
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        old.onContent = { asked.complete(Unit); answer.await(); ChapterContent.Html("<p>old</p>") }
        val open = container.scope.async { runCatching { container.sources.chapterFile(book, 0) } }
        until("the question") { asked.isCompleted }
        main { container.sources.move(book, target, moved) }
        answer.complete(Unit)
        until("the end of the download") { open.isCompleted }
        assertEquals(emptySet<Int>(), container.downloads.downloaded(container.model.library.value.book(book.id)!!))
    }
}
