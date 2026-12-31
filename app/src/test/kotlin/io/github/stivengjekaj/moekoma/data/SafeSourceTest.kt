package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.ModelTest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The errors of the code of a source. */
class SafeSourceTest : ModelTest() {
    private fun fault(body: suspend () -> Unit): Throwable? {
        val source = FakeSource("Quiet")
        val made = install(source)
        source.onPopular = { body(); throw AssertionError("The source answered.") }
        return runCatching { main { container.sources.load(made).popular(1) } }.exceptionOrNull()
    }

    @Test fun anErrorOfASourceIsAFault() {
        val fault = fault { TODO("not in this version") }
        assertTrue("$fault", fault is IOException && "not in this version" in fault.message.orEmpty())
    }

    @Test fun theEndOfATimeLimitInASourceIsAFault() {
        val fault = fault { withContext(Dispatchers.Default) { withTimeout(1) { awaitCancellation() } } }
        assertEquals("Quiet did not answer.", (fault as IOException).message)
    }

    @Test fun aCancelOfTheCallerStaysACancel() {
        val source = FakeSource("Quiet")
        val made = install(source)
        val asked = CompletableDeferred<Unit>()
        source.onPopular = { asked.complete(Unit); awaitCancellation() }
        val call = container.scope.async { runCatching { container.sources.load(made).popular(1) } }
        until("the call") { asked.isCompleted }
        val ends = CompletableDeferred<Throwable?>()
        call.invokeOnCompletion { ends.complete(it) }
        call.cancel()
        until("the end of the call") { ends.isCompleted }
        assertTrue(runBlocking { ends.await() } is CancellationException)
    }
}
