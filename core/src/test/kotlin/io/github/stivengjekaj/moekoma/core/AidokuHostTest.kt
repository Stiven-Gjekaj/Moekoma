package io.github.stivengjekaj.moekoma.core

import com.dylibso.chicory.wabt.Wat2Wasm
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AidokuHostTest {
    /** A small source in WAT that answers as the register_source! macro of aidoku-rs does. As in Asabunko. */
    private val fakeSource: ByteArray = Wat2Wasm.parse("""
        (module
          (import "std" "buffer_len" (func ${'$'}len (param i32) (result i32)))
          (import "std" "read_buffer" (func ${'$'}read (param i32 i32 i32) (result i32)))
          (import "js" "unknown_function" (func ${'$'}unknown (param i64) (result f64)))
          (memory (export "memory") 1)
          ;; A result: total 26, capacity 0, and the postcard of a page with one series "1" "A" and a next page.
          (data (i32.const 64) "\1a\00\00\00\00\00\00\00\01\01\31\01\41\00\00\00\00\00\00\00\00\00\00\00\00\01")
          ;; An error message: -1, capacity, total 15, and "Bad".
          (data (i32.const 128) "\ff\ff\ff\ff\00\00\00\00\0f\00\00\00Bad")
          (global ${'$'}freed (mut i32) (i32.const 0))
          (func (export "start"))
          (func (export "free_result") (param i32) (global.set ${'$'}freed (i32.add (global.get ${'$'}freed) (i32.const 1))))
          (func (export "freed") (result i32) (global.get ${'$'}freed))
          ;; The stub of an import that the host does not have gives -1.
          (func (export "unknown") (result f64) (call ${'$'}unknown (i64.const 1)))
          ;; The first byte of the query, as the page number, so that the test sees the argument.
          (func (export "get_search_manga_list") (param ${'$'}query i32) (param ${'$'}page i32) (param ${'$'}filters i32) (result i32)
            (if (i32.eq (local.get ${'$'}page) (i32.const 9)) (then (return (i32.const 128))))
            (if (i32.eq (local.get ${'$'}page) (i32.const 8)) (then (return (i32.const -3))))
            (drop (call ${'$'}read (local.get ${'$'}query) (i32.const 512) (call ${'$'}len (local.get ${'$'}query))))
            (i32.const 64))
          (func (export "query_byte") (result i32) (i32.load8_u (i32.const 512))))
    """.trimIndent())

    private fun host() = AidokuHost("fake", fakeSource, AidokuDefaults(null, emptyMap()), fixedFetcher(emptyMap()), null).also { h -> runBlocking { h.run { start() } } }

    @Test fun readsAResultAndFreesItOneTime() = runBlocking {
        val host = host()
        val data = host.run { call("get_search_manga_list", "Z".toByteArray(), 1, byteArrayOf(0)) }
        assertEquals(listOf("A"), Aidoku.MangaPageResult.read(PostcardReader(data)).entries.map { it.title })
        assertEquals(1, host.run { invoke("freed")[0].toInt() })
        assertEquals(90, host.run { invoke("query_byte")[0].toInt() })
        host.close()
    }

    @Test fun givesTheMessageAndTheCodeOfAnError() {
        val host = host()
        val message = assertThrows(AidokuException.Message::class.java) { runBlocking { host.run { call("get_search_manga_list", ByteArray(0), 9, byteArrayOf(0)) } } }
        assertEquals("Bad", message.message)
        val code = assertThrows(AidokuException.Code::class.java) { runBlocking { host.run { call("get_search_manga_list", ByteArray(0), 8, byteArrayOf(0)) } } }
        assertEquals(-3, code.code)
        host.close()
    }

    @Test fun givesAStubToAnImportThatItDoesNotHave() = runBlocking {
        val host = host()
        assertEquals(-1.0, java.lang.Double.longBitsToDouble(host.run { invoke("unknown")[0] }), 0.0)
        host.close()
    }

    @Test fun refusesAMissingExport() {
        val host = host()
        assertThrows(AidokuException.Missing::class.java) { runBlocking { host.run { call("get_manga_list") } } }
        host.close()
    }

    @Test fun keepsTheSettingsInAFile() {
        val file = kotlin.io.path.createTempFile("aidoku", ".json").toFile().apply { delete() }
        val first = AidokuDefaults(file, mapOf("url" to "a".toByteArray()))
        first["url"] = "b".toByteArray()
        val second = AidokuDefaults(file, mapOf("url" to "a".toByteArray(), "other" to "c".toByteArray()))
        assertEquals("b", String(second["url"]!!))
        assertEquals("c", String(second["other"]!!))
        assertTrue(file.delete())
    }

    @Test fun theCloserDoesNotHoldTheHost() {
        val (closer, reference) = closerOfAHostThatGoes()
        repeat(20) {
            if (reference.get() == null) return@repeat
            System.gc()
            Thread.sleep(50)
        }
        assertNull("The closer holds the host and its WebAssembly instance", reference.get())
        closer.close()
    }

    private fun closerOfAHostThatGoes(): Pair<AutoCloseable, java.lang.ref.WeakReference<AidokuHost>> {
        val host = host()
        return host.closer() to java.lang.ref.WeakReference(host)
    }

    /** A host of a module with the fields. */
    private fun small(fields: String, fetcher: Fetcher = fixedFetcher(emptyMap())) =
        AidokuHost("small", Wat2Wasm.parse("(module $fields)"), AidokuDefaults(null, emptyMap()), fetcher, null)

    /** The export "go" sends one request, and gives the code of the host. */
    private val sender = """
        (import "net" "init" (func ${'$'}init (param i32) (result i32)))
        (import "net" "set_url" (func ${'$'}url (param i32 i32 i32) (result i32)))
        (import "net" "send" (func ${'$'}send (param i32) (result i32)))
        (memory (export "memory") 1)
        (data (i32.const 16) "https://x.test/i")
        (global ${'$'}code (mut i32) (i32.const 1))
        (func (export "code") (result i32) (global.get ${'$'}code))
        (func (export "go") (result i32) (local ${'$'}request i32)
          (local.set ${'$'}request (call ${'$'}init (i32.const 0)))
          (drop (call ${'$'}url (local.get ${'$'}request) (i32.const 16) (i32.const 16)))
          (global.set ${'$'}code (call ${'$'}send (local.get ${'$'}request)))
          (global.get ${'$'}code))
    """

    @Test fun endsTheRequestOfACallThatTheUserLeft() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val host = small(sender, { asked.complete(Unit); awaitCancellation() })
        val call = launch(Dispatchers.Default) { host.run { invoke("go") } }
        asked.await()
        call.cancelAndJoin()
        assertEquals("The source gets a fault, and the next call runs.", -10, withTimeout(5000) { host.run { invoke("code")[0].toInt() } })
        host.close()
    }

    @Test fun stopsAnEndlessLoopThatTheUserLeft() = runBlocking {
        val host = small("""(memory (export "memory") 1) (func (export "go") (loop ${'$'}again (br ${'$'}again))) (func (export "one") (result i32) (i32.const 1))""")
        host.patience = 100
        val call = launch(Dispatchers.Default) { host.run { invoke("go") } }
        delay(300)
        call.cancelAndJoin()
        assertEquals(1, withTimeout(5000) { host.run { invoke("one")[0].toInt() } })
        host.close()
    }

    @Test fun endsARequestAtTheTimeLimitOfTheSource() = runBlocking {
        val limited = sender.replace("(memory", """(import "net" "set_timeout" (func ${'$'}limit (param i32 f64) (result i32))) (memory""")
            .replace("(global.set ${'$'}code", "(drop (call ${'$'}limit (local.get ${'$'}request) (f64.const 1))) (global.set ${'$'}code")
        val host = small(limited, { awaitCancellation() })
        assertEquals(-10, withTimeout(10_000) { host.run { invoke("go")[0].toInt() } })
        host.close()
    }

    @Test fun forgetsTheAnswerOfAnOlderSend() = runBlocking {
        var sent = 0
        val host = small("""
            (import "net" "init" (func ${'$'}init (param i32) (result i32)))
            (import "net" "set_url" (func ${'$'}url (param i32 i32 i32) (result i32)))
            (import "net" "send" (func ${'$'}send (param i32) (result i32)))
            (import "net" "get_status_code" (func ${'$'}status (param i32) (result i32)))
            (memory (export "memory") 1)
            (data (i32.const 16) "https://x.test/i")
            (func (export "go") (result i32) (local ${'$'}request i32)
              (local.set ${'$'}request (call ${'$'}init (i32.const 0)))
              (drop (call ${'$'}url (local.get ${'$'}request) (i32.const 16) (i32.const 16)))
              (drop (call ${'$'}send (local.get ${'$'}request)))
              (drop (call ${'$'}send (local.get ${'$'}request)))
              (call ${'$'}status (local.get ${'$'}request)))
        """, { request ->
            sent += 1
            if (sent > 1) throw java.io.IOException("No network")
            HttpResponse(200, request.url, emptyMap(), ByteArray(0))
        })
        assertEquals(-8, host.run { invoke("go")[0].toInt() })
        host.close()
    }

    @Test fun sendsManyRequestsAtTheSameTime() = runBlocking {
        val both = CompletableDeferred<Unit>()
        var asked = 0
        val host = small("""
            (import "net" "init" (func ${'$'}init (param i32) (result i32)))
            (import "net" "set_url" (func ${'$'}url (param i32 i32 i32) (result i32)))
            (import "net" "send_all" (func ${'$'}send (param i32 i32) (result i32)))
            (memory (export "memory") 1)
            (data (i32.const 16) "https://x.test/i")
            (func ${'$'}add (param ${'$'}slot i32)
              (i32.store (local.get ${'$'}slot) (call ${'$'}init (i32.const 0)))
              (drop (call ${'$'}url (i32.load (local.get ${'$'}slot)) (i32.const 16) (i32.const 16))))
            (func (export "go") (result i32)
              (call ${'$'}add (i32.const 64)) (call ${'$'}add (i32.const 68))
              (call ${'$'}send (i32.const 64) (i32.const 2)))
        """, { request ->
            // The first request gets its answer only when the second one is on its way.
            if (++asked == 2) both.complete(Unit)
            both.await()
            HttpResponse(200, request.url, emptyMap(), ByteArray(0))
        })
        assertEquals(0, withTimeout(5000) { host.run { invoke("go")[0].toInt() } })
        host.close()
    }

    @Test fun runsAModuleWithNoMemory() = runBlocking {
        val host = small("""(import "env" "print" (func ${'$'}print (param i32 i32))) (func (export "start") (call ${'$'}print (i32.const 0) (i32.const 4))) (func (export "go") (result i32) (i32.const 16))""")
        host.run { start() }
        assertEquals(0, host.run { call("go") }.size)
        host.close()
    }

    @Test fun refusesACanvasWithASizeThatIsNotANumber() = runBlocking {
        val host = small("""(import "canvas" "new_context" (func ${'$'}canvas (param f32 f32) (result i32))) (memory (export "memory") 1)
            (func (export "go") (result i32) (call ${'$'}canvas (f32.const nan) (f32.const 4)))""")
        assertEquals(-6, host.run { invoke("go")[0].toInt() })
        host.close()
    }

    @Test fun readsAPageInTheCharsetOfItsHeader() {
        val page = "<p>\u6771</p>".toByteArray(charset("GBK"))
        for (type in listOf("text/html; charset=gbk", "text/html; Charset=GBK", "text/html;charset=\"gbk\"; x=1", "text/html; charset=gbk; x=1")) {
            assertEquals(type, "\u6771", AidokuHtml.parse(HttpResponse(200, "https://x.test", mapOf("Content-Type" to type), page)).text())
        }
    }
}
