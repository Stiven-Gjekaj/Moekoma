package io.github.stivengjekaj.moekoma.data

import androidx.work.WorkManager
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.ModelTest
import io.github.stivengjekaj.moekoma.core.DownloadQueue
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
        assertEquals(emptyList<DownloadQueue.Job>(), container.downloads.state.value.queue.jobs)
        assertEquals(setOf(1, 2), container.downloads.downloaded(book))
        assertEquals(1, container.downloads.failedCount(book.id))
    }

    @Test fun aDownloadOfAllChaptersAfterARemoveGetsAllChapters() {
        val source = FakeSource("n", novels = true)
        val book = addSeries(install(source), 3)
        val end = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        // The first call obeys the cancel, and it ends a moment later, as a call on another thread does.
        source.onContent = {
            if (calls.incrementAndGet() == 1) try { awaitCancellation() } finally { withContext(NonCancellable) { end.await() } }
            ChapterContent.Html("<p>${it.id}</p>")
        }
        container.downloads.downloadChapters(book)
        val run = container.scope.launch { container.downloads.run { _, _, _ -> } }
        until("the first download") { calls.get() == 1 }
        container.downloads.remove(book)
        container.downloads.downloadChapters(book)
        end.complete(Unit)
        until("the end of the queue") { run.isCompleted }
        assertEquals(setOf(0, 1, 2), container.downloads.downloaded(book))
        assertEquals(0, container.downloads.failedCount(book.id))
    }

    @Test fun aRemoveDuringADownloadLeavesNoChapter() {
        val source = FakeSource("n", novels = true)
        val book = addSeries(install(source), 3)
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        // The call holds its thread, so a cancel does not stop it.
        source.onContent = { asked.countDown(); answer.await(); ChapterContent.Html("<p>text</p>") }
        container.downloads.downloadChapters(book)
        val run = container.scope.launch { container.downloads.run { _, _, _ -> } }
        until("the first download") { asked.count == 0L }
        container.downloads.remove(book)
        answer.countDown()
        until("the end of the queue") { run.isCompleted }
        assertEquals(emptySet<Int>(), container.downloads.downloaded(book))
    }

    @Test fun aRemoveOfTheReadChaptersKeepsTheOthersInTheQueue() {
        val book = addSeries(install(FakeSource("n", novels = true)), 4)
        container.downloads.downloadChapters(book)
        container.downloads.remove(book, end = 2)
        assertEquals(listOf(2, 3), container.downloads.state.value.queue.jobs.map { it.chapter })
    }

    @Test fun theDownloadsOfABookMoveToTheNewPlacesOfItsChapters() {
        val source = FakeSource("n", novels = true)
        val made = install(source)
        val book = addSeries(made, 3)
        val other = addSeries(made, 3, series = "o", title = "Other")
        val answer = CompletableDeferred<Unit>()
        source.onContent = { answer.await(); throw IOException("the server is off") }
        container.downloads.enqueue(listOf(DownloadQueue.Job(book.id, 1), DownloadQueue.Job(book.id, 2), DownloadQueue.Job(other.id, 2)))
        val run = container.scope.launch { container.downloads.run { _, _, _ -> } }
        until("the first download") { container.downloads.state.value.queue.active != null }
        // A new chapter comes after the first one.
        container.downloads.moveChapters(book.id, listOf(0, 2, 3))
        assertEquals(listOf(2, 3, 2), container.downloads.state.value.queue.jobs.map { it.chapter })
        container.downloads.cancel(other.id)
        container.downloads.cancel(book.id, end = 0)
        answer.complete(Unit)
        until("the end of the queue") { run.isCompleted }
        assertEquals(true, DownloadQueue.Job(book.id, 2) in container.downloads.state.value.failed)
        container.downloads.moveChapters(book.id, listOf(0, 1, 3, 4))
        assertEquals(true, DownloadQueue.Job(book.id, 3) in container.downloads.state.value.failed)
    }

    @Test fun aChapterThatComesWhileAWorkerRunsGetsAWorkerAfterIt() {
        val book = addSeries(install(FakeSource("n", novels = true)), 2)
        container.downloads.enqueue(listOf(DownloadQueue.Job(book.id, 0)))
        // The tests share the work of Android.
        fun workers() = WorkManager.getInstance(container.app).getWorkInfosForUniqueWork(Downloads.WORK).get().size
        val before = workers()
        container.downloads.enqueue(listOf(DownloadQueue.Job(book.id, 1)))
        assertEquals(before + 1, workers())
    }

    @Test fun theProgressOfAChapterComesInOrder() {
        val page = ByteArray(64).also { byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(it) }
        val source = object : FakeSource("c") {
            override suspend fun image(image: RemoteImage): Response = Response.Builder().request(Request.Builder().url("http://127.0.0.1:9/p").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(page.toResponseBody()).build().also { withContext(Dispatchers.IO) { Thread.sleep(20) } }
        }
        val made = install(source)
        source.onContent = { ChapterContent.Pages((1..8).map { RemoteImage(made.id, "p$it", "p$it") }) }
        val book = addSeries(made, 1)
        container.downloads.downloadChapters(book)
        val told = Collections.synchronizedList(mutableListOf<Int>())
        // The notification takes a longer time for the first pages.
        main { container.downloads.run { _, done, _ -> withContext(Dispatchers.IO) { Thread.sleep(maxOf(0L, 200L - done * 40)) }; told += done } }
        pause(300)
        assertEquals(setOf(0), container.downloads.downloaded(book))
        assertEquals(told.sorted(), told)
        assertEquals(true, told.size > 1)
    }
}
