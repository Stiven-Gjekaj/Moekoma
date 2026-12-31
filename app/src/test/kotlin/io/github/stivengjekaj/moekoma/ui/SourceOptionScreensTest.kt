package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.OptionValue
import io.github.stivengjekaj.moekoma.core.SourceOption
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun aRangeTakesANumberWithDecimals() {
        val option = SourceOption("score", "Score", SourceOption.Kind.Range(null, null, decimal = true), OptionValue.Range(null, null))
        var value by mutableStateOf<OptionValue>(option.initial)
        show { OptionEditor(option, value) { value = it } }
        val field = rule.onNodeWithText("From")
        field.performTextInput("1")
        field.performTextInput(".")
        field.performTextInput("5")
        rule.runOnIdle { assertEquals(OptionValue.Range(1.5, null), value) }
        rule.runOnIdle { value = option.initial }
        rule.waitForIdle()
        assertFalse(has("1.5"))
    }

    @Test fun theListOfASourceLoadsAgainAfterAChangeOfItsSettings() {
        val calls = AtomicInteger()
        val source = object : FakeSource("a") {
            override suspend fun settingOptions() = listOf(SourceOption("sharp", "Sharp images", SourceOption.Kind.Toggle, OptionValue.Toggle(false)))
        }
        source.onPopular = { calls.incrementAndGet(); OnlinePage(listOf(OnlineSeries("s", "Tea")), false) }
        val made = install(source)
        val list = SourceListState()
        var settings by mutableStateOf(false)
        show {
            if (settings) SourceSettingsScreen(container, made, {}, {}) else OnlineSourceScreen(container, made, {}, {}, {}, list)
        }
        waitFor("the list") { calls.get() == 1 }
        rule.runOnIdle { settings = true }
        waitFor("the setting") { has("Sharp images") }
        rule.runOnIdle { settings = false }
        rest(300)
        assertEquals(1, calls.get())
        rule.runOnIdle { settings = true }
        waitFor("the setting") { has("Sharp images") }
        rule.onNodeWithText("Sharp images").performClick()
        rule.runOnIdle { settings = false }
        waitFor("the new list") { calls.get() == 2 }
    }

    @Test fun aSettingThatTheSourceRefusesGoesBackToItsValue() {
        val made = install(object : FakeSource("a") {
            override suspend fun settingOptions() = listOf(SourceOption("host", "Address", SourceOption.Kind.Text(null), OptionValue.Text("")))
            override suspend fun settingValues() = mapOf<String, OptionValue>("host" to OptionValue.Text("old"))
            override suspend fun setSetting(id: String, value: OptionValue): Unit = throw IOException("the server is off")
        })
        show { SourceSettingsScreen(container, made, {}, {}) }
        waitFor("the setting") { has("old") }
        rule.onNodeWithText("old").performTextReplacement("fresh")
        waitFor("the fault") { container.model.fault.value != null }
        assertEquals("the server is off", container.model.fault.value)
        waitFor("the value of the source") { has("old") }
        assertFalse(has("fresh"))
    }
}
