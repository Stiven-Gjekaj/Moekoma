package io.github.stivengjekaj.moekoma.data

import io.github.stivengjekaj.moekoma.FakeSource
import io.github.stivengjekaj.moekoma.ModelTest
import io.github.stivengjekaj.moekoma.core.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import org.junit.Assert.assertEquals
import org.junit.Test

/** The import of a Mihon backup whose sources install one after the other. */
@OptIn(ExperimentalSerializationApi::class)
class MihonImportTest : ModelTest() {
    @Serializable private class Chapter(@ProtoNumber(1) val url: String, @ProtoNumber(2) val name: String)

    @Serializable private class Series(
        @ProtoNumber(1) val source: Long, @ProtoNumber(2) val url: String, @ProtoNumber(3) val title: String,
        @ProtoNumber(16) val chapters: List<Chapter> = listOf(Chapter("/c/1", "Ch. 1")), @ProtoNumber(100) val favorite: Boolean? = true,
    )

    @Serializable private class Category(@ProtoNumber(1) val name: String, @ProtoNumber(2) val order: Long)

    @Serializable private class Backup(@ProtoNumber(1) val series: List<Series>, @ProtoNumber(2) val categories: List<Category> = emptyList())

    private fun backup(vararg series: Series, categories: List<Category> = emptyList()) = ProtoBuf.encodeToByteArray(Backup(series.toList(), categories))

    private val titles get() = container.model.library.value.books.map { it.title }

    @Test fun twoImportsAtTheSameTimeAddASeriesOneTime() {
        main { container.sources.importMihon(backup(Series(4242, "/tea", "Tea"))) }
        install(FakeSource("4242"), SourceKind.Mihon)
        main { coroutineScope { List(4) { async(Dispatchers.IO) { container.sources.importPendingMihon() } }.awaitAll() } }
        assertEquals(listOf("Tea"), titles)
    }

    @Test fun aSeriesAndACategoryThatTheUserDeletedDoNotComeBackWhileAnotherSourceWaits() {
        install(FakeSource("4242"), SourceKind.Mihon)
        val result = main {
            container.sources.importMihon(backup(Series(4242, "/tea", "Tea"), Series(7, "/rain", "Rain"), categories = listOf(Category("Later", 0))))
        }
        assertEquals(mapOf("7" to 1), result.waiting)
        assertEquals(listOf("Tea"), titles)
        assertEquals(listOf("Later"), container.model.library.value.categories.map { it.name })
        container.model.change { it.copy(books = emptyList(), categories = emptyList()) }
        main { container.sources.importPendingMihon() }
        assertEquals(emptyList<String>(), titles)
        assertEquals(emptyList<String>(), container.model.library.value.categories.map { it.name })
        // The series that waits comes in with its source.
        install(FakeSource("7"), SourceKind.Mihon)
        main { container.sources.importPendingMihon() }
        assertEquals(listOf("Rain"), titles)
    }
}
