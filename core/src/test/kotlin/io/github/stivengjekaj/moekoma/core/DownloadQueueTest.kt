package io.github.stivengjekaj.moekoma.core

import io.github.stivengjekaj.moekoma.core.DownloadQueue.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class DownloadQueueTest {
    private val book = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private fun jobs(vararg chapters: Int) = chapters.map { Job(book, it) }

    @Test fun aChapterComesInOneTimeAndTheFirstOneStarts() {
        val queue = DownloadQueue().add(jobs(0, 1)).start().add(jobs(0, 1, 2, 2))
        assertEquals(Job(book, 0), queue.active)
        assertEquals(jobs(1, 2), queue.waiting)
        assertEquals("The active chapter stays when a new run starts.", queue, queue.start())
        assertEquals(Job(book, 1), queue.finish().start().active)
    }

    @Test fun aChapterThatTheUserStoppedCanComeInAgainAtOnce() {
        val stopped = DownloadQueue().add(jobs(0, 1) + Job(other, 0)).start().cancel(book)
        assertNull(stopped.active)
        assertEquals(listOf(Job(other, 0)), stopped.jobs)
        // The old download ends after the chapter came in again.
        assertEquals(listOf(Job(other, 0)) + jobs(0, 1), stopped.add(jobs(0, 1)).finish().jobs)
    }

    @Test fun aMoveGivesTheChaptersOfOneBookTheirNewPlaces() {
        val queue = DownloadQueue().add(jobs(0, 1) + Job(other, 1)).start().move(book, listOf(1, 3))
        assertEquals(Job(book, 1), queue.active)
        assertEquals(listOf(Job(book, 3), Job(other, 1)), queue.waiting)
    }

    @Test fun aCancelBeforeAChapterKeepsTheChaptersFromThatOne() {
        assertEquals(jobs(2, 3), DownloadQueue().add(jobs(0, 1, 2, 3)).start().cancel(book, end = 2).jobs)
    }
}
