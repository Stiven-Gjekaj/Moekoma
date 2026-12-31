package io.github.stivengjekaj.moekoma.core

import java.io.File
import java.util.Base64
import java.util.Locale

/** Reads a TXT or an HTML file into the folder of a book as a novel. */
object TextImporter {
    /** A long text with no headings gets parts of about this many characters. */
    internal const val PART_LENGTH = 60_000

    /**
     * The pattern of a heading.
     * "Part" and "book" also start lines of prose, so such a word needs a number: "2", "IV", "Two", or "the First".
     * Digits permit any text after them. A number in letters is also a usual word, so the text after it has a rule.
     * "Part One The Sea" and "Part one: the sea" are headings, and "part one of the plan" is prose.
     */
    private val heading = run {
        val units = "zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
        val teens = "(?:thir|four|fif|six|seven|eigh|nine)teen(?:th)?"
        val tens = "(?:twen|thir|for|fif|six|seven|eigh|nine)(?:ty|tieth)"
        val large = "(?:hundred|thousand)(?:th)?"
        val ordinals = "first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|eleventh|twelfth"
        val word = """(?:$units|$teens|$tens|$large|$ordinals)\b"""
        // A dash with spaces is not in a number: "Chapter One - One night" has the title "One night".
        val join = """(?:\s+|[-\x{2010}\x{2011}])"""
        // The "*+" keeps all the words of a number. If not, "twenty-one of us" is "twenty", a dash, and a title.
        val words = """(?:the\s+)?$word(?:$join(?:(?:and|&)$join)?$word)*+"""
        val theLast = """the\s+(?:last|final|\d+(?:st|nd|rd|th))\b"""
        // Some old books write IIII for IV.
        val roman = """(?=[ivxlcdm])m{0,3}(?:cm|cd|d?c{0,4})(?:xc|xl|l?x{0,4})(?:ix|iv|v?i{0,4})\b"""

        // After a number in letters: the end, a separator, or a space and no small letter. A comma can be before the space.
        // "One-half" is a usual word.
        val separator = """\s*(?:[.:：…–—)\]]|-(?!(?-i:\p{Ll})))"""
        val end = """(?=\s*$|$separator|,?\s+(?-i:[^\p{Ll}\s]))"""
        val inLetters = "(?:$words|$theLast|$roman)$end"

        val before = """[\s.:：#№(\[–—-]*(?:(?:no\.|no(?=\s*\d)|number\b)\s*)?"""
        val numbered = """(?:(?:chapter|part|volume|book)\b|chap\.)$before(?:\p{N}|$inLetters)"""
        val named = """(?:prologue|epilogue|interlude|afterword|side story)\b"""
        val asian = "第[0-9０-９〇零一二三四五六七八九十百千两]+[章話话節节回卷部].{0,40}"
        Regex("""^\s*(?:(?:$numbered|$named)[^\n]{0,80}|$asian)\s*$""", RegexOption.IGNORE_CASE)
    }

    fun importText(data: ByteArray, fileName: String, folder: File): ImportedNovel = guarded(folder) {
        val text = TextDecoding.decode(data).nonEmpty() ?: throw NovelException.NoChapters()
        ImportedNovel(write(split(text), ComicImporter.title(fileName), folder = folder), null)
    }

    fun importHtml(data: ByteArray, fileName: String, folder: File): ImportedNovel = guarded(folder) {
        folder.mkdirs()
        File(folder, "chapter.html").writeBytes(data)
        val html = TextDecoding.decodeMarkup(data)
        val found = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(html)
            ?.let { EpubImporter.stripTags(it.value) }.nonEmpty()
        val novel = Novel(title = found ?: ComicImporter.title(fileName), chapters = listOf(Novel.Chapter(path = "chapter.html")))
        novel.save(folder)
        ImportedNovel(novel, null)
    }

    /**
     * The chapters of a text: a line such as "Chapter 12", "Prologue", or "第十二章" starts a chapter.
     * With fewer than two headings, a long text gets parts at the ends of paragraphs.
     */
    fun split(text: String): List<Pair<String?, String>> {
        val normal = text.replace("\r\n", "\n").replace('\r', '\n')
        val chapters = mutableListOf<Pair<String?, MutableList<String>>>(null to mutableListOf())
        var headings = 0
        for (line in normal.split("\n")) {
            if (line.length <= 90 && heading.matches(line)) {
                headings++
                chapters += line.trim() to mutableListOf()
            } else {
                chapters.last().second += line
            }
        }
        if (headings >= 2) {
            val result = chapters.map { it.first to it.second.joinToString("\n") }.toMutableList()
            // The text before the first heading is a chapter only when it has text.
            if (result.first().second.isBlank()) result.removeAt(0)
            // A line of a table of contents looks like a chapter with no text. The real chapter comes later.
            val later = mutableSetOf<String>()
            return result.asReversed().filter { (title, words) ->
                val isNew = title == null || later.add(title.lowercase())
                isNew || words.isNotBlank()
            }.asReversed()
        }
        if (normal.length <= PART_LENGTH) return listOf(null to normal)
        val parts = mutableListOf<Pair<String?, String>>()
        val current = StringBuilder()
        for (paragraph in normal.split("\n").flatMap(::cut)) {
            current.append(paragraph).append('\n')
            if (current.length >= PART_LENGTH) {
                parts += "Part ${parts.size + 1}" to current.toString()
                current.setLength(0)
            }
        }
        if (current.isNotBlank()) parts += "Part ${parts.size + 1}" to current.toString()
        return parts
    }

    /** Cuts a line that is longer than a part. Each cut is after the end of a sentence, or else after a space. */
    private fun cut(line: String): List<String> {
        val pieces = mutableListOf<String>()
        var start = 0
        while (line.length - start > PART_LENGTH) {
            val limit = start + PART_LENGTH
            val near = line.substring(limit, minOf(limit + 1_000, line.length))
            val end = near.indexOfFirst { it in ".!?。！？" }.takeIf { it >= 0 } ?: near.indexOf(' ')
            var next = limit + end + 1
            // The two halves of a character such as an emoji stay together.
            if (end < 0 && line[next].isLowSurrogate()) next++
            // A quotation mark after the sentence is a part of it.
            while (end >= 0 && next < line.length && line[next] in "\"'\u201D\u2019}」』") next++
            pieces += line.substring(start, next)
            start = next
        }
        return pieces + line.substring(start)
    }

    /** The heading and the paragraphs of a chapter of plain text. */
    internal fun body(title: String?, text: String): String =
        (title?.let { "<h2>${Xhtml.escape(it)}</h2>\n" } ?: "") + Xhtml.paragraphs(text)

    internal fun write(chapters: List<Pair<String?, String>>, title: String, author: String? = null, summary: String? = null, language: String? = null, folder: File): Novel {
        val dir = File(folder, "chapters").apply { mkdirs() }
        val list = chapters.mapIndexed { index, (chapterTitle, text) ->
            val name = "%04d.xhtml".format(Locale.ROOT, index + 1)
            File(dir, name).writeText(Xhtml.document(chapterTitle, body(chapterTitle, text), language))
            Novel.Chapter(title = chapterTitle, path = "chapters/$name")
        }
        val novel = Novel(title = title, author = author, summary = summary, language = language, chapters = list)
        novel.save(folder)
        return novel
    }
}

/** Reads a FictionBook 2 file, the common format of Russian e-books. */
object Fb2Importer {
    fun importBook(data: ByteArray, fileName: String, folder: File): ImportedNovel = guarded(folder) {
        val root = XmlElement.parse(data) ?: throw NovelException.NoPackage()
        File(folder, "chapters/images").mkdirs()

        // The images are in base64, in <binary> elements at the end of the file.
        val images = mutableMapOf<String, String>()
        root.children("binary").forEachIndexed { index, binary ->
            val id = binary["id"] ?: return@forEachIndexed
            val bytes = runCatching { Base64.getMimeDecoder().decode(binary.text) }.getOrNull() ?: return@forEachIndexed
            val ext = if ("png" in (binary["content-type"] ?: "image/jpeg")) "png" else "jpg"
            val name = "images/$index.$ext"
            File(folder, "chapters/$name").writeBytes(bytes)
            images[id] = name
        }

        val info = root.child("description")?.child("title-info")
        val title = info?.child("book-title")?.allText.nonEmpty() ?: ComicImporter.title(fileName)
        val author = info?.children("author")?.map { author ->
            listOf("first-name", "middle-name", "last-name").mapNotNull { author.child(it)?.allText.nonEmpty() }.joinToString(" ")
        }?.filter { it.isNotEmpty() }?.joinToString(", ").nonEmpty()
        val summary = info?.child("annotation")?.allText.nonEmpty()
        val language = info?.child("lang")?.allText.nonEmpty()

        fun href(element: XmlElement): String? {
            val link = element["href"] ?: element["l:href"] ?: element["xlink:href"] ?: return null
            return images[link.removePrefix("#")]
        }

        fun picture(element: XmlElement): String = href(element)?.let { "<p><img src=\"$it\" alt=\"\"/></p>" } ?: ""

        fun pictures(element: XmlElement): String = element.descendants("image").joinToString("") { picture(it) }

        /** The text of the element in a tag, then the images that are in the text. */
        fun block(tag: String, element: XmlElement): String {
            val text = element.allText
            val pictures = pictures(element)
            return (if (text.isEmpty() && pictures.isNotEmpty()) "" else "<$tag>${Xhtml.escape(text)}</$tag>") + pictures
        }

        fun render(element: XmlElement): String = when (val name = element.name) {
            "subtitle", "title" -> block("h3", element)
            "empty-line" -> "<br/>"
            "image" -> picture(element)
            "poem", "stanza", "cite", "epigraph" -> "<blockquote>" + element.children.joinToString("\n") { render(it) } + "</blockquote>"
            "table", "tr" -> "<$name>" + element.children.joinToString("") { render(it) } + "</$name>"
            "td", "th" -> "<$name>${Xhtml.escape(element.allText)}${pictures(element)}</$name>"
            "p", "v", "text-author" -> block("p", element)
            // An element that the importer does not know keeps its text.
            else -> if (element.text.isBlank()) element.children.joinToString("\n") { render(it) } else block("p", element)
        }

        /** The parts of a section or a body that are not its title and not its sections. */
        fun content(element: XmlElement): String =
            element.children.filter { it.name != "section" && it.name != "title" }.joinToString("\n") { render(it) }

        // Each section with text is a chapter. A section that only holds sections gives its title to the first of them.
        val chapters = mutableListOf<Pair<String?, String>>()
        fun add(name: String?, heading: String?, body: String) {
            chapters += name to ((heading?.let { "<h2>${Xhtml.escape(it)}</h2>\n" } ?: "") + body)
        }
        fun walk(section: XmlElement, inherited: String?) {
            val own = section.child("title")?.allText.nonEmpty()
            val body = content(section)
            val subsections = section.children("section")
            val joined = listOfNotNull(inherited, own).joinToString(": ").nonEmpty()
            if (body.isNotBlank() || subsections.isEmpty()) {
                add(joined, own, body)
                subsections.forEach { walk(it, null) }
            } else {
                subsections.forEachIndexed { index, sub -> walk(sub, if (index == 0) joined else null) }
            }
        }
        for (body in root.children("body")) {
            if (body["name"] == "notes") continue
            // The text before the first section, such as the epigraph of the book, is a chapter.
            content(body).nonEmpty()?.let { start ->
                val name = body.child("title")?.allText.nonEmpty()
                add(name, name, start)
            }
            body.children("section").forEach { walk(it, null) }
        }
        if (chapters.isEmpty()) throw NovelException.NoChapters()

        val list = chapters.mapIndexed { index, (chapterTitle, body) ->
            val name = "%04d.xhtml".format(Locale.ROOT, index + 1)
            File(folder, "chapters/$name").writeText(Xhtml.document(chapterTitle, body, language))
            Novel.Chapter(title = chapterTitle, path = "chapters/$name")
        }
        val cover = info?.child("coverpage")?.child("image")?.let(::href)?.let { File(folder, "chapters/$it") }
        val novel = Novel(title = title, author = author, summary = summary, language = language, chapters = list)
        novel.save(folder)
        ImportedNovel(novel, cover)
    }
}

/** On a fault, the folder of the book does not stay. A damaged file can also fill the memory, which is not an Exception. */
internal inline fun <T> guarded(folder: File, body: () -> T): T = try {
    body()
} catch (e: Throwable) {
    folder.deleteRecursively()
    throw e
}
