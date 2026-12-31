package io.github.stivengjekaj.moekoma.ui

import android.content.Context
import android.icu.util.ULocale
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import io.github.stivengjekaj.moekoma.R
import io.github.stivengjekaj.moekoma.core.Translation
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** The words of the app in the language of the device. The app has English and the languages of [file]. */
object Words {
    /** Each table that the app read, by its file. */
    private val tables = ConcurrentHashMap<Int, Translation>()

    /**
     * The table of the language of the screen, or null for English. [MoekomaRoot] sets it. It is a state of Compose, so
     * that each open screen draws its words again when the language of the device changes.
     */
    internal var active by mutableStateOf<Translation?>(null)
        private set

    /**
     * The file with the words of a language, or null when the app shows English. The app has Simplified Chinese only, and
     * a locale such as "zh-CN" does not name its script, so the likely script of the locale tells the two forms apart.
     */
    private fun file(locale: Locale): Int? = when (locale.language) {
        "ja" -> R.raw.ja
        "zh" -> R.raw.zh_hans.takeIf { ULocale.addLikelySubtags(ULocale.forLocale(locale)).script == "Hans" }
        else -> null
    }

    private fun table(context: Context, locale: Locale): Translation? = file(locale)?.let { file ->
        tables.getOrPut(file) { Translation.parse(context.resources.openRawResource(file).bufferedReader().use { it.readText() }) }
    }

    /** The words of [text] in the language of [context]. A text that is not in the table stays as it is. */
    fun of(context: Context, text: String): String = table(context, context.resources.configuration.locales[0])?.of(text) ?: text

    /** Sets the language of the screen, and gives its table. */
    fun use(context: Context, locale: Locale): Translation? = table(context, locale).also { active = it }

    /** A message can have some parts, with an empty line between them. Each part has its own translation. */
    fun tr(text: String): String {
        val table = active ?: return text
        val whole = table.of(text)
        return if (whole == text && "\n\n" in text) text.split("\n\n").joinToString("\n\n", transform = table::of) else whole
    }
}

/** The words of [text] in the language of the screen. A text that is not in the table stays as it is. */
fun tr(text: String): String = Words.tr(text)

/** The Text of Material 3, with the words in the language of the screen. */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) = androidx.compose.material3.Text(
    text = remember(text, Words.active) { tr(text) },
    modifier = modifier,
    color = color,
    fontSize = fontSize,
    fontStyle = fontStyle,
    fontWeight = fontWeight,
    fontFamily = fontFamily,
    letterSpacing = letterSpacing,
    textDecoration = textDecoration,
    textAlign = textAlign,
    lineHeight = lineHeight,
    overflow = overflow,
    softWrap = softWrap,
    maxLines = maxLines,
    minLines = minLines,
    onTextLayout = onTextLayout,
    style = style,
)
