package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.ModelTest
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** The loads of Discover. */
class DiscoverFeedTest : ModelTest() {
    private val tea = OnlinePage(listOf(OnlineSeries("1", "Tea")), false)
    private val feed get() = container.discover

    @Test fun aLoadThatANewLoadStoppedDoesNotEndTheNewLoad() {
        val source = FakeSource("d")
        install(source)
        val calls = AtomicInteger()
        val answer = CompletableDeferred<Unit>()
        // The call holds its thread, so the first load ends after the start of the second.
        source.onPopular = {
            if (calls.incrementAndGet() == 1) withContext(Dispatchers.IO) { Thread.sleep(400) }
            answer.await()
            tea
        }
        feed.load(force = true)
        until("the first load") { calls.get() == 1 }
        feed.load(force = true)
        until("the second load") { calls.get() == 2 }
        pause(700)
        assertTrue(feed.loading.value)
        answer.complete(Unit)
        until("the end of the second load") { !feed.loading.value }
        assertEquals(1, feed.rows.value.size)
    }

    @Test fun twoLoadsOfTheSameSourcesAskEachSourceOneTime() {
        val source = FakeSource("d")
        install(source)
        val calls = AtomicInteger()
        val answer = CompletableDeferred<Unit>()
        source.onPopular = { calls.incrementAndGet(); answer.await(); tea }
        feed.load()
        until("the first load") { calls.get() == 1 }
        feed.load()
        pause(200)
        answer.complete(Unit)
        until("the end of the load") { !feed.loading.value }
        assertEquals(1, calls.get())
    }

    @Test fun aLoadWithNoNetworkKeepsTheTitlesAndTheNextVisitAsksAgain() {
        val source = FakeSource("d")
        install(source)
        source.onPopular = { tea }
        feed.load()
        until("the titles") { feed.rows.value.isNotEmpty() && !feed.loading.value }
        source.onPopular = { throw IOException("no network") }
        feed.load(force = true)
        until("the end of the load") { !feed.loading.value }
        assertEquals(1, feed.rows.value.size)
        assertEquals(1, feed.featured.value.size)
        assertTrue(feed.failed.value)
        source.onPopular = { OnlinePage(listOf(OnlineSeries("2", "Rain")), false) }
        feed.load()
        until("the new titles") { feed.rows.value.first().items.single().hit.series.title == "Rain" }
        assertFalse(feed.failed.value)
    }
}
