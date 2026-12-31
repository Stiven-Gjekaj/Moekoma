package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.OptionValue
import io.github.stivengjekaj.moekoma.core.SourceOption
import org.junit.Test
import java.io.IOException

/** The settings and the filters of a source. */
class SourceOptionScreensTest : ScreenTest() {
    @Test fun aFaultOfTheSettingsShowsAndTheSettingsLoadAgain() {
        var calls = 0
        val made = install(object : FakeSource("a") {
            override suspend fun settingOptions(): List<SourceOption> {
                if (calls++ == 0) throw IOException("the server is off")
                return listOf(SourceOption("sharp", "Sharp images", SourceOption.Kind.Toggle, OptionValue.Toggle(false)))
            }
        })
        show { SourceSettingsScreen(container, made, {}, {}) }
        waitFor("the fault") { has("the server is off") }
        rule.onNodeWithText("Try again").performClick()
        waitFor("the setting") { has("Sharp images") }
    }
}
