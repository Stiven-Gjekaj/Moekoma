package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Test

class XmlTreeTest {
    private fun parse(source: String) = XmlElement.parse(source.toByteArray())!!

    @Test fun readsTheEntitiesOfHtml() {
        for (doctype in listOf("", "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\">")) {
            val root = parse("<?xml version=\"1.0\"?>$doctype<p title=\"&Eacute;t&eacute;\">Le caf&eacute;&nbsp;noir &beta;</p>")
            assertEquals("Le café\u00A0noir β", root.text)
            assertEquals("Été", root["title"])
        }
    }

    @Test fun keepsTheEntitiesOfXml() {
        val root = parse("<p t='it&apos;s'>a &lt;b&gt; &amp;eacute; &quot;c&quot;</p>")
        assertEquals("a <b> &eacute; \"c\"", root.text)
        assertEquals("it's", root["t"])
    }

    @Test fun readsAnEntityThatTheDocumentDefines() {
        assertEquals("By Gogol himself.", parse("<!DOCTYPE p [<!ENTITY name \"Gogol\">]><p>By &name; himself.</p>").text)
    }

    /** The app imports in a thread that has a small stack. */
    @Test fun refusesADocumentThatIsTooDeep() {
        for ((depth, text) in listOf(100 to "x", 1_000 to null, 5_000 to null)) {
            val source = "<section>".repeat(depth) + "x" + "</section>".repeat(depth)
            var found: String? = "no answer"
            Thread(null, { found = XmlElement.parse(source.toByteArray())?.allText }, "small", 512 * 1024).apply { start(); join() }
            assertEquals(text, found)
        }
    }

    @Test fun readsTheOtherFormsOfAnEntityOfTheDocument() {
        assertEquals("(c) 2026 A & B", parse("<!DOCTYPE p [<!ENTITY copy '(c)'> <!ENTITY pub.a \"A &#38; B\">]><p>&copy; 2026 &pub.a;</p>").text)
    }

    @Test fun keepsTheOrderOfTheText() {
        for ((source, text) in listOf(
            "<p>She <emphasis>never</emphasis> said <strong>that</strong> to him.</p>" to "She never said that to him.",
            "<p>un<emphasis>believ</emphasis>able</p>" to "unbelievable",
            "<title><p>Part One</p><p>Dawn</p></title>" to "Part One Dawn",
            "<a href='x'>The <i>Beagle</i> sails</a>" to "The Beagle sails",
            "<a><span>Chapter</span> 1</a>" to "Chapter 1",
            "<a>One<br/>Two</a>" to "One Two",
        )) assertEquals(text, XmlElement.parse(source.toByteArray())!!.allText)
    }

    @Test fun aPlaceForALineBreakDoesNotCutAWord() {
        assertEquals("Donaudampfschiff", XmlElement.parse("<a>Donau<wbr/>dampf<wbr/>schiff</a>".toByteArray())!!.allText)
    }

    @Test fun theReadingAboveAWordIsNotInTheText() {
        for ((source, text) in listOf(
            "<a><ruby>東<rt>とう</rt>京<rt>きょう</rt></ruby>の朝</a>" to "東京の朝",
            "<a><ruby><rb>漢</rb><rp>(</rp><rt>かん</rt><rp>)</rp></ruby>字</a>" to "漢字",
        )) assertEquals(text, XmlElement.parse(source.toByteArray())!!.allText)
    }
}
