package io.github.stivengjekaj.moekoma.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/** The way that the reader turns the pages. The names are the names of Asabunko. */
@Serializable
enum class ReadingMode {
    /** One page at a time, from the left to the right, as in a western comic. */
    @SerialName("leftToRight") LeftToRight,

    /** One page at a time, from the right to the left, as in a manga. */
    @SerialName("rightToLeft") RightToLeft,

    /** All pages in one column, as in a webtoon. */
    @SerialName("vertical") Vertical,
}

/** The kind of file that a book comes from. */
@Serializable
enum class BookFormat {
    /** The pages are images: a CBZ, CBR, CB7, CBT, archive, or folder. */
    @SerialName("comic") Comic,

    /** The book is text in chapters: an EPUB, TXT, FB2, or HTML file. */
    @SerialName("novel") Novel,

    /** The book is a PDF, which keeps its pages as they are. */
    @SerialName("pdf") Pdf,

    /** The book is a series of an online source: chapters of pages that come from the network. */
    @SerialName("series") Series,
}

/** One book in the library. The fields are the fields of Asabunko, so that a backup moves between the two apps. */
@Serializable
data class Book(
    @Serializable(with = UuidSerializer::class) val id: UUID = UUID.randomUUID(),
    val title: String,
    val author: String? = null,
    val summary: String? = null,
    val format: BookFormat = BookFormat.Comic,
    /** The name of the file that the user imported. */
    val fileName: String,
    val pageCount: Int,
    @Serializable(with = InstantSerializer::class) val added: Instant = now(),
    @Serializable(with = InstantSerializer::class) val lastRead: Instant? = null,
    /** The page that the user reads now, from 0. In a novel, it is the chapter. */
    val page: Int = 0,
    /** The part of the chapter of a novel that the user read, from 0 to 1. */
    val position: Double = 0.0,
    val finished: Boolean = false,
    /** The mode of this book. With null, the book uses the mode of the library. */
    val mode: ReadingMode? = null,
    /** The online source of the book, or null for a book from a file. */
    val origin: BookOrigin? = null,
    /** The entry of an OPDS catalog that gave the file, or null. Its series is the ID of the entry. The book itself is a file. */
    val publication: BookOrigin? = null,
    /**
     * True when the book is in the read list. A series that the user only opened is not.
     * Before the read list, the user added each book on purpose, so a book with no value is listed.
     */
    val listed: Boolean = true,
    /** True when each new chapter that a check finds downloads. */
    val autoDownload: Boolean = false,
    /** The categories of the read list that the book is in. */
    val categories: List<@Serializable(with = UuidSerializer::class) UUID> = emptyList(),
    /** The entries of the book on the trackers, such as AniList. */
    @Serializable(with = KnownTrackers::class) val tracking: List<TrackLink> = emptyList(),
) {
    /** The part of the book that the user read, from 0 to 1. */
    val progress: Double
        get() {
            if (finished) return 1.0
            if (format == BookFormat.Novel || format == BookFormat.Series) {
                if (pageCount <= 0) return 0.0
                val chapter = page.coerceIn(0, pageCount - 1)
                return ((chapter + part(position)) / pageCount).coerceAtMost(1.0)
            }
            if (pageCount <= 1) return 0.0
            return page.coerceIn(0, pageCount - 1).toDouble() / (pageCount - 1)
        }

    /** Keeps the page and the time. The last page marks the book as finished. */
    fun read(page: Int, at: Instant = now()): Book {
        val clamped = page.coerceIn(0, maxOf(pageCount - 1, 0))
        return copy(page = clamped, lastRead = at, finished = finished || clamped == pageCount - 1)
    }

    /** Keeps the chapter and the place in it. The end of the last chapter marks the novel as finished. */
    fun read(chapter: Int, position: Double, at: Instant = now()): Book {
        val clamped = chapter.coerceIn(0, maxOf(pageCount - 1, 0))
        val place = part(position)
        return copy(
            page = clamped, position = place, lastRead = at,
            finished = finished || (clamped == pageCount - 1 && place >= 0.98),
        )
    }

    fun markRead(at: Instant = now()): Book = copy(finished = true, lastRead = at)

    fun markUnread(): Book = copy(finished = false, page = 0, position = 0.0, lastRead = null)
}

/** A part from 0 to 1. A value that is not a number gives 0, because JSON has no such value and the library then does not save. */
private fun part(value: Double): Double = if (value.isNaN()) 0.0 else value.coerceIn(0.0, 1.0)

/** The orders of the read list. */
enum class ReadListOrder(val label: String) {
    Added("Date added"),
    LastRead("Last read"),
    Title("Title"),
    Unread("Unread first"),
}

/** All data of the library, in one JSON file. */
@Serializable
data class Library(
    /** The form of the data. A newer app can read an older form, but not the reverse. */
    val form: Int = CURRENT_FORM,
    val books: List<Book> = emptyList(),
    val defaultMode: ReadingMode = ReadingMode.RightToLeft,
    /** The source list of the user. */
    val sources: List<SourceLink> = emptyList(),
    /** The sources that the user installed from the lists. */
    val installed: List<InstalledSource> = emptyList(),
    /** The new chapters that the checks found, the newest first. */
    val updates: List<ChapterUpdate> = emptyList(),
    /** The categories of the read list, in their order. */
    val categories: List<BookCategory> = emptyList(),
    /** The chapters and the books that the user opened, the newest first. */
    val history: List<HistoryEntry> = emptyList(),
    /** The bookmarks and the highlights of the novels. */
    @Serializable(with = KnownMarks::class) val marks: List<BookMark> = emptyList(),
) {
    /** The book of a series or a novel of a source, when the library has it. */
    fun book(origin: BookOrigin): Book? {
        fun key(origin: BookOrigin) = origin.copy(series = stableId(origin.series))
        val key = key(origin)
        return books.firstOrNull { book -> book.origin?.let(::key) == key }
    }

    /** True when a book came from this entry of a catalog. */
    fun hasBook(publication: BookOrigin): Boolean = books.any { it.publication == publication }

    /**
     * Links each book of a list that left the source list to an installed source with the same ID. A line that the
     * user removes and adds again gets a new ID, and its books find their source again. It gives the new library and
     * the number of books that found their source.
     */
    fun relinkOrphans(): Pair<Library, Int> {
        val lists = sources.map { it.id }.toSet()
        var linked = 0
        val relinked = books.map { book ->
            val origin = book.origin
            if (origin == null || origin.list in lists) return@map book
            val match = installed.firstOrNull { it.info.id == origin.source && it.list in lists } ?: return@map book
            linked++
            book.copy(origin = origin.copy(list = match.list))
        }
        return copy(books = relinked) to linked
    }

    /** The mode that the reader uses for a book. */
    fun mode(of: Book): ReadingMode = of.mode ?: defaultMode

    /** The books that the user started and did not finish, the last one first. */
    val continueReading: List<Book>
        get() = books.filter { it.lastRead != null && !it.finished }.sortedByDescending { it.lastRead }

    /** All books, the newest first. */
    val recentlyAdded: List<Book>
        get() = books.sortedByDescending { it.added }

    /** The books of the read list, the newest first. */
    val readList: List<Book>
        get() = recentlyAdded.filter { it.listed }

    /** The books of the read list in an order that the user chooses. */
    fun readList(order: ReadListOrder): List<Book> {
        val list = readList
        return when (order) {
            ReadListOrder.Added -> list
            ReadListOrder.LastRead -> list.sortedByDescending { it.lastRead ?: Instant.MIN }
            ReadListOrder.Title -> list.sortedWith { a, b -> NaturalOrder.titles.compare(a.title, b.title) }
            // The books that the user did not finish come first, the least read first.
            ReadListOrder.Unread -> list.sortedBy { if (it.finished) 2.0 else it.progress }
        }
    }

    fun book(id: UUID): Book? = books.firstOrNull { it.id == id }

    fun update(id: UUID, change: (Book) -> Book): Library =
        copy(books = books.map { if (it.id == id) change(it) else it })

    /**
     * Keeps the new chapters of a book at the top of the updates. A chapter that is in the list already does not come
     * two times. The list keeps at most [UPDATE_LIMIT] chapters.
     */
    fun record(chapters: List<Pair<Int, String?>>, book: UUID, at: Instant = now(), waits: Boolean? = null): Library {
        val known = updates.filter { it.book == book }.map { it.chapter }.toSet()
        // The last chapter comes first, as in the list of the source.
        val new = chapters.filter { it.first !in known }.sortedByDescending { it.first }
            .map { (index, title) -> ChapterUpdate(book = book, chapter = index, title = title, found = at, waits = waits) }
        return copy(updates = (new + updates).take(UPDATE_LIMIT))
    }

    /** The library with no chapter that waits for Wi-Fi, and the chapters that waited, by book. */
    fun takeWaitingChapters(): Pair<Library, Map<UUID, Set<Int>>> {
        val waiting = updates.filter { it.waits == true }.groupBy({ it.book }, { it.chapter }).mapValues { it.value.toSet() }
        return copy(updates = updates.map { if (it.waits == true) it.copy(waits = null) else it }) to waiting
    }

    /**
     * Moves each place in a book to the new place of its chapter, after new chapters came between the old ones.
     * [places] has the new index of each old chapter.
     */
    fun moveChapters(book: UUID, places: List<Int>): Library {
        fun moved(index: Int) = places.getOrElse(index) { index }
        return copy(
            books = books.map { if (it.id == book) it.copy(page = moved(it.page)) else it },
            marks = marks.map { if (it.book == book) it.copy(chapter = moved(it.chapter)) else it },
            history = history.map { if (it.book == book) it.copy(place = moved(it.place)) else it },
            updates = updates.map { if (it.book == book) it.copy(chapter = moved(it.chapter)) else it },
        )
    }

    /**
     * Moves each place in a book to its place in another source. The updates are chapters of the old source, so they
     * leave. An update that stayed also kept a new chapter with the same place out of the list.
     */
    fun changeSource(book: UUID, places: List<Int>): Library = copy(updates = updates.filter { it.book != book }).moveChapters(book, places)

    /** The updates of the books that are in the library, the newest first. */
    val shownUpdates: List<ChapterUpdate>
        get() {
            val ids = books.map { it.id }.toSet()
            return updates.filter { it.book in ids }
        }

    /**
     * Keeps a visit of a book in the history. A visit of the same place of the same book on the same day takes the
     * place of the older one, so that the turns of the pages of one chapter give one entry.
     */
    fun noteVisit(book: UUID, place: Int, at: Instant = now(), zone: ZoneId = ZoneId.systemDefault()): Library {
        val day = at.atZone(zone).toLocalDate()
        val kept = history.filterNot { it.book == book && it.place == place && it.date.atZone(zone).toLocalDate() == day }
        return copy(history = (listOf(HistoryEntry(book = book, place = place, date = at)) + kept).take(HISTORY_LIMIT))
    }

    /** The history of the books that are in the library, the newest first. */
    val shownHistory: List<HistoryEntry>
        get() {
            val ids = books.map { it.id }.toSet()
            return history.filter { it.book in ids }
        }

    /** The books of a category of the read list. With null, all books of the read list. */
    fun readList(category: UUID?, order: ReadListOrder): List<Book> {
        val list = readList(order)
        return if (category == null) list else list.filter { category in it.categories }
    }

    /** The marks of a book in the order of the book: by chapter, then by place. */
    fun marks(book: UUID): List<BookMark> = marks.filter { it.book == book }.sortedWith(compareBy({ it.chapter }, { it.position }))

    /** Removes a category, and takes it off each book. */
    fun removeCategory(id: UUID): Library = copy(
        categories = categories.filterNot { it.id == id },
        books = books.map { book -> if (id in book.categories) book.copy(categories = book.categories - id) else book },
    )

    companion object {
        const val CURRENT_FORM = 1
        /** The list of updates keeps at most this number of chapters. */
        const val UPDATE_LIMIT = 300
        /** The history keeps at most this number of visits. */
        const val HISTORY_LIMIT = 500
    }
}

/** A category of the read list, such as "Reading" or "On hold". As in Asabunko. */
@Serializable
data class BookCategory(@Serializable(with = UuidSerializer::class) val id: UUID = UUID.randomUUID(), val name: String)

/** One time that the user opened a chapter or a page of a book. The place is the chapter, or the page of a comic, from 0. */
@Serializable
data class HistoryEntry(
    @Serializable(with = UuidSerializer::class) val id: UUID = UUID.randomUUID(),
    @Serializable(with = UuidSerializer::class) val book: UUID,
    val place: Int,
    @Serializable(with = InstantSerializer::class) val date: Instant,
)

/** A bookmark or a highlight in a chapter of a novel. The position is the place in the chapter, from 0 to 1. */
@Serializable
data class BookMark(
    @Serializable(with = UuidSerializer::class) val id: UUID = UUID.randomUUID(),
    @Serializable(with = UuidSerializer::class) val book: UUID,
    val chapter: Int,
    val position: Double,
    /** The words of a highlight, or the first words at the place of a bookmark. */
    val text: String,
    val kind: Kind,
    @Serializable(with = InstantSerializer::class) val created: Instant = now(),
    /**
     * The number of the UTF-16 units of the chapter before the words of a highlight, with no white space. The same words
     * can be in the chapter more than one time. A mark of an older version does not have it.
     */
    val start: Int? = null,
) {
    @Serializable
    enum class Kind { @SerialName("bookmark") Bookmark, @SerialName("highlight") Highlight }

    companion object {
        /** A mark at a place that stays between 0 and 1. */
        fun at(book: UUID, chapter: Int, position: Double, text: String, kind: Kind, start: Int? = null): BookMark =
            BookMark(book = book, chapter = chapter, position = part(position), text = text, kind = kind, start = start)
    }
}

/** A new chapter that a check found. The chapter is its index in the book, from 0. */
@Serializable
data class ChapterUpdate(
    @Serializable(with = UuidSerializer::class) val id: UUID = UUID.randomUUID(),
    @Serializable(with = UuidSerializer::class) val book: UUID,
    val chapter: Int,
    val title: String? = null,
    @Serializable(with = InstantSerializer::class) val found: Instant,
    /** True when the chapter waits for Wi-Fi to download by itself. */
    val waits: Boolean? = null,
)

/** The entry of a book on a tracker. [sent] is the number of chapters that the tracker has now from the app. */
@Serializable
data class TrackLink(val kind: TrackerKind, val id: Int, val title: String, val sent: Int = 0)

@Serializable
enum class TrackerKind { @SerialName("anilist") AniList, @SerialName("myanimelist") MyAnimeList }

/**
 * A list that leaves out each entry with a kind that this version does not know, such as a tracker of a newer version.
 * One such entry must not stop the read of the library.
 */
internal abstract class KnownKinds<T>(entry: KSerializer<T>, private val kinds: SerialDescriptor) : JsonTransformingSerializer<List<T>>(ListSerializer(entry)) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element !is JsonArray) element
        else JsonArray(element.filter { ((it as? JsonObject)?.get("kind") as? JsonPrimitive)?.content in kinds.elementNames })
}

internal object KnownTrackers : KnownKinds<TrackLink>(TrackLink.serializer(), TrackerKind.serializer().descriptor)

internal object KnownMarks : KnownKinds<BookMark>(BookMark.serializer(), BookMark.Kind.serializer().descriptor)

/** The file comes from a newer version of the app. */
class NewerFormException(val form: Int) : Exception("The library has the form $form, which is newer than ${Library.CURRENT_FORM}.")

/** Reads and writes the library file. */
object LibraryStore {
    val json = Json {
        ignoreUnknownKeys = true
        // A kind of source of a newer Asabunko becomes null, and the app finds the kind again.
        coerceInputValues = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun load(file: File): Library {
        if (!file.exists()) return Library()
        val text = file.readText()
        val form = json.parseToJsonElement(text).jsonObject["form"]?.jsonPrimitive?.int ?: 0
        if (form > Library.CURRENT_FORM) throw NewerFormException(form)
        return json.decodeFromString(Library.serializer(), text)
    }

    /**
     * Copies a library file that the app cannot read next to it, as library.broken-<date>.json,
     * so that no save can write over it. When a copy of the same file is there, it stays the only one. It gives the copy.
     */
    fun keepBroken(file: File, at: Instant = now()): File {
        val bytes = file.readBytes()
        val copies = file.absoluteFile.parentFile?.listFiles { other -> other.name.startsWith("library.broken-") && other.length() == file.length() }
        copies.orEmpty().firstOrNull { it.readBytes().contentEquals(bytes) }?.let { return it }
        val stamp = at.toString().removeSuffix("Z").replace(':', '-')
        val copy = File(file.parentFile, "library.broken-$stamp.json")
        file.copyTo(copy, overwrite = true)
        return copy
    }

    /**
     * Writes a new file next to the old one, then puts it in the place of the old one.
     * The app writes the file after each page, so the file has no spaces. A large library writes faster.
     */
    fun save(library: Library, file: File) {
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile, file.name + ".new")
        temporary.writeText(json.encodeToString(Library.serializer(), library))
        if (!temporary.renameTo(file)) {
            file.delete()
            if (!temporary.renameTo(file)) throw IOException("The library file was not written.")
        }
    }
}

/** The time with no part of a second. The ISO 8601 dates of Swift have no part of a second either. */
fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.SECONDS)

/** A UUID in capital letters, as Swift writes it. */
object UuidSerializer : KSerializer<UUID> {
    override val descriptor = PrimitiveSerialDescriptor("UUID", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: UUID) = encoder.encodeString(value.toString().uppercase())
    override fun deserialize(decoder: Decoder): UUID = UUID.fromString(decoder.decodeString())
}

/** An ISO 8601 date such as 2026-10-23T09:30:00Z, as Swift writes it. */
object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Instant) =
        encoder.encodeString(value.truncatedTo(ChronoUnit.SECONDS).toString())
    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())
}
