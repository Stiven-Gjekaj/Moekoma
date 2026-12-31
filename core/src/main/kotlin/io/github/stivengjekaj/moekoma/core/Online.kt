package io.github.stivengjekaj.moekoma.core

import kotlinx.serialization.Serializable
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/** The online source of a book, so that the app can get its new chapters. */
@Serializable
data class BookOrigin(
    /** The line of the source list. */
    @Serializable(with = UuidSerializer::class) val list: UUID,
    /** The source in that list, such as the ID of an extension. Empty for an OPDS catalog or a server. */
    val source: String,
    /** The series or the novel in the source. */
    val series: String,
)

/** The facts of one source of an ecosystem, from its list. */
@Serializable
data class SourceInfo(
    val id: String,
    val name: String,
    val language: String,
    val version: String,
    val icon: String? = null,
    /** The URL of the code of the source. */
    val code: String,
    /** True for novels, false for comics. */
    val novels: Boolean,
    /** True when the source can show adult content. */
    val adult: Boolean = false,
    /** True when the source has a list of the latest updates. */
    val hasLatest: Boolean = true,
)

/** A source that the user installed from a list. */
@Serializable
data class InstalledSource(
    @Serializable(with = UuidSerializer::class) val list: UUID,
    val info: SourceInfo,
) {
    val id: String get() = "${list.toString().uppercase()}/${info.id}"
}

/** A series or a novel of an online source, in a list. */
@Serializable
data class OnlineSeries(
    /** The ID of the series in its source, such as a path or a key. */
    val id: String,
    val title: String,
    val cover: String? = null,
)

/** One chapter of a series or of a novel. */
@Serializable
data class OnlineChapter(
    val id: String,
    val title: String,
    val number: Double? = null,
    val date: String? = null,
    val group: String? = null,
)

/** The page of a series or a novel, with its chapters from the first to the last. */
data class OnlineDetails(
    val series: OnlineSeries,
    val author: String? = null,
    val summary: String? = null,
    val status: String? = null,
    val genres: List<String> = emptyList(),
    val chapters: List<OnlineChapter> = emptyList(),
    /** True when the source says that the series is a novel, null when it does not say. */
    val isNovel: Boolean? = null,
)

/** One page of the results of a list or a search. */
data class OnlinePage(val items: List<OnlineSeries>, val hasMore: Boolean)

/** True for a full URL of the web, and false for a path. */
internal fun isWebUrl(text: String): Boolean = text.startsWith("http://") || text.startsWith("https://")

/** A text as a part of a URL. A space becomes %20 and not +, because [percentDecode] keeps a + as a +. */
internal fun percentEncode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

/** The text of a part of a URL. A text with a wrong percent sign stays as it is. */
internal fun percentDecode(text: String): String = runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)

/** The parameters of a query or of a form, such as "a=1&b=2". */
internal fun queryParameters(text: String?): Map<String, String> = text.orEmpty().split('&').filter { '=' in it }
    .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
