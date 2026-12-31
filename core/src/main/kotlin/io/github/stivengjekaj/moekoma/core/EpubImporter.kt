package io.github.stivengjekaj.moekoma.core

import java.io.File
import java.net.URLDecoder

/** A novel that an importer wrote, and the image for its cover, when the book has one. */
data class ImportedNovel(val novel: Novel, val cover: File?)

/** The import of a book of text failed. */
sealed class NovelException(message: String) : ImportException(message) {
    /** The EPUB has no package file. */
    class NoPackage : NovelException("The book is damaged. It has no package file.")

    class NoChapters : NovelException("The book has no chapters.")

    /** The EPUB has DRM, so the text cannot be read. */
    class Encrypted : NovelException("The book has DRM. Moekoma reads only books with no DRM.")
}

/**
 * Reads an EPUB 2 or EPUB 3 into the folder of a book.
 * The importer copies every file of the EPUB into content/, and writes novel.json with the
 * chapters in the order of the spine and their titles from the table of contents.
 */
object EpubImporter {
    fun importBook(files: ComicFiles, fileName: String, folder: File): ImportedNovel {
        val content = File(folder, "content")
        try {
            content.mkdirs()
            val names = mutableListOf<String>()
            files.forEach { path, open ->
                val safe = safePath(path) ?: return@forEach
                val file = File(content, safe)
                file.parentFile.mkdirs()
                open().use { input -> file.outputStream().use { input.copyTo(it) } }
                names += normalize(safe)
            }
            val (novel, cover) = readPackage(content, names, ComicImporter.title(fileName))
            novel.save(folder)
            return ImportedNovel(novel, cover?.let { File(content, it) }?.takeIf { it.exists() })
        } catch (e: Throwable) {
            folder.deleteRecursively()
            throw e
        }
    }

    /** A path in the archive that stays in the folder, or null. */
    fun safePath(path: String): String? {
        val parts = path.split('/')
        if (parts.isEmpty() || path.startsWith("/") || ".." in parts || "" in parts) return null
        return parts.joinToString("/")
    }

    private data class Item(val href: String, val type: String, val properties: String)

    /**
     * The novel, and the path of its cover image from content/.
     * [files] has the path of each file of the archive.
     */
    private fun readPackage(content: File, files: List<String>, fallbackTitle: String): Pair<Novel, String?> {
        val known = files.toSet()
        val anyCase = files.asReversed().associateBy { it.lowercase() }

        /**
         * The path of the file that a link in [folder] points to. A book made on a computer can have a link with
         * another case than its file, and Android finds only the exact name.
         */
        fun resolve(href: String, folder: String): String {
            val link = href.substringBefore('#')
            val path = normalize("$folder/${decode(link)}")
            if (path in known) return path
            // Some tools also write the name of the file in the archive with percent signs.
            val raw = normalize("$folder/$link")
            return if (raw in known) raw else anyCase[path.lowercase()] ?: path
        }

        fun parse(path: String): XmlElement? = File(content, path).takeIf { it.isFile }?.let { XmlElement.parse(it.readBytes()) }

        // Fonts can be obfuscated with no DRM. Only an encrypted chapter stops the import.
        val encrypted = parse("META-INF/encryption.xml")?.descendants("CipherReference")?.mapNotNull { it["URI"] } ?: emptyList()
        if (encrypted.any { "htm" in it.lowercase() }) throw NovelException.Encrypted()
        val opfPath = parse("META-INF/container.xml")?.descendants("rootfile")?.firstOrNull()?.get("full-path")?.let { resolve(it, "") }
            ?: throw NovelException.NoPackage()
        val opf = parse(opfPath) ?: throw NovelException.NoPackage()

        val base = opfPath.substringBeforeLast('/', "")
        fun resolve(href: String): String = resolve(href, base)

        val manifest = linkedMapOf<String, Item>()
        for (item in opf.descendants("item")) {
            val id = item["id"] ?: continue
            val href = item["href"] ?: continue
            manifest[id] = Item(href, item["media-type"] ?: "", item["properties"] ?: "")
        }

        val metadata = opf.child("metadata")
        val title = metadata?.child("title")?.allText.nonEmpty() ?: fallbackTitle
        val author = metadata?.children("creator")?.map { it.allText }?.filter { it.isNotEmpty() }?.joinToString(", ").nonEmpty()
        val summary = metadata?.child("description")?.allText.nonEmpty()?.let(::stripTags)
        val language = metadata?.child("language")?.allText.nonEmpty()

        // The titles of the table of contents, by the path of their file.
        val titles = mutableMapOf<String, String>()
        val nav = manifest.values.firstOrNull { "nav" in it.properties.split(' ') }
        val navRoot = nav?.let { parse(resolve(it.href)) }
        if (nav != null && navRoot != null) {
            val navBase = resolve(nav.href).substringBeforeLast('/', "")
            val tocs = navRoot.descendants("nav").filter { "toc" in (it["epub:type"] ?: it["type"] ?: "") }
            for (link in (tocs.firstOrNull() ?: navRoot).descendants("a")) {
                val href = link["href"] ?: continue
                val text = link.allText.nonEmpty() ?: continue
                titles.putIfAbsent(resolve(href, navBase), text)
            }
        }
        val spine = opf.child("spine")
        // Some books do not name the NCX in the spine. Then its type finds it.
        val ncx = spine?.get("toc")?.let { manifest[it] } ?: manifest.values.firstOrNull { it.type == "application/x-dtbncx+xml" }
        val ncxRoot = ncx?.let { parse(resolve(it.href)) }
        if (titles.isEmpty() && ncx != null && ncxRoot != null) {
            val ncxBase = resolve(ncx.href).substringBeforeLast('/', "")
            for (point in ncxRoot.descendants("navPoint")) {
                val src = point.child("content")?.get("src") ?: continue
                val text = point.child("navLabel")?.allText.nonEmpty() ?: continue
                titles.putIfAbsent(resolve(src, ncxBase), text)
            }
        }

        val chapters = mutableListOf<Novel.Chapter>()
        for (itemref in spine?.children("itemref") ?: emptyList()) {
            val item = itemref["idref"]?.let { manifest[it] } ?: continue
            // EPUB 2 permits the old type of a chapter too.
            if ("html" !in item.type && item.type != "text/x-oeb1-document") continue
            val path = resolve(item.href)
            // A chapter with no file in the archive cannot open.
            if (path !in known) continue
            chapters += Novel.Chapter(title = titles[path], path = "content/$path")
        }
        if (chapters.isEmpty()) throw NovelException.NoChapters()
        if (encrypted.any { link -> chapters.any { it.path == "content/" + resolve(link, "") } }) throw NovelException.Encrypted()

        // The cover: EPUB 3 marks it, EPUB 2 names it in the metadata.
        val coverId = manifest.entries.firstOrNull { "cover-image" in it.value.properties.split(' ') }?.key
            ?: metadata?.children("meta")?.firstOrNull { it["name"] == "cover" }?.get("content")
        val coverHref = coverId?.let { manifest[it] }?.takeIf { it.type.startsWith("image/") }?.href
            ?: manifest.values.filter { it.type.startsWith("image/") && "cover" in it.href.lowercase() }.map { it.href }.sorted().firstOrNull()
        val novel = Novel(
            title = title, author = author, summary = summary, language = language,
            rightToLeft = spine?.get("page-progression-direction") == "rtl", chapters = chapters,
        )
        return novel to coverHref?.let(::resolve)
    }

    /** "OEBPS/text/../images/a.png" gives "OEBPS/images/a.png". */
    fun normalize(path: String): String {
        val parts = ArrayDeque<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> continue
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    private fun decode(text: String): String = runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)

    /** The text of HTML on one line, with no tags and no entities. */
    internal fun stripTags(html: String): String = Xhtml.unescape(html.replace(Regex("<[^>]+>"), " ")).onOneLine()
}
