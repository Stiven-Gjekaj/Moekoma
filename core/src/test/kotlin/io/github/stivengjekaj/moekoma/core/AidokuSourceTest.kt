package io.github.stivengjekaj.moekoma.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URI

class AidokuSourceTest {
    @Test fun readsTheListOfSourcesWithItsRelativeLinks() {
        val json = """{"name":"Community","sources":[{"id":"en.guya","name":"Guya","version":2,"iconURL":"icons/en.guya-v2.png","downloadURL":"sources/en.guya-v2.aix","languages":["en"],"contentRating":0},{"id":"multi.x","name":"X","version":1,"downloadURL":"sources/x.aix","languages":["en","ja"],"contentRating":2},{"id":"en.novelbuddy","name":"NovelBuddy","version":8,"downloadURL":"sources/n.aix","languages":["en"]}]}"""
        val list = AidokuIndex.parse(json.toByteArray(), "https://aidoku.test/sources/index.min.json")
        assertEquals("https://aidoku.test/sources/sources/en.guya-v2.aix", list[0].code)
        assertEquals("https://aidoku.test/sources/icons/en.guya-v2.png", list[0].icon)
        assertEquals("Multi", list[1].language)
        assertTrue(list[1].adult)
        assertTrue(list[2].novels)
        assertFalse(list[0].novels)
    }

    @Test fun turnsTheMarkdownOfANovelIntoHtml() {
        assertEquals("<h2>One</h2>\n<p>The <b>sun</b> came <i>up</i> &amp; &lt;set&gt;.</p>", AidokuSource.html("# One\n\nThe **sun** came *up* & <set>."))
    }

    @Test fun encodesTheFiltersOfASearch() {
        val filters = AidokuOptions.filters("""[{"type":"note","text":"Hi"},{"type":"text","id":"author","title":"Author"},{"type":"check","id":"done","name":"Done"},{"type":"select","id":"status","title":"Status","options":["Any","Ongoing"],"ids":["","1"]},{"type":"range","id":"year","title":"Year","min":1990,"max":2030}]""".toByteArray())
        assertEquals(listOf("author", "done", "status", "year"), filters.map { it.id })
        assertEquals(SourceOption.Kind.Range(1990.0, 2030.0, false), filters[3].kind)
        // An empty text and an unchanged check do not go. The status goes with its value.
        val data = AidokuOptions.encode(mapOf("status" to OptionValue.Select("1"), "year" to OptionValue.Range(2015.0, null)), filters)
        val expected = PostcardWriter.write {
            unsigned(2)
            unsigned(3); string("status"); string("1")
            unsigned(5); string("year"); option(2015f) { f32(it) }; option<Float>(null) { f32(it) }
        }
        assertArrayEquals(expected, data)
    }

    @Test fun readsTheFiltersOfGetFilters() {
        val data = PostcardWriter.write {
            unsigned(1)
            option("genre") { string(it) }; option("Genre") { string(it) }; option<Boolean>(null) { bool(it) }
            string("multi-select")
            option(true) { bool(it) }; option(true) { bool(it) }; option<Boolean>(null) { bool(it) }
            list(listOf("Action", "Drama")) { string(it) }
            option(listOf("a", "d")) { list(it) { s -> string(s) } }
            option(listOf("d")) { list(it) { s -> string(s) } }
            option<List<String>>(null) { list(it) { s -> string(s) } }
        }
        val option = AidokuOptions.filtersOfPostcard(data).single()
        assertEquals(SourceOption.Kind.Multi(listOf(SourceOption.Choice("Action", "a"), SourceOption.Choice("Drama", "d")), true), option.kind)
        assertEquals(OptionValue.Multi(listOf("d")), option.initial)
    }

    @Test fun keepsASettingInTheFormOfTheDefaults() {
        val settings = AidokuOptions.settings("""[{"type":"group","items":[{"type":"segment","key":"mode","title":"Mode","options":["A","B"],"default":1},{"type":"switch","key":"hd","title":"HD","default":true}]}]""".toByteArray())
        assertEquals(listOf("mode", "hd"), settings.map { it.id })
        val bytes = AidokuOptions.encodeSetting(OptionValue.Select("0"), settings[0])
        assertEquals(OptionValue.Select("0"), AidokuOptions.decodeSetting(bytes, settings[0]))
        assertEquals(OptionValue.Toggle(false), AidokuOptions.decodeSetting(AidokuOptions.encodeSetting(OptionValue.Toggle(false), settings[1]), settings[1]))
    }

    private val live = System.getenv("MOEKOMA_LIVE") == "1"

    private val web: Fetcher = { request ->
        val connection = URI(request.url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = request.method
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Mobile Safari/537.36")
        request.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
        request.body?.let { body -> connection.doOutput = true; connection.outputStream.use { it.write(body) } }
        val status = connection.responseCode
        val body = (if (status >= 400) connection.errorStream else connection.inputStream)?.use { it.readBytes() } ?: ByteArray(0)
        HttpResponse(status, connection.url.toString(), connection.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(", ") }, body)
    }

    private suspend fun real(id: String, platform: AidokuPlatform? = null): AidokuSource {
        val listUrl = "https://aidoku-community.github.io/sources/index.min.json"
        val info = AidokuIndex.parse(web(HttpRequest(listUrl)).body, listUrl).first { it.id == id }
        val file = kotlin.io.path.createTempFile(id, ".aix").toFile().apply { writeBytes(web(HttpRequest(info.code)).body); deleteOnExit() }
        return AidokuSource.load(info, file, null, web, platform)
    }

    /** Runs real sources of Aidoku Community from the web. It runs only with MOEKOMA_LIVE=1. */
    @Test fun readsRealSources() = runBlocking {
        assumeTrue(live)
        for (id in listOf("en.guya", "en.mangabat")) {
            val source = real(id)
            val popular = source.popular(1)
            assertTrue("$id has titles", popular.items.isNotEmpty())
            val details = source.details(popular.items[0])
            assertTrue("$id has chapters", details.chapters.isNotEmpty())
            val pages = (source.content(details.chapters.last(), details.series) as AidokuContent.Pages).pages
            assertTrue("$id has pages", pages.isNotEmpty())
            val found = source.search(popular.items[0].title.take(6), 1)
            println("LIVE $id: ${popular.items.size} series; ${details.series.title}, ${details.chapters.size} chapters, ${pages.size} pages; search ${found.items.size}")
            source.close()
        }
    }

    /** MANGA Plus encrypts its pages. The source decrypts each one with the canvas module. It runs only with MOEKOMA_LIVE=1. */
    @Test fun drawsThePagesOfMangaPlus() = runBlocking {
        assumeTrue(live)
        val source = real("multi.mangaplus", AwtPlatform())
        val details = source.details(source.popular(1).items[0])
        val pages = (source.content(details.chapters.last(), details.series) as AidokuContent.Pages).pages
        val first = source.image(pages.first() as AidokuPage.Processed)
        // The decrypted page is a JPEG.
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), first.body.copyOf(3))
        println("LIVE mangaplus: ${details.series.title}, ${pages.size} pages, first ${first.body.size} bytes")
        source.close()
    }

    /** Searches a real source with a range filter. It runs only with MOEKOMA_LIVE=1. */
    @Test fun searchesARealSourceWithARange() = runBlocking {
        assumeTrue(live)
        val source = real("multi.mangafire")
        val range = source.filterOptions().first { it.kind is SourceOption.Kind.Range }
        val page = source.browse(1, "", mapOf(range.id to OptionValue.Range(2015.0, 2024.0)))
        assertTrue("The search with a range gives titles.", page.items.isNotEmpty())
        val old = source.browse(1, "", mapOf(range.id to OptionValue.Range(1990.0, 1995.0)))
        assertNotEquals("The source reads the range.", page.items.map { it.id }, old.items.map { it.id })
        println("LIVE mangafire range: ${page.items.take(3).map { it.title }} / ${old.items.take(3).map { it.title }}")
        source.close()
    }

    /** Reads the filters that a real source makes in code. It runs only with MOEKOMA_LIVE=1. */
    @Test fun readsTheDynamicFiltersOfARealSource() = runBlocking {
        assumeTrue(live)
        val source = real("multi.kagane")
        val filters = source.filterOptions()
        assertTrue("The source gives its filters with get_filters.", filters.isNotEmpty())
        val choice = filters.firstNotNullOfOrNull { filter ->
            when (val kind = filter.kind) {
                is SourceOption.Kind.Select -> if (kind.choices.size > 1) filter.id to OptionValue.Select(kind.choices[1].value) else null
                is SourceOption.Kind.Sort -> if (kind.choices.size > 1) filter.id to OptionValue.Sort(1, false) else null
                else -> null
            }
        }
        val page = source.browse(1, "", listOfNotNull(choice).toMap())
        println("LIVE kagane filters ${filters.map { it.title }} chosen $choice items ${page.items.size}")
        assertTrue("The search with a filter gives titles.", page.items.isNotEmpty())
        source.close()
    }

    /**
     * A source of two series, "a" and "b", that both have a chapter "1". The chapter of a series has its name as the
     * title, and the text of a chapter tells which one the source got. [answer] is the key that the series "a" gives.
     */
    private suspend fun twoSeries(answer: String = "a") = AidokuModule.load("""
        (import "std" "buffer_len" (func ${'$'}len (param i32) (result i32)))
        (import "std" "read_buffer" (func ${'$'}read (param i32 i32 i32) (result i32)))
        (memory (export "memory") 1)
        ${AidokuModule.result(4096, AidokuModule.manga(answer, Aidoku.Chapter("1", "A")))}
        ${AidokuModule.result(5120, AidokuModule.manga("b", Aidoku.Chapter("1", "B")))}
        ${AidokuModule.result(6144, AidokuModule.pages(AidokuModule.text("The text of a.")))}
        ${AidokuModule.result(7168, AidokuModule.pages(AidokuModule.text("The text of b.")))}
        ;; The byte 1 of a series is the first letter of its key.
        (func (export "get_manga_update") (param ${'$'}manga i32) (param i32 i32) (result i32)
          (drop (call ${'$'}read (local.get ${'$'}manga) (i32.const 512) (call ${'$'}len (local.get ${'$'}manga))))
          (if (result i32) (i32.eq (i32.load8_u (i32.const 513)) (i32.const 98)) (then (i32.const 5120)) (else (i32.const 4096))))
        ;; The byte 4 of a chapter is the first letter of its title.
        (func (export "get_page_list") (param i32) (param ${'$'}chapter i32) (result i32)
          (drop (call ${'$'}read (local.get ${'$'}chapter) (i32.const 1024) (call ${'$'}len (local.get ${'$'}chapter))))
          (if (result i32) (i32.eq (i32.load8_u (i32.const 1028)) (i32.const 65)) (then (i32.const 6144)) (else (i32.const 7168))))
    """)

    @Test fun opensTheChapterOfItsSeriesWhenTwoSeriesHaveTheSameKey() = runBlocking {
        val source = twoSeries()
        val a = source.details(OnlineSeries("a", "A"))
        val b = source.details(OnlineSeries("b", "B"))
        assertEquals(AidokuContent.Html("<p>The text of a.</p>"), source.content(a.chapters[0], a.series))
        assertEquals(AidokuContent.Html("<p>The text of b.</p>"), source.content(b.chapters[0], b.series))
        source.close()
    }

    @Test fun findsTheChapterOfASeriesThatChangedItsKey() = runBlocking {
        val source = twoSeries(answer = "c")
        val old = OnlineSeries("a", "A")
        val details = source.details(old)
        assertEquals("c", details.series.id)
        assertEquals(AidokuContent.Html("<p>The text of a.</p>"), source.content(details.chapters[0], old))
        assertEquals(AidokuContent.Html("<p>The text of a.</p>"), source.content(details.chapters[0], details.series))
        source.close()
    }

    @Test fun sendsTheBodyOfAnImageRequest() = runBlocking {
        val source = AidokuModule.load("""
            (import "net" "init" (func ${'$'}init (param i32) (result i32)))
            (import "net" "set_url" (func ${'$'}url (param i32 i32 i32) (result i32)))
            (import "net" "set_body" (func ${'$'}body (param i32 i32 i32) (result i32)))
            (memory (export "memory") 1)
            (data (i32.const 16) "https://x.test/i")
            (data (i32.const 48) "id=1")
            ${AidokuModule.result(4096, AidokuModule.manga("a", Aidoku.Chapter("1", "A")))}
            ${AidokuModule.result(6144, AidokuModule.pages(AidokuModule.image("https://x.test/1.jpg")))}
            ${AidokuModule.result(7168, byteArrayOf(0))}
            (func (export "get_manga_update") (param i32 i32 i32) (result i32) (i32.const 4096))
            (func (export "get_page_list") (param i32 i32) (result i32) (i32.const 6144))
            ;; The result is the number of the request, as a signed number of postcard.
            (func (export "get_image_request") (param i32 i32) (result i32) (local ${'$'}request i32)
              (local.set ${'$'}request (call ${'$'}init (i32.const 1)))
              (drop (call ${'$'}url (local.get ${'$'}request) (i32.const 16) (i32.const 16)))
              (drop (call ${'$'}body (local.get ${'$'}request) (i32.const 48) (i32.const 4)))
              (i32.store8 (i32.const 7176) (i32.shl (local.get ${'$'}request) (i32.const 1)))
              (i32.const 7168))
        """)
        val details = source.details(OnlineSeries("a", "A"))
        val request = ((source.content(details.chapters[0], details.series) as AidokuContent.Pages).pages.single() as AidokuPage.Remote).request
        assertEquals("POST https://x.test/i id=1", "${request.method} ${request.url} ${request.body?.decodeToString()}")
        source.close()
    }

    /** A source of the series "a" with one chapter, and maybe the pages of the chapter. */
    private suspend fun one(chapter: Aidoku.Chapter = Aidoku.Chapter("1", "A"), pages: ByteArray? = null, fields: String = "", fetcher: Fetcher = fixedFetcher(emptyMap()), platform: AidokuPlatform? = null) =
        AidokuModule.load("""
            (memory (export "memory") 1)
            ${AidokuModule.result(4096, AidokuModule.manga("a", chapter))}
            ${pages?.let { AidokuModule.result(6144, it) }.orEmpty()}
            (func (export "get_manga_update") (param i32 i32 i32) (result i32) (i32.const 4096))
            (func (export "get_page_list") (param i32 i32) (result i32) (i32.const 6144))
            $fields
        """, fetcher, platform = platform)

    private suspend fun read(source: AidokuSource): AidokuContent {
        val details = source.details(OnlineSeries("a", "A"))
        return source.content(details.chapters[0], details.series)
    }

    @Test fun opensASeriesWithADateThatNoCalendarHas() = runBlocking {
        for ((seconds, day) in listOf(1_790_000_000L to "2026-09-21", 1_790_000_000_000_000L to null, Long.MAX_VALUE to null)) {
            val source = one(Aidoku.Chapter("1", "A", dateUploaded = seconds))
            assertEquals(day, source.details(OnlineSeries("a", "A")).chapters.single().date)
            source.close()
        }
    }

    @Test fun readsAChapterNumberInItsDigits() = runBlocking {
        for ((number, chapter) in listOf(7.1f to (7.1 to "Ch. 7.1: A"), 12f to (12.0 to "Ch. 12: A"), 1e20f to (1e20 to "Ch. 1.0E20: A"), Float.NaN to (null to "A"), Float.POSITIVE_INFINITY to (null to "A"))) {
            val source = one(Aidoku.Chapter("1", "A", chapterNumber = number))
            val read = source.details(OnlineSeries("a", "A")).chapters.single()
            assertEquals(chapter, read.number to read.title)
            source.close()
        }
        assertEquals(null, Aidoku.Manga("a", "A", status = 4_294_967_297).statusName)
        assertEquals("Ongoing", Aidoku.Manga("a", "A", status = 1).statusName)
    }

    @Test fun endsTheRefererWithOneSlash() = runBlocking {
        for (url in listOf("https://quiet.test", "https://quiet.test/")) {
            val source = AidokuModule.load("(memory (export \"memory\") 1)", url = url)
            assertEquals("https://quiet.test/", source.plainRequest("https://quiet.test/1.jpg").headers["Referer"])
            source.close()
        }
    }

    @Test fun readsTheOtherSourcesOfAListWithAWrongEntry() {
        val entries = """[{"id":"a","name":"A","version":1,"downloadURL":"a.aix","languages":["en"]},{"id":"b","version":1,"downloadURL":"b.aix"},7]"""
        for (list in listOf(entries, """{"name":"L","sources":$entries}""")) {
            assertEquals(listOf("a"), AidokuIndex.parse(list.toByteArray(), "https://x.test/index.min.json").map { it.id })
        }
        assertThrows(IllegalArgumentException::class.java) { AidokuIndex.parse("""{"error":"none"}""".toByteArray(), "https://x.test/index.min.json") }
    }

    @Test fun changesAPageWhenTheReaderNeedsIt() = runBlocking {
        val png = AwtPlatform.Bitmap(java.awt.image.BufferedImage(2, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB)).png()!!
        val original = "scrambled".toByteArray()
        for (works in listOf(true, false)) {
            val asked = mutableListOf<String>()
            val source = AidokuModule.load("""
                (import "canvas" "new_image" (func ${'$'}image (param i32 i32) (result i32)))
                (memory (export "memory") 1)
                (data (i32.const 1024) "${png.joinToString("") { "\\%02x".format(it) }}")
                ${AidokuModule.result(4096, AidokuModule.manga("a", Aidoku.Chapter("1", "A")))}
                ${AidokuModule.result(6144, AidokuModule.pages(AidokuModule.image("https://x.test/1.jpg"), AidokuModule.image("https://x.test/2.jpg")))}
                ${AidokuModule.result(7168, byteArrayOf(0))}
                (func (export "get_manga_update") (param i32 i32 i32) (result i32) (i32.const 4096))
                (func (export "get_page_list") (param i32 i32) (result i32) (i32.const 6144))
                ;; The result is the number of the new image, as a signed number of postcard.
                (func (export "process_page_image") (param i32 i32) (result i32)
                  ${if (works) "" else "(return (i32.const -1))"}
                  (i32.store8 (i32.const 7176) (i32.shl (call ${'$'}image (i32.const 1024) (i32.const ${png.size})) (i32.const 1)))
                  (i32.const 7168))
            """, { request -> asked += request.url; HttpResponse(200, request.url, mapOf("content-type" to "image/jpeg"), original) }, platform = AwtPlatform())
            val pages = (read(source) as AidokuContent.Pages).pages
            assertEquals("The list of the pages downloads no page.", emptyList<String>(), asked)
            val image = source.image(pages[1] as AidokuPage.Processed)
            assertEquals(listOf("https://x.test/2.jpg"), asked)
            assertArrayEquals(if (works) png else original, image.body)
            assertEquals(if (works) "image/png" else "image/jpeg", image.headers["content-type"])
            source.close()
        }
    }

    private suspend fun addresses(vararg pages: ByteArray, fetcher: Fetcher = fixedFetcher(emptyMap())): List<String> {
        val source = one(pages = AidokuModule.pages(*pages), fetcher = fetcher)
        try {
            return (read(source) as AidokuContent.Pages).pages.map { page ->
                when (page) {
                    is AidokuPage.Remote -> page.request.url
                    is AidokuPage.Drawn -> page.png.decodeToString()
                    is AidokuPage.Processed -> error("This source does not change its pages.")
                }
            }
        } finally {
            source.close()
        }
    }

    @Test fun keepsThePlaceOfAPageThatCannotShow() = runBlocking {
        val image = AidokuModule.image("https://x.test/3.jpg")
        assertEquals(listOf("about:blank", "about:blank", "https://x.test/3.jpg"), addresses(AidokuModule.image(""), AidokuModule.text("A note"), image))
    }

    @Test fun givesAFaultWhenNoPageCanShow() {
        for (pages in listOf(emptyArray(), arrayOf(AidokuModule.image("")))) {
            val fault = assertThrows(AidokuException.Message::class.java) { runBlocking { addresses(*pages) } }
            assertEquals("The chapter has no pages.", fault.message)
        }
    }

    @Test fun takesThePagesOutOfAZip() = runBlocking {
        val zip = java.io.ByteArrayOutputStream().also { bytes ->
            java.util.zip.ZipOutputStream(bytes).use { out ->
                for ((name, text) in listOf("1.png" to "one", "in/2.png" to "two")) {
                    out.putNextEntry(java.util.zip.ZipEntry(name))
                    out.write(text.toByteArray())
                }
            }
        }.toByteArray()
        fun page(path: String) = AidokuModule.page(3) { string("https://x.test/c.zip"); string(path) }
        var asked = 0
        val shown = addresses(page("in/2.png"), page("none.png"), page("1.png"), fetcher = { request -> asked += 1; HttpResponse(200, request.url, emptyMap(), zip) })
        assertEquals(listOf("two", "about:blank", "one"), shown)
        assertEquals("The pages of one ZIP need one download.", 1, asked)
        val fault = assertThrows(AidokuException.Message::class.java) { runBlocking { addresses(page("1.png"), fetcher = { HttpResponse(404, it.url, emptyMap(), ByteArray(0)) }) } }
        assertEquals("The chapter did not load. (HTTP 404)", fault.message)
    }
}
