package io.github.stivengjekaj.moekoma.data

import android.content.Context
import io.github.stivengjekaj.moekoma.core.ChapterGroups
import io.github.stivengjekaj.moekoma.core.AidokuIndex
import io.github.stivengjekaj.moekoma.core.AidokuSource
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.core.BookOrigin
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.LnReaderIndex
import io.github.stivengjekaj.moekoma.core.LnReaderPlugin
import io.github.stivengjekaj.moekoma.core.MihonBackup
import io.github.stivengjekaj.moekoma.core.MihonRepo
import io.github.stivengjekaj.moekoma.core.BookCategory
import io.github.stivengjekaj.moekoma.core.SourceList
import io.github.stivengjekaj.moekoma.core.OnlineChapter
import io.github.stivengjekaj.moekoma.core.Xhtml
import io.github.stivengjekaj.moekoma.core.MihonStore
import io.github.stivengjekaj.moekoma.core.Novel
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.PaperbackExtension
import io.github.stivengjekaj.moekoma.core.PaperbackIndex
import io.github.stivengjekaj.moekoma.core.SourceInfo
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLanguages
import io.github.stivengjekaj.moekoma.core.SuwayomiServer
import io.github.stivengjekaj.moekoma.core.SuwayomiSource
import io.github.stivengjekaj.moekoma.core.SourceLink
import io.github.stivengjekaj.moekoma.core.SourceSecrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.UUID
import org.jsoup.Jsoup

/** The install of the sources of the lists: the sources that installed, of all of them. */
data class SourceSetup(val done: Int, val total: Int)

/**
 * The online sources of the app: the lists of the source list, the sources that install from them, and the series of
 * the sources in the library. Asabunko does the same in its model.
 */
class Sources(
    context: Context,
    private val model: AppModel,
    private val settings: Settings,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val mihon by lazy { MihonHost(context, http) }
    private val kotatsu by lazy { KotatsuHost(context, http) }
    private val code = SourceCode(model.root)
    private val context = context.applicationContext
    private val aidokuPlatform by lazy { AndroidAidokuPlatform(this.context) }
    private val drawnPages by lazy { DrawnPages(File(this.context.cacheDir, "aidoku-pages")) }
    private val paperbackWebView by lazy { PaperbackWebView(this.context) }

    init {
        // The Kotatsu parsers use the network helper of the Mihon extensions, so Injekt is ready before each kind.
        MihonHost.setUpInjekt(context.applicationContext as android.app.Application)
    }

    private companion object {
        const val DAY = 24 * 3_600_000L
    }

    private val setupState = MutableStateFlow<SourceSetup?>(null)
    val setup: StateFlow<SourceSetup?> = setupState.asStateFlow()

    /** The key of each repository of Mihon extensions, from its last read. */
    private val keys = mutableMapOf<UUID, String>()
    private var setUpJob: Job? = null
    private var updateJob: Job? = null

    /** True until a save of the source list did all of its work, also the work after the last source. */
    internal val isSettingUp: Boolean get() = setUpJob?.isActive == true

    private val loading = mutableMapOf<String, Deferred<OnlineSource>>()
    private val adding = mutableMapOf<BookOrigin, Deferred<Book>>()

    private val installed get() = model.library.value.installed

    /**
     * Replaces the source list and brings each list up to date. The sources of a line that the user removed go too.
     * A save stops the save before it and waits for its end, so a source does not install two times.
     */
    fun save(text: String): List<SourceLink> {
        // The kind of a source is in its line, and the save removes the line.
        val before = installed.map { it to kind(it) }
        val links = model.saveSources(text)
        val kept = links.map { it.id }.toSet()
        for ((gone, kind) in before) if (gone.list !in kept) removeCode(gone, kind)
        val previous = setUpJob
        val update = updateJob
        setUpJob = scope.launch {
            previous?.cancelAndJoin()
            update?.cancelAndJoin()
            setUp(links)
            // A series of a Mihon backup comes in when its source installs.
            runCatching { importPendingMihon() }
        }
        return links
    }

    /** Brings one list up to date, such as a line whose kind the app just found. A setup that runs does this line too. */
    fun setUpList(link: SourceLink) {
        if (isSettingUp) return
        val update = updateJob
        setUpJob = scope.launch {
            update?.cancelAndJoin()
            setUp(listOf(link))
            runCatching { importPendingMihon() }
        }
    }

    /**
     * Gives the installed sources the versions of their lists, one time a day. It installs no other source, and it removes
     * none. The app does it by itself, so a list that does not answer shows no fault.
     */
    fun updateSoon(now: Long = System.currentTimeMillis()) {
        val lists = installed.map { it.list }.toSet()
        val links = model.library.value.sources.filter { it.id in lists && it.kind != null }
        if (links.isEmpty() || isSettingUp || updateJob?.isActive == true) return
        if (now - settings.sourcesUpdated in 0 until DAY || !ChapterChecks.mayDownloadNow(context, settings.preferences.value.wifiOnly)) return
        updateJob = scope.launch {
            for (link in links) {
                val infos = try {
                    sources(link)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    continue
                }
                val mine = installed.filter { it.list == link.id }.map { it.info }
                installAll(emptyList(), SourceLanguages.sync(infos, mine, settings.preferences.value.adult).update, link)
                // With no network, the next start asks again.
                settings.sourcesUpdated = now
            }
        }
    }

    /** The result of the import of a Mihon backup: the series that came in, and the sources that the others wait for. */
    data class MihonImport(val added: Int, val waiting: Map<String, Int>)

    private val pendingMihon = File(model.root, "mihon-pending.tachibk")

    /**
     * Imports a backup of Mihon: its categories, its series with the chapters that the user read, and its repositories of
     * extensions, which go into the source list. A series of a source that is not installed waits in a file, and comes in
     * when its source installs.
     */
    suspend fun importMihon(bytes: ByteArray): MihonImport {
        val content = withContext(Dispatchers.IO) { MihonBackup.parse(bytes) }
        mihonImport.withLock { withContext(Dispatchers.IO) { keepPending(bytes) } }
        // The categories of the backup that the library does not have yet come in, in their order.
        val names = model.library.value.categories.map { it.name }.toSet()
        val newCategories = content.categories.filter { it !in names }.map { BookCategory(name = it) }
        if (newCategories.isNotEmpty()) model.change { it.copy(categories = it.categories + newCategories) }
        // The repositories of the backup go into the source list, and their sources install.
        val known = model.library.value.sources.map { it.url.trimEnd('/') }.toSet()
        val repositories = content.repositories.map { it.trimEnd('/') }.map { if (it.endsWith(".json")) it else "$it/index.min.json" }.filter { it !in known }
        if (repositories.isNotEmpty()) {
            val text = (SourceList.format(model.library.value.sources).lines() + repositories).filter { it.isNotBlank() }.joinToString("\n")
            save(text)
        }
        return importPendingMihon()
    }

    /** One import runs at a time. The import of a backup and the end of the setup both ask for one. */
    private val mihonImport = Mutex()

    private fun keepPending(bytes: ByteArray) {
        // A new library has no folder yet.
        pendingMihon.parentFile?.mkdirs()
        val part = File(pendingMihon.path + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(pendingMihon)) throw IOException("The backup was not saved.")
    }

    /** Imports the series of the waiting Mihon backup whose sources are installed now. */
    suspend fun importPendingMihon(): MihonImport = mihonImport.withLock { withContext(Dispatchers.IO) { importPending() } }

    private suspend fun importPending(): MihonImport {
        if (!pendingMihon.isFile) return MihonImport(0, emptyMap())
        val bytes = pendingMihon.readBytes()
        val content = runCatching { MihonBackup.parse(bytes) }.getOrElse {
            pendingMihon.delete()
            return MihonImport(0, emptyMap())
        }
        val ready = installed.filter { kind(it) == SourceKind.Mihon }.associateBy { it.info.id }
        val categories = model.library.value.categories
        var added = 0
        val waiting = linkedMapOf<String, Int>()
        for (entry in content.entries) {
            val source = ready[entry.source]
            if (source == null) {
                waiting.merge(entry.sourceName, 1, Int::plus)
                continue
            }
            if (model.library.value.book(originOf(source, entry.url)) != null) continue
            val (book, novel) = MihonBackup.book(entry, source.list, source.info.name, categories)
            val folder = model.folder(book)
            File(folder, "chapters").mkdirs()
            novel.save(folder)
            withContext(Dispatchers.Main) { model.change { it.copy(books = it.books + book) } }
            added++
            entry.cover?.let { url ->
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val original = File(folder, "cover-original")
                        load(source).image(RemoteImage.cover(source.id, url)).use { response -> original.outputStream().use { response.body.byteStream().copyTo(it) } }
                        AppModel.makeCover(original, File(folder, "cover.jpg"))
                        original.delete()
                    }
                }
            }
        }
        // Only the series that wait stay in the file, so a series that the user deletes does not come back.
        if (waiting.isEmpty()) pendingMihon.delete()
        else if (content.entries.any { it.source in ready }) keepPending(MihonBackup.only(bytes) { it !in ready })
        return MihonImport(added, waiting)
    }

    /**
     * Finds the kind of each line and brings the sources of each list up to date, with no question. The English sources
     * that are not on the device go in, the installed sources get the version of the list, and the sources that left a
     * list go out. The other sources stay as they are.
     */
    private suspend fun setUp(links: List<SourceLink>) {
        val failed = mutableListOf<String>()
        for (start in links) {
            currentCoroutineContext().ensureActive()
            var link = start
            if (link.kind == null) {
                val kind = try {
                    detect(link)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (kind == null) {
                    failed += link.shortAddress
                    continue
                }
                model.learn(link.id, kind, null)
                link = link.copy(kind = kind)
            }
            if (link.kind == SourceKind.Opds || link.kind == null) continue
            val infos = try {
                sources(link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += link.name ?: link.shortAddress
                continue
            }
            val mine = installed.filter { it.list == link.id }
            val plan = SourceLanguages.sync(infos, mine.map { it.info }, settings.preferences.value.adult)
            mine.filter { it.info.id in plan.remove }.forEach(::uninstall)
            installAll(plan.install, plan.update, link)
        }
        // A book of a line that the user removed and added again finds its source.
        model.change { it.relinkOrphans().first }
        if (failed.isNotEmpty()) model.fault.value = "Moekoma could not read " + failed.joinToString(", ") + "."
    }

    /**
     * The kind of a line from its content. A Paperback repository can be a folder with a versioning.json in it.
     * It throws the fault of the URL of the line when no URL gives an answer that the app knows.
     */
    suspend fun detect(link: SourceLink): SourceKind? {
        suspend fun kind(url: String): Result<SourceKind?> = try {
            Result.success(SourceKind.detect(model.fetch(url, link)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        val answer = kind(link.url)
        answer.getOrNull()?.let { return it }
        val index = PaperbackIndex.address(link.url)
        if (index != link.url && kind(index).getOrNull() == SourceKind.Paperback) return SourceKind.Paperback
        return answer.getOrThrow()
    }

    /** Reads a list away from the main thread, because a list can have thousands of sources. */
    private suspend fun read(link: SourceLink, url: String = link.url, parse: (ByteArray) -> List<SourceInfo>): List<SourceInfo> {
        val data = model.fetch(url, link)
        return withContext(Dispatchers.Default) { parse(data) }
    }

    /** The sources in a list of the source list. A list can name one source two times. */
    suspend fun sources(link: SourceLink): List<SourceInfo> = when (link.kind) {
        SourceKind.Mihon -> {
            val store = store(link)
            model.learn(link.id, null, store.name)
            withContext(Dispatchers.Default) { MihonRepo.sourceInfos(store) }
        }
        SourceKind.LnReader -> read(link) { LnReaderIndex.parse(it) }
        SourceKind.Suwayomi -> server(link).sources()
        SourceKind.Aidoku -> read(link) { AidokuIndex.parse(it, link.url) }
        SourceKind.Paperback -> PaperbackIndex.address(link.url).let { url -> read(link, url) { PaperbackIndex.parse(it, url) } }
        SourceKind.Kotatsu -> {
            val jar = kotatsu.jar(link.url) { url -> model.fetch(url, null) }
            // The list has no name, so it takes the name of the owner of the repository, such as "Gekkoushi".
            if (link.name == null) model.learn(link.id, null, java.net.URI(link.url).path.split('/').firstOrNull { it.isNotEmpty() })
            kotatsu.sources(jar)
        }
        else -> emptyList()
    }.distinctBy { it.id }

    /** A Suwayomi server. Each request to the host of the server gets its password. */
    private fun server(link: SourceLink) = SuwayomiServer(link.url, networkFetcher(http).withHeaders { url -> model.headers(url, link) })

    private suspend fun store(link: SourceLink): MihonStore = withContext(Dispatchers.IO) {
        val store = MihonRepo.load(link.url) { url ->
            // Only the URL of the line gets its password. The index can point to another host.
            val request = Request.Builder().url(url).apply { model.headers(url, link).forEach { (k, v) -> header(k, v) } }.build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw java.io.IOException("The server answered ${response.code}.")
                response.body.bytes()
            }
        }
        useKey(link, store.signingKey)
        store
    }

    internal fun useKey(link: SourceLink, key: String) = synchronized(keys) { keys[link.id] = key }

    /**
     * Restores a backup, and installs the code of each source of the backup again. It gives the plan of the restore and
     * the names of the sources that did not install, such as with no network. A source of a kind that Moekoma cannot
     * run, or the source of a server, stays as it is.
     */
    suspend fun restore(backup: io.github.stivengjekaj.moekoma.core.Backup): Pair<io.github.stivengjekaj.moekoma.core.Backup.Plan, List<String>> {
        val plan = model.restore(backup)
        val failed = mutableListOf<String>()
        for (source in plan.library.installed) {
            val link = plan.library.sources.firstOrNull { it.id == source.list } ?: continue
            if (link.kind == null || link.kind == SourceKind.Suwayomi || link.kind == SourceKind.Opds) continue
            try {
                if (link.kind == SourceKind.Mihon) store(link)
                install(source.info, link)
            } catch (e: Exception) {
                failed += source.info.name
            }
        }
        return plan to failed
    }

    fun isInstalled(info: SourceInfo, link: SourceLink) = installed.any { it.list == link.id && it.info.id == info.id }

    /**
     * Installs and updates some sources, four at the same time, and counts them. A source that does not install stays out,
     * and a source that does not update keeps its old version.
     */
    private suspend fun installAll(new: List<SourceInfo>, updates: List<SourceInfo>, link: SourceLink) {
        if (new.isEmpty() && updates.isEmpty()) return
        setupState.value = SourceSetup(0, new.size + updates.size)
        try {
            installEach(new, updates, link)
        } finally {
            setupState.value = null
        }
    }

    private suspend fun installEach(new: List<SourceInfo>, updates: List<SourceInfo>, link: SourceLink) {
        // The sources of one APK install one after the other, so that the APK downloads one time.
        val known = updates.toSet()
        val byApk = (updates + new).groupBy { it.code }.values.toList()
        var done = 0
        fun count(more: Int) {
            synchronized(this@Sources) { done += more }
            setupState.value = SourceSetup(done, new.size + updates.size)
        }
        val gate = Semaphore(4)
        coroutineScope {
            byApk.map { group ->
                async {
                    gate.withPermit {
                        val (old, fresh) = group.partition { it in known }
                        ensureActive()
                        if (old.isNotEmpty()) runCatching { update(old, link) }
                        count(old.size)
                        for (info in fresh) {
                            ensureActive()
                            runCatching { install(info, link) }
                            count(1)
                        }
                    }
                }
            }.forEach { it.await() }
        }
    }

    /** Downloads the code of a source and keeps it on the device. */
    suspend fun install(info: SourceInfo, link: SourceLink) {
        val made = InstalledSource(link.id, info)
        try {
            download(info, link)
            LoadedSources.remove(made.id)
            model.change { library ->
                if (library.sources.none { it.id == link.id }) library else library.copy(installed = library.installed.filter { it.id != made.id } + made)
            }
        } finally {
            // The user can remove the line while the code downloads. Then the source does not come in, and its code goes.
            if (model.library.value.sources.none { it.id == link.id }) removeCode(made, link.kind)
        }
    }

    /**
     * Gives installed sources the version of their list. [infos] have one file of code. The new code downloads next to the
     * old one, and a source uses it only when it loads. If not, the old version stays in use. The settings and the cookies
     * of a source stay. A source that the user removes during the update does not come back.
     */
    suspend fun update(infos: List<SourceInfo>, link: SourceLink) = synchronized(updating) { updating.getOrPut(infos.first().code) { Mutex() } }.withLock {
        updateCode(infos, link)
    }

    /** One update of a file of code runs at a time. The list screen and the setup can both ask for one. */
    private val updating = mutableMapOf<String, Mutex>()

    private suspend fun updateCode(infos: List<SourceInfo>, link: SourceLink) {
        val old = installed.filter { source -> source.list == link.id && infos.any { it.id == source.info.id && it.version != source.info.version } }
        if (old.isEmpty()) return
        var fault: Exception? = null
        try {
            if (link.kind == SourceKind.Mihon || link.kind == SourceKind.Kotatsu) download(infos.first(), link, old.map { it.info }.filter { it.code == infos.first().code })
            for (source in old) {
                try {
                    updateOne(source, InstalledSource(link.id, infos.first { it.id == source.info.id }), link)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fault = e
                }
            }
        } finally {
            // The old file goes when no source uses it, and so does a new file that did not load.
            withContext(NonCancellable + Dispatchers.IO) {
                // After a stop of the app, the library must not name a file that is gone.
                model.flush()?.join()
                val inUse = installed.map { it.info }
                for (info in (old.map { it.info } + infos).distinctBy { it.code }) when (link.kind) {
                    SourceKind.Mihon -> mihon.uninstall(info, inUse)
                    SourceKind.Kotatsu -> kotatsu.uninstall(info, inUse)
                    else -> {}
                }
            }
        }
        fault?.let { throw it }
    }

    private suspend fun updateOne(old: InstalledSource, new: InstalledSource, link: SourceLink) {
        // A Mihon extension and a plugin of Kotatsu have their files already, and the code of a server is on the server.
        val hasCode = link.kind == SourceKind.LnReader || link.kind == SourceKind.Aidoku || link.kind == SourceKind.Paperback
        val part = code.part(new)
        // The first load of a new version can change its settings and its sign-in, so it works on copies.
        val settings = File(part.path + ".json")
        try {
            if (hasCode) code.download(new, http, model.headers(new.info.code, link))
            withContext(Dispatchers.IO) {
                if (hasCode) code.settings(new).takeIf { it.isFile }?.copyTo(settings, overwrite = true)
                if (link.kind != SourceKind.Suwayomi) runSource(new.info.name) { make(new, part, settings, secrets(new).copy()) }.closer()?.close()
            }
            withContext(Dispatchers.Main) {
                if (old !in installed) return@withContext
                if (hasCode) code.keep(new)
                model.change { library -> library.copy(installed = library.installed.map { if (it == old) new else it }) }
                LoadedSources.remove(new.id)
            }
        } finally {
            part.delete()
            settings.delete()
        }
    }

    /** With [replacing], these installed sources use an older version of the code with the same URL. */
    private suspend fun download(info: SourceInfo, link: SourceLink, replacing: List<SourceInfo> = emptyList()) {
        when (link.kind) {
            SourceKind.Mihon -> {
                val key = synchronized(keys) { keys[link.id] } ?: store(link).signingKey
                mihon.install(info, key, model.headers(info.code, link), replacing)
            }
            SourceKind.Kotatsu -> kotatsu.sources(io.github.stivengjekaj.moekoma.core.KotatsuPlugin.Jar(info.code, info.version))
            SourceKind.LnReader, SourceKind.Aidoku, SourceKind.Paperback -> code.install(InstalledSource(link.id, info), http, model.headers(info.code, link))
            // The server runs the source, so the app keeps no code for it.
            SourceKind.Suwayomi -> {}
            else -> throw MihonException("Moekoma cannot install this kind of source yet.")
        }
    }

    fun uninstall(source: InstalledSource) {
        model.change { library -> library.copy(installed = library.installed.filter { it.id != source.id }) }
        removeCode(source, kind(source))
    }

    /** [kind] comes from the caller, because the line of the source can be gone already. */
    private fun removeCode(source: InstalledSource, kind: SourceKind?) {
        LoadedSources.remove(source.id)
        val others = installed.filter { it.id != source.id }.map { it.info }
        when (kind) {
            SourceKind.Kotatsu -> kotatsu.uninstall(source.info, others)
            SourceKind.LnReader, SourceKind.Aidoku, SourceKind.Paperback -> {
                code.remove(source)
                model.secrets.setSecret(secretName(source), null)
            }
            SourceKind.Mihon, null -> mihon.uninstall(source.info, others)
            else -> {}
        }
    }

    fun kind(source: InstalledSource): SourceKind? = model.library.value.sources.firstOrNull { it.id == source.list }?.kind

    /** The source, loaded one time in each session. Two screens that ask for one source get one load. */
    suspend fun load(source: InstalledSource): OnlineSource = SafeSource(runSource(source.info.name) { loaded(source) })

    private suspend fun loaded(asked: InstalledSource): OnlineSource {
        LoadedSources.get(asked.id)?.let { return it }
        // A screen can hold the version of the source before an update.
        val source = installed.firstOrNull { it.id == asked.id } ?: asked
        val running = synchronized(loading) {
            loading[source.id] ?: scope.async(Dispatchers.IO) {
                try {
                    make(source).also { made ->
                        LoadedSources.set(source.id, made)
                        // The user can remove the source while it loads, and an update can replace it.
                        if (source !in installed) LoadedSources.remove(source.id)
                    }
                } finally {
                    // The load ends the entry, and not a caller, because a caller can leave before the others.
                    synchronized(loading) { loading.remove(source.id) }
                }
            }.also { loading[source.id] = it }
        }
        return running.await()
    }

    private val changedSettings = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** A number for each source that goes up when the source kept a new setting, so that its list loads again. */
    val settingChanges: StateFlow<Map<String, Int>> = changedSettings.asStateFlow()

    fun settingsChanged(source: InstalledSource) = changedSettings.update { it + (source.id to (it[source.id] ?: 0) + 1) }

    /** The source of an installed ID, for the image loader. */
    suspend fun load(id: String): OnlineSource {
        LoadedSources.get(id)?.let { return SafeSource(it) }
        val source = installed.firstOrNull { it.id == id } ?: throw MihonException("The source is not installed.")
        return load(source)
    }

    /** The name of the entry of a source in the key store, for its secret values. */
    private fun secretName(source: InstalledSource) = "source." + source.id

    private fun secrets(source: InstalledSource): SourceSecrets {
        val name = secretName(source)
        return SourceSecrets({ model.secrets.secret(name) }, { model.secrets.setSecret(name, it) })
    }

    private suspend fun make(
        source: InstalledSource, file: File = code.file(source), settings: File = code.settings(source), secrets: SourceSecrets = secrets(source),
    ): OnlineSource = when (kind(source)) {
        SourceKind.Mihon -> mihon.load(source)
        SourceKind.Kotatsu -> kotatsu.load(source)
        SourceKind.LnReader -> {
            if (!file.isFile) throw MihonException("The code of ${source.info.name} is not on this device. Save the source list again.")
            LnReaderSource(source, LnReaderPlugin.load(source.info, file.readText(), networkFetcher(), settings, secrets), http)
        }
        SourceKind.Aidoku -> {
            // The code file of an Aidoku source holds its .aix package.
            if (!file.isFile) throw MihonException("The code of ${source.info.name} is not on this device. Save the source list again.")
            val loaded = AidokuSource.load(source.info, file, settings, networkFetcher(), aidokuPlatform, secrets)
            AidokuOnlineSource(source, loaded, http, drawnPages)
        }
        SourceKind.Paperback -> {
            if (!file.isFile) throw MihonException("The code of ${source.info.name} is not on this device. Save the source list again.")
            val extension = PaperbackExtension.load(
                source.info, file.readText(), settings, BrowserChecks.userAgent(context), networkFetcher(), secrets, paperbackWebView::run,
            )
            PaperbackSource(source, extension, http)
        }
        SourceKind.Suwayomi -> {
            val link = model.library.value.sources.firstOrNull { it.id == source.list } ?: throw MihonException("The server of ${source.info.name} is not in the source list.")
            SuwayomiOnlineSource(source, SuwayomiSource(source.info, server(link)), http) { url -> model.headers(url, link) }
        }
        else -> throw MihonException("Moekoma cannot run this kind of source yet.")
    }

    /** The source of a book, when the book comes from an installed source. */
    fun installed(book: Book): InstalledSource? {
        val origin = book.origin ?: return null
        return installed.firstOrNull { it.list == origin.list && it.info.id == origin.source }
    }

    fun originOf(source: InstalledSource, series: String) = BookOrigin(source.list, source.info.id, series)

    // Online books

    /**
     * Adds a series of a source to the library, with its chapters and its cover. With [listed] false, the book only
     * keeps the place of the user. It is not in the read list.
     */
    suspend fun add(details: OnlineDetails, source: InstalledSource, listed: Boolean): Book {
        val origin = originOf(source, details.series.id)
        // The scope of the app adds the book, so a caller that leaves does not stop the others that wait for it.
        val running = synchronized(adding) {
            model.library.value.book(origin)?.let { return list(it, listed) }
            adding[origin] ?: scope.async(Dispatchers.IO) {
                try {
                    addNew(details, origin, source, listed)
                } finally {
                    synchronized(adding) { adding.remove(origin) }
                }
            }.also { adding[origin] = it }
        }
        return list(running.await(), listed)
    }

    private fun list(book: Book, listed: Boolean): Book {
        if (listed && !book.listed) model.update(book.id) { it.copy(listed = true) }
        return model.library.value.books.firstOrNull { it.id == book.id } ?: book
    }

    private suspend fun addNew(details: OnlineDetails, origin: BookOrigin, source: InstalledSource, listed: Boolean): Book = withContext(Dispatchers.IO) {
        val loaded = load(source)
        val id = UUID.randomUUID()
        val shell = Book(id = id, title = details.series.title, fileName = "", pageCount = 0)
        val folder = model.folder(shell)
        File(folder, "chapters").mkdirs()
        val (novel, _) = Novel(title = details.series.title, author = details.author, summary = details.summary, chapters = emptyList()).merge(details.chapters)
        novel.save(folder)
        details.series.cover?.let { url ->
            runCatching {
                val original = File(folder, "cover-original")
                loaded.image(RemoteImage.cover(source.id, url)).use { response -> original.outputStream().use { response.body.byteStream().copyTo(it) } }
                AppModel.makeCover(original, File(folder, "cover.jpg"))
                original.delete()
            }
        }
        val book = shell.copy(
            author = details.author, summary = details.summary,
            format = if (details.isNovel ?: source.info.novels) BookFormat.Novel else BookFormat.Series,
            fileName = source.info.name, pageCount = novel.chapters.size, origin = origin, listed = listed,
        )
        model.change { it.copy(books = it.books + book) }
        book
    }

    /** Downloads the chapters of the updates that wait for Wi-Fi, when the device has it. */
    var downloadWaitingChapters: () -> Unit = {}

    /** Gets a book and the new place of each of its old chapters, after new chapters came between them. */
    var onChaptersMoved: (UUID, List<Int>) -> Unit = { _, _ -> }

    /** False when the user moved the book to another source, or deleted it, while a source answered. The answer is then not about the book. */
    private fun comesFrom(book: Book, origin: BookOrigin) = model.library.value.book(book.id)?.origin == origin

    /** Asks the source for new chapters of a book. It gives the number of new chapters. */
    suspend fun refresh(book: Book): Int {
        val source = installed(book) ?: return 0
        val origin = book.origin ?: return 0
        return merge(load(source).details(OnlineSeries(origin.series, book.title)), book)
    }

    /**
     * One change of the chapters of a book runs at a time: an answer of the source, or a move to another source. Two
     * answers with the same new chapter add it one time.
     */
    private val merging = Mutex()

    /** Puts the new chapters of an answer of the source into the book. It gives the number of new chapters. */
    suspend fun merge(details: OnlineDetails, book: Book): Int = withContext(Dispatchers.IO) { merging.withLock { addChapters(details, book) } }

    private suspend fun addChapters(details: OnlineDetails, book: Book): Int {
        val origin = book.origin ?: return 0
        if (!comesFrom(book, origin)) return 0
        val folder = model.folder(book)
        val old = Novel.load(folder)
        val (novel, added, places) = old.merge(details.chapters)
        if (added.isEmpty()) {
            if (novel != old) novel.save(folder)
            return 0
        }
        model.changeChapters(book, old, novel) {
            // A new chapter can come between two old ones. Then the places in the chapters after it move.
            onChaptersMoved(book.id, places)
            model.change { library ->
                val waits = if (library.book(book.id)?.autoDownload == true) true else null
                library.moveChapters(book.id, places).update(book.id) { it.copy(pageCount = novel.chapters.size, finished = false) }
                    .record(added.map { it to novel.chapters[it].title }, book.id, waits = waits)
            }
        }
        downloadWaitingChapters()
        return added.size
    }

    /**
     * Moves a book of the library to another source of the same title. The place of the user goes to the chapter with
     * the same number in the new source. The chapters of the old source leave the device. The caller stops the
     * downloads of the book first.
     */
    suspend fun move(book: Book, to: InstalledSource, details: OnlineDetails): Book = withContext(Dispatchers.IO) { merging.withLock { replaceChapters(book, to, details) } }

    private suspend fun replaceChapters(book: Book, to: InstalledSource, details: OnlineDetails): Book {
        // A move to a source with no chapters loses the place of the user.
        if (details.chapters.isEmpty()) throw IOException("The book has no chapters.")
        val folder = model.folder(book)
        val old = runCatching { Novel.load(folder) }.getOrNull()
        val (fresh, _) = Novel(
            title = old?.title ?: book.title, author = details.author ?: old?.author, summary = details.summary ?: old?.summary, chapters = emptyList(),
        ).merge(details.chapters)
        File(folder, "chapters").deleteRecursively()
        File(folder, "chapters").mkdirs()
        val places = ChapterGroups.places(old?.chapters.orEmpty().map { it.title.orEmpty() }, fresh.chapters.map { it.title.orEmpty() })
        model.changeChapters(book, old, fresh) {
            model.change { library ->
                library.changeSource(book.id, places).update(book.id) { moved ->
                    val page = if (moved.lastRead == null) 0 else moved.page.coerceIn(0, fresh.chapters.lastIndex)
                    // A finished book stays finished when the new source has no chapter after the last one of the user.
                    val finished = moved.finished && page == fresh.chapters.lastIndex
                    moved.copy(
                        origin = originOf(to, details.series.id), fileName = to.info.name, pageCount = fresh.chapters.size,
                        page = page, finished = finished, position = if (finished) moved.position else 0.0,
                    )
                }
            }
        }
        return model.library.value.books.first { it.id == book.id }
    }

    /** The result of a check for new chapters: the new chapters, the titles of the books whose source did not answer, and each book with new chapters. */
    data class Check(val added: Int, val failedTitles: List<String>, val found: List<Pair<Book, Int>>) {
        val failed: Int get() = failedTitles.size

        /** The text for the user. With [quiet], a check with no news and no faults gives null. */
        fun message(quiet: Boolean = false): String? {
            if (added == 0 && failed == 0) return if (quiet) null else "No new chapters."
            val news = "$added new chapter${if (added == 1) "" else "s"}."
            if (failed == 0) return news
            // The names show which source to look at. A long list names three books.
            val names = failedTitles.take(3).joinToString(", ") + if (failed > 3) ", and ${failed - 3} more" else ""
            return "$news $failed book${if (failed == 1) "" else "s"} did not update: $names."
        }
    }

    /**
     * Asks the source of each online book for new chapters. Four books ask their sources at the same time, so a large
     * library does not take minutes. With [listedOnly], only the books of the read list ask.
     */
    suspend fun refreshAll(listedOnly: Boolean = false): Check = coroutineScope {
        // The chapters of an earlier check can wait, also when this check finds no new ones.
        downloadWaitingChapters()
        val books = model.library.value.books.filter { it.origin != null && (!listedOnly || it.listed) }
        val gate = Semaphore(4)
        val results = books.map { book -> async { gate.withPermit { book to runCatching { refresh(book) }.getOrNull() } } }.awaitAll()
        Check(
            added = results.sumOf { it.second ?: 0 },
            failedTitles = results.filter { it.second == null }.map { it.first.title },
            found = results.mapNotNull { (book, added) -> if (added != null && added > 0) book to added else null },
        )
    }

    /**
     * The file of a chapter of an online novel. It downloads the chapter the first time, and keeps it in the folder of
     * the book, as in Asabunko.
     */
    suspend fun chapterFile(book: Book, index: Int): File = withContext(Dispatchers.IO) {
        val folder = model.folder(book)
        // The novel in memory, so that the open of a chapter does not read the whole list of chapters again.
        val chapter = model.novel(book)?.chapters?.getOrNull(index) ?: throw IOException("The chapters of this book cannot be read. Import the book again.")
        val file = File(folder, chapter.path)
        if (file.isFile) return@withContext file
        val remote = chapter.remote ?: throw IOException("The file of the chapter is not on this device.")
        val origin = book.origin ?: throw IOException("The file of the chapter is not on this device.")
        val source = installed(book) ?: throw IOException("The source of this book is not installed. Add its list again in Settings, Sources.")
        val content = load(source).content(OnlineChapter(remote, chapter.title.orEmpty()), OnlineSeries(origin.series, book.title))
        val html = (content as? ChapterContent.Html)?.html ?: throw IOException("The source gave images for this chapter, not text.")
        // A chapter that did not load must not stay on the device as an empty one.
        val shown = Jsoup.parseBodyFragment(html)
        if (shown.text().isBlank() && shown.selectFirst("img, image, svg, video, audio, iframe") == null) throw IOException("The chapter has no text.")
        val heading = chapter.title?.let { "<h2>${Xhtml.escape(it)}</h2>\n" }.orEmpty()
        val page = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>${Xhtml.escape(chapter.title.orEmpty())}</title></head><body>\n$heading$html\n</body></html>"
        // The user can remove the downloads while the source answers. Then no file comes back.
        ensureActive()
        if (!comesFrom(book, origin)) throw IOException("The book has another source now. Open the chapter again.")
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeText(page)
        part.renameTo(file)
        file
    }

    // Search in all sources

    /** Searches some sources, six at the same time. [found] gets the first results of each source when it answers, or null when it failed. */
    suspend fun search(query: String, sources: List<InstalledSource>, limit: Int = 12, found: suspend (String, List<OnlineSeries>?) -> Unit) {
        val gate = Semaphore(6)
        coroutineScope {
            for (source in sources) {
                launch {
                    val items = gate.withPermit {
                        try {
                            load(source).search(query, 1).items.take(limit)
                        } catch (e: CancellationException) {
                            // The answer of a search that stopped must not go into the next one.
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                    }
                    found(source.id, items)
                }
            }
        }
    }
}
