package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.AppContainer
import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.ModelTest
import io.github.stivengjekaj.moekoma.chapters
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.LibraryStore
import io.github.stivengjekaj.moekoma.core.OnlineDetails
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.SourceKind
import io.github.stivengjekaj.moekoma.core.SourceLink
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A plugin of a version, whose list has the name of the version and the saved word of the user. A load writes a setting. */
private fun plugin(version: String) = """
const { storage } = require('@libs/storage');
storage.set('loaded', '$version');
exports.default = {
  id: 'quiet', name: 'Quiet', site: 'https://quiet.test/', version: '$version',
  popularNovels: async () => [{ name: '$version ' + storage.get('word'), path: 'a' }],
  searchNovels: async () => [], parseNovel: async () => ({}), parseChapter: async () => '',
};
"""

/** The sources of the lists, and the books that come from them. */
class SourcesTest : ModelTest() {
    private val moved = OnlineDetails(OnlineSeries("n", "Tea"), chapters = chapters("new1", "new2", "new3"))

    @Test fun aCheckThatEndsAfterAMoveAddsNoChapterOfTheOldSource() {
        val old = FakeSource("old")
        val book = addSeries(install(old), 2)
        val target = install(FakeSource("new"))
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        old.onDetails = { asked.complete(Unit); answer.await(); OnlineDetails(it, chapters = chapters("c1", "c2", "c3")) }
        val check = container.scope.async { container.sources.refresh(book) }
        until("the question") { asked.isCompleted }
        main { container.sources.move(book, target, moved) }
        answer.complete(Unit)
        until("the end of the check") { check.isCompleted }
        val now = container.model.library.value.book(book.id)!!
        assertEquals("new", now.origin!!.source)
        assertEquals(listOf("new1", "new2", "new3"), container.model.novel(now)!!.chapters.map { it.remote })
    }

    /** The app as it starts after a stop at this time. */
    private fun stopHere(): AppContainer {
        val copy = File(temp.root, UUID.randomUUID().toString())
        container.model.root.copyRecursively(copy)
        return AppContainer(container.app, copy)
    }

    /** A novel of three chapters that the user reads at c2. Its source has the chapter c0 before the others now. */
    private fun readingTheSecondOfThree(): Pair<FakeSource, Book> {
        val source = FakeSource("one")
        val book = addSeries(install(source), 3)
        source.onDetails = { OnlineDetails(it, chapters = chapters("c0", "c1", "c2", "c3")) }
        main { container.model.update(book.id) { it.read(chapter = 1, position = 0.5) }; container.model.flush()?.join() }
        return source to container.model.library.value.book(book.id)!!
    }

    private fun AppContainer.open(id: UUID) = model.library.value.book(id)!!.let { model.novel(it)!!.chapters[it.page].remote }

    @Test fun aStopWhileNewChaptersComeKeepsThePlaceOfTheUser() {
        val (_, book) = readingTheSecondOfThree()
        var stopped: AppContainer? = null
        container.sources.onChaptersMoved = { _, _ -> stopped = stopHere() }
        assertEquals(1, main { container.sources.refresh(book) })
        assertEquals("c2", stopped!!.open(book.id))
        // The next check finds the chapter again.
        container = stopped!!
        assertEquals(1, main { container.sources.refresh(book) })
        assertEquals("c2", container.open(book.id))
        assertEquals(listOf(book.id to 0), container.model.library.value.updates.map { it.book to it.chapter })
    }

    @Test fun aStopAfterNewChaptersCameKeepsThePlaceOfTheUser() {
        val (_, book) = readingTheSecondOfThree()
        val stopped = main { container.sources.refresh(book); stopHere() }
        assertEquals("c2", stopped.open(book.id))
        assertEquals(listOf(book.id to 0), stopped.model.library.value.updates.map { it.book to it.chapter })
    }

    @Test fun aStopAfterAMoveKeepsTheBookAtItsNewSource() {
        val (_, book) = readingTheSecondOfThree()
        val other = install(FakeSource("two"))
        val stopped = main {
            container.sources.move(book, other, OnlineDetails(OnlineSeries("t", "Tea"), chapters = chapters("d1", "d2", "d3")))
            stopHere()
        }
        assertEquals("two", stopped.model.library.value.book(book.id)!!.origin!!.source)
        assertEquals("d2", stopped.open(book.id))
    }

    @Test fun aMoveWaitsForTheEndOfACheckOfTheSameBook() {
        val old = FakeSource("old")
        val book = addSeries(install(old), 3)
        val target = install(FakeSource("new"))
        old.onDetails = { OnlineDetails(it, chapters = chapters("c1", "c2", "c3", "c4")) }
        val writing = CountDownLatch(1)
        val go = CountDownLatch(1)
        // The check has the chapters of the old source in the folder, and its change of the library comes next.
        container.sources.onChaptersMoved = { _, _ -> writing.countDown(); go.await() }
        val check = container.scope.async { container.sources.refresh(book) }
        until("the check") { writing.count == 0L }
        val move = container.scope.async { container.sources.move(book, target, moved) }
        pause(300)
        go.countDown()
        until("the end of the two") { check.isCompleted && move.isCompleted }
        val now = container.model.library.value.book(book.id)!!
        assertEquals("new", now.origin!!.source)
        assertEquals(listOf("new1", "new2", "new3"), container.model.novel(now)!!.chapters.map { it.remote })
        assertEquals(3, now.pageCount)
    }

    @Test fun aChapterThatComesAfterAMoveLeavesNoFile() {
        val old = FakeSource("old", novels = true)
        val book = addSeries(install(old), 2)
        val target = install(FakeSource("new", novels = true))
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        old.onContent = { asked.complete(Unit); answer.await(); ChapterContent.Html("<p>old</p>") }
        val open = container.scope.async { runCatching { container.sources.chapterFile(book, 0) } }
        until("the question") { asked.isCompleted }
        main { container.sources.move(book, target, moved) }
        answer.complete(Unit)
        until("the end of the download") { open.isCompleted }
        assertEquals(emptySet<Int>(), container.downloads.downloaded(container.model.library.value.book(book.id)!!))
    }

    @Test fun aLineThatTheUserRemovesDuringTheInstallInstallsNoSource() {
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        lateinit var base: String
        base = serve(
            "/list/plugins.min.json" to { _ -> """[{"id":"quiet","name":"Quiet","site":"http://x.test/","lang":"English","version":"1.0.0","url":"$base/code.js","iconUrl":""}]""".toByteArray() },
            "/code.js" to { _ -> asked.countDown(); answer.await(); "code".toByteArray() },
        )
        container.sources.save("$base/list/plugins.min.json")
        until("the download of the code") { asked.count == 0L }
        container.sources.save("")
        answer.countDown()
        until("the end of the setup") { container.sources.setup.value == null }
        pause(500)
        assertEquals(emptyList<String>(), container.model.library.value.installed.map { it.info.id })
        assertEquals(emptyList<String>(), File(container.model.root, "Sources").walk().filter { it.isFile }.map { it.name }.toList())
    }

    @Test fun theCodeAndTheSettingsOfARemovedLineLeaveTheDevice() {
        val made = install(FakeSource("quiet"))
        val code = SourceCode(container.model.root)
        code.file(made).apply { parentFile!!.mkdirs(); writeText("code") }
        code.settings(made).writeText("{}")
        container.sources.save("")
        assertEquals(emptyList<String>(), File(container.model.root, "Sources").walk().filter { it.isFile }.map { it.name }.toList())
    }

    @Test fun theCodeOfASourceDownloadsWithThePasswordOfItsList() {
        val base = serve("/code.js" to { exchange -> checkNotNull(exchange.requestHeaders.getFirst("Authorization")); "code".toByteArray() })
        val link = SourceLink(url = "$base/list/plugins.min.json", kind = SourceKind.LnReader, username = "reader")
        container.model.change { it.copy(sources = listOf(link)) }
        val info = FakeSource("quiet").info.copy(code = "$base/code.js")
        main { container.sources.install(info, link) }
        assertEquals("code", SourceCode(container.model.root).file(InstalledSource(link.id, info)).readText())
    }

    @Test fun aChapterWithNoTextLeavesNoFileAndDownloadsTheNextTime() {
        val source = FakeSource("n", novels = true)
        val book = addSeries(install(source), 1)
        for (empty in listOf("", "<div> &nbsp;</div>")) {
            source.onContent = { ChapterContent.Html(empty) }
            assertEquals("The chapter has no text.", main { runCatching { container.sources.chapterFile(book, 0) } }.exceptionOrNull()?.message)
        }
        source.onContent = { ChapterContent.Html("<p>Dawn</p>") }
        assertTrue("Dawn" in main { container.sources.chapterFile(book, 0) }.readText())
    }

    @Test fun aChapterWithOnlyAnImageOpens() {
        val source = FakeSource("n", novels = true)
        val book = addSeries(install(source), 1)
        source.onContent = { ChapterContent.Html("<img src=\"https://a.test/1.jpg\">") }
        assertTrue(main { container.sources.chapterFile(book, 0) }.isFile)
    }

    @Test fun aSourceThatTheUserRemovesWhileItLoadsLeavesTheMemory() {
        val made = install(FakeSource("a"), SourceKind.Suwayomi)
        LoadedSources.remove(made.id)
        // Nothing loads before the source is gone, because the load asks for the library of the app.
        val load = container.scope.async { runCatching { container.sources.load(made) } }
        container.sources.uninstall(made)
        until("the end of the load") { load.isCompleted }
        assertNull(LoadedSources.get(made.id))
    }

    @Test fun aCallerThatLeavesDoesNotEndTheLoadOfTheOthers() {
        val made = install(FakeSource("a"), SourceKind.Suwayomi)
        LoadedSources.remove(made.id)
        val left = container.scope.async { container.sources.load(made) }
        left.cancel()
        until("the source") { LoadedSources.get(made.id) != null }
    }

    @Test fun aCallerThatLeavesDoesNotStopTheAddOfABook() {
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val source = object : FakeSource("a") {
            override suspend fun image(image: RemoteImage): Response { asked.countDown(); answer.await(); throw IOException("no cover") }
        }
        val made = install(source)
        val details = OnlineDetails(OnlineSeries("s", "Tea", cover = "http://127.0.0.1:9/cover"), chapters = chapters("c1"))
        val first = container.scope.async { container.sources.add(details, made, false) }
        until("the first add") { asked.count == 0L }
        val second = container.scope.async { runCatching { container.sources.add(details, made, true) } }
        pause(100)
        first.cancel()
        answer.countDown()
        until("the end of the second add") { second.isCompleted }
        val books = container.model.library.value.books
        assertEquals(listOf(true), books.map { it.listed })
    }

    /** A list with one plugin, whose version and code the test changes. */
    private inner class Server(@Volatile var version: String, @Volatile var code: String) {
        @Volatile var onCode: () -> Unit = {}
        private lateinit var base: String
        val source get() = container.model.library.value.installed.single()
        val files = SourceCode(container.model.root)
        val names get() = File(container.model.root, "Sources").walk().filter { it.isFile }.map { it.name }.toSet()

        init {
            base = serve(
                "/list/plugins.min.json" to { _ -> """[{"id":"quiet","name":"Quiet","site":"http://x.test/","lang":"English","version":"$version","url":"$base/code.js","iconUrl":""}]""".toByteArray() },
                "/code.js" to { _ -> onCode(); code.toByteArray() },
            )
        }

        fun save() {
            container.sources.save("$base/list/plugins.min.json")
        }

        /** Installs the first version, with a word of the user in its settings. */
        fun start() {
            save()
            until("the first version") { container.model.library.value.installed.size == 1 && !container.sources.isSettingUp }
            files.settings(source).writeText("""{"word":"tea"}""")
        }

        fun title() = main { container.sources.load(source).popular(1) }.items.single().title
    }

    @Test fun anInstalledSourceGetsTheNewVersionOfItsListAndKeepsItsSettings() {
        val server = Server("1", plugin("1")).apply { start() }
        val old = server.source
        assertEquals("1 tea", server.title())
        server.version = "2"
        server.code = plugin("2")
        server.save()
        until("the new version") { server.source.info.version == "2" }
        assertEquals("2 tea", server.title())
        assertEquals("A screen from before the update uses the new version.", "2 tea", main { container.sources.load(old).popular(1) }.items.single().title)
        assertEquals(setOf("quiet.code", "quiet.settings.json"), server.names)
    }

    @Test fun aNewVersionThatDoesNotLoadLeavesTheOldOneInUse() {
        val server = Server("1", plugin("1")).apply { start() }
        val settings = server.files.settings(server.source).readText()
        var asked = 0
        server.onCode = { asked++ }
        server.version = "2"
        server.code = plugin("2") + "throw new Error('broken');"
        server.save()
        until("the download") { asked == 1 && container.sources.setup.value == null }
        pause(300)
        assertEquals("1", server.source.info.version)
        assertEquals(settings, server.files.settings(server.source).readText())
        assertEquals("1 tea", server.title())
        assertEquals(setOf("quiet.code", "quiet.settings.json"), server.names)
    }

    @Test fun aSourceThatTheUserRemovesDuringItsUpdateDoesNotComeBack() {
        val server = Server("1", plugin("1")).apply { start() }
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        server.onCode = { asked.countDown(); answer.await() }
        server.version = "2"
        server.code = plugin("2")
        server.save()
        until("the download of the new version") { asked.count == 0L }
        container.sources.uninstall(server.source)
        answer.countDown()
        until("the end of the setup") { container.sources.setup.value == null }
        pause(300)
        assertEquals(emptyList<InstalledSource>(), container.model.library.value.installed)
        assertEquals(emptySet<String>(), server.names)
    }

    @Test fun anApkThatDoesNotLoadLeavesTheOldApkInUse() {
        val base = serve("/tea-v2.apk" to { _ -> "no APK".toByteArray() }, "/tea.apk" to { _ -> "no APK".toByteArray() })
        val link = SourceLink(url = "$base/repo.json", kind = SourceKind.Mihon)
        container.model.change { it.copy(sources = listOf(link)) }
        val folder = File(container.app.filesDir, "Mihon").apply { mkdirs() }
        // The first new version has a URL of its own. The second one has the URL of the old version.
        for ((old, new) in listOf("tea-v1.apk" to "tea-v2.apk", "tea.apk" to "tea.apk")) {
            val made = InstalledSource(link.id, FakeSource("9").info.copy(code = "$base/$old"))
            container.model.change { it.copy(installed = listOf(made)) }
            val file = File(folder, old).apply { writeText("the old APK") }
            container.sources.useKey(link, "key")
            val fault = main { runCatching { container.sources.update(listOf(made.info.copy(version = "2", code = "$base/$new")), link) } }.exceptionOrNull()
            assertEquals("The file is not an APK.", fault?.message)
            assertEquals(listOf(made), container.model.library.value.installed)
            assertEquals("the old APK", file.readText())
            assertEquals(listOf(old), folder.list()!!.toList())
            file.delete()
        }
    }

    @Test fun theInstalledSourcesGetTheirNewVersionsOneTimeADayAndNothingElseChanges() {
        val server = Server("1", plugin("1")).apply { start() }
        server.version = "2"
        server.code = plugin("2")
        container.sources.updateSoon(now = 100_000_000_000)
        until("the new version") { server.source.info.version == "2" && container.sources.setup.value == null }
        server.version = "3"
        server.code = plugin("3")
        container.sources.updateSoon(now = 100_000_000_000 + 23 * 3_600_000)
        pause(500)
        assertEquals("2", server.source.info.version)
        container.sources.updateSoon(now = 100_000_000_000 + 25 * 3_600_000)
        until("the third version") { server.source.info.version == "3" && container.sources.setup.value == null }
        // A source that the user removed stays away.
        container.sources.uninstall(server.source)
        container.sources.updateSoon(now = 100_000_000_000 + 50 * 3_600_000)
        pause(500)
        assertEquals(emptyList<InstalledSource>(), container.model.library.value.installed)
    }

    /** An extension that keeps the word [token] in its secure state at each start. */
    private fun extension(token: String, end: String = "") =
        "var source = { quiet: { async initialise() { Application.setSecureState('$token', 'token'); $end } } };"

    /** Runs [body] with a source whose sign-in is "old", and an update of it whose code is [code]. It gives the fault of the update. */
    private fun updateSignedIn(code: String, whileItDownloads: (InstalledSource) -> Unit = {}): Pair<InstalledSource, Throwable?> {
        lateinit var made: InstalledSource
        val base = serve("/new.js" to { _ -> whileItDownloads(made); code.toByteArray() })
        val link = SourceLink(url = "$base/versioning.json", kind = SourceKind.Paperback)
        made = InstalledSource(link.id, FakeSource("quiet").info)
        container.model.change { it.copy(sources = listOf(link), installed = listOf(made)) }
        container.model.secrets.setSecret("source." + made.id, SIGN_IN)
        val new = made.info.copy(version = "2", code = "$base/new.js")
        return made to main { runCatching { container.sources.update(listOf(new), link) } }.exceptionOrNull()
    }

    @Test fun theNewVersionOfASourceDownloadsWithThePasswordOfItsList() {
        val asked = mutableListOf<String?>()
        val base = serve("/new" to { call -> asked += call.requestHeaders.getFirst("Authorization"); "no code".toByteArray() })
        for (kind in listOf(SourceKind.LnReader, SourceKind.Mihon)) {
            val link = SourceLink(url = "$base/list.json", kind = kind, username = "reader")
            val made = InstalledSource(link.id, FakeSource("9").info)
            container.model.change { it.copy(sources = listOf(link), installed = listOf(made)) }
            container.sources.useKey(link, "key")
            asked.clear()
            main { runCatching { container.sources.update(listOf(made.info.copy(version = "2", code = "$base/new")), link) } }
            assertEquals(kind.label, listOf(true), asked.map { it != null })
        }
    }

    @Test fun aNewVersionThatDoesNotLoadLeavesTheSignInOfTheOldOne() = withKeyStore {
        val (made, fault) = updateSignedIn(extension("new", "throw new Error('broken');"))
        assertTrue(fault.toString(), "broken" in fault?.message.orEmpty())
        assertEquals(SIGN_IN, container.model.secrets.secret("source." + made.id))
    }

    @Test fun aNewVersionChangesTheSignInFromItsFirstUse() = withKeyStore {
        val (made, fault) = updateSignedIn(extension("new"))
        assertNull(fault)
        assertEquals(SIGN_IN, container.model.secrets.secret("source." + made.id))
        main { container.sources.load(made) }
        assertEquals("""{"token":"\"new\""}""", container.model.secrets.secret("source." + made.id))
    }

    @Test fun aSourceThatTheUserRemovesDuringItsUpdateLeavesNoSignIn() = withKeyStore {
        val (made, _) = updateSignedIn(extension("new")) { source -> runBlocking(Dispatchers.Main) { container.sources.uninstall(source) } }
        assertEquals(emptyList<InstalledSource>(), container.model.library.value.installed)
        assertNull(container.model.secrets.secret("source." + made.id))
    }

    @Test fun theNewVersionIsOnTheDiskBeforeTheOldCodeGoes() = withKeyStore {
        val (_, fault) = updateSignedIn(extension("new"))
        assertEquals(null, fault)
        assertEquals("2", LibraryStore.load(File(temp.root, "Moekoma/library.json")).installed.single().info.version)
    }

    /** Runs [body] with a key store that has one key in memory, because the JVM has no key store of Android. */
    private fun withKeyStore(body: () -> Unit) {
        Security.addProvider(OneKeyStore())
        try { body() } finally { Security.removeProvider("AndroidKeyStore") }
    }

    private class OneKeyStore : Provider("AndroidKeyStore", 1.0, "One key in memory") {
        init {
            put("KeyStore.AndroidKeyStore", Store::class.java.name)
            put("KeyGenerator.AES", Generator::class.java.name)
        }

        class Generator : KeyGeneratorSpi() {
            override fun engineInit(random: SecureRandom?) {}
            override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {}
            override fun engineInit(size: Int, random: SecureRandom?) {}
            override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(16) { 7 }, "AES")
        }

        /** An empty store, so the app makes the key. */
        class Store : KeyStoreSpi() {
            override fun engineGetKey(alias: String?, password: CharArray?): Key? = null
            override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
            override fun engineGetCertificate(alias: String?): Certificate? = null
            override fun engineGetCreationDate(alias: String?): Date? = null
            override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) {}
            override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) {}
            override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) {}
            override fun engineDeleteEntry(alias: String?) {}
            override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
            override fun engineContainsAlias(alias: String?) = false
            override fun engineSize() = 0
            override fun engineIsKeyEntry(alias: String?) = false
            override fun engineIsCertificateEntry(alias: String?) = false
            override fun engineGetCertificateAlias(cert: Certificate?): String? = null
            override fun engineStore(stream: OutputStream?, password: CharArray?) {}
            override fun engineLoad(stream: InputStream?, password: CharArray?) {}
        }
    }

    private companion object {
        const val SIGN_IN = """{"token":"\"old\""}"""
    }
}
