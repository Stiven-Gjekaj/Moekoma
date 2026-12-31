package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.ModelTest
import io.github.stivengjekaj.moekoma.core.KotatsuPlugin
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plugins of the Kotatsu parsers. */
class KotatsuHostTest : ModelTest() {
    @Test fun aFileThatIsNoPluginDownloadsAgain() {
        val calls = AtomicInteger()
        val url = serve("/plugin.jar" to { calls.incrementAndGet(); "<html>Try again later</html>".toByteArray() }) + "/plugin.jar"
        val host = KotatsuHost(container.app, container.http)
        repeat(2) {
            val fault = main { runCatching { host.sources(KotatsuPlugin.Jar(url, "1")) } }.exceptionOrNull()
            assertTrue("$fault", fault?.message.orEmpty().contains("not a plugin"))
        }
        assertEquals(2, calls.get())
    }
}
