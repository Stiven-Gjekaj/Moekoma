package io.github.stivengjekaj.moekoma.data

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** The sites that ask for a check in a browser. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class BrowserChecksTest {
    @After fun close() = BrowserChecks.dismiss()

    @Test fun aSiteThatAsksAgainAfterAPassedCheckShowsAgain() {
        BrowserChecks.report("https://site.test/a")
        assertEquals("https://site.test/a", BrowserChecks.pending.value)
        BrowserChecks.markPassed("site.test")
        assertNull(BrowserChecks.pending.value)
        // An answer that started before the check comes late.
        BrowserChecks.report("https://site.test/b")
        assertNull(BrowserChecks.pending.value)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
        BrowserChecks.report("https://site.test/c")
        assertEquals("https://site.test/c", BrowserChecks.pending.value)
    }
}
