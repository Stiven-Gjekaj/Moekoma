package io.github.stivengjekaj.moekoma

import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.core.BookMark
import io.github.stivengjekaj.moekoma.core.BookOrigin
import io.github.stivengjekaj.moekoma.core.Novel
import io.github.stivengjekaj.moekoma.ui.MoekomaRoot
import io.github.stivengjekaj.moekoma.ui.NovelReaderScreen
import java.io.File
import java.net.ServerSocket
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.jsoup.Jsoup

/** The place in a novel, its marks, its speech, and the files that its pages ask for. */
@RunWith(AndroidJUnit4::class)
class NovelReaderUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val root = File(app.cacheDir, "novel-${UUID.randomUUID()}")
    private val container by lazy { AppContainer(app, root) }

    @After fun clean() { root.deleteRecursively() }

    private fun long(title: String) = "<html><body><h2>$title</h2>" + (1..150).joinToString("") { "<p id=\"p$it\">$title paragraph $it. The train came in and Mina stood up. The sea was calm.</p>" } + "</body></html>"

    private fun novel(vararg pages: String?, page: Int = 0, position: Double = 0.0): Book {
        val book = Book(title = "Dawn Tea", format = BookFormat.Novel, fileName = "Quiet", pageCount = pages.size, page = page, position = position)
        val folder = container.model.folder(book).apply { mkdirs() }
        File(folder, "chapters").mkdirs()
        pages.forEachIndexed { i, text -> text?.let { File(folder, "chapters/%05d.html".format(i + 1)).writeText(it) } }
        Novel("Dawn Tea", chapters = pages.indices.map { Novel.Chapter("Part ${it + 1}", "chapters/%05d.html".format(it + 1), remote = "https://novel.test/$it") }).save(folder)
        container.model.change { it.copy(books = it.books + book) }
        return book
    }

    private fun now(book: Book) = container.model.library.value.book(book.id)!!

    private fun find(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it)) }
        else -> null
    }

    private fun js(script: String): String {
        val done = CountDownLatch(1)
        var result = ""
        compose.runOnUiThread { find(compose.activity.window.decorView)?.evaluateJavascript(script) { result = it; done.countDown() } ?: done.countDown() }
        assertTrue("The script gave no answer.", done.await(10, TimeUnit.SECONDS))
        return result
    }

    private fun place(): Double {
        // Between two pages there is no web view or no document, and then the script gives no number.
        var place: Double? = null
        compose.waitUntil(10_000) {
            place = js("(function () { return window.scrollY / Math.max(document.documentElement.scrollHeight - window.innerHeight, 1); })()").toDoubleOrNull()
            place != null
        }
        return place!!
    }

    private fun waitPage() {
        compose.waitUntil(15_000) { compose.runOnUiThread { find(compose.activity.window.decorView)?.let { it.progress == 100 && it.alpha == 1f } == true } }
        settle(1500)
    }

    private fun settle(time: Long) {
        val end = System.currentTimeMillis() + time
        compose.waitUntil(time + 5_000) { System.currentTimeMillis() > end }
    }

    private fun scrollTo(book: Book, part: Double) {
        js("window.scrollTo(0, (document.documentElement.scrollHeight - window.innerHeight) * $part)")
        compose.waitUntil(5_000) { abs(now(book).position - part) < 0.02 }
    }

    private fun show(book: Book, fetch: (suspend (Int) -> Unit)? = null) =
        compose.setContent { NovelReaderScreen(container.model, container.settings, book.id, fetchChapter = fetch) {} }

    private fun sentence(): String = compose.onAllNodes(SemanticsMatcher("a state of the speech") { state(it).startsWith("Sentence") })
        .fetchSemanticsNodes().firstOrNull()?.let { state(it) } ?: ""

    private fun state(node: SemanticsNode) = node.config.getOrElse(SemanticsProperties.StateDescription) { "" }

    /** The engine of the speech needs time on a new device, and until then each sentence is a fault. */
    private fun waitSpeech() {
        val done = CountDownLatch(1)
        lateinit var speech: TextToSpeech
        fun say() { speech.speak("One.", TextToSpeech.QUEUE_FLUSH, null, "one") }
        speech = TextToSpeech(app) { say() }
        speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) = done.countDown()
            @Deprecated("Deprecated in Java") override fun onError(id: String) { Thread.sleep(1_000); say() }
        })
        val spoke = done.await(120, TimeUnit.SECONDS)
        speech.shutdown()
        assumeTrue("The device has no speech.", spoke)
    }

    /** A tap at the center of the page. The web view uses the time of a touch, and the clock of the test has another time. */
    private fun touch() {
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            compose.runOnUiThread {
                val web = find(compose.activity.window.decorView)!!
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, web.width / 2f, web.height / 2f, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                web.dispatchTouchEvent(event)
            }
            settle(60)
        }
    }

    /** A server on this device. It keeps the first line of each request. */
    private fun <T> server(asked: MutableList<String>, body: (address: String) -> T): T = ServerSocket(0).use { server ->
        thread {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use {
                    asked += it.getInputStream().bufferedReader().readLine().orEmpty()
                    val page = "<html><body><script>for (let i = 0; i < 5; i++) MoekomaReader.position(i, 0.5);</script>Remote</body></html>"
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${page.length}\r\nConnection: close\r\n\r\n$page".toByteArray())
                }
            }
        }
        body("http://127.0.0.1:${server.localPort}")
    }

    @Test fun restoreKeepsThePlace() {
        val book = novel(long("One"))
        val tester = StateRestorationTester(compose)
        tester.setContent { NovelReaderScreen(container.model, container.settings, book.id) {} }
        waitPage()
        scrollTo(book, 0.6)
        tester.emulateSavedInstanceStateRestore()
        waitPage()
        assertEquals("The place on the screen after the restore", 0.6, place(), 0.05)
        assertEquals("The saved place after the restore", 0.6, now(book).position, 0.05)
    }

    @Test fun bookmarkInTheOpenChapterMovesThePage() {
        val book = novel(long("One"))
        container.model.change { it.copy(marks = listOf(BookMark.at(book.id, 0, 0.2, "Mark here", BookMark.Kind.Bookmark))) }
        show(book)
        waitPage()
        scrollTo(book, 0.7)
        compose.onNodeWithContentDescription("Marks").performClick()
        compose.onNodeWithContentDescription("Bookmark: Mark here").performClick()
        settle(2000)
        assertEquals("The place on the screen", 0.2, place(), 0.05)
    }

    @Test fun openChapterInTheListKeepsTheSavedPlaceTrue() {
        val book = novel(long("One"), long("Two"))
        show(book)
        waitPage()
        scrollTo(book, 0.7)
        compose.onNodeWithContentDescription("Chapters").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Part 1").fetchSemanticsNodes().size > 1 }
        compose.onAllNodesWithText("Part 1").onLast().performClick()
        settle(2000)
        assertEquals("The saved place is the place on the screen", place(), now(book).position, 0.05)
    }

    @Test fun historyRowOfTheOpenChapterKeepsThePlace() {
        val book = novel(long("One"), long("Two"))
        container.model.update(book.id) { it.read(chapter = 1, position = 0.6) }
        compose.setContent { MoekomaRoot(container) }
        compose.onNodeWithText("History").performClick()
        compose.onNodeWithText("Part 2").performClick()
        waitPage()
        assertEquals(0.6, now(book).position, 0.05)
    }

    @Test fun verticalWritingIsNotFinishedAtOnce() {
        val text = (1..150).joinToString("") { "<p>これは縦書きの長い文章です。海は静かだった。</p>" }
        val book = novel("<html><head><style>html { writing-mode: vertical-rl; }</style></head><body>$text</body></html>")
        show(book)
        waitPage()
        assertFalse("The novel is finished when it opens.", now(book).finished)
    }

    @Test fun linkToAPlaceInAnotherChapter() {
        val book = novel("<html><body><p><a id=\"go\" href=\"00002.html#p120\">Note</a></p></body></html>", long("Two"))
        show(book)
        waitPage()
        js("document.getElementById('go').click()")
        compose.waitUntil(5_000) { now(book).page == 1 }
        waitPage()
        assertTrue("The page opens at ${place()}, not at the place of the link.", place() > 0.5)
    }

    @Test fun openingNeverSavesTheStart() {
        val book = novel(long("One"), position = 0.6)
        val seen = Collections.synchronizedList(mutableListOf<Double>())
        val job = container.scope.launch { container.model.library.collect { seen += it.book(book.id)!!.position } }
        show(book)
        waitPage()
        job.cancel()
        assertTrue("The app saved the places $seen while the chapter opened.", seen.all { it > 0.5 })
    }

    @Test fun aStoppedDownloadShowsNoFault() {
        val book = novel(null, null, null)
        val folder = container.model.folder(book)
        val fetch: suspend (Int) -> Unit = { index ->
            // The network of a source blocks a thread of Dispatchers.IO.
            withContext(Dispatchers.IO) { Thread.sleep(if (index == 0) 2_000 else 4_000) }
            File(folder, "chapters/%05d.html".format(index + 1)).writeText(long("Chapter $index"))
        }
        show(book, fetch)
        settle(500)
        compose.onNodeWithContentDescription("Next chapter").performClick()
        var shown = false
        val end = System.currentTimeMillis() + 3_500
        compose.waitUntil(8_000) { shown = shown || compose.onAllNodesWithText("The chapter did not load").fetchSemanticsNodes().isNotEmpty(); shown || System.currentTimeMillis() > end }
        assertFalse("The fault of the stopped download shows for the next chapter.", shown)
    }

    @Test fun speechFollowsTheNextChapter() {
        waitSpeech()
        val book = novel(long("One"), "<html><body><p>The first sentence is here. The second sentence is here. The third sentence is here.</p></body></html>")
        show(book)
        waitPage()
        compose.onNodeWithContentDescription("Read aloud").performClick()
        compose.waitUntil(60_000) { sentence().startsWith("Sentence 2 ") }
        compose.onNodeWithContentDescription("Next chapter").performClick()
        compose.waitUntil(20_000) { sentence().endsWith("of 3") }
        assertEquals("The open chapter", 1, now(book).page)
    }

    @Test fun speechBeforeTheTextStaysInTheChapter() {
        val book = novel(null, null, null)
        show(book) { delay(60_000) }
        settle(500)
        compose.onNodeWithContentDescription("Read aloud").performClick()
        settle(1500)
        assertEquals("The open chapter", 0, now(book).page)
    }

    @Test fun theSecondEqualWordsKeepTheHighlight() {
        val book = novel(long("One"))
        // The user selected "The sea was calm." of paragraph 140. The offset counts no white space.
        val before = Jsoup.parse(long("One")).text().substringBefore("paragraph 140.").count { !it.isWhitespace() }
        container.model.change { it.copy(marks = listOf(BookMark.at(book.id, 0, 0.9, "The sea was calm.", BookMark.Kind.Highlight, start = before))) }
        show(book)
        waitPage()
        val at = js("(function () { const r = Array.from(CSS.highlights.get('moekoma-marks'))[0].getBoundingClientRect(); return (r.top + window.scrollY) / document.documentElement.scrollHeight; })()").toDouble()
        assertTrue("The mark of the place 0.9 shows at $at.", at > 0.7)
    }

    @Test fun aHighlightOfTwoParagraphsShows() {
        val book = novel(long("One"))
        show(book)
        waitPage()
        val size = js(
            """(function () {
                 window.getSelection().setBaseAndExtent(document.getElementById('p2').firstChild, 0, document.getElementById('p3').firstChild, 9);
                 window.moekoma.marks([window.moekoma.selection()]);
                 return Array.from(CSS.highlights.get('moekoma-marks'), (r) => r.startContainer.parentNode.id + ' ' + r.endContainer.parentNode.id + ' ' + r.endOffset).join();
               })()""",
        )
        assertEquals("\"p2 p3 9\"", size)
    }

    @Test fun aResultWithAnAccentShowsInThePage() {
        val book = novel(long("One"), long("Two").replace("paragraph 140.", "caf\u00e9 140."))
        compose.setContent { MoekomaRoot(container) }
        compose.onNodeWithText("Dawn Tea").performClick()
        waitPage()
        compose.onNodeWithContentDescription("Search the book").performClick()
        compose.onNodeWithText("Words in the book").let { it.performTextInput("cafe") }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("140", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("140", substring = true).performClick()
        compose.waitUntil(5_000) { now(book).page == 1 }
        waitPage()
        // The new page can start to load after its number is in the library, so the test waits for the place itself.
        compose.waitUntil("The page goes to the result.", 15_000) { place() > 0.5 }
    }

    @Test fun theSearchReadsTheEncodingThatAChapterNames() {
        val book = novel(long("One"))
        val html = "<html><head><meta charset=\"iso-8859-2\"></head><body><p>To jest g\u0119\u015bl\u0105 station.</p></body></html>"
        File(container.model.folder(book), "chapters/00001.html").writeBytes(html.toByteArray(charset("iso-8859-2")))
        show(book)
        waitPage()
        compose.onNodeWithContentDescription("Search the book").performClick()
        compose.onNodeWithText("Words in the book").performTextInput("g\u0119\u015bl\u0105")
        compose.waitUntil("The search gives the chapter.", 10_000) { compose.onAllNodes(hasText("station", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun twoQuickKeysAtTheEndDoNotSkipAChapter() {
        val book = novel(long("One"), long("Two"), long("Three"))
        show(book)
        waitPage()
        scrollTo(book, 1.0)
        settle(500)
        compose.runOnUiThread { VolumeKeys.handler!!(true) }
        compose.waitForIdle()
        compose.runOnUiThread { VolumeKeys.handler!!(true) }
        settle(2000)
        assertEquals("The chapter after two keys", 1, now(book).page)
    }

    @Test fun aNewWidthKeepsTheText() {
        val book = novel(long("One"))
        var wide by mutableStateOf(false)
        compose.setContent { Box(Modifier.width(if (wide) 400.dp else 200.dp)) { NovelReaderScreen(container.model, container.settings, book.id) {} } }
        waitPage()
        scrollTo(book, 0.6)
        val top = "(function () { for (const p of document.querySelectorAll('p')) if (p.getBoundingClientRect().bottom > 0) return p.id; })()"
        val before = js(top)
        wide = true
        settle(2500)
        val first = before.filter { it.isDigit() }.toInt()
        assertEquals("The first paragraph on the screen", first.toDouble(), js(top).filter { it.isDigit() }.toDouble(), 6.0)
    }

    @Test fun anOpenedNovelIsReadBeforeItsTextLoads() {
        val book = novel(null, position = 0.6)
        show(book) { delay(60_000) }
        compose.waitUntil(5_000) { now(book).lastRead != null }
        assertEquals(0.6, now(book).position, 0.001)
    }

    @Test fun aNewChapterBeforeTheOpenOneKeepsThePage() {
        val book = novel(long("One"), long("Two"))
        show(book)
        waitPage()
        scrollTo(book, 0.6)
        val folder = container.model.folder(book)
        val old = Novel.load(folder)!!
        File(folder, "chapters/00003.html").writeText(long("Zero"))
        old.copy(chapters = listOf(Novel.Chapter("Part 0", "chapters/00003.html", remote = "https://novel.test/new")) + old.chapters).save(folder)
        container.model.update(book.id) { it.copy(page = 1, pageCount = 3) }
        settle(1500)
        assertEquals(0.6, place(), 0.02)
        js("window.scrollTo(0, (document.documentElement.scrollHeight - window.innerHeight) * 0.8)")
        compose.waitUntil(5_000) { now(book).position > 0.75 }
        assertEquals("The saved chapter", 1, now(book).page)
        compose.onNodeWithContentDescription("Next chapter").performClick()
        compose.waitUntil(5_000) { now(book).page == 2 }
    }

    @Test fun aFrameOfAnotherSiteDoesNotLoad() {
        val asked = Collections.synchronizedList(mutableListOf<String>())
        server(asked) { address ->
            val book = novel("<html><body><p>Text</p><iframe src=\"$address/frame\"></iframe></body></html>", long("Two"))
            container.model.update(book.id) { it.copy(origin = BookOrigin(UUID.randomUUID(), "source", "series")) }
            show(book)
            waitPage()
            settle(2000)
        }
        assertEquals("[]", asked.toString())
    }

    @Test fun onlyABookOfASourceAsksAServerForAnImage() {
        val asked = Collections.synchronizedList(mutableListOf<String>())
        server(asked) { address ->
            val book = novel("<html><body><p>Text</p><img src=\"$address/image.png\"></body></html>")
            var open by mutableStateOf(true)
            compose.setContent { if (open) NovelReaderScreen(container.model, container.settings, book.id) {} }
            waitPage()
            settle(2000)
            assertEquals("[]", asked.toString())
            open = false
            compose.waitForIdle()
            container.model.update(book.id) { it.copy(origin = BookOrigin(UUID.randomUUID(), "source", "series")) }
            open = true
            waitPage()
            compose.waitUntil(5_000) { asked.isNotEmpty() }
        }
    }

    @Test fun aPageOpensTheBrowserOnlyAfterATap() {
        val monitor = Instrumentation.ActivityMonitor(IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme("https") }, null, true)
        InstrumentationRegistry.getInstrumentation().addMonitor(monitor)
        val book = novel("<html><head><meta http-equiv=\"refresh\" content=\"1;url=https://site.invalid/\"></head><body><p>Text</p></body></html>")
        show(book)
        waitPage()
        settle(3000)
        InstrumentationRegistry.getInstrumentation().removeMonitor(monitor)
        assertEquals("The number of times that the page opened the browser", 0, monitor.hits)
    }

    @Test fun aTapOnALinkOpensTheBrowser() {
        val monitor = Instrumentation.ActivityMonitor(IntentFilter(Intent.ACTION_VIEW).apply { addDataScheme("https") }, null, true)
        InstrumentationRegistry.getInstrumentation().addMonitor(monitor)
        val book = novel("<html><body><a href=\"https://site.invalid/\" style=\"display:block\">" + "Site<br>".repeat(50) + "</a></body></html>")
        show(book)
        waitPage()
        touch()
        settle(2000)
        InstrumentationRegistry.getInstrumentation().removeMonitor(monitor)
        assertEquals(1, monitor.hits)
    }
}
