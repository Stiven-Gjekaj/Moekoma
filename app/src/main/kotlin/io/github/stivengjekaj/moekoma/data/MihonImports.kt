package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.core.BookCategory
import io.github.stivengjekaj.moekoma.core.MihonBackup
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** The result of the import of a Mihon backup: the series that came in, and the sources that the others wait for. */
data class MihonImport(val added: Int, val waiting: Map<String, Int>)

/** The import of the backups of Mihon into the library, and the backup whose series wait for their sources. */
internal class MihonImports(private val model: AppModel, private val sources: Sources, private val scope: CoroutineScope) {
    private val pending = File(model.root, "mihon-pending.tachibk")

    /**
     * Imports a backup of Mihon: its categories, its series with the chapters that the user read, and its repositories of
     * extensions, which go into the source list. A series of a source that is not installed waits in a file, and comes in
     * when its source installs.
     */
    suspend fun import(bytes: ByteArray): MihonImport {
        val content = withContext(Dispatchers.IO) { MihonBackup.parse(bytes) }
        importing.withLock { withContext(Dispatchers.IO) { keepPending(bytes) } }
        // The categories of the backup that the library does not have yet come in, in their order.
        val names = model.library.value.categories.map { it.name }.toSet()
        val newCategories = content.categories.filter { it !in names }.map { BookCategory(name = it) }
        if (newCategories.isNotEmpty()) model.change { it.copy(categories = it.categories + newCategories) }
        // The repositories of the backup go into the source list, and their sources install.
        val known = model.library.value.sources.map { it.url.trimEnd('/') }.toSet()
        val repositories = content.repositories.map { it.trimEnd('/') }.map { if (it.endsWith(".json")) it else "$it/index.min.json" }.filter { it !in known }
        if (repositories.isNotEmpty()) {
            val text = (SourceList.format(model.library.value.sources).lines() + repositories).filter { it.isNotBlank() }.joinToString("\n")
            sources.save(text)
        }
        return importPending()
    }

    /** One import runs at a time. The import of a backup and the end of the setup both ask for one. */
    private val importing = Mutex()

    private fun keepPending(bytes: ByteArray) {
        // A new library has no folder yet.
        pending.parentFile?.mkdirs()
        val part = File(pending.path + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(pending)) throw IOException("The backup was not saved.")
    }

    /** Imports the series of the waiting Mihon backup whose sources are installed now. */
    suspend fun importPending(): MihonImport = importing.withLock { withContext(Dispatchers.IO) { importReady() } }

    private suspend fun importReady(): MihonImport {
        if (!pending.isFile) return MihonImport(0, emptyMap())
        val bytes = pending.readBytes()
        val content = runCatching { MihonBackup.parse(bytes) }.getOrElse {
            pending.delete()
            return MihonImport(0, emptyMap())
        }
        val ready = model.library.value.installed.filter { sources.kind(it) == SourceKind.Mihon }.associateBy { it.info.id }
        val categories = model.library.value.categories
        var added = 0
        val waiting = linkedMapOf<String, Int>()
        for (entry in content.entries) {
            val source = ready[entry.source]
            if (source == null) {
                waiting.merge(entry.sourceName, 1, Int::plus)
                continue
            }
            if (model.library.value.book(sources.originOf(source, entry.url)) != null) continue
            val (book, novel) = MihonBackup.book(entry, source.list, source.info.name, categories)
            val folder = model.folder(book)
            File(folder, "chapters").mkdirs()
            novel.save(folder)
            withContext(Dispatchers.Main) { model.addBook(book) }
            added++
            entry.cover?.let { url ->
                scope.launch(Dispatchers.IO) {
                    runCatching { sources.saveCover(sources.load(source), RemoteImage.cover(source.id, url), folder) }
                }
            }
        }
        // Only the series that wait stay in the file, so a series that the user deletes does not come back.
        if (waiting.isEmpty()) pending.delete()
        else if (content.entries.any { it.source in ready }) keepPending(MihonBackup.only(bytes) { it !in ready })
        return MihonImport(added, waiting)
    }
}
