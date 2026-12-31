package io.github.stivengjekaj.moekoma.core

import java.text.Normalizer

/** Finds one title in many sources. Two sources can write the same title in a different form. */
object TitleMatch {
    private val accents = Regex("[\\u0300-\\u036F]+")

    /** The marks that are a part of a letter, such as a vowel in Hindi. */
    private val marks = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)

    /**
     * The title with only its letters and digits, in lowercase and with no accents. A title that has none of them, such
     * as "★★★", keeps its signs.
     */
    fun key(title: String): String {
        // NFKD splits a letter from its accent and makes a full-width letter a normal letter. NFC then puts the other
        // marks back, because "が" and "か" are two letters.
        val plain = accents.replace(Normalizer.normalize(title, Normalizer.Form.NFKD), "")
        val folded = Normalizer.normalize(plain, Normalizer.Form.NFC).lowercase()
        if (folded.none { it.isLetterOrDigit() }) return folded.trim()
        // The variation selectors only choose the look of a sign.
        return folded.filter { it.isLetterOrDigit() || it.category in marks && it !in '\uFE00'..'\uFE0F' }
    }

    /**
     * How well a title agrees with a search: 3 for the same title, 2 when it starts with the search,
     * 1 when it holds the search, and 0 when it does not.
     */
    fun score(title: String, query: String): Int {
        val t = key(title)
        val q = key(query)
        if (q.isEmpty()) return 0
        return when {
            t == q -> 3
            t.startsWith(q) -> 2
            q in t -> 1
            else -> 0
        }
    }

    /**
     * The series of a search that is the same title as a book of another source: the same title, or a title that
     * starts with it. The first of the best results wins. Null when no result is close enough.
     */
    fun best(items: List<OnlineSeries>, title: String): OnlineSeries? {
        var best: OnlineSeries? = null
        var top = 1
        for (item in items) {
            val score = score(item.title, title)
            if (score > top) { best = item; top = score }
        }
        return best
    }
}

/** One series in one source. */
data class SearchHit(
    /** The ID of the installed source. */
    val source: String,
    val series: OnlineSeries,
)

/** One title of a search, with each source that has it. */
data class SearchGroup(
    val key: String,
    /** True for a novel. A comic and a novel with the same title are two groups. */
    val novels: Boolean,
    /** The title as the first source writes it. */
    val title: String,
    /** The first hit that gives a cover. */
    val cover: SearchHit?,
    val hits: List<SearchHit>,
) {
    val id: String get() = (if (novels) "novel " else "comic ") + key
}

/** The results of a search in many sources. The results of each source come in at a different time. */
class SearchResults(val query: String) {
    private val groups = mutableListOf<SearchGroup>()
    private val index = mutableMapOf<String, Int>()

    /** Adds the series of one source. A series with the same title as a series of another source of its kind goes into its group. */
    fun add(items: List<OnlineSeries>, source: String, novels: Boolean = false) {
        for (series in items) {
            val key = TitleMatch.key(series.title)
            if (key.isEmpty()) continue
            val hit = SearchHit(source, series)
            val new = SearchGroup(key, novels, series.title, hit.takeIf { series.cover != null }, listOf(hit))
            val at = index[new.id]
            if (at != null) {
                val group = groups[at]
                // One source can give the same title two times. The group keeps the first.
                if (group.hits.any { it.source == source }) continue
                groups[at] = group.copy(hits = group.hits + hit, cover = group.cover ?: hit.takeIf { series.cover != null })
            } else {
                index[new.id] = groups.size
                groups += new
            }
        }
    }

    /**
     * The groups, with the best match first: the same title, then the title that more sources have,
     * then the order in which the results came.
     */
    val sorted: List<SearchGroup>
        get() = groups.withIndex().sortedWith(
            compareByDescending<IndexedValue<SearchGroup>> { TitleMatch.score(it.value.title, query) }
                .thenByDescending { it.value.hits.size }
                .thenBy { it.index },
        ).map { it.value }
}

/** Chooses the source of a title. */
object SourceChoice {
    /**
     * The number of different chapters. Some sources give one chapter two or more times,
     * once for each group that translated it. A chapter with no number counts one time.
     */
    fun distinctChapters(chapters: List<OnlineChapter>): Int =
        chapters.mapNotNull { it.number }.toSet().size + chapters.count { it.number == null }

    /** The source with the most chapters. When two sources have the same number, the first one wins. A source with no answer has null. */
    fun best(chapters: List<Pair<String, Int?>>): String? {
        var best: Pair<String, Int>? = null
        for ((source, count) in chapters) {
            if (count == null || count <= 0) continue
            if (best == null || count > best.second) best = source to count
        }
        return best?.first ?: chapters.firstOrNull()?.first
    }
}

/**
 * Puts the lists of some sources into one list: the first of each source, then the second of each, and so on.
 * A title that an earlier source gave does not come two times.
 */
object TitleMix {
    fun roundRobin(lists: List<List<SearchHit>>, limit: Int = Int.MAX_VALUE): List<SearchHit> {
        val mixed = mutableListOf<SearchHit>()
        val seen = mutableSetOf<String>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) {
            for (list in lists) {
                if (i >= list.size) continue
                val key = TitleMatch.key(list[i].series.title)
                if (key.isEmpty() || !seen.add(key)) continue
                mixed += list[i]
                if (mixed.size == limit) return mixed
            }
        }
        return mixed
    }
}
