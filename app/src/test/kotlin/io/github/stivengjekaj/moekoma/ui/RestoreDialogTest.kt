package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The question before a restore. */
class RestoreDialogTest : ScreenTest() {
    @Test fun namesTheBooksThatLeaveTheDevice() {
        var restored = 0
        show { RestoreDialog((1..12).map { "Book $it." }, onRestore = { restored++ }, onDismiss = {}) }
        assertTrue(has("They and their files leave this device:\nBook 1.\n"))
        assertTrue(has("Book 10.\nAnd 2 more"))
        assertFalse(has("Book 11."))
        rule.onNodeWithText("Restore").performClick()
        assertEquals(1, restored)
    }

    @Test fun namesNoBookWhenEachBookStays() {
        show { RestoreDialog(emptyList(), onRestore = {}, onDismiss = {}) }
        assertTrue(has("The backup takes the place of your library"))
        assertFalse(has("leave this device"))
    }
}
