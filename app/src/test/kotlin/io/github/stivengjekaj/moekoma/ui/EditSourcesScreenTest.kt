package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import io.github.stivengjekaj.moekoma.core.SourceLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The source list as text. The JVM has no key store of Android, so the device keeps no password. */
class EditSourcesScreenTest : ScreenTest() {
    @Test fun aPasswordThatTheDeviceDoesNotKeepLeavesTheOldList() {
        val old = SourceLink(id = list, url = "http://127.0.0.1:9/old.json")
        container.model.change { it.copy(sources = listOf(old)) }
        show { EditSourcesScreen(container) {} }
        rule.onNode(hasSetTextAction()).performTextReplacement("http://asa:morning@127.0.0.1:9/opds")
        rule.onNodeWithText("Save").performClick()
        waitFor("a message") { container.model.fault.value != null }
        assertTrue(container.model.fault.value!!, "password" in container.model.fault.value!!)
        assertEquals(listOf(old), container.model.library.value.sources)
        assertTrue(!has("Saved "))
        assertTrue("The text of the user stays.", has("asa:morning"))
    }
}
