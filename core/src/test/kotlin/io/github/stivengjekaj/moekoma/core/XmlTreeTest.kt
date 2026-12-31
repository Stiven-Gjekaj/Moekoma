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
}
