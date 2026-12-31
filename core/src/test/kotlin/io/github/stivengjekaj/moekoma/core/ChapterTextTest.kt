package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterTextTest {
    @Test fun readsTheTextThatThePageShows() {
        val html = """
            <html><HEAD><title>Title</title><style>.a > b { margin-top: 3px }</style></HEAD>
            <body><!-- a <b>note</b> --><p title="a > b">Salt &amp; Pepper.</p><p>A <b>W</b>onder,<br/>the caf&eacute;&#160;shut. Hy${'\u00AD'}phen &lt;p&gt;</p>
            <script src="a.js"/><p>End</p><script>let word = 1;</script></body></html>
        """
        assertEquals("Salt & Pepper. A Wonder, the café shut. Hyphen <p> End", ChapterText.plain(html))
        assertEquals("no tags &", ChapterText.plain("no tags &"))
        assertEquals("", ChapterText.plain(""))
        assertEquals("", ChapterText.plain("<style>p { color: red }"))
    }

    @Test fun keepsASignThatStartsNoTag() {
        assertEquals("I <3 you, don't go. It's late.", ChapterText.plain("<p>I <3 you, don't go.</p><p>It's late.</p>"))
        assertEquals("a < b next <", ChapterText.plain("<p>a < b</p><p>next <</p>"))
        assertEquals("One", ChapterText.plain("<?xml version=\"1.0\"?><!DOCTYPE html><p>One</p>"))
        assertEquals("One", ChapterText.plain("One<p"))
    }
}
