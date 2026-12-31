package io.github.stivengjekaj.moekoma.core

import kotlin.math.roundToInt

/** Puts the chapters of a long series into parts: volumes, or ranges such as 1-50. */
object ChapterGroups {
    /** The chapters of one volume, by their place in the list. */
    data class Volume(
        /** "Volume 2", or "No volume" for the chapters with no volume. */
        val name: String,
        val chapters: List<Int>,
    )

    private val volumePattern = Regex("""(?i)\b(?:vol(?:ume)?\.?|v\.)\s*(\d+(?:\.\d+)?)""")
    private val numberPattern = Regex("""(?i)(?:(?<!\p{L})(?:ch(?:apter|\.)?|episode|ep\.?)|#)\s*(\d+(?:\.\d+)?)""")
    private val anyNumber = Regex("""(\d+(?:\.\d+)?)""")

    /** The number of the volume in a title, such as "2" in "Vol. 2 Ch. 10" or "Volume 2: The Sea". */
    fun volume(title: String): String? {
        val text = volumePattern.find(asciiDigits(title))?.groupValues?.get(1) ?: return null
        // "01" and "1" are the same volume.
        val value = text.toDoubleOrNull() ?: return text
        // A number that is too large for a Long keeps its text.
        return if (value > 1e15) text else if (value == Math.rint(value)) value.toLong().toString() else value.toString()
    }

    /** The title with each digit as an ASCII digit, because a Japanese title can have "１２". */
    private fun asciiDigits(title: String): String =
        if (title.all { it.code < 0x80 }) title else title.map { if (it.isDigit()) '0' + it.digitToInt() else it }.joinToString("")

    /** The volumes in the order of their first chapter. Null when no chapter has a volume, because then the volumes do not help. */
    fun volumes(titles: List<String>): List<Volume>? {
        val chapters = linkedMapOf<String, MutableList<Int>>()
        var found = false
        titles.forEachIndexed { index, title ->
            val number = volume(title)
            if (number != null) found = true
            chapters.getOrPut(number?.let { "Volume $it" } ?: "No volume") { mutableListOf() } += index
        }
        if (!found) return null
        return chapters.map { (name, list) -> Volume(name, list) }
    }

    /**
     * The number of a chapter in its title, such as 12 in "Vol. 2 Ch. 12: The Sea" or 7.5 in "Chapter 7.5".
     * With no word such as "Ch.", the last number of the title counts.
     */
    fun number(title: String): Double? {
        val text = asciiDigits(title)
        numberPattern.find(text)?.let { return it.groupValues[1].toDoubleOrNull() }
        // A volume number is not the chapter number.
        val rest = volumePattern.replace(text, "")
        return anyNumber.findAll(rest).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()
    }

    /**
     * The place in a new list of each chapter of an old list: the chapter with the same number in the same volume, or
     * the chapter with the same number, or else the same part of the list.
     */
    fun places(old: List<String>, new: List<String>): List<Int> {
        if (new.isEmpty()) return old.map { 0 }
        val same = mutableMapOf<Double, MutableList<Int>>()
        new.forEachIndexed { index, title -> number(title)?.let { same.getOrPut(it) { mutableListOf() } += index } }
        val volumes = new.map(::volume)
        return old.mapIndexed { index, title ->
            val found = number(title)?.let { same[it] }
            if (found != null) {
                val volume = volume(title)
                // In some series, each volume starts again at chapter 1.
                found.firstOrNull { volumes[it] == volume } ?: found[0]
            } else if (old.size <= 1) {
                0
            } else {
                (index.toDouble() / (old.size - 1) * (new.size - 1)).roundToInt()
            }
        }
    }

    /** Ranges of [size] chapters, such as 0 until 50 and 50 until 100. One range when the list is short. */
    fun ranges(count: Int, size: Int = 50): List<IntRange> {
        if (count <= 0 || size <= 0) return emptyList()
        return (0 until count step size).map { it until minOf(it + size, count) }
    }

    /** The name of a range for the user, with the first chapter as 1: "1-50". */
    fun name(range: IntRange): String =
        if (range.first == range.last) "${range.first + 1}" else "${range.first + 1}-${range.last + 1}"
}
