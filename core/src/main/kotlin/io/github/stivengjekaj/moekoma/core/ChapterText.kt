package io.github.stivengjekaj.moekoma.core

import org.jsoup.parser.Parser

/** The text of a chapter as the page shows it, as in Asabunko. */
object ChapterText {
    /** These tags start or end a line of the page. The other tags are in a line, so "<b>W</b>onder" is one word. */
    private val blocks = setOf(
        "address", "article", "aside", "blockquote", "body", "br", "caption", "dd", "div", "dl", "dt", "fieldset", "figcaption", "figure",
        "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "img", "li", "main", "nav", "ol", "p", "pre", "section", "table",
        "td", "th", "tr", "ul",
    )

    /** The page does not show the text of these tags. */
    private val hidden = setOf("head", "script", "style")

    fun plain(html: String): String {
        val out = StringBuilder(html.length)
        fun space() { if (out.isNotEmpty() && out.last() != ' ') out.append(' ') }
        var at = 0
        while (at < html.length) {
            val char = html[at]
            // A "<" starts a tag only before a letter, "/", "!", or "?". In "I <3 you", it is a part of the text.
            val next = html.getOrElse(at + 1) { ' ' }
            if (char != '<' || !(isLetter(next) || next in "/!?")) {
                if (char == ' ' || char in '\t'..'\r') space() else out.append(char)
                at++
                continue
            }
            if (html.startsWith("<!--", at)) {
                at = html.indexOf("-->", at + 4).let { if (it < 0) html.length else it + 3 }
                continue
            }
            val closes = next == '/'
            val start = at + if (closes) 2 else 1
            var index = start
            while (index < html.length && (isLetter(html[index]) || html[index] in '0'..'9')) index++
            val name = html.substring(start, index).lowercase()
            // A ">" in the value of an attribute does not end the tag.
            var quote: Char? = null
            while (index < html.length && (quote != null || html[index] != '>')) {
                val now = html[index]
                if (quote != null) { if (now == quote) quote = null } else if (name.isNotEmpty() && (now == '"' || now == '\'')) quote = now
                index++
            }
            val empty = html[index - 1] == '/'
            at = minOf(index + 1, html.length)
            if (name in blocks) space()
            if (name in hidden && !closes && !empty) at = html.indexOf("</$name", at, ignoreCase = true).let { if (it < 0) html.length else it }
        }
        val text = if ('&' in out) Parser.unescapeEntities(out.toString(), false) else out.toString()
        return text.replace('\u00A0', ' ').replace("\u00AD", "").trim(' ')
    }

    private fun isLetter(char: Char) = char in 'a'..'z' || char in 'A'..'Z'
}
