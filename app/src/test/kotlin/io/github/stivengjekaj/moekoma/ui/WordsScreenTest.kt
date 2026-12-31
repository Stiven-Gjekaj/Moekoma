package io.github.stivengjekaj.moekoma.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.junit.After
import org.junit.Test
import java.util.Locale

/** The language of the device changes while a screen is open. */
class WordsScreenTest : ScreenTest() {
    @After fun english() { Words.use(container.app, Locale.ENGLISH) }

    /** It has no values, so Compose draws it again only when a state that it reads changes. */
    @Composable private fun Page() = Text("Settings")

    @Test fun anOpenScreenGetsTheWordsOfTheNewLanguage() {
        var language by mutableStateOf(Locale.ENGLISH)
        show {
            // MoekomaRoot sets the language in this way.
            remember(language) { Words.use(container.app, language) }
            Page()
        }
        waitFor("the English word") { has("Settings") }
        rule.runOnUiThread { language = Locale.JAPAN }
        waitFor("the Japanese word", 3_000) { !has("Settings") }
    }
}
