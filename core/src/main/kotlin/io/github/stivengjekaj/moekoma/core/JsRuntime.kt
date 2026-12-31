package io.github.stivengjekaj.moekoma.core

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.binding.AsyncFunctionBinding
import com.dokar.quickjs.binding.FunctionBinding
import com.dokar.quickjs.binding.JsObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.Closeable
import java.net.HttpCookie
import java.net.URI
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap

/** A request of a JavaScript source. */
class HttpRequest(val url: String, val method: String = "GET", val headers: Map<String, String> = emptyMap(), val body: ByteArray? = null)

/**
 * An answer to a JavaScript source. The names of the headers are in lowercase. [setCookies] holds each Set-Cookie
 * header, because one map cannot hold two headers with the same name.
 */
class HttpResponse(val status: Int, val url: String, val headers: Map<String, String>, val body: ByteArray, val setCookies: List<String> = emptyList())

/** Makes the network requests of a JavaScript source. The app gives OkHttp, and a test gives fixed answers. */
typealias Fetcher = suspend (HttpRequest) -> HttpResponse

class JsException(message: String) : Exception(message) {
    companion object {
        fun timeout() = JsException("The source did not answer in time.")
    }
}

/**
 * One JavaScript context with the web functions that the sources need: fetch, timers, TextDecoder, and the libraries of
 * libraries.js. The scripts are the scripts of Asabunko. A small shim gives them the native functions of Asabunko with
 * QuickJS. One call runs at a time in a context.
 */
class JsRuntime private constructor(private val fetcher: Fetcher) : Closeable {
    private val js = QuickJs.create(Dispatchers.Default)
    private val lock = Mutex()
    private val fetches = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = ConcurrentHashMap<Long, Job>()
    /** The requests that the script stopped. The script can stop a request before the coroutine of the request starts. */
    private val stopped = ConcurrentHashMap.newKeySet<Long>()
    private val wakes = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
    @Volatile private var answer: String? = null
    var timeoutMillis = 60_000L

    companion object {
        /**
         * Only one context starts at a time. QuickJS-KT keeps the classes of the JVM in global references that each new
         * context replaces with no lock, so two contexts that start at the same time delete the same reference and the
         * app stops. This is in quickjs-kt 1.0.15 (initGlobals in quickjs_jni.c).
         */
        private val starting = Mutex()

        /** Runs the start of another QuickJS context, such as one of the js module of Aidoku, under the same lock. */
        internal suspend fun <T> startLocked(block: suspend () -> T): T = starting.withLock { block() }

        /** A runtime with the libraries and the host functions. */
        suspend fun create(fetcher: Fetcher): JsRuntime = starting.withLock {
            val runtime = JsRuntime(fetcher)
            try {
                runtime.apply { start() }
            } catch (e: Throwable) {
                runtime.close()
                throw e
            }
        }

        fun resource(name: String): String =
            JsRuntime::class.java.getResource("/io/github/stivengjekaj/moekoma/core/js/$name")?.readText()
                ?: throw JsException("No $name in the core module.")

        private val json = Json { ignoreUnknownKeys = true }

        /** A text as a JavaScript string literal. */
        fun quote(text: String): String = JsonPrimitive(text).toString()

        private fun toJson(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is ByteArray -> JsonArray(value.map { JsonPrimitive(it.toInt() and 0xFF) })
            is List<*> -> JsonArray(value.map(::toJson))
            is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to toJson(v) })
            else -> JsonPrimitive(value.toString())
        }

        /** The cookies of the Set-Cookie headers of an answer, as host.js reads them: a name, a value, a domain, a path, and the end in milliseconds. */
        internal fun cookies(response: HttpResponse): JsonArray {
            val headers = response.setCookies.ifEmpty { listOfNotNull(response.headers["set-cookie"]) }
            val host = runCatching { URI(response.url).host }.getOrNull().orEmpty()
            val now = System.currentTimeMillis()
            return JsonArray(headers.flatMap { header -> runCatching { HttpCookie.parse("set-cookie: $header") }.getOrDefault(emptyList()) }.map { cookie ->
                val item = linkedMapOf<String, JsonElement>(
                    "name" to JsonPrimitive(cookie.name), "value" to JsonPrimitive(cookie.value),
                    "domain" to JsonPrimitive(cookie.domain?.removePrefix(".") ?: host), "path" to JsonPrimitive(cookie.path ?: "/"),
                )
                if (cookie.maxAge >= 0) item["expires"] = JsonPrimitive(now + cookie.maxAge * 1000)
                JsonObject(item)
            })
        }

        /**
         * The encoding of a label, as the Encoding Standard of the web reads it. It reads the label of an old set as the
         * larger set that the sites use, such as gb2312 as GB 18030. A label that nobody knows is UTF-8.
         */
        private fun charset(label: String): Charset {
            val name = label.trim { it.isWhitespace() || it == '"' || it == '\'' }.lowercase()
            val wide = when (name) {
                "gb2312", "gb_2312-80", "gbk", "x-gbk", "chinese", "gb18030" -> "GB18030"
                "shift_jis", "shift-jis", "sjis", "x-sjis", "ms_kanji", "windows-31j" -> "windows-31j"
                "euc-kr", "ks_c_5601-1987", "ksc5601", "korean", "windows-949" -> "windows-949"
                "big5", "big5-hkscs", "cn-big5", "x-x-big5" -> "Big5-HKSCS"
                "iso-8859-1", "latin1", "l1", "ascii", "us-ascii", "windows-1252", "cp1252", "x-cp1252" -> "windows-1252"
                "utf-16", "utf-16le" -> "UTF-16LE"
                else -> name
            }
            return runCatching { Charset.forName(wide) }.getOrDefault(Charsets.UTF_8)
        }

        /** Decodes bytes with the label of an encoding, such as "utf-8", "gbk", or "shift_jis". The text has no byte order mark, because JSON.parse refuses the mark. */
        fun decode(bytes: ByteArray, label: String): String = String(bytes, charset(label)).removePrefix("\uFEFF")

        /** The bytes of a text, with a question mark for a character that the encoding does not have. */
        fun encode(text: String, label: String): ByteArray = text.toByteArray(charset(label))
    }

    private suspend fun start() {
        js.defineBinding("__kt_fetch", AsyncFunctionBinding { args ->
            val headers = json.parseToJsonElement(args[2] as String) as JsonObject
            val request = HttpRequest(
                url = args[0] as String, method = args[1] as String,
                headers = headers.mapValues { (it.value as? JsonPrimitive)?.contentOrNull ?: it.value.toString() },
                body = args[3] as? ByteArray,
            )
            // The script can stop the request, so the request is a job of its own. A thread that blocks does not hold the script.
            val job = fetches.async { fetcher(request) }
            val id = (args[4] as Number).toLong()
            running[id] = job
            if (id in stopped) job.cancel()
            val response = try {
                job.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                return@AsyncFunctionBinding JsObject(mapOf("error" to "The request was stopped."))
            } catch (e: Exception) {
                // The script gets the message, and fetch rejects with a TypeError, as in a browser.
                return@AsyncFunctionBinding JsObject(mapOf("error" to (e.message ?: e.javaClass.simpleName)))
            } finally {
                running.remove(id)
                stopped.remove(id)
                job.cancel()
            }
            // A Map of Kotlin becomes a Map of JavaScript, and a JsObject becomes a plain object.
            JsObject(mapOf(
                "status" to response.status, "url" to response.url,
                "headers" to toJson(response.headers).toString(), "body" to response.body,
                "cookies" to cookies(response).toString(),
            ))
        })
        js.defineBinding("__kt_stopFetch", FunctionBinding { args ->
            val id = (args[0] as Number).toLong()
            stopped.add(id)
            running[id]?.cancel()
            null
        })
        js.defineBinding("__kt_encode", FunctionBinding { args -> encode(args[0] as String, args[1] as String) })
        js.defineBinding("__kt_decode", FunctionBinding { args -> decode(args[0] as? ByteArray ?: ByteArray(0), args[1] as? String ?: "") })
        // The answer is true when the time ended, and false when the script does not need the timer now.
        js.defineBinding("__kt_sleep", AsyncFunctionBinding { args ->
            val sleep = (args[0] as Number).toLong()
            val wake = wakes.getOrPut(sleep) { CompletableDeferred() }
            try {
                withTimeoutOrNull((args[1] as Number).toLong()) { wake.await() } == null
            } finally {
                wakes.remove(sleep)
            }
        })
        // The script can wake a sleep before the coroutine of the sleep starts.
        js.defineBinding("__kt_wake", FunctionBinding { args -> wakes.getOrPut((args[0] as Number).toLong()) { CompletableDeferred() }.complete(Unit); null })
        js.defineBinding("__kt_answer", FunctionBinding { args -> answer = args[0] as String; null })
        js.defineBinding("__kt_log", FunctionBinding { _ -> null })
        evaluate(SHIM, "shim.js")
        evaluate(resource("libraries.js"), "libraries.js")
        evaluate(resource("host.js"), "host.js")
    }

    /** Runs a script, such as the code of a plugin. */
    suspend fun evaluate(script: String, file: String = "source.js") {
        lock.withLock { run { js.evaluate<Any?>(script, file, false) } }
    }

    /**
     * Calls the function that [function] gives, such as "plugin.popularNovels", with the arguments. The function can
     * give a promise. The answer is its value as JSON.
     */
    suspend fun invoke(function: String, args: List<Any?> = emptyList()): String = lock.withLock {
        val call = "await __invoke(($function), ...JSON.parse(${quote(toJson(args).toString())}))"
        answer = null
        // QuickJS gives the fault of a promise that nobody reads, such as a task that the script does not wait for. The answer is still correct.
        run { try { js.evaluate<String>(call, "invoke.js", false) } catch (e: QuickJsException) { answer ?: throw e } }
    }

    /** Calls a function and decodes its answer. */
    suspend fun <T> invoke(serializer: KSerializer<T>, function: String, args: List<Any?> = emptyList()): T {
        val text = invoke(function, args)
        return try {
            json.decodeFromString(serializer, text)
        } catch (e: Exception) {
            throw JsException("The source gave an answer that Moekoma cannot read: ${e.message?.take(300)}")
        }
    }

    /**
     * Adds a native function that answers at once, as the binding `__kt_<name>`. A script in the context maps it to the
     * form that its code needs. The arguments are strings, numbers, booleans, null, and ByteArray for an Int8Array.
     */
    fun defineBinding(name: String, handler: (Array<Any?>) -> Any?) {
        js.defineBinding("__kt_$name", FunctionBinding { args -> handler(args) })
    }

    /** Adds a native function that takes time, such as a page in a web view. The script calls `__native.<name>(text)` and gets a promise of the text of the answer. */
    suspend fun defineAsync(name: String, handler: suspend (String) -> String) {
        js.defineBinding("__kt_$name", AsyncFunctionBinding { args -> handler(args[0]?.toString() ?: "") })
        evaluate("__native[${quote(name)}] = (input) => globalThis[${quote("__kt_$name")}](String(input));", "define.js")
    }

    private suspend fun <T> run(block: suspend () -> T): T = try {
        withTimeout(timeoutMillis) { block() }
    } catch (e: TimeoutCancellationException) {
        throw JsException.timeout()
    } catch (e: QuickJsException) {
        throw JsException(e.message?.lineSequence()?.firstOrNull()?.removePrefix("Error: ") ?: "The script failed.")
    }

    override fun close() {
        fetches.cancel()
        js.close()
    }
}

/**
 * Gives the native functions of the scripts of Asabunko (__native.fetch, decode, timer, and log) with the async
 * functions of QuickJS. The bytes go as Int8Array, which QuickJS maps to a ByteArray.
 */
private val SHIM = """
(function () {
  const signed = (b) => b ? new Int8Array(b.buffer, b.byteOffset, b.byteLength) : null;
  // QuickJS ends a call only when no native function runs. So a timer sleeps only during a call, and it goes on in the next call.
  const waiting = new Map();
  let calls = false, sleeps = 0;
  const sleep = (id) => {
    const timer = waiting.get(id);
    timer.sleep = ++sleeps;
    __kt_sleep(timer.sleep, Math.max(0, timer.end - Date.now())).then((ended) => {
      if (!ended || !calls || waiting.get(id) !== timer) return;
      waiting.delete(id);
      try { __timerFire(id); } catch (e) { __kt_log(String(e)); }
    });
  };
  const wake = (timer) => { if (timer && timer.sleep) __kt_wake(timer.sleep); };
  const unsigned = (b) => b ? new Uint8Array(b.buffer, b.byteOffset, b.byteLength) : new Uint8Array(0);
  globalThis.__native = {
    fetch(id, url, method, headers, body) {
      __kt_fetch(url, method, JSON.stringify(headers || {}), signed(body), id).then(
        (r) => r.error !== undefined ? __fetchDone(id, r.error) : __fetchDone(id, null, r.status, r.url, JSON.parse(r.headers), unsigned(r.body), JSON.parse(r.cookies)),
        (e) => __fetchDone(id, String((e && e.message) || e)));
    },
    stopFetch(id) { __kt_stopFetch(id); },
    decode(bytes, label) { return __kt_decode(signed(bytes), label); },
    encode(text, label) { return unsigned(__kt_encode(text, label)); },
    timer(id, ms) { waiting.set(id, { end: Date.now() + ms }); if (calls) sleep(id); },
    clearTimer(id) { wake(waiting.get(id)); waiting.delete(id); },
    startTimers() { calls = true; for (const id of waiting.keys()) sleep(id); },
    stopTimers() { calls = false; waiting.forEach(wake); },
    answer(text) { __kt_answer(text); },
    log(message) { __kt_log(String(message)); },
  };
})();
""".trimIndent()
