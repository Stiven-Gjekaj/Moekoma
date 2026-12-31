package io.github.stivengjekaj.moekoma.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jsoup.parser.Parser
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** The chapters of a novel or of an online series in the folder of its book. Each importer of text writes it. */
@Serializable
data class Novel(
    val title: String,
    val author: String? = null,
    val summary: String? = null,
    val language: String? = null,
    /** True when the pages go from the right to the left, as in a Japanese novel. */
    val rightToLeft: Boolean = false,
    val chapters: List<Chapter>,
) {
    @Serializable
    data class Chapter(
        /** The title from the table of contents, or null when the book does not give one. */
        val title: String? = null,
        /** The path of the XHTML or HTML file, from the folder of the book. */
        val path: String,
        /** The ID of the chapter in its online source. Its file comes when the user opens it. */
        val remote: String? = null,
    ) {
        init {
            // The pages of a chapter are in a folder with the path less its extension. A backup of another person can
            // have a path that leaves the folder of the book.
            require(staysInBook(path) && staysInBook(path.substringBeforeLast('.'))) { "The path leaves the folder of the book." }
        }

        private fun staysInBook(path: String) =
            EpubImporter.safePath(path) != null && '\u0000' !in path && path.substringAfterLast('/') != "."
    }

    /** A novel after a merge, and what the merge did to the list of its chapters. */
    data class Merged(
        val novel: Novel,
        /** The indices of the new chapters. */
        val added: List<Int>,
        /** The new index of each chapter that the novel had before. */
        val places: List<Int>,
    )

    /**
     * Adds the chapters of the source that the novel does not have yet, each at its place in the order of the source.
     * A chapter that the source removed stays, so that its file and the place in it do not go.
     */
    fun merge(online: List<OnlineChapter>, fileExtension: String = "html"): Merged {
        val old = chapters
        val source = online.associateBy { stableId(it.id) }
        val indices = mutableMapOf<String, Int>()
        old.forEachIndexed { index, chapter -> chapter.remote?.let { indices.putIfAbsent(stableId(it), index) } }
        val known = online.distinctBy { stableId(it.id) }.mapNotNull { indices[stableId(it.id)] }
        // When the source changed its order, a place between two old chapters means nothing. The new chapters go to the end.
        val ordered = known.zipWithNext().all { (a, b) -> a <= b }

        // The new chapters that come before each old chapter. The last list is the end of the novel.
        val before = List(old.size + 1) { mutableListOf<Chapter>() }
        var place = if (ordered) known.firstOrNull() ?: old.size else old.size
        var count = old.size
        for (chapter in online.distinctBy { stableId(it.id) }) {
            val index = indices[stableId(chapter.id)]
            if (index == null) {
                before[place] += Chapter(chapter.title, "chapters/%05d.%s".format(Locale.ROOT, ++count, fileExtension), chapter.id)
            } else if (ordered) {
                place = index + 1
                // A chapter that the source removed stays next to the chapter before it.
                while (place < old.size && old[place].remote?.let { stableId(it) in source } != true) place++
            }
        }

        val all = mutableListOf<Chapter>()
        val added = mutableListOf<Int>()
        val places = mutableListOf<Int>()
        before.forEachIndexed { index, new ->
            added += all.size until all.size + new.size
            all += new
            val chapter = old.getOrNull(index) ?: return@forEachIndexed
            places += all.size
            // The source can give a new memo for a chapter that the novel has.
            all += chapter.remote?.let { source[stableId(it)] }?.let { chapter.copy(remote = it.id) } ?: chapter
        }
        return Merged(copy(chapters = all), added, places)
    }

    /** The place in this novel of a chapter of an older copy, such as the copy of an open reader. A merge keeps the path of each chapter. */
    fun place(index: Int, from: Novel): Int? {
        val path = from.chapters.getOrNull(index)?.path ?: return null
        // Two chapters of a file can have the same path, and then their places do not move.
        if (chapters.getOrNull(index)?.path == path) return index
        return chapters.indexOfFirst { it.path == path }.takeIf { it >= 0 }
    }

    /** The place in this novel of each chapter of the source that the novel has, by the ID in the list of the source. */
    fun places(online: List<OnlineChapter>): Map<String, Int> {
        val indices = mutableMapOf<String, Int>()
        chapters.forEachIndexed { index, chapter -> chapter.remote?.let { indices.putIfAbsent(stableId(it), index) } }
        return online.mapNotNull { chapter -> indices[stableId(chapter.id)]?.let { chapter.id to it } }.toMap()
    }

    fun save(folder: File) {
        File(folder, FILE_NAME).writeText(json.encodeToString(serializer(), this))
    }

    /**
     * The place in the list of the source of the chapter at [place] in the book. The two are not the same number,
     * because the book keeps the chapters that the source removed. For such a chapter, it is the next chapter that the
     * source has, or the last one before it.
     */
    fun index(place: Int, online: List<OnlineChapter>): Int? {
        if (place !in chapters.indices) return null
        val indices = mutableMapOf<String, Int>()
        online.forEachIndexed { index, chapter -> indices.putIfAbsent(stableId(chapter.id), index) }
        fun index(chapter: Chapter) = chapter.remote?.let { indices[stableId(it)] }
        return chapters.drop(place).firstNotNullOfOrNull(::index) ?: chapters.take(place).asReversed().firstNotNullOfOrNull(::index)
    }

    companion object {
        const val FILE_NAME = "novel.json"
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; explicitNulls = false }

        fun load(folder: File): Novel = json.decodeFromString(serializer(), File(folder, FILE_NAME).readText())
    }
}

/**
 * The part of the ID of a chapter or a series that stays the same. A Mihon source puts a memo that can change after the first line.
 * An ID that a source reads from a page can start with a line break, and that break ends nothing.
 */
internal fun stableId(id: String) = id.trimStart().substringBefore('\n')

/** Writes text as simple XHTML, so that each importer of text gives the same kind of chapter. */
object Xhtml {
    /**
     * Escapes the signs of XML, and leaves out the characters that XML does not permit, such as a form feed.
     * One such character stops the parser, and the reader then shows no more of the chapter.
     */
    fun escape(text: String): String {
        val out = StringBuilder(text.length)
        for ((index, ch) in text.withIndex()) {
            when (ch) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\t', '\n', '\r' -> out.append(ch)
                in '\u0000'..'\u001F', '\uFFFE', '\uFFFF' -> Unit
                // One half of a pair is not a character.
                in '\uD800'..'\uDBFF' -> if (text.getOrNull(index + 1)?.isLowSurrogate() == true) out.append(ch)
                in '\uDC00'..'\uDFFF' -> if (text.getOrNull(index - 1)?.isHighSurrogate() == true) out.append(ch)
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    /** Changes the entities of HTML into their characters. An entity that HTML does not know stays. */
    fun unescape(text: String): String = Parser.unescapeEntities(text, true)

    fun document(title: String?, body: String, language: String? = null): String {
        val lang = language?.let { " xml:lang=\"${escape(it)}\" lang=\"${escape(it)}\"" } ?: ""
        return """
            |<?xml version="1.0" encoding="UTF-8"?>
            |<!DOCTYPE html>
            |<html xmlns="http://www.w3.org/1999/xhtml"$lang>
            |<head><meta charset="UTF-8"/><title>${escape(title ?: "")}</title></head>
            |<body>
            |$body
            |</body>
            |</html>
        """.trimMargin()
    }

    /** The paragraphs of plain text. A blank line ends a paragraph. With no blank line, each line is a paragraph. */
    fun paragraphs(text: String): String {
        // A blank line at the start or at the end is not between two paragraphs.
        val normal = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        val blocks = if ("\n\n" in normal) normal.split("\n\n").map { it.replace('\n', ' ') } else normal.split("\n")
        return blocks.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n") { "<p>${escape(it)}</p>" }
    }
}

/** Reads text in the encoding that it has. Android has no tool for this, so the rules here find the encoding. */
object TextDecoding {
    fun decode(data: ByteArray): String {
        if (data.has(0xEF, 0xBB, 0xBF)) return String(data, 3, data.size - 3, Charsets.UTF_8)
        if (data.has(0xFF, 0xFE) || data.has(0xFE, 0xFF)) return String(data, Charsets.UTF_16)
        utf16BigEndian(data)?.let { return String(data, if (it) Charsets.UTF_16BE else Charsets.UTF_16LE) }
        (strict(data, Charsets.UTF_8) ?: damagedUtf8(data))?.let { return it }
        return String(data, detect(data))
    }

    /** Reads XML or HTML. The encoding that the start of the file names comes before a guess. */
    fun decodeMarkup(data: ByteArray): String {
        // The mark at the start of a Unicode text is correct also when the name is not.
        if (data.has(0xEF, 0xBB, 0xBF) || data.has(0xFF, 0xFE) || data.has(0xFE, 0xFF)) return decode(data)
        val start = String(data, 0, minOf(data.size, 1024), Charsets.ISO_8859_1)
        val name = markupEncoding.find(start)?.groupValues?.get(1)?.lowercase() ?: return decode(data)
        // As in a browser, the old names of these encodings mean the larger encodings that hold them.
        val larger = mapOf("gb2312" to "GB18030", "gbk" to "GB18030", "iso-8859-1" to "windows-1252")
        val charset = runCatching { Charset.forName(larger[name] ?: name) }.getOrNull()
        // The name is readable as one byte for each letter, so the text is not UTF-16.
        if (charset == null || charset.name().startsWith("UTF-")) return decode(data)
        return String(data, charset)
    }

    private val markupEncoding = Regex("""(?:<\?xml[^>]*?encoding|<meta[^>]*?charset)\s*=\s*["']?([A-Za-z0-9_.:-]+)""", RegexOption.IGNORE_CASE)

    /** Finds the encoding of a text that is not Unicode, from a part of it that has bytes above 0x7F. */
    private fun detect(data: ByteArray): Charset {
        val start = maxOf(data.indexOfFirst { it < 0 } - 1024, 0)
        val sample = data.copyOfRange(start, minOf(start + 65_536, data.size))
        // Many old web novels are in Shift JIS, and it gives kana. Other text in Shift JIS gives half-width kana or
        // wrong characters.
        val shiftJis = Charset.forName("Shift_JIS")
        val japanese = String(sample, shiftJis)
        val kana = japanese.count { it.code in 0x3040..0x30FF }
        val strange = japanese.count { it.code in 0xFF61..0xFF9F || it == '\uFFFD' }
        if (kana > 0 && strange * 20 < japanese.length) return shiftJis

        val high = sample.map { it.toInt() and 0xFF }.filter { it >= 0x80 }
        // Russian text has a byte above 0x7F for almost each letter. In KOI8-R, the small letters are 0xC0 to 0xDF.
        // In Windows-1251, these are the capital letters.
        val small = high.count { it in 0xC0..0xDF }
        val letters = high.count { it >= 0xC0 }
        if (small * 10 > high.size * 7 && letters * 20 > high.size * 19 && high.size * 3 > sample.size) return Charset.forName("KOI8-R")
        return Charset.forName(pairs(sample) ?: western(sample, high.size, letters))
    }

    /** The encoding of an Asian text, which has two bytes for each character, or null for another text. */
    private fun pairs(sample: ByteArray): String? {
        fun at(index: Int) = if (index < sample.size) sample[index].toInt() and 0xFF else 0
        var index = 0
        var count = 0
        var wrong = 0
        var lowSecond = 0
        var latin = 0
        var kana = 0
        var hangul = 0
        var words = 0
        while (index < sample.size) {
            val first = at(index)
            val second = at(index + 1)
            when {
                first < 0x80 -> { if (first or 0x20 in 0x61..0x7A) latin++; index++ }
                // GB18030 has some characters of four bytes.
                first in 0x81..0xFE && second in 0x30..0x39 && at(index + 2) in 0x81..0xFE && at(index + 3) in 0x30..0x39 -> { count++; index += 4 }
                first in 0x81..0xFE && second in 0x40..0xFE && second != 0x7F -> {
                    count++
                    if (second < 0x80) lowSecond++
                    if (first == 0xA4 || first == 0xA5) kana++
                    if (first in 0xB0..0xC8) hangul++
                    if (first >= 0xB0) words++
                    index += 2
                }
                // The text can stop in the middle of a character.
                else -> { if (index + 1 < sample.size) wrong++; index++ }
            }
        }
        // In a western text, a letter with an accent is alone, so many bytes have no correct second byte, or most of
        // the second bytes are usual letters between other usual letters.
        if (count == 0 || wrong * 20 > count || lowSecond * 5 > count * 3 && latin > count) return null
        return when {
            lowSecond * 10 > count -> "Big5"
            kana * 5 > count -> "EUC-JP"
            // GB18030 has many usual characters after 0xC8, and Korean has no Hangul there.
            hangul * 20 > words * 19 -> "EUC-KR"
            else -> "GB18030"
        }
    }

    /** The encoding of a text with one byte for each character. */
    private fun western(sample: ByteArray, high: Int, letters: Int): String {
        val latin = sample.count { (it.toInt() or 0x20) in 0x61..0x7A }
        // Most letters of a text in Cyrillic are above 0xBF.
        if (high * 2 > latin && letters * 2 > high) return "windows-1251"
        // The letters of Polish and Czech are signs in Windows-1252, and a sign is not after a letter there.
        val signs = sample.indices.count { index ->
            val before = if (index > 0) sample[index - 1].toInt() and 0xFF else 0
            when (sample[index].toInt() and 0xFF) {
                0x8A, 0x8D, 0x8E, 0x8F, 0x9A, 0x9D, 0x9E, 0x9F -> true
                0xA3, 0xA5, 0xAF, 0xB3, 0xB9, 0xBC, 0xBE, 0xBF -> before or 0x20 in 0x61..0x7A || before >= 0xC0
                else -> false
            }
        }
        return if (signs * 20 > high) "windows-1250" else "windows-1252"
    }

    /**
     * True for UTF-16 with no mark and the high byte first, false for the low byte first, or null for another text.
     * The high byte of a space and of a Latin letter is zero, and other text has no zero bytes.
     */
    private fun utf16BigEndian(data: ByteArray): Boolean? {
        val size = minOf(data.size, 65_536)
        val zeros = intArrayOf(0, 0)
        for (index in 0 until size) if (data[index].toInt() == 0) zeros[index % 2]++
        val most = maxOf(zeros[0], zeros[1])
        if (most <= 2 || most * 40 <= size || minOf(zeros[0], zeros[1]) * 20 >= most) return null
        return zeros[0] > zeros[1]
    }

    /**
     * The text when the data is UTF-8 with a few wrong bytes, or null. Text in another encoding has almost no correct
     * character of two bytes or more.
     */
    private fun damagedUtf8(data: ByteArray): String? {
        val text = String(data, Charsets.UTF_8)
        val wrong = text.count { it == '\uFFFD' }
        val correct = text.count { it.code >= 0x80 } - wrong
        return text.takeIf { wrong * 4 <= correct }
    }

    private fun strict(data: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data)).toString()
    } catch (e: CharacterCodingException) {
        null
    }
}

/** True when the data has these bytes from the place [at], such as the mark at the start of a kind of file. */
internal fun ByteArray.has(vararg bytes: Int, at: Int = 0): Boolean =
    size >= at + bytes.size && bytes.indices.all { this[at + it].toInt() and 0xFF == bytes[it] }
