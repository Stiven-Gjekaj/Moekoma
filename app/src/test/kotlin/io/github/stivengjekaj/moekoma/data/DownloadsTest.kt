package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.ModelTest
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Test

/** The queue of the downloads. */
class DownloadsTest : ModelTest() {
    @Test fun anErrorOfOneChapterDoesNotStopTheQueue() {
        val source = FakeSource("n", novels = true)
        val book = addSeries(install(source), 3)
        source.onContent = { if (it.id == "c1") throw NotImplementedError("An operation is not implemented.") else ChapterContent.Html("<p>text</p>") }
        container.downloads.downloadChapters(book)
        val run = container.scope.async { runCatching { container.downloads.run { _, _, _ -> } } }
        until("the end of the queue") { run.isCompleted }
        assertEquals(emptyList<Downloads.Job>(), container.downloads.state.value.queue)
        assertEquals(setOf(1, 2), container.downloads.downloaded(book))
        assertEquals(1, container.downloads.failedCount(book.id))
    }
}
