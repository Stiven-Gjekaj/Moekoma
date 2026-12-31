package io.github.stivengjekaj.moekoma.core

import java.text.Normalizer

/**
 * Searches the words of a novel in the chapters that are on the device, as in Asabunko. [html] gives the page of a
 * chapter, or null when the chapter is not on the device. The search keeps the text of each chapter, so that the next
 * letter of a search does not read the files again.
 */
class NovelSearch(private val count: Int, private val html: (Int) -> String?) {
    /** The first place of the words in one chapter. */
    data class Result(
        val chapter: Int,
        /** The words as they are in the chapter. */
        val words: String,
        /** The number of the UTF-16 units before the words with no white space. */
        val start: Int,
        val before: String,
        val after: String,
    ) {
        val snippet: String get() = "…$before$words$after…"
    }

    /** The results, and the number of chapters that are not on the device. */
    data class Found(val results: List<Result> = emptyList(), val missing: Int = 0)

    private class Text(val shown: String) { val folded = fold(shown) }

    private val texts = mutableMapOf<Int, Text>()

    /**
     * Finds the chapters that have the words. The search does not see the tags, the case, or the accents. A search of
     * less than two letters finds nothing. [check] runs before each chapter, and can throw to stop the search.
     */
    @Synchronized
    fun find(words: String, limit: Int = 100, check: () -> Unit = {}): Found {
        val key = fold(words.trim().replace(Regex("\\s+"), " "))
        if (key.length < 2) return Found()
        val results = mutableListOf<Result>()
        var missing = 0
        for (index in 0 until count) {
            check()
            val text = texts[index] ?: html(index)?.let { page -> Text(ChapterText.plain(page)).also { texts[index] = it } }
            if (text == null) { missing++; continue }
            val at = text.folded.indexOf(key)
            if (at < 0) continue
            val from = place(text.shown, at)
            val to = place(text.shown, at + key.length)
            results += Result(
                index, words = text.shown.substring(from, to), start = (0 until from).count { !text.shown[it].isWhitespace() },
                before = text.shown.substring(maxOf(from - 40, 0), from), after = text.shown.substring(to, minOf(to + 60, text.shown.length)),
            )
            if (results.size >= limit) break
        }
        return Found(results, missing)
    }

    private companion object {
        /** The accents that can follow a letter as characters of their own. */
        val accents = '\u0300'..'\u036F'

        /**
         * The text in lower case with no accents. The marks of kana and the parts of a Hangul syllable are not accents:
         * they make a different letter.
         */
        fun fold(text: String): String = buildString(text.length) {
            for (char in text) {
                if (char in accents) continue
                // The letters before "À" have no accent. This keeps a search of a long novel fast.
                val parts = if (char < '\u00C0') "" else Normalizer.normalize(char.toString(), Normalizer.Form.NFD)
                append((if (parts.length > 1 && parts[1] in accents) parts[0] else char).lowercaseChar())
            }
        }

        /** The place in the text of a place in its folded form. Only the accents are not in the folded form. */
        fun place(text: String, folded: Int): Int {
            var left = folded
            var at = 0
            while (at < text.length && (left > 0 || text[at] in accents)) {
                if (text[at] !in accents) left--
                at++
            }
            return at
        }
    }
}
