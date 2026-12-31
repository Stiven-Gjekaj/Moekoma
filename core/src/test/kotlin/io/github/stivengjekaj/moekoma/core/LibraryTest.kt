package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertNotEquals

class LibraryTest {
    @Test fun countsTheProgressFromTheFirstToTheLastPage() {
        var book = Book(title = "A", fileName = "a.cbz", pageCount = 5)
        assertEquals(0.0, book.progress, 0.0)
        book = book.read(page = 2)
        assertEquals(0.5, book.progress, 0.0)
        assertFalse(book.finished)
        book = book.read(page = 99)
        assertEquals(4, book.page)
        assertTrue(book.finished)
        assertEquals(1.0, book.progress, 0.0)
    }

    @Test fun givesTheStartedBooksTheLastOneFirst() {
        val old = Book(title = "Old", fileName = "o", pageCount = 10, lastRead = Instant.ofEpochSecond(100), page = 1)
        val new = Book(title = "New", fileName = "n", pageCount = 10, lastRead = Instant.ofEpochSecond(200), page = 1)
        val done = Book(title = "Done", fileName = "d", pageCount = 10, lastRead = Instant.ofEpochSecond(300), finished = true)
        val unread = Book(title = "Unread", fileName = "u", pageCount = 10)
        val library = Library(books = listOf(old, done, unread, new))
        assertEquals(listOf("New", "Old"), library.continueReading.map { it.title })
    }

    @Test fun usesTheModeOfTheLibraryWhenABookHasNone() {
        val book = Book(title = "A", fileName = "a", pageCount = 1)
        var library = Library(books = listOf(book), defaultMode = ReadingMode.Vertical)
        assertEquals(ReadingMode.Vertical, library.mode(book))
        library = library.update(book.id) { it.copy(mode = ReadingMode.LeftToRight) }
        assertEquals(ReadingMode.LeftToRight, library.mode(library.books[0]))
    }

    @Test fun writesAndReadsTheSameLibrary() {
        val file = File(temporaryFolder(), "data/library.json")
        val date = Instant.ofEpochSecond(1_800_000_000)
        val library = Library(books = listOf(Book(title = "A", fileName = "a.cbz", pageCount = 3, added = date, lastRead = date, page = 1)))
        LibraryStore.save(library, file)
        assertEquals(library, LibraryStore.load(file))
    }

    @Test fun givesAnEmptyLibraryWhenThereIsNoFile() {
        assertEquals(Library(), LibraryStore.load(File(temporaryFolder(), "library.json")))
    }

    @Test fun refusesAFileOfANewerForm() {
        val file = File(temporaryFolder(), "library.json").apply { writeText("""{"form": 99, "books": [], "defaultMode": "vertical"}""") }
        val error = assertThrows(NewerFormException::class.java) { LibraryStore.load(file) }
        assertEquals(99, error.form)
    }

    /** A book that Asabunko wrote, with the UUID and the date in the form of Swift, and fields that Moekoma does not know yet. */
    @Test fun readsABookThatAsabunkoWrote() {
        val text = """
            {"books":[{"added":"2026-10-23T09:30:00Z","fileName":"a.cbz","finished":false,"format":"comic",
            "id":"0F5B5E1C-2C4E-4D4B-9C8A-5B0E8E1F2A3B","mode":"rightToLeft","origin":null,"page":2,"pageCount":10,
            "position":0,"title":"A"}],"defaultMode":"leftToRight","form":1,"installed":[],"sources":[]}
        """.trimIndent()
        val file = File(temporaryFolder(), "library.json").apply { writeText(text) }
        val book = LibraryStore.load(file).books.single()
        assertEquals(UUID.fromString("0F5B5E1C-2C4E-4D4B-9C8A-5B0E8E1F2A3B"), book.id)
        assertEquals(Instant.parse("2026-10-23T09:30:00Z"), book.added)
        assertEquals(ReadingMode.RightToLeft, book.mode)
    }

    /** Swift reads an ISO 8601 date only with no part of a second, and a UUID in capital letters. */
    @Test fun writesTheFormsThatSwiftReads() {
        val id = UUID.fromString("0f5b5e1c-2c4e-4d4b-9c8a-5b0e8e1f2a3b")
        val book = Book(id = id, title = "A", fileName = "a", pageCount = 1, added = Instant.parse("2026-10-23T09:30:00.123456Z"))
        val file = File(temporaryFolder(), "library.json")
        LibraryStore.save(Library(books = listOf(book)), file)
        val text = file.readText()
        assertTrue(text, "\"2026-10-23T09:30:00Z\"" in text)
        assertTrue(text, "\"0F5B5E1C-2C4E-4D4B-9C8A-5B0E8E1F2A3B\"" in text)
    }

    @Test fun keepsOnlyTheListedBooksInTheReadList() {
        val old = Book(title = "Old", fileName = "o", pageCount = 1, added = Instant.ofEpochSecond(100))
        val new = Book(title = "New", fileName = "n", pageCount = 1, added = Instant.ofEpochSecond(200))
        val opened = Book(title = "Opened", fileName = "p", pageCount = 1, added = Instant.ofEpochSecond(300), listed = false)
        assertEquals(listOf("New", "Old"), Library(books = listOf(old, opened, new)).readList.map { it.title })
    }

    @Test fun putsABookOfAnOlderVersionInTheReadList() {
        val text = """{"books":[{"id":"6F9619FF-8B86-D011-B42D-00C04FC964FF","title":"A","format":"comic","fileName":"a","pageCount":1,"added":"2026-01-01T00:00:00Z","page":0,"finished":false}],"defaultMode":"rightToLeft","form":1}"""
        val file = File(temporaryFolder(), "library.json").apply { writeText(text) }
        assertTrue(LibraryStore.load(file).books.single().listed)
    }

    @Test fun sortsTheReadListInEachOrder() {
        val a = Book(title = "Volume 10", fileName = "a", pageCount = 5, added = Instant.ofEpochSecond(100), lastRead = Instant.ofEpochSecond(900), page = 4, finished = true)
        val b = Book(title = "Volume 2", fileName = "b", pageCount = 5, added = Instant.ofEpochSecond(200), lastRead = Instant.ofEpochSecond(500), page = 2)
        val c = Book(title = "Another", fileName = "c", pageCount = 5, added = Instant.ofEpochSecond(300))
        val library = Library(books = listOf(a, b, c))
        assertEquals(listOf("Another", "Volume 2", "Volume 10"), library.readList(ReadListOrder.Added).map { it.title })
        assertEquals(listOf("Volume 10", "Volume 2", "Another"), library.readList(ReadListOrder.LastRead).map { it.title })
        assertEquals(listOf("Another", "Volume 2", "Volume 10"), library.readList(ReadListOrder.Title).map { it.title })
        assertEquals(listOf("Another", "Volume 2", "Volume 10"), library.readList(ReadListOrder.Unread).map { it.title })
    }

    @Test fun keepsACopyOfAFileThatDoesNotLoad() {
        val file = File(temporaryFolder(), "library.json").apply { writeText("{not json") }
        val copy = LibraryStore.keepBroken(file, Instant.parse("2026-10-23T09:30:00Z"))
        assertEquals("library.broken-2026-10-23T09-30-00.json", copy.name)
        assertEquals("{not json", copy.readText())
        assertEquals("{not json", file.readText())
    }

    /** A library of Asabunko 3.0 keeps its categories, history, marks, updates, and trackers through Moekoma. */
    @Test fun keepsTheFieldsOfAsabunkoThree() {
        val text = """
            {"form":1,"defaultMode":"rightToLeft","books":[{"id":"6F9619FF-8B86-D011-B42D-00C04FC964FF","title":"Tea","format":"series","fileName":"Tea",
              "pageCount":3,"added":"2026-10-24T01:00:00Z","page":1,"finished":false,"listed":true,"autoDownload":true,
              "categories":["11111111-2222-3333-4444-555555555555"],"tracking":[{"kind":"anilist","id":7,"title":"Tea","sent":2}]}],
             "sources":[],"installed":[],
             "categories":[{"id":"11111111-2222-3333-4444-555555555555","name":"Reading"}],
             "history":[{"id":"21111111-2222-3333-4444-555555555555","book":"6F9619FF-8B86-D011-B42D-00C04FC964FF","place":1,"date":"2026-10-24T02:00:00Z"}],
             "marks":[{"id":"31111111-2222-3333-4444-555555555555","book":"6F9619FF-8B86-D011-B42D-00C04FC964FF","chapter":0,"position":0.5,"text":"Steam","kind":"highlight","created":"2026-10-24T03:00:00Z","start":120}],
             "updates":[{"id":"41111111-2222-3333-4444-555555555555","book":"6F9619FF-8B86-D011-B42D-00C04FC964FF","chapter":2,"title":"Ch. 3","found":"2026-10-24T04:00:00Z"}]}
        """.trimIndent()
        val file = kotlin.io.path.createTempFile("library", ".json").toFile()
        file.writeText(text)
        val library = LibraryStore.load(file)
        LibraryStore.save(library, file)
        // Each value of the file of Asabunko is in the file that Moekoma writes. Moekoma can add its defaults.
        fun keeps(expected: kotlinx.serialization.json.JsonElement, actual: kotlinx.serialization.json.JsonElement?, path: String) {
            when (expected) {
                is kotlinx.serialization.json.JsonObject -> expected.forEach { (key, value) -> keeps(value, (actual as? kotlinx.serialization.json.JsonObject)?.get(key), "$path.$key") }
                is kotlinx.serialization.json.JsonArray -> expected.forEachIndexed { index, value -> keeps(value, (actual as? kotlinx.serialization.json.JsonArray)?.getOrNull(index), "$path[$index]") }
                else -> assertEquals(path, expected, actual)
            }
        }
        keeps(LibraryStore.json.parseToJsonElement(text), LibraryStore.json.parseToJsonElement(file.readText()), "library")
        assertEquals(listOf("Reading"), library.categories.map { it.name })
        assertEquals(BookMark.Kind.Highlight, library.marks.single().kind)
        assertEquals(TrackerKind.AniList, library.books.single().tracking.single().kind)
        file.delete()
    }

    @Test fun aBookFindsItsSourceWhenItsListComesBack() {
        val old = UUID.randomUUID()
        val new = UUID.randomUUID()
        val info = SourceInfo("en.sea", "Sea", "English", "1", code = "https://x.test/s.aix", novels = false)
        val library = Library(
            books = listOf(
                Book(title = "Lost", fileName = "Sea", pageCount = 1, origin = BookOrigin(old, "en.sea", "s1")),
                Book(title = "Other", fileName = "Hill", pageCount = 1, origin = BookOrigin(old, "en.hill", "h1")),
            ),
            sources = listOf(SourceLink(id = new, url = "https://x.test/index.min.json")),
            installed = listOf(InstalledSource(new, info)),
        )
        val (relinked, linked) = library.relinkOrphans()
        assertEquals(1, linked)
        assertEquals(new, relinked.books[0].origin?.list)
        assertEquals("A book with no installed source keeps its old list.", old, relinked.books[1].origin?.list)
        assertEquals(0, relinked.relinkOrphans().second)
    }

    @Test fun keepsTheNewChaptersOfTheChecksNewestFirst() {
        val book = Book(title = "Tide", fileName = "t", pageCount = 3)
        val early = Instant.ofEpochSecond(1_000)
        val late = Instant.ofEpochSecond(2_000)
        var library = Library(books = listOf(book))
            .record(listOf(1 to "Two", 2 to "Three"), book.id, early)
            .record(listOf(2 to "Three", 3 to "Four"), book.id, late)
        assertEquals("A chapter that is in the list does not come two times.", listOf(3, 2, 1), library.updates.map { it.chapter })
        assertEquals(late, library.updates.first().found)
        library = library.record((10 until 10 + Library.UPDATE_LIMIT).map { it to null }, book.id)
        assertEquals(Library.UPDATE_LIMIT, library.updates.size)
        // A book that left the library does not show its updates.
        assertEquals(emptyList<ChapterUpdate>(), library.copy(books = emptyList()).shownUpdates)
    }

    @Test fun keepsTheCategoriesOfTheReadList() {
        val reading = BookCategory(name = "Reading")
        val hold = BookCategory(name = "On hold")
        val a = Book(title = "A", fileName = "a", pageCount = 1, added = Instant.ofEpochSecond(2), categories = listOf(reading.id))
        val b = Book(title = "B", fileName = "b", pageCount = 1, added = Instant.ofEpochSecond(1), categories = listOf(reading.id, hold.id))
        var library = Library(books = listOf(a, b), categories = listOf(reading, hold))
        assertEquals(listOf("A", "B"), library.readList(null, ReadListOrder.Added).map { it.title })
        assertEquals(listOf("B"), library.readList(hold.id, ReadListOrder.Added).map { it.title })
        library = library.removeCategory(reading.id)
        assertEquals(listOf(hold), library.categories)
        assertEquals("A removed category leaves each book.", listOf(emptyList(), listOf(hold.id)), library.books.map { it.categories })
    }

    @Test fun keepsOneEntryOfTheHistoryForEachPlaceOnADay() {
        val book = Book(title = "A", fileName = "a", pageCount = 9)
        val utc = java.time.ZoneOffset.UTC
        val day = Instant.ofEpochSecond(86_400L * 100)
        var library = Library(books = listOf(book))
            .noteVisit(book.id, 1, day, utc)
            .noteVisit(book.id, 2, day.plusSeconds(60), utc)
            .noteVisit(book.id, 1, day.plusSeconds(120), utc)
        assertEquals("The second visit of chapter 1 takes the place of the first one.", listOf(1, 2), library.history.map { it.place })
        library = library.noteVisit(book.id, 1, day.plusSeconds(86_400), utc)
        assertEquals("A visit on another day is a new entry.", listOf(1, 1, 2), library.history.map { it.place })
        for (place in 0 until Library.HISTORY_LIMIT + 5) library = library.noteVisit(book.id, 1000 + place, day, utc)
        assertEquals(Library.HISTORY_LIMIT, library.history.size)
        assertEquals(emptyList<HistoryEntry>(), library.copy(books = emptyList()).shownHistory)
    }

    @Test fun keepsTheMarksOfANovelInTheOrderOfTheBook() {
        val book = Book(title = "Tide", format = BookFormat.Novel, fileName = "t", pageCount = 5)
        val library = Library(
            books = listOf(book),
            marks = listOf(
                BookMark.at(book.id, 2, 0.5, "late", BookMark.Kind.Highlight),
                BookMark.at(book.id, 0, 1.4, "end", BookMark.Kind.Bookmark),
                BookMark.at(book.id, 2, 0.1, "early", BookMark.Kind.Bookmark),
                BookMark.at(UUID.randomUUID(), 0, 0.0, "other", BookMark.Kind.Bookmark),
            ),
        )
        assertEquals(listOf("end", "early", "late"), library.marks(book.id).map { it.text })
        assertEquals("A place stays between 0 and 1.", 1.0, library.marks[1].position, 0.0)
    }

    /** A library with two books that each have a mark, a visit, and the update of a chapter. */
    private fun twoBooks(update: Int): Library {
        val books = listOf("A", "B").map { Book(title = it, format = BookFormat.Series, fileName = it, pageCount = 3, page = 1) }
        return books.fold(Library(books = books)) { library, book ->
            library.copy(marks = library.marks + BookMark(book = book.id, chapter = 1, position = 0.5, text = "", kind = BookMark.Kind.Bookmark))
                .noteVisit(book.id, 1).record(listOf(update to "Ch. 3"), book.id)
        }
    }

    @Test fun movesThePlacesOfABookWithItsChapters() {
        val before = twoBooks(update = 1)
        val library = before.moveChapters(before.books[0].id, listOf(0, 2, 3))
        assertEquals(listOf(2, 1), library.books.map { it.page })
        assertEquals(listOf(2, 1), library.marks.map { it.chapter })
        assertEquals(listOf(1, 2), library.history.map { it.place })
        assertEquals(listOf(1, 2), library.updates.map { it.chapter })
    }

    @Test fun aMoveToAnotherSourceTakesTheMarksAndTheHistoryButNotTheUpdates() {
        val before = twoBooks(update = 2)
        val (first, second) = before.books.map { it.id }
        val library = before.changeSource(first, listOf(1, 2, 3))
        assertEquals(listOf(2, 1), library.books.map { it.page })
        assertEquals(listOf(2, 1), library.marks.map { it.chapter })
        assertEquals("The updates are chapters of the old source.", listOf(second), library.shownUpdates.map { it.book })
        assertEquals("Ch. 2.5", library.record(listOf(2 to "Ch. 2.5"), first).shownUpdates.first().title)
    }

    @Test fun givesTheChaptersThatWaitForWiFiOneTime() {
        val book = Book(title = "A", format = BookFormat.Series, fileName = "a", pageCount = 5)
        val library = Library(books = listOf(book)).record(listOf(1 to null), book.id)
            .record(listOf(2 to null, 3 to null), book.id, waits = true).moveChapters(book.id, listOf(0, 1, 2, 4))
        val read = LibraryStore.json.decodeFromString(Library.serializer(), LibraryStore.json.encodeToString(Library.serializer(), library))
        val (taken, waiting) = read.takeWaitingChapters()
        assertEquals(mapOf(book.id to setOf(2, 4)), waiting)
        assertEquals(emptyMap<UUID, Set<Int>>(), taken.takeWaitingChapters().second)
        assertEquals(3, taken.updates.size)
    }

    @Test fun keepsOneCopyOfADamagedLibrary() {
        val file = File(temporaryFolder(), "library.json").apply { writeText("damaged") }
        val first = LibraryStore.keepBroken(file, Instant.ofEpochSecond(1_800_000_000))
        assertEquals(first.name, LibraryStore.keepBroken(file, Instant.ofEpochSecond(1_800_000_100)).name)
        file.writeText("DAMAGED")
        val second = LibraryStore.keepBroken(file, Instant.ofEpochSecond(1_800_000_200))
        assertEquals("Another fault is another copy.", listOf("damaged", "DAMAGED"), listOf(first, second).map { it.readText() })
    }

    @Test fun savesAPlaceThatIsNotANumberAsTheStart() {
        val book = Book(title = "A", format = BookFormat.Novel, fileName = "a", pageCount = 3).read(chapter = 1, position = Double.NaN)
        val library = Library(books = listOf(book), marks = listOf(BookMark.at(book.id, 1, Double.NaN, "", BookMark.Kind.Bookmark)))
        val file = File(temporaryFolder(), "library.json")
        LibraryStore.save(library, file)
        assertEquals(0.0, LibraryStore.load(file).books.single().position, 0.0)
        assertEquals(0.0, LibraryStore.load(file).marks.single().position, 0.0)
    }

    @Test fun readsALibraryWithATrackerAndAMarkOfANewerVersion() {
        val book = Book(title = "A", fileName = "a", pageCount = 1, tracking = listOf(TrackLink(TrackerKind.AniList, 7, "A"), TrackLink(TrackerKind.MyAnimeList, 8, "A")))
        val marks = BookMark.Kind.entries.map { BookMark.at(book.id, 0, 0.5, it.name, it) }
        val file = File(temporaryFolder(), "library.json")
        LibraryStore.save(Library(books = listOf(book), marks = marks), file)
        val text = file.readText()
        file.writeText(text.replace("\"myanimelist\"", "\"kitsu\"").replace("\"highlight\"", "\"note\""))
        assertNotEquals(text, file.readText())
        val library = LibraryStore.load(file)
        assertEquals(listOf(7), library.books.single().tracking.map { it.id })
        assertEquals(listOf("Bookmark"), library.marks.map { it.text })
    }

    @Test fun knowsTheEntryOfACatalogThatGaveABook() {
        val entry = BookOrigin(UUID.randomUUID(), "", "urn:book:1")
        val file = File(temporaryFolder(), "library.json")
        LibraryStore.save(Library(books = listOf(Book(title = "A", fileName = "a.epub", pageCount = 1, publication = entry))), file)
        val library = LibraryStore.load(file)
        assertTrue(library.hasBook(entry))
        assertFalse(library.hasBook(entry.copy(series = "urn:book:2")))
        assertEquals("The book is a file.", null, library.books.single().origin)
    }

    @Test fun findsABookWhoseMemoChanged() {
        val origin = BookOrigin(UUID.randomUUID(), "7", "/m/1")
        val library = Library(books = listOf(Book(title = "A", fileName = "a", pageCount = 1, origin = origin)))
        assertEquals("A", library.book(origin.copy(series = "/m/1\n{\"v\":2}"))?.title)
        assertEquals(null, library.book(origin.copy(series = "/m/12")))
    }

    @Test fun aTitleWithADotHasNoExtension() {
        val titles = listOf("Mr.Zero", "Mr.Alpha 2", "Mr.Beta")
        val library = Library(books = titles.map { Book(title = it, fileName = it, pageCount = 1) })
        assertEquals(listOf("Mr.Alpha 2", "Mr.Beta", "Mr.Zero"), library.readList(ReadListOrder.Title).map { it.title })
    }
}
