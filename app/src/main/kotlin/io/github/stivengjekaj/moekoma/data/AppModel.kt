package io.github.stivengjekaj.moekoma.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import io.github.stivengjekaj.moekoma.core.BookExport
import io.github.stivengjekaj.moekoma.core.FolderScan
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import io.github.stivengjekaj.moekoma.core.Backup
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookOrigin
import io.github.stivengjekaj.moekoma.core.BrowserCheck
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.core.BookImporter
import io.github.stivengjekaj.moekoma.core.ImportSource
import io.github.stivengjekaj.moekoma.core.Novel
import io.github.stivengjekaj.moekoma.core.NovelCache
import io.github.stivengjekaj.moekoma.core.ComicFiles
import io.github.stivengjekaj.moekoma.core.ComicImporter
import io.github.stivengjekaj.moekoma.core.ImportException
import io.github.stivengjekaj.moekoma.core.Library
import io.github.stivengjekaj.moekoma.core.LibraryStore
import io.github.stivengjekaj.moekoma.core.NewerFormException
import io.github.stivengjekaj.moekoma.core.ReadingMode
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.core.SourceList
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.zhanghai.android.libarchive.ArchiveException
import java.io.File
import java.util.UUID

/** The number of the file that the app imports now, and the number of all files. */
data class ImportProgress(val done: Int, val total: Int)

/** The state of the app: the library and the files of each book. */
class AppModel(
    private val context: Context,
    private val scope: CoroutineScope,
    val root: File = File(context.filesDir, "Moekoma"),
    private val http: OkHttpClient = OkHttpClient(),
    val secrets: Secrets = Secrets(context),
) {
    private val libraryFile = File(root, "library.json")
    private val booksFolder = File(root, "Books")
    private val state = MutableStateFlow(Library())
    private val saving = Mutex()
    @Volatile private var saveJob: Job? = null

    val library: StateFlow<Library> = state.asStateFlow()

    /** The fault of the last load or import, for an alert. */
    val fault = MutableStateFlow<String?>(null)
    /** The book that a tap on a notification asks the app to open. */
    val openRequest = MutableStateFlow<UUID?>(null)

    private val importState = MutableStateFlow<ImportProgress?>(null)
    val importing: StateFlow<ImportProgress?> = importState.asStateFlow()

    private val lockedState = MutableStateFlow(false)

    /**
     * True when the library file did not load. Then no save writes over it, until the user
     * restores a backup or starts a new library.
     */
    val libraryLocked: StateFlow<Boolean> = lockedState.asStateFlow()

    init {
        try {
            state.value = LibraryStore.load(libraryFile)
            state.value.books.filter { it.origin != null }.forEach(::finishChapters)
        } catch (e: NewerFormException) {
            lockedState.value = true
            fault.value = "A newer version of Moekoma wrote this library. Update the app to open it. Moekoma does not change the file."
        } catch (e: Exception) {
            lockedState.value = true
            val copy = runCatching { LibraryStore.keepBroken(libraryFile) }.getOrNull()
            fault.value = "The library file cannot be read. Moekoma does not change it" + (copy?.let { ", and keeps a copy as ${it.name}" } ?: "") +
                ". Restore a backup, or start a new library in Settings."
        }
    }

    /** A backup of the library, with the chapters of each online book. */
    suspend fun backup(writer: String): ByteArray = withContext(Dispatchers.IO) {
        val library = state.value
        val chapters = library.books.filter { it.origin != null }.mapNotNull { book -> novel(book)?.let { book.id to it } }.toMap()
        Backup(library = library, chapters = chapters, writer = writer).encoded()
    }

    private fun plan(backup: Backup) = backup.plan { File(booksFolder, it.toString().uppercase()).isDirectory }

    private fun removedBy(plan: Backup.Plan): List<Book> {
        val kept = plan.library.books.map { it.id }.toSet()
        return state.value.books.filter { it.id !in kept }
    }

    /** The books that a restore of the backup removes from the device, with their files. */
    fun booksRemovedBy(backup: Backup): List<Book> = removedBy(plan(backup))

    /**
     * Puts the backup in the place of the library, with the chapters of each online book that comes back. It gives the
     * plan, with the titles of the books from files that are not on this device. A restore is the way out of a library file
     * that did not load.
     */
    suspend fun restore(backup: Backup): Backup.Plan = withContext(Dispatchers.IO) {
        val plan = plan(backup)
        val before = state.value
        val removed = removedBy(plan)
        for ((id, novel) in plan.chapters) {
            val old = before.book(id)
            putChapters(novel, File(booksFolder, id.toString().uppercase()), sameSource = old == null || old.origin == plan.library.book(id)?.origin)
        }
        withContext(Dispatchers.Main) {
            lockedState.value = false
            change { plan.library }
        }
        // The old library on the disk still has the removed books, so the new one comes first.
        flush()?.join()
        // The dialog of the restore named these books.
        for (book in removed) folder(book).deleteRecursively()
        plan
    }

    /** The chapters of a book before a change, with the parts of the book that tell if the library has the change. */
    @Serializable
    private data class OldChapters(val origin: BookOrigin?, val pageCount: Int, val novel: Novel)

    private fun oldChapters(folder: File) = File(folder, "novel.old.json")

    /**
     * Writes new chapters of a book, and [change] puts the places of the user into the library. The two are in two files,
     * so the old chapters stay next to the new ones until the library is on the disk. A stop between the two then leaves
     * the old places with the old chapters. [change] must give the book another origin or another number of chapters.
     */
    internal suspend fun changeChapters(book: Book, old: Novel?, new: Novel, change: () -> Unit) {
        val folder = folder(book)
        val now = state.value.book(book.id) ?: book
        if (old != null) oldChapters(folder).writeText(LibraryStore.json.encodeToString(OldChapters.serializer(), OldChapters(now.origin, now.pageCount, old)))
        new.save(folder)
        change()
        flush()?.join()
        oldChapters(folder).delete()
    }

    /** Ends a change of the chapters that a stop of the app cut. The old chapters come back when the library is still the old one. */
    private fun finishChapters(book: Book) {
        val file = oldChapters(folder(book))
        if (!file.isFile) return
        runCatching {
            // A file that does not load is from a stop before the new chapters.
            val old = runCatching { LibraryStore.json.decodeFromString(OldChapters.serializer(), file.readText()) }.getOrNull()
            if (old != null && old.origin == book.origin && old.pageCount == book.pageCount) old.novel.save(folder(book))
            file.delete()
        }
    }

    /**
     * Writes the chapters into the folder of a book, in the place of the chapters that are there. The file of a chapter
     * stays only when the old chapters have the same chapter at the same path. With [sameSource] false, no file stays,
     * because two sources can use the same ID for two chapters.
     */
    private fun putChapters(novel: Novel, folder: File, sameSource: Boolean) {
        val files = File(folder, "chapters").apply { mkdirs() }
        val old = if (sameSource) runCatching { Novel.load(folder) }.getOrNull()?.chapters.orEmpty() else emptyList()
        val remotes = old.associate { it.path to it.remote }
        // The chapter of a comic is a folder, with the name of the path and no extension.
        val kept = novel.chapters.filter { it.remote != null && remotes[it.path] == it.remote }.map { File(it.path).nameWithoutExtension }.toSet()
        files.listFiles().orEmpty().filter { it.nameWithoutExtension !in kept }.forEach { it.deleteRecursively() }
        oldChapters(folder).delete()
        novel.save(folder)
    }

    /** Starts an empty library in place of a file that did not load. The copy of the old file stays. */
    fun startNewLibrary() {
        lockedState.value = false
        change { Library() }
    }

    // Books

    fun folder(book: Book) = File(booksFolder, book.id.toString().uppercase())

    fun cover(book: Book) = File(folder(book), "cover.jpg")

    fun pages(book: Book): List<File> = ComicImporter.pages(folder(book))

    /** The PDF of a book, which the reader opens and closes. */
    fun pdf(book: Book): File = File(folder(book), PdfImporter.FILE_NAME)

    /** True when the book has a file to share: the pages of a comic, a PDF, or the EPUB of a novel. */
    fun canShare(book: Book): Boolean = BookExport.canShare(book.format, folder(book))

    /** Shares the file of a book with another app, through the menu of Android. */
    fun share(book: Book) {
        scope.launch {
            val file = try {
                withContext(Dispatchers.IO) {
                    val directory = File(context.cacheDir, "shared").apply { deleteRecursively() }
                    BookExport.file(book.format, book.title, folder(book), directory, book.author, book.summary, book.mode)
                }
            } catch (e: java.io.IOException) {
                fault.value = "The book was not shared: ${e.message}"
                return@launch
            }
            if (file == null) {
                fault.value = "This book has no file to share."
                return@launch
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType(android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension) ?: "application/octet-stream")
                .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(android.content.Intent.createChooser(send, book.title).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** True while the private reading is on: a read does not go into the history or into Continue reading. */
    var privateReading: () -> Boolean = { false }

    /** Gets a book whose place changed, such as for the progress of its trackers. */
    var onPlaceChange: (UUID) -> Unit = {}

    fun update(id: UUID, edit: (Book) -> Book) {
        val place = library.value.book(id)?.let { it.page to it.finished }
        updateBook(id, edit)
        val now = library.value.book(id)?.let { it.page to it.finished }
        // A new place goes to the trackers of the book, except in private reading.
        if (now != null && now != place && !privateReading()) onPlaceChange(id)
    }

    private fun updateBook(id: UUID, edit: (Book) -> Book) = change { library ->
        val before = library.book(id)?.lastRead
        val next = library.update(id, edit)
        val book = next.book(id)
        // A change of the time of the last read is a read. It goes into the history, one entry for each chapter.
        when {
            book == null || book.lastRead == before || book.lastRead == null -> next
            privateReading() -> next.update(id) { it.copy(lastRead = before) }
            else -> next.noteVisit(id, if (book.format == BookFormat.Novel || book.format == BookFormat.Series) book.page else 0)
        }
    }

    fun setDefaultMode(mode: ReadingMode) = change { it.copy(defaultMode = mode) }

    fun delete(book: Book) {
        change { library -> library.copy(books = library.books.filter { it.id != book.id }) }
        scope.launch(Dispatchers.IO) { folder(book).deleteRecursively() }
    }

    // Import

    /** Imports each file. A fault stops only its own file. */
    fun importDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        importAll(uris.map { uri -> { importDocument(uri) } })
    }

    /** Imports a folder of images that the user chose. */
    fun importFolder(tree: Uri) {
        importAll(listOf {
            val files = DocumentTreeFiles(context.contentResolver, tree)
            val name = runCatching { files.name() }.getOrDefault("Folder")
            name to runCatching { importComic(files, name) }
        })
    }

    private fun importAll(jobs: List<suspend () -> Pair<String, Result<Book>>>) = scope.launch {
        if (refusesBooks()) return@launch
        importState.value = ImportProgress(0, jobs.size)
        val failed = mutableListOf<String>()
        jobs.forEachIndexed { index, job ->
            val (name, result) = withContext(Dispatchers.IO) { job() }
            result.onSuccess { book -> change { it.copy(books = it.books + book) } }
                .onFailure { failed += "$name: ${describe(it)}" }
            importState.value = ImportProgress(index + 1, jobs.size)
        }
        importState.value = null
        if (failed.isNotEmpty()) fault.value = "Some files were not imported.\n\n" + failed.joinToString("\n")
    }

    /**
     * True while the library file does not load. No save writes the library then, so a new book would not be there after
     * the next start. The message waits for the one about the library, so that the user sees both.
     */
    private suspend fun refusesBooks(): Boolean {
        if (!lockedState.value) return false
        fault.first { it == null }
        fault.value = "Moekoma did not import the file, because it could not open the library. Restore a backup, or start a new library in Settings."
        return true
    }

    private fun importDocument(uri: Uri): Pair<String, Result<Book>> {
        // A provider can refuse the file of another app, also when the app asks only for the name.
        val name = runCatching { displayName(uri) }.getOrElse { return "file" to Result.failure(it) }
        val ext = BookImporter.extension(name)
        return name to runCatching {
            if (ext !in BookImporter.supportedExtensions) throw ImportException.Unsupported(ext.ifEmpty { "?" })
            val resolver = context.contentResolver
            val source = object : ImportSource {
                override val fileName = name
                override fun files() = ArchiveFiles { resolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("$name cannot be opened.") }
                override fun bytes() = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw java.io.IOException("$name cannot be opened.")
            }
            try {
                importBook(source)
            } catch (e: ArchiveException) {
                // A file that another app shares can come as a stream, which libarchive cannot seek.
                // A copy in the cache can.
                val copy = File(context.cacheDir, "import-${UUID.randomUUID()}.$ext")
                try {
                    resolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } } ?: throw e
                    importBook(object : ImportSource {
                        override val fileName = name
                        override fun files() = ArchiveFiles { ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY) }
                        override fun bytes() = copy.readBytes()
                    })
                } finally {
                    copy.delete()
                }
            }
        }
    }

    private fun importBook(source: ImportSource): Book {
        val id = UUID.randomUUID()
        val folder = File(booksFolder, id.toString().uppercase())
        if (BookImporter.extension(source.fileName) == BookImporter.PDF) {
            // Most PDFs are western documents and scans, so they open from the left.
            val pdf = PdfImporter.importBook(source.bytes(), source.fileName, folder)
            return Book(
                id = id, title = pdf.title, author = pdf.author, format = BookFormat.Pdf,
                fileName = source.fileName, pageCount = pdf.pageCount, mode = ReadingMode.LeftToRight,
            )
        }
        val imported = BookImporter.importBook(source, folder)
        imported.cover?.let { runCatching { makeCover(it, File(folder, "cover.jpg")) } }
        return Book(
            id = id, title = imported.title, author = imported.author, summary = imported.summary,
            format = imported.format, fileName = source.fileName, pageCount = imported.pageCount, mode = imported.mode,
        )
    }

    /** Imports a book that a scan of a watched folder found. The book goes into the library at once. */
    suspend fun importFound(found: FolderScan.Found, tree: Uri): Result<Book> = withContext(Dispatchers.IO) {
        val node = found.node as SafNode
        val result = when (found) {
            is FolderScan.Found.Book -> importDocument(DocumentsContract.buildDocumentUriUsingTree(tree, node.document)).second
            is FolderScan.Found.Images -> runCatching { importComic(DocumentTreeFiles(context.contentResolver, tree, node.document), node.name) }
        }
        withContext(Dispatchers.Main) { result.onSuccess { book -> change { it.copy(books = it.books + book) } } }
        result
    }

    // Sources

    /**
     * Replaces the source list with the text of the paste box. A password goes to the encrypted store.
     * A line with a user name and no password keeps the password that the store has. When the device refuses a password,
     * it throws, and the old list and its passwords stay.
     */
    fun saveSources(text: String): List<SourceLink> {
        val old = state.value.sources
        val lines = SourceList.parse(text, old)
        val kept = lines.map { it.link.id }.toSet()
        val passwords = lines.mapNotNull { line -> line.password?.let { line.link.id to it } }
        val before = passwords.map { (id, _) -> id to secrets.password(id) }
        try {
            for ((id, password) in passwords) secrets.setPassword(id, password)
        } catch (e: Exception) {
            for ((id, password) in before) runCatching { secrets.setPassword(id, password) }
            throw java.io.IOException("The source list was not saved, because the device did not keep a password. Try again.", e)
        }
        for (link in old) if (link.id !in kept) secrets.setPassword(link.id, null)
        change { library -> library.copy(sources = lines.map { it.link }, installed = library.installed.filter { it.list in kept }) }
        return lines.map { it.link }
    }

    /** Keeps the kind and the name that the app found when it read a source. */
    fun learn(id: UUID, kind: SourceKind?, name: String?) = change { library ->
        library.copy(sources = library.sources.map { link ->
            if (link.id != id) link else link.copy(kind = kind ?: link.kind, name = name?.ifEmpty { null } ?: link.name)
        })
    }

    /**
     * The headers of a request to a source: the user name and the password of its line.
     * The password goes only to the scheme, the host, and the port of the source. A server that moves from HTTP to HTTPS,
     * each on its usual port, gets it too.
     */
    fun headers(url: String, source: SourceLink?): Map<String, String> {
        val user = source?.username?.ifEmpty { null } ?: return emptyMap()
        val to = url.toHttpUrlOrNull() ?: return emptyMap()
        val home = source.url.toHttpUrlOrNull() ?: return emptyMap()
        val moved = !home.isHttps && to.isHttps && home.port == 80 && to.port == 443
        if (to.host != home.host || !moved && (to.scheme != home.scheme || to.port != home.port)) return emptyMap()
        return mapOf("Authorization" to Credentials.basic(user, secrets.password(source.id) ?: ""))
    }

    /** The bytes of a URL of a source, with its password. */
    suspend fun fetch(url: String, source: SourceLink?): ByteArray = request(url, source) { it.bytes() }

    /** Reads the answer of a URL of a source, with its password. */
    private suspend fun <T> request(url: String, source: SourceLink?, read: (ResponseBody) -> T): T = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("Accept", "application/atom+xml, application/opds+json, application/json;q=0.9, */*;q=0.8")
            .apply { headers(url, source).forEach { (key, value) -> header(key, value) } }
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val check = BrowserCheck.isChallenge(response.code, response.headers.associate { (k, v) -> k to v }, response.peekBody(16_384).bytes())
                throw java.io.IOException(
                    if (check) "${request.url.host} asks for a browser check. Open it from the banner and pass the check once."
                    else "The server answered ${response.code}.",
                )
            }
            read(response.body)
        }
    }

    /** Downloads a book from a source and imports it into the library. `publication` is the entry of a catalog that gave the file. */
    suspend fun download(url: String, source: SourceLink?, title: String, fileExtension: String, publication: BookOrigin? = null): Boolean {
        if (refusesBooks()) return false
        val safe = title.replace('/', '-').replace(':', '-').ifEmpty { "Book" }
        val name = "$safe.$fileExtension"
        val file = File(context.cacheDir, "download-${UUID.randomUUID()}.$fileExtension")
        val result = try {
            // The answer goes into the file in parts, because a book can be larger than the memory of the app.
            request(url, source) { body -> file.outputStream().use { body.byteStream().copyTo(it) } }
            withContext(Dispatchers.IO) {
                runCatching {
                    importBook(object : ImportSource {
                        override val fileName = name
                        override fun files() = ArchiveFiles { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
                        override fun bytes() = file.readBytes()
                    })
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fault.value = "The book was not downloaded: ${e.message}"
            return false
        } finally {
            file.delete()
        }
        result.onSuccess { book -> change { it.copy(books = it.books + book.copy(publication = publication)) } }
            .onFailure { fault.value = "$name: ${describe(it)}" }
        return result.isSuccess
    }

    private val novels = NovelCache()

    /** The chapters of a novel or a series, or null when its file does not load. They stay in memory until the file changes. */
    fun novel(book: Book): Novel? = novels.get(folder(book))

    /** Imports a folder of images as a comic. */
    private fun importComic(files: ComicFiles, name: String): Book {
        val id = UUID.randomUUID()
        val folder = File(booksFolder, id.toString().uppercase())
        // The importer removes the extension of a name. The name of a folder has none, and it can have a dot.
        val comic = ComicImporter.importComic(files, "$name.", folder)
        ComicImporter.pages(folder).firstOrNull()?.let { runCatching { makeCover(it, File(folder, "cover.jpg")) } }
        return Book(
            id = id, title = comic.title, author = comic.info?.writer, summary = comic.info?.summary,
            format = BookFormat.Comic, fileName = name, pageCount = comic.pageCount, mode = comic.info?.readingMode,
        )
    }

    private fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.let { return it }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    private fun describe(error: Throwable): String = when (error) {
        is ImportException -> error.message ?: "The file cannot be imported."
        // A read of an archive gives the fault of libarchive as the cause.
        is ArchiveException, is java.io.IOException ->
            if (error is ArchiveException || error.cause is ArchiveException) "The archive is damaged or locked with a password."
            else "The file cannot be read or saved: ${error.message}"
        else -> error.message ?: error.javaClass.simpleName
    }

    // Store

    /**
     * Changes the library, and writes it a short time after the last change, off the main thread. A page turn changes
     * the library, so many changes become one write. Changes can run at the same time, such as the page of the reader
     * and the end of a download. Then [change] runs again on the newer library, so it must only compute.
     */
    internal fun change(change: (Library) -> Library) {
        state.update(change)
        if (!lockedState.value) save(SAVE_DELAY)
    }

    /**
     * Writes the library now, such as when the app goes to the background. The job ends when the library is on the disk.
     * It is null when there is nothing to write. A later change does not stop this write.
     */
    @Synchronized
    fun flush(): Job? {
        val waiting = saveJob?.takeIf { it.isActive && !lockedState.value } ?: return null
        waiting.cancel()
        return scope.launch(start = CoroutineStart.UNDISPATCHED) { write() }.also { saveJob = it }
    }

    @Synchronized
    private fun save(wait: Long) {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(wait)
            write()
        }
    }

    /** Writes the newest library. It reads the library in the lock, so an older one does not go over a newer one. */
    private suspend fun write() = withContext(Dispatchers.IO + NonCancellable) {
        saving.withLock {
            try {
                LibraryStore.save(state.value, libraryFile)
            } catch (e: Exception) {
                fault.value = "The library was not saved: ${e.message}"
            }
        }
    }

    companion object {
        private const val SAVE_DELAY = 400L

        /** Writes a JPEG of the first page with the long side at most [maxPixels]. */
        fun makeCover(page: File, cover: File, maxPixels: Int = 600) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(page.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPixels) sample *= 2
            val bitmap = BitmapFactory.decodeFile(page.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
            val scale = maxPixels.toFloat() / maxOf(bitmap.width, bitmap.height)
            val small = if (scale < 1) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
            cover.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        }
    }
}
