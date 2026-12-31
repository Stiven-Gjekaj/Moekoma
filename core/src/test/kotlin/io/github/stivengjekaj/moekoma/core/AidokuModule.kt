package io.github.stivengjekaj.moekoma.core

import com.dylibso.chicory.wabt.Wat2Wasm
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Makes small Aidoku sources in WAT for the tests. */
object AidokuModule {
    /** A part of the memory with a result: the total, the capacity, and the postcard. */
    fun result(address: Int, payload: ByteArray): String {
        val head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(payload.size + 8).putInt(0).array()
        return "(data (i32.const $address) \"${(head + payload).joinToString("") { "\\%02x".format(it) }}\")"
    }

    /** The postcard of a series with its chapters. */
    fun manga(key: String, vararg chapters: Aidoku.Chapter): ByteArray =
        PostcardWriter.write { Aidoku.Manga(key, key.uppercase(), chapters = chapters.toList()).write(this) }

    /** An image of a chapter. */
    fun image(url: String): ByteArray = page(0) { string(url); option<String>(null) { string(it) } }

    /** A text of a chapter. */
    fun text(text: String): ByteArray = page(1) { string(text) }

    /** A page of a chapter, with the tag of its type and the content of the type. */
    fun page(type: Int, content: PostcardWriter.() -> Unit): ByteArray = PostcardWriter.write {
        unsigned(type)
        content()
        option<String>(null) { string(it) }
        bool(false)
        option<String>(null) { string(it) }
    }

    fun pages(vararg pages: ByteArray): ByteArray = PostcardWriter.write { unsigned(pages.size) } + pages.fold(ByteArray(0)) { all, page -> all + page }

    /** Loads a source with the fields of a WAT module. */
    suspend fun load(
        fields: String, fetcher: Fetcher = fixedFetcher(emptyMap()), settings: File? = null, settingsJson: String? = null, platform: AidokuPlatform? = null,
        url: String = "https://quiet.test",
    ): AidokuSource {
        val file = File(temporaryFolder(), "quiet.aix")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry("Payload/$name"))
                zip.write(bytes)
                zip.closeEntry()
            }
            put("main.wasm", Wat2Wasm.parse("(module $fields)"))
            put("source.json", """{"info":{"id":"quiet","name":"Quiet","version":1,"url":"$url","languages":["en"]}}""".toByteArray())
            settingsJson?.let { put("settings.json", it.toByteArray()) }
        }
        val info = SourceInfo("quiet", "Quiet", "en", "1", code = "https://repo.test/quiet.aix", novels = false)
        return AidokuSource.load(info, file, settings, fetcher, platform)
    }
}
