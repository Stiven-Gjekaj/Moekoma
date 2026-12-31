package io.github.stivengjekaj.moekoma

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.sun.net.httpserver.HttpServer
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.OnlineChapter
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.SourceInfo
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.data.ChapterContent
import io.github.stivengjekaj.moekoma.data.LoadedSources
import io.github.stivengjekaj.moekoma.data.OnlineSource
import io.github.stivengjekaj.moekoma.data.RemoteImage
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.Executors

/** A source whose answers the test gives. */
open class FakeSource(id: String, novels: Boolean = false) : OnlineSource {
    override val info = SourceInfo(id, id, "en", "1", code = "http://127.0.0.1:9/$id", novels = novels)
    override val canShowLatest = false
    var onPopular: suspend (Int) -> OnlinePage = { OnlinePage(emptyList(), false) }
    var onSearch: suspend (String, Int) -> OnlinePage = { _, page -> onPopular(page) }
    var onDetails: suspend (OnlineSeries) -> OnlineDetails = { OnlineDetails(it) }
    var onContent: suspend (OnlineChapter) -> ChapterContent = { ChapterContent.Html("<p>text</p>") }
    override suspend fun popular(page: Int) = onPopular(page)
    override suspend fun latest(page: Int) = OnlinePage(emptyList(), false)
    override suspend fun search(query: String, page: Int) = onSearch(query, page)
    override suspend fun details(series: OnlineSeries) = onDetails(series)
    override suspend fun content(chapter: OnlineChapter, series: OnlineSeries) = onContent(chapter)
    override suspend fun image(image: RemoteImage): Response = throw UnsupportedOperationException()
}

/** Chapters whose IDs are [ids]. The number of a chapter is the number in its ID. */
fun chapters(vararg ids: String) = ids.map { id -> id.filter(Char::isDigit).let { OnlineChapter(id, "Chapter $it", it.toDouble()) } }

/** The parts of the app with an empty library, on the JVM. The test runs the queue of the downloads by itself. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
abstract class ModelTest {
    @get:Rule val temp = TemporaryFolder()
    protected lateinit var container: AppContainer
    /** The line of the source list that has the fake sources. */
    protected val list: UUID = UUID.randomUUID()
    private var server: HttpServer? = null

    @Before fun startContainer() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // The executor starts no work, so no worker runs next to the test.
        runCatching { WorkManager.initialize(app, Configuration.Builder().setExecutor { }.setTaskExecutor(Executors.newSingleThreadExecutor()).build()) }
        container = AppContainer(app, temp.newFolder("Moekoma"))
    }

    @After fun stopServer() { server?.stop(0) }

    protected fun install(source: FakeSource, kind: SourceKind = SourceKind.LnReader): InstalledSource {
        val made = InstalledSource(list, source.info)
        LoadedSources.set(made.id, source)
        container.model.change { library ->
            library.copy(
                sources = library.sources.filter { it.id != list } + SourceLink(id = list, url = "http://127.0.0.1:9/list.json", kind = kind),
                installed = library.installed + made,
            )
        }
        return made
    }

    /** Adds a series of a source with the chapters c1, c2, and so on. */
    protected fun addSeries(source: InstalledSource, count: Int, series: String = "s", title: String = "Tea"): Book =
        main { container.sources.add(OnlineDetails(OnlineSeries(series, title), chapters = chapters(*Array(count) { "c${it + 1}" })), source, true) }

    /** Runs a call in the scope of the app and waits for its end. */
    protected fun <T> main(body: suspend () -> T): T {
        val result = container.scope.async { runCatching { body() } }
        until("the end of the call") { result.isCompleted }
        return runBlocking { result.await() }.getOrThrow()
    }

    protected fun until(what: String, millis: Long = 20_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() > end) throw AssertionError("It did not come: $what")
            Thread.sleep(5)
        }
    }

    /** Lets the app work for a time, for a test that nothing happens. */
    protected fun pause(millis: Long) {
        val end = System.currentTimeMillis() + millis
        until("the end of the pause", millis + 5_000) { System.currentTimeMillis() >= end }
    }

    /** Starts a server on this machine. A body that throws gives the status 500. */
    protected fun serve(vararg paths: Pair<String, (com.sun.net.httpserver.HttpExchange) -> ByteArray>): String {
        val made = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        made.executor = Executors.newCachedThreadPool()
        for ((path, body) in paths) made.createContext(path) { exchange ->
            try {
                val bytes = body(exchange)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } catch (e: Exception) {
                exchange.sendResponseHeaders(500, -1)
                exchange.close()
            }
        }
        made.start()
        server = made
        return "http://127.0.0.1:${made.address.port}"
    }
}
