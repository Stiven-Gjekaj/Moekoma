package io.github.stivengjekaj.moekoma.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.FormInput
import io.github.stivengjekaj.moekoma.core.SourceForm
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The form of the settings of a source. */
class SourceFormScreenTest : ScreenTest() {
    private fun section(id: String, vararg rows: SourceForm.Row) = SourceForm.Section(id, rows = rows.toList())

    @Test fun twoSectionsWithTheSameIdShow() {
        val source = object : FakeSource("a") {
            override suspend fun settingsForm() = SourceForm(
                ROOT_FORM, sections = listOf(section("s", SourceForm.Row("1", "labelRow", "First")), section("s", SourceForm.Row("2", "labelRow", "Second"))),
            )
        }
        val made = install(source)
        show { SourceFormScreen(container, made, ROOT_FORM, "Settings", {}, {}) }
        waitFor("the two sections") { has("First") && has("Second") }
    }

    @Test fun aTextGoesToTheSourceOneTime() {
        val sent = Collections.synchronizedList(mutableListOf<String>())
        fun form(value: String) = SourceForm("root", sections = listOf(SourceForm.Section("s", rows = listOf(SourceForm.Row("tag", "inputRow", "Tag", value = value)))))
        val made = install(object : FakeSource("a") {
            override suspend fun settingsForm() = form("")
            override suspend fun formAction(form: String, row: String, input: FormInput): SourceForm {
                sent += (input as FormInput.Text).text
                withContext(Dispatchers.IO) { Thread.sleep(300) }
                return form(input.text)
            }
        })
        show { SourceFormScreen(container, made, ROOT_FORM, "Settings", {}, {}) }
        waitFor("the form") { has("Tag") }
        rule.onNode(hasSetTextAction()).run { performClick(); performTextInput("tea"); performImeAction() }
        rest(800)
        assertEquals(listOf("tea"), sent.toList())
    }

    @Test fun aFormThatDidNotOpenOpensAgain() {
        var calls = 0
        val made = install(object : FakeSource("a") {
            override suspend fun settingsForm(): SourceForm {
                if (calls++ == 0) throw IOException("the server is off")
                return SourceForm("root", sections = listOf(SourceForm.Section("s", rows = listOf(SourceForm.Row("tag", "inputRow", "Tag", value = "")))))
            }
        })
        show { SourceFormScreen(container, made, ROOT_FORM, "Settings", {}, {}) }
        waitFor("the fault") { has("the server is off") }
        rule.onNodeWithText("Try again").performClick()
        waitFor("the form") { has("Tag") }
        assertFalse(has("the server is off"))
    }
}
