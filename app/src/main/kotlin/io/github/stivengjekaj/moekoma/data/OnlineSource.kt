package io.github.stivengjekaj.moekoma.data

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import io.github.stivengjekaj.moekoma.core.FormInput
import io.github.stivengjekaj.moekoma.core.OnlineChapter
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlinePage
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.OptionValue
import io.github.stivengjekaj.moekoma.core.SourceOption
import io.github.stivengjekaj.moekoma.core.SourceForm
import io.github.stivengjekaj.moekoma.core.SourceFormException
import io.github.stivengjekaj.moekoma.core.SourceInfo
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.FileSystem

/** What a chapter holds: the pages of a comic, or the HTML of a chapter of a novel. */
sealed interface ChapterContent {
    /** The pages, as images that the image loader of the app draws. */
    data class Pages(val pages: List<RemoteImage>) : ChapterContent

    data class Html(val html: String) : ChapterContent
}

/** The answer of the server of an image. The caller closes it. */
internal fun OkHttpClient.imageResponse(request: Request): Response {
    val response = newCall(request).execute()
    if (!response.isSuccessful) {
        response.close()
        throw IOException("The image did not load (HTTP ${response.code}).")
    }
    return response
}

/** A source that the app has loaded, such as a Mihon extension. */
interface OnlineSource {
    val info: SourceInfo
    val canShowLatest: Boolean
    suspend fun popular(page: Int): OnlinePage
    suspend fun latest(page: Int): OnlinePage
    suspend fun search(query: String, page: Int): OnlinePage
    suspend fun details(series: OnlineSeries): OnlineDetails
    suspend fun content(chapter: OnlineChapter, series: OnlineSeries): ChapterContent

    /** Gets an image of the source, such as a cover or a page, with the client and the headers that the source needs. */
    suspend fun image(image: RemoteImage): Response

    /** The filters of the list of the source. Empty when the source has none. */
    suspend fun filterOptions(): List<SourceOption> = emptyList()

    /** A page of the list with filters. With a query, the list is a search. */
    suspend fun browse(page: Int, query: String, filters: Map<String, OptionValue>): OnlinePage =
        if (query.isEmpty()) popular(page) else search(query, page)

    /** The settings of the source. Empty when the source has none. */
    suspend fun settingOptions(): List<SourceOption> = emptyList()

    /** The value of each setting now. */
    suspend fun settingValues(): Map<String, OptionValue> = emptyMap()

    /** Keeps a new value of a setting. */
    suspend fun setSetting(id: String, value: OptionValue) {}

    /** True when the settings of the source are a form, such as the settings of an Aidoku source. */
    suspend fun hasSettingsForm(): Boolean = false

    /** The first form of the settings. */
    suspend fun settingsForm(): SourceForm = form("root")

    /** A form of the settings, by its ID. */
    suspend fun form(id: String): SourceForm = throw SourceFormException.noForm()

    /** Does the action of a row of a form, and gives the form again. */
    suspend fun formAction(form: String, row: String, input: FormInput): SourceForm = throw SourceFormException.noForm()

    /** Keeps the changes of a form that the user must save. */
    suspend fun submitForm(id: String) {}

    /**
     * What frees the parts that the source holds, such as a JavaScript context or a WebAssembly instance. It holds
     * only those parts, so the rest of the source can leave the memory before the close. Null when the source has
     * nothing to free.
     */
    fun closer(): AutoCloseable? = null
}

/** The day of a time in milliseconds in the time zone of the device, such as "2026-05-04". */
internal fun dayOf(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

/**
 * Runs the code of a source with the name [name]. An `Error` of the source, such as a missing class or a stack that is
 * full, becomes a fault, because the app catches only faults. The cancellation of the caller goes through. A
 * cancellation that the source makes, such as the end of its own time limit, becomes a fault too.
 */
internal suspend fun <T> runSource(name: String, block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    currentCoroutineContext().ensureActive()
    throw IOException("$name did not answer.", e)
} catch (e: Error) {
    throw IOException("$name failed: ${e.cause?.message ?: e.message ?: e.javaClass.simpleName}", e)
}

/** A source of any kind, whose errors are faults. Each screen and each worker gets its sources in this form. */
internal class SafeSource(private val source: OnlineSource) : OnlineSource by source {
    private suspend fun <T> run(block: suspend () -> T): T = runSource(info.name, block)

    override suspend fun popular(page: Int) = run { source.popular(page) }
    override suspend fun latest(page: Int) = run { source.latest(page) }
    override suspend fun search(query: String, page: Int) = run { source.search(query, page) }
    override suspend fun details(series: OnlineSeries) = run { source.details(series) }
    override suspend fun content(chapter: OnlineChapter, series: OnlineSeries) = run { source.content(chapter, series) }
    override suspend fun image(image: RemoteImage) = run { source.image(image) }
    override suspend fun filterOptions() = run { source.filterOptions() }
    override suspend fun browse(page: Int, query: String, filters: Map<String, OptionValue>) = run { source.browse(page, query, filters) }
    override suspend fun settingOptions() = run { source.settingOptions() }
    override suspend fun settingValues() = run { source.settingValues() }
    override suspend fun setSetting(id: String, value: OptionValue) = run { source.setSetting(id, value) }
    override suspend fun hasSettingsForm() = run { source.hasSettingsForm() }
    override suspend fun settingsForm() = run { source.settingsForm() }
    override suspend fun form(id: String) = run { source.form(id) }
    override suspend fun formAction(form: String, row: String, input: FormInput) = run { source.formAction(form, row, input) }
    override suspend fun submitForm(id: String) = run { source.submitForm(id) }
}

/**
 * An image of an installed source: a cover URL, or a page that the source knows. The image loader asks the source
 * for it, because many sources need their own headers, cookies, or changes to the image.
 */
data class RemoteImage(
    /** The ID of the installed source. */
    val source: String,
    /** The URL of a cover, or the page of the source. */
    val item: Any,
    /** The key of the image in the cache. */
    val key: String,
) {
    companion object {
        fun cover(source: String, url: String) = RemoteImage(source, url, "$source|$url")
    }
}

/**
 * The sources that the app has loaded in this session, by the ID of their installation. A source holds its classes
 * and its network client, so the sources that the user did not use for the longest time leave the memory.
 */
object LoadedSources {
    private const val LIMIT = 24
    private val sources = LinkedHashMap<String, OnlineSource>(16, 0.75f, true)

    @Synchronized fun get(id: String): OnlineSource? = sources[id]

    /** Closes the sources that leave the memory. */
    private val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Synchronized fun set(id: String, source: OnlineSource) {
        sources.put(id, source)?.takeIf { it !== source }?.let(::closeLater)
        while (sources.size > LIMIT) sources.remove(sources.keys.first())?.let(::closeLater)
    }

    @Synchronized fun remove(id: String) {
        sources.remove(id)?.let(::closeLater)
    }

    /** A screen can still use a source that leaves the memory, so the source closes a minute later. */
    @Volatile internal var closeDelayMillis = 60_000L

    private fun closeLater(source: OnlineSource) {
        // The delay holds only the closer, so the code of the source can leave the memory at once.
        val closing = source.closer() ?: return
        closer.launch {
            delay(closeDelayMillis)
            runCatching { closing.close() }
        }
    }
}

/** Draws a [RemoteImage] with the source that gives it. */
class RemoteImageFetcher(private val image: RemoteImage, private val load: suspend (String) -> OnlineSource) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val response = load(image.source).image(image)
        val body = response.body
        return SourceFetchResult(
            source = ImageSource(body.source(), FileSystem.SYSTEM),
            mimeType = body.contentType()?.toString()?.substringBefore(';'),
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(private val load: suspend (String) -> OnlineSource) : Fetcher.Factory<RemoteImage> {
        override fun create(data: RemoteImage, options: Options, imageLoader: ImageLoader) = RemoteImageFetcher(data, load)
    }
}

class RemoteImageKeyer : Keyer<RemoteImage> {
    override fun key(data: RemoteImage, options: Options) = data.key
}
