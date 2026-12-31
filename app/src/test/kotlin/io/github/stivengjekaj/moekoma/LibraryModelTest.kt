package io.github.stivengjekaj.moekoma

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.stivengjekaj.moekoma.core.Backup
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.core.BookOrigin
import io.github.stivengjekaj.moekoma.core.Library
import io.github.stivengjekaj.moekoma.core.LibraryStore
import io.github.stivengjekaj.moekoma.core.Novel
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.ReadingMode
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.data.ChapterChecks
import java.io.File
import java.time.Duration
import java.util.UUID
import java.util.zip.ZipFile
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The library of the app and its files: the changes, the imports, the restore, and the folders that the app watches. */
class LibraryModelTest : ModelTest() {
    private val model get() = container.model
    private val root get() = model.root

    /** Runs the main thread, with the waits of the app, until the condition is true. */
    private fun settle(what: String, condition: () -> Boolean) = until(what) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        condition()
    }

    private fun saved() = LibraryStore.load(File(root, "library.json"))

    /** The parts of the app again, as after a new start, with these files in the folder. */
    private fun restart(vararg files: Pair<String, String>) {
        root.mkdirs()
        for ((name, text) in files) File(root, name).writeText(text)
        container = AppContainer(container.app, root)
    }

    private fun folders() = File(root, "Books").list().orEmpty().toList()

    @Test fun keepsEachChangeOfFourThreads() {
        val threads = (0 until 4).map { t ->
            thread { repeat(300) { n -> model.change { it.copy(books = it.books + Book(title = "$t-$n", fileName = "", pageCount = 1)) } } }
        }
        threads.forEach { it.join() }
        assertEquals(1200, model.library.value.books.size)
        settle("each book in the file") { runCatching { saved().books.size }.getOrDefault(0) == 1200 }
    }

    @Test fun aProviderThatRefusesAFileGivesAMessage() {
        documents().refused = true
        model.importDocuments(listOf(FakeDocuments.uri("a.txt")))
        settle("a message") { model.fault.value != null }
        assertEquals(emptyList<Book>(), model.library.value.books)
        assertEquals(null, model.importing.value)
    }

    @Test fun aLibraryThatDidNotLoadTakesNoBook() {
        restart("library.json" to "{ broken")
        documents().files["a.txt"] = "One.\n\nTwo."
        model.importDocuments(listOf(FakeDocuments.uri("a.txt")))
        settle("the message about the library") { model.fault.value != null }
        assertTrue(model.fault.value!!, "cannot be read" in model.fault.value!!)
        model.fault.value = null
        settle("the message about the import") { model.fault.value != null }
        assertTrue(model.fault.value!!, "did not import" in model.fault.value!!)

        model.fault.value = null
        val server = serve("/a.txt" to { _ -> "One.".toByteArray() })
        assertFalse(main { model.download("$server/a.txt", null, "A", "txt") })
        assertEquals(emptyList<Book>(), model.library.value.books)
        assertEquals(emptyList<String>(), folders())
    }

    @Test fun aLibraryThatDidNotLoadStopsTheScanOfTheFolders() {
        documents().files["root/a.txt"] = "One."
        val tree = FakeDocuments.tree("root")
        restart("library.json" to "{ broken", "folders.json" to """{"folders":[{"uri":"$tree","name":"Books"}]}""")
        main { container.folders.scan() }
        assertEquals(emptyList<String>(), container.folders.folders.value.seen)
        assertEquals(emptyList<String>(), folders())
        // The books come in after the user starts a new library.
        model.startNewLibrary()
        assertEquals(1, main { container.folders.scan() }.added)
    }

    @Test fun aCheckEndsWithTheLibraryOnTheDisk() {
        val source = FakeSource("one")
        source.onDetails = { OnlineDetails(it, chapters = chapters("c1", "c2", "c3")) }
        val book = addSeries(install(source), 2)
        val updates = main {
            ChapterChecks.run(container.app, container)
            runCatching { saved().updates }.getOrDefault(emptyList())
        }
        assertEquals(listOf(book.id to 2), updates.map { it.book to it.chapter })
    }

    @Test fun aBookOfAFolderIsOnTheDiskBeforeItsFileCountsAsSeen() {
        documents().files["root/a.txt"] = "One."
        restart("folders.json" to """{"folders":[{"uri":"${FakeDocuments.tree("root")}","name":"Books"}]}""")
        assertEquals(1, main { container.folders.scan() }.added)
        assertEquals(1, container.folders.folders.value.seen.size)
        // Android can stop the app now, before the wait of the usual save ends.
        assertEquals(1, runCatching { saved().books.size }.getOrDefault(0))
    }

    @Test fun aRestoreIsOnTheDiskBeforeTheFilesOfTheOldBooksGo() {
        val gone = Book(title = "Gone", fileName = "g.cbz", pageCount = 1)
        model.change { Library(books = listOf(gone)) }
        settle("the old library in the file") { runCatching { saved().books.size }.getOrDefault(0) == 1 }
        model.folder(gone).mkdirs()
        main { model.restore(Backup(library = Library())) }
        assertEquals(emptyList<String>(), folders())
        assertEquals(emptyList<Book>(), saved().books)
    }

    @Test fun aFileThatDoesNotOpenIsNotADamagedArchive() {
        documents()
        model.importDocuments(listOf(FakeDocuments.uri("gone.txt")))
        settle("a message") { model.fault.value != null }
        assertFalse(model.fault.value!!, "archive" in model.fault.value!!)
        assertTrue(model.fault.value!!, "gone.txt" in model.fault.value!!)
    }

    @Test fun thePasswordGoesOnlyToTheServerOfItsSource() {
        fun sent(to: String, source: String): Boolean {
            val link = SourceLink(url = source, username = "mina")
            return model.headers(to, link).isNotEmpty()
        }
        assertTrue(sent("https://home.test/a", "https://home.test/list"))
        assertTrue(sent("https://HOME.test:443/a", "https://home.test/list"))
        assertTrue(sent("http://home.test:8080/a", "http://home.test:8080/list"))
        // A server can move from HTTP to HTTPS, each on its usual port.
        assertTrue(sent("https://home.test/a", "http://home.test/list"))
        assertFalse(sent("http://home.test/a", "https://home.test/list"))
        assertFalse(sent("https://home.test:4567/a", "https://home.test/list"))
        assertFalse(sent("https://home.test:8443/a", "http://home.test:8080/list"))
        assertFalse(sent("https://other.test/a", "https://home.test/list"))
        assertFalse(sent("not a url", "https://home.test/list"))
    }

    @Test fun aDownloadLeavesNoFileInTheCache() {
        val server = serve("/a.txt" to { _ -> "One.\n\nTwo.".toByteArray() }, "/b.txt" to { _ -> error("no") })
        assertTrue(main { model.download("$server/a.txt", null, "A: tale", "txt") })
        assertEquals("A- tale", model.library.value.books.single().title)
        assertFalse(main { model.download("$server/b.txt", null, "B", "txt") })
        assertTrue(model.fault.value!!, "500" in model.fault.value!!)
        assertEquals(emptyList<String>(), container.app.cacheDir.list().orEmpty().filter { it.startsWith("download-") })
    }

    private fun online(id: UUID, source: String) =
        Book(id = id, title = "Tea", format = BookFormat.Series, fileName = "", pageCount = 2, origin = BookOrigin(list, source, "s"))

    @Test fun aRestoreGivesTheChaptersOfTheBackupToABook() {
        val id = UUID.randomUUID()
        fun novel(vararg remotes: String) = Novel("Tea", chapters = remotes.mapIndexed { i, r -> Novel.Chapter("Chapter ${i + 1}", "chapters/%05d.html".format(i + 1), r) })
        fun put(book: Book, novel: Novel) {
            model.change { Library(books = listOf(book)) }
            File(model.folder(book), "chapters").mkdirs()
            novel.save(model.folder(book))
            for (chapter in novel.chapters) File(model.folder(book), chapter.path).writeText("text of ${chapter.remote}")
        }
        val old = online(id, "one")
        val backup = Backup(library = Library(books = listOf(old)), chapters = mapOf(id to novel("a", "b")))

        // The book moved to a different source, which can use the same ID for a different chapter.
        put(online(id, "two"), novel("a", "x"))
        main { model.restore(backup) }
        assertEquals("one", model.library.value.book(id)?.origin?.source)
        assertEquals(listOf("a", "b"), model.novel(old)?.chapters?.map { it.remote })
        assertEquals(emptyList<String>(), File(model.folder(old), "chapters").list().orEmpty().toList())

        // With the same source, the file of a chapter that did not change stays.
        put(old, novel("a", "x"))
        main { model.restore(backup) }
        assertEquals(listOf("00001.html"), File(model.folder(old), "chapters").list().orEmpty().toList())
    }

    @Test fun aRestoreRemovesTheFilesOfTheBooksThatItRemoves() {
        val kept = Book(title = "Kept", fileName = "k.cbz", pageCount = 1)
        val gone = Book(title = "Gone", fileName = "g.cbz", pageCount = 1)
        model.change { Library(books = listOf(kept, gone)) }
        for (book in listOf(kept, gone)) model.folder(book).mkdirs()
        val backup = Backup(library = Library(books = listOf(kept)))
        assertEquals(listOf("Gone"), model.booksRemovedBy(backup).map { it.title })
        main { model.restore(backup) }
        assertEquals(listOf(model.folder(kept).name), folders())
    }

    @Test fun aFolderOfImagesKeepsItsFullName() {
        val fake = documents()
        fake.files["Dr. Stone/1.png"] = "page"
        model.importFolder(FakeDocuments.tree("Dr. Stone"))
        settle("the book") { model.library.value.books.isNotEmpty() }
        assertEquals("Dr. Stone", model.library.value.books.single().title)
    }

    @Test fun aDamagedListOfFoldersGivesAMessageAndACopy() {
        val broken = """{"folders":[{"uri":"content://a","name":"Comics"}],"seen":["a"""
        restart("folders.json" to broken)
        settle("a message") { model.fault.value != null }
        assertTrue(model.fault.value!!, "folders" in model.fault.value!!)
        assertEquals(listOf(broken), root.listFiles()!!.filter { it.name.startsWith("folders.broken") }.map { it.readText() })
    }

    @Test fun aSharedComicHasTheFactsOfTheBook() {
        val book = Book(
            title = "Tea", author = "Asa", summary = "A quiet morning.", mode = ReadingMode.RightToLeft,
            fileName = "t.cbz", format = BookFormat.Comic, pageCount = 1,
        )
        model.folder(book).mkdirs()
        File(model.folder(book), "0001.png").writeText("page")
        val file = File(container.app.cacheDir, "shared/Tea.cbz").apply { delete() }
        model.share(book)
        settle("the file") { shadowOf(container.app).peekNextStartedActivity() != null || model.fault.value != null }
        val info = ZipFile(file).use { zip -> zip.getInputStream(zip.getEntry("ComicInfo.xml")).reader().readText() }
        for (fact in listOf("Asa", "A quiet morning.", "YesAndRightToLeft")) assertTrue(info, fact in info)
    }

    @Test fun aShareThatFailsTellsTheReason() {
        val book = Book(title = "Tea", fileName = "t.pdf", format = BookFormat.Pdf, pageCount = 1)
        model.share(book)
        settle("a message") { model.fault.value != null }
        assertEquals("This book has no file to share.", model.fault.value)
        model.fault.value = null
        model.folder(book).mkdirs()
        model.pdf(book).writeText("pdf")
        // A file in the place of the folder stops the copy.
        val shared = File(container.app.cacheDir, "shared").apply { deleteRecursively(); writeText("") }
        shared.setReadOnly()
        container.app.cacheDir.setWritable(false)
        try {
            model.share(book)
            settle("a message") { model.fault.value != null }
            assertTrue(model.fault.value!!, "was not shared" in model.fault.value!!)
        } finally {
            container.app.cacheDir.setWritable(true)
            shared.delete()
        }
    }

    private fun documents() = Robolectric.setupContentProvider(FakeDocuments::class.java, FakeDocuments.HOST)
}

/** The files of a device. The path of a file is its ID. */
class FakeDocuments : ContentProvider() {
    val files = mutableMapOf<String, String>()
    var refused = false

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, arguments: Array<String>?, order: String?): Cursor {
        if (refused) throw SecurityException("No permission.")
        val columns = projection ?: arrayOf(Document.COLUMN_DISPLAY_NAME)
        val id = DocumentsContract.getDocumentId(uri)
        val ids = if (uri.lastPathSegment != "children") listOf(id) else files.keys.filter { it.startsWith("$id/") }.map { id + "/" + it.removePrefix("$id/").substringBefore('/') }.distinct()
        return MatrixCursor(columns).apply {
            for (item in ids) addRow(columns.map { column ->
                when (column) {
                    Document.COLUMN_DOCUMENT_ID -> item
                    Document.COLUMN_MIME_TYPE -> if (item in files) "application/octet-stream" else Document.MIME_TYPE_DIR
                    else -> item.substringAfterLast('/')
                }
            })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val text = files[DocumentsContract.getDocumentId(uri)] ?: throw java.io.FileNotFoundException("No file at $uri")
        val copy = File.createTempFile("fake", null).apply { writeText(text); deleteOnExit() }
        return ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, arguments: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, arguments: Array<String>?) = 0

    companion object {
        const val HOST = "documents.test"
        fun uri(id: String): Uri = DocumentsContract.buildDocumentUri(HOST, id)
        fun tree(id: String): Uri = DocumentsContract.buildTreeDocumentUri(HOST, id)
    }
}
