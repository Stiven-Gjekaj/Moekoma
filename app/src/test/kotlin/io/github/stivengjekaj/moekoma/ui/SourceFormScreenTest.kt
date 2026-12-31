package io.github.stivengjekaj.moekoma.ui

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.core.SourceForm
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
}
