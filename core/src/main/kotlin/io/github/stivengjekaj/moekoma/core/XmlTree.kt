package io.github.stivengjekaj.moekoma.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A small tree of an XML document. The names are local names, with no prefix.
 * The keys of the attributes keep their prefix, such as "epub:type", and also have the local name.
 */
class XmlElement(val name: String, val attributes: Map<String, String>) {
    val children: List<XmlElement>
        get() = content.filterIsInstance<XmlElement>()

    /** The texts, which are strings, and the children, in the order of the document. */
    private val content = mutableListOf<Any>()

    /** The text of this element only, with no text of its children. */
    val text: String
        get() = content.filterIsInstance<String>().joinToString("")
    var parent: XmlElement? = null
        internal set

    operator fun get(attribute: String): String? = attributes[attribute]

    /** The first child with the name. */
    fun child(name: String): XmlElement? = children.firstOrNull { it.name == name }

    fun children(name: String): List<XmlElement> = children.filter { it.name == name }

    /** Each element below this one with the name, in the order of the document. */
    fun descendants(name: String): List<XmlElement> {
        val found = mutableListOf<XmlElement>()
        for (child in children) {
            if (child.name == name) found += child
            found += child.descendants(name)
        }
        return found
    }

    /**
     * The text of this element and of all elements below it, in the order of the document, with the spaces made one.
     * The reading of a word in <ruby> is not in it.
     */
    val allText: String
        get() = buildString { addText(this) }.onOneLine()

    private fun addText(text: StringBuilder) {
        for (part in content) {
            if (part !is XmlElement) {
                text.append(part)
                continue
            }
            if (part.name in readingNames) continue
            // An element such as a paragraph or a line break is apart from the text around it.
            val space = if (part.name in inlineNames) "" else " "
            text.append(space)
            part.addText(text)
            text.append(space)
        }
    }

    companion object {
        /** The elements of XHTML and FB2 that mark words in a line. The text goes on through them with no space. */
        private val inlineNames = setOf(
            "a", "abbr", "acronym", "b", "bdi", "bdo", "big", "cite", "code", "del", "dfn", "em", "emphasis", "font", "i", "ins",
            "kbd", "mark", "q", "rb", "ruby", "s", "samp", "small", "span", "strike", "strikethrough", "strong", "style", "sub", "sup",
            "time", "tt", "u", "var", "wbr",
        )

        /** The reading above a word of Japanese or Chinese, and the brackets around it. It is a note and not a part of the line. */
        private val readingNames = setOf("rt", "rtc", "rp")

        /**
         * Parses a document. A document of XHTML can use the entities of HTML, such as &nbsp;, which XML does not know.
         * The parser stops at them, or leaves them out when the document has a DOCTYPE. So they become characters first.
         */
        fun parse(data: ByteArray): XmlElement? {
            // The parser gets characters, so the declaration with the encoding of the file goes.
            val text = TextDecoding.decodeMarkup(data).replace(Regex("""^\s*<\?xml[^>]*\?>"""), "")
            val own = ownEntities(text)
            val known = Regex("&([A-Za-z][A-Za-z0-9._-]*);").replace(text) { match ->
                val name = match.groupValues[1]
                val value = if (name in xmlEntities) match.value else own[name] ?: Xhtml.unescape(match.value)
                if (value == match.value) value else Xhtml.escape(value)
            }
            return build(InputSource(StringReader(known)))
        }

        /**
         * The short texts that the DOCTYPE of the document gives a name. The parser of Android leaves them out.
         * A long text, or one with an element or with another entity, stays for the parser.
         */
        private fun ownEntities(text: String): Map<String, String> {
            val start = text.indexOf("<!DOCTYPE")
            if (start < 0) return emptyMap()
            val end = text.indexOf("]>", start)
            if (end < 0) return emptyMap()
            return Regex("""<!ENTITY\s+([A-Za-z][A-Za-z0-9._-]*)\s+(?:"([^"<%]{0,200})"|'([^'<%]{0,200})')\s*>""")
                .findAll(text.substring(start, end))
                .map { it.groupValues[1] to Xhtml.unescape(it.groupValues[2] + it.groupValues[3]) }
                .filter { (_, value) -> !Regex("&[A-Za-z]").containsMatchIn(value) }
                .toList().asReversed().toMap()
        }

        private val xmlEntities = setOf("amp", "lt", "gt", "quot", "apos")

        private fun build(source: InputSource): XmlElement? = runCatching {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            // A file of a book must not load another file or a URL.
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            builder.setErrorHandler(null)
            convert(builder.parse(source).documentElement, null, 1)
        }.getOrNull()

        /** The code that reads a tree calls itself for each level, so a very deep document can fill the stack. */
        private const val MAXIMUM_DEPTH = 200

        private fun convert(node: Element, parent: XmlElement?, depth: Int): XmlElement {
            require(depth <= MAXIMUM_DEPTH) { "The document is too deep." }
            val attributes = linkedMapOf<String, String>()
            val list = node.attributes
            for (i in 0 until list.length) {
                val attribute = list.item(i)
                attributes[attribute.nodeName] = attribute.nodeValue
            }
            for (i in 0 until list.length) {
                val attribute = list.item(i)
                val local = attribute.localName ?: attribute.nodeName.substringAfter(':')
                attributes.putIfAbsent(local, attribute.nodeValue)
            }
            val element = XmlElement(node.localName ?: node.nodeName.substringAfter(':'), attributes)
            element.parent = parent
            var child = node.firstChild
            while (child != null) {
                when (child.nodeType) {
                    Node.ELEMENT_NODE -> element.content += convert(child as Element, element, depth + 1)
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> element.content += child.nodeValue
                }
                child = child.nextSibling
            }
            return element
        }
    }
}

/** Makes each run of spaces one space. A no-break space is a space too, as in Swift. */
internal fun String.onOneLine(): String {
    val text = this
    return buildString {
        for (ch in text) {
            if (ch.isWhitespace()) {
                if (isNotEmpty() && last() != ' ') append(' ')
            } else {
                append(ch)
            }
        }
    }.trimEnd()
}
