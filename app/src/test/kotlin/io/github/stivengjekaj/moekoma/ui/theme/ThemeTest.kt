package io.github.stivengjekaj.moekoma.ui.theme

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import io.github.stivengjekaj.moekoma.ui.SystemBarIcons
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each look of the app gives colors that a person can read. The device is dark, so that "System" is dark also. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "night")
class ThemeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aTextWithNoColorUsesTheTextColorOfTheLook() {
        val content = mutableMapOf<Appearance, Color>()
        val primary = mutableMapOf<Appearance, Color>()
        rule.setContent {
            for (look in Appearance.entries) MoekomaTheme(look) {
                content[look] = LocalContentColor.current
                primary[look] = LocalPalette.current.textPrimary
            }
        }
        rule.waitForIdle()
        assertEquals(Appearance.entries.size, content.size)
        assertEquals(primary, content)
    }

    @Test
    fun theIconsOfTheSystemBarsFollowTheLookOfTheApp() {
        var look by mutableStateOf(Appearance.Dark)
        rule.setContent { MoekomaTheme(look) { SystemBarIcons() } }
        fun dark() = rule.runOnIdle {
            val bars = WindowCompat.getInsetsController(rule.activity.window, rule.activity.window.decorView)
            assertEquals(bars.isAppearanceLightStatusBars, bars.isAppearanceLightNavigationBars)
            bars.isAppearanceLightStatusBars
        }
        assertEquals(false, dark())
        look = Appearance.Paper
        assertEquals(true, dark())
        look = Appearance.EInk
        assertEquals(true, dark())
        look = Appearance.System
        assertEquals(false, dark())
    }
}
