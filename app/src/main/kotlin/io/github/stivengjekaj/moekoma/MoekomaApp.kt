package io.github.stivengjekaj.moekoma

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookOrigin
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.data.networkFetcher
import io.github.stivengjekaj.moekoma.data.Trackers
import io.github.stivengjekaj.moekoma.data.ChapterChecks
import io.github.stivengjekaj.moekoma.data.PdfPageFetcher
import io.github.stivengjekaj.moekoma.data.PdfPageKeyer
import eu.kanade.tachiyomi.network.AndroidCookieJar
import io.github.stivengjekaj.moekoma.data.AppModel
import io.github.stivengjekaj.moekoma.data.Downloads
import io.github.stivengjekaj.moekoma.data.BrowserChecks
import io.github.stivengjekaj.moekoma.data.DiscoverFeed
import io.github.stivengjekaj.moekoma.data.Folders
import io.github.stivengjekaj.moekoma.data.RemoteImageFetcher
import io.github.stivengjekaj.moekoma.data.RemoteImageKeyer
import io.github.stivengjekaj.moekoma.data.Settings
import io.github.stivengjekaj.moekoma.data.Sources
import io.github.stivengjekaj.moekoma.update.UpdateChecker
import io.github.stivengjekaj.moekoma.update.UpdateInstaller
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class MoekomaApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ChapterChecks.schedule(this, container.settings.preferences.value.backgroundChecks)
        // The widget shows the books of Continue reading, so it draws again when they or their places change.
        container.scope.launch {
            container.model.library.map(ContinueReadingWidget::shown)
                .distinctUntilChanged().collect { ContinueReadingWidget.update(this@MoekomaApp) }
        }
    }

    /** The image loader of the app also draws the pages of a PDF and the images of the sources. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { container.http }))
                add(PdfPageFetcher.Factory())
                add(PdfPageKeyer())
                add(RemoteImageFetcher.Factory { container.sources.load(it) })
                add(RemoteImageKeyer())
            }
            .build()
}

/** The parts of the app that live as long as the app. A UI test gives an empty folder in [root]. */
class AppContainer(val app: Application, root: File = File(app.filesDir, "Moekoma")) {
    /** Work that continues when the user leaves a screen, such as an import or an update. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** The client of the app: the catalogs, the APKs, and the updates. It has the cookies and the user agent of the web view. */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .cookieJar(AndroidCookieJar())
        .addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(if (request.header("User-Agent") == null) request.newBuilder().header("User-Agent", BrowserChecks.userAgent(app)).build() else request)
        }
        .addInterceptor(BrowserChecks.Finder())
        .build()
    val model = AppModel(app, scope, root, http)
    val folders = Folders(app, model, root, scope)
    val settings = Settings(app).also { settings -> model.privateReading = { settings.preferences.value.privateReading } }
    val sources = Sources(app, model, settings, http, scope)
    val downloads = Downloads(app, model, sources, root).also { downloads ->
        sources.onChaptersMoved = downloads::moveChapters
        // A book with "Download new chapters" downloads them after each check. With no Wi-Fi, they wait for a later check.
        sources.downloadWaitingChapters = {
            if (ChapterChecks.mayDownloadNow(app, settings.preferences.value.wifiOnly)) {
                var waiting = emptyMap<UUID, Set<Int>>()
                model.change { library -> library.takeWaitingChapters().also { waiting = it.second }.first }
                for ((id, chapters) in waiting) {
                    model.library.value.book(id)?.takeIf { it.autoDownload }?.let { downloads.downloadChapters(it, only = chapters) }
                }
            }
        }
    }

    /**
     * Moves a book to another source. Its downloads stop first, and the chapters of the old source leave the device when
     * the move works. The caller uses [scope], so that a move goes on when the user leaves the screen.
     */
    suspend fun move(book: Book, to: InstalledSource, details: OnlineDetails) {
        downloads.cancel(book.id)
        sources.move(book, to, details)
        downloads.touch()
    }

    /** The entries of the catalogs that download now. */
    val catalogDownloads = MutableStateFlow<Set<BookOrigin>>(emptySet())

    /** Downloads a book of a catalog. The download goes on when the user leaves the screen. */
    fun downloadPublication(publication: BookOrigin, url: String, source: SourceLink, title: String, fileExtension: String) {
        if (publication in catalogDownloads.value) return
        catalogDownloads.update { it + publication }
        scope.launch {
            try {
                model.download(url, source, title, fileExtension, publication)
            } finally {
                catalogDownloads.update { it - publication }
            }
        }
    }

    val trackers = Trackers(app, model, model.secrets, networkFetcher(http), scope).also { trackers -> model.onPlaceChange = trackers::sendProgress }
    val discover = DiscoverFeed(sources, { model.library.value.installed }, scope)
    val updates = UpdateChecker(http)
    val installer = UpdateInstaller(app, http, scope)
}
