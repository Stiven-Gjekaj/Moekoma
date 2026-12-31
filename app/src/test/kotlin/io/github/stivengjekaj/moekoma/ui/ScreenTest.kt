package io.github.stivengjekaj.moekoma.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import io.github.stivengjekaj.moekoma.ModelTest
import io.github.stivengjekaj.moekoma.ui.theme.Appearance
import io.github.stivengjekaj.moekoma.ui.theme.MoekomaTheme
import org.junit.Rule
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** One screen of the app on the JVM. The screen is high, so that the lists show their rows with no scroll. */
@Config(qualifiers = "w400dp-h1600dp")
abstract class ScreenTest : ModelTest() {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    protected fun show(content: @Composable () -> Unit) = rule.setContent { MoekomaTheme(Appearance.Dark, content) }

    protected fun has(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    protected fun waitFor(what: String, millis: Long = 10_000, condition: () -> Boolean) = try {
        rule.waitUntil(millis) {
            // The app posts to the main thread also when nothing on the screen changes.
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("It did not come: $what. The screen has ${texts()}")
    }

    /** Lets the screen work for a time, for a test that nothing happens. */
    protected fun rest(millis: Long) {
        val end = System.currentTimeMillis() + millis
        rule.waitUntil(millis + 5_000) { System.currentTimeMillis() > end }
    }

    protected fun texts(): List<String> = rule.onAllNodes(SemanticsMatcher("text") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
}
