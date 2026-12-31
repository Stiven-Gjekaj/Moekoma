package io.github.stivengjekaj.moekoma.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import io.github.stivengjekaj.moekoma.R
import io.github.stivengjekaj.moekoma.data.Sources
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** The words of the app in each of its languages. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class WordsTest(private val locale: Locale, private val file: Int) {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before fun language() { Words.use(app, locale) }

    @After fun english() { Words.use(app, Locale.ENGLISH) }

    @Test
    fun eachTextOfALocalScreenHasATranslation() {
        val texts = listOf(
            "1 book moved.", "3 books moved.", "Source A did not load.", "Tea did not move: No network", "Tea · 1 chapter", "Tea · 4 chapters",
            "1 chapter", "1 chapter on the device", "12 chapters on the device", "AniList has no title with these words.",
            "1 new book", "2 new books", "3 did not import", "Moekoma cannot open Books, Comics", "Look again",
            "4 series came into the library.", "These series come in when their source installs: en.tea (3).",
            "The book was not shared: No space", "The book was not downloaded: No network", "The library was not saved: No space",
            "The file cannot be read or saved: No space",
            "The source list was not saved, because the device did not keep a password. Try again.", "tea.epub cannot be opened.",
            "The device did not keep the secret.", "The list of the folders was not written.", "Page 3 is not an image.", "512 bytes",
            "tea.example asks for a browser check. Open it from the banner and pass the check once.", "Tea settings", "Tea · no answer",
            "These books need their files again: Tea, Coffee. Import them again.",
            "These sources did not install: Tea, Coffee. Save the source list again with a network.",
        )
        assertEquals(emptyList<String>(), texts.filter { tr(it) == it })
    }

    /** The advice after a list of names is a part of the text, and not a part of the last name. */
    @Test
    fun aTextAfterAListOfNamesHasItsTranslation() {
        val texts = listOf("These books need their files again: 緑茶. Import them again.", "These sources did not install: 緑茶. Save the source list again with a network.")
        assertEquals(emptyList<String>(), texts.filter { Regex("[A-Za-z]").containsMatchIn(tr(it)) })
    }

    /** The count, the books, and the titles each have their words, so that no message has two languages. */
    @Test
    fun theResultOfACheckIsInOneLanguage() {
        for (added in 0..2) for (failed in listOf(0, 1, 2, 5)) {
            val message = Sources.Check(added, List(failed) { "緑茶" }, emptyList()).message()!!
            assertEquals(message, null, Regex("[A-Za-z]+").find(tr(message))?.value)
        }
    }

    @Test
    fun aSourceThatIsNotReadyTellsItInTheLanguage() {
        val texts = listOf(
            "The code of 緑茶 is not on this device. Save the source list again.", "The server of 緑茶 is not in the source list.",
            "緑茶 needs a page in a browser. Open it from the banner.",
        )
        assertEquals(emptyList<String>(), texts.filter { tr(it) == it })
    }

    /** A message can have some parts, with an empty line between them. */
    @Test
    fun eachPartOfAMessageHasItsTranslation() {
        assertEquals(tr("The library has 2 books now.") + "\n\n" + tr("No new books"), tr("The library has 2 books now.\n\nNo new books"))
    }

    private fun table(file: Int): Map<String, String> =
        Json.decodeFromString(app.resources.openRawResource(file).bufferedReader().use { it.readText() })

    /** The place of each value of a text and its kind, such as "1@" and "2d". */
    private fun values(text: String): List<String> = Regex("%(?:(\\d+)\\$)?([@d])").findAll(text)
        .mapIndexed { index, found -> found.groupValues[1].ifEmpty { "${index + 1}" } + found.groupValues[2] }.sorted().toList()

    @Test
    fun eachLanguageHasTheSameTexts() {
        val keys = files.flatMap { table(it).keys }.toSet()
        assertEquals(emptySet<String>(), keys - table(file).keys)
        assertEquals(emptyList<String>(), table(file).filterValues(String::isBlank).keys.toList())
    }

    @Test
    fun eachTranslationKeepsTheValues() {
        assertEquals(emptyList<String>(), table(file).filter { (key, text) -> values(key) != values(text) }.keys.toList())
    }

    /** Android reads these texts itself, such as for the list of the widgets. */
    @Test
    fun theTextsOfAndroidHaveATranslation() {
        fun texts(locale: Locale): List<String> {
            val context: Context = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(locale) })
            return listOf(R.string.widget_name, R.string.widget_description, R.string.widget_empty).map(context::getString)
        }
        texts(Locale.ENGLISH).zip(texts(locale)).forEach { (english, translated) -> assertNotEquals(english, translated) }
    }

    companion object {
        private val files = listOf(R.raw.ja, R.raw.zh_hans)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages() = listOf(arrayOf(Locale.JAPAN, R.raw.ja), arrayOf(Locale.SIMPLIFIED_CHINESE, R.raw.zh_hans))
    }
}
