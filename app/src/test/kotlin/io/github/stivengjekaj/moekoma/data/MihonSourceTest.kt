package io.github.stivengjekaj.moekoma.data

import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.github.stivengjekaj.moekoma.core.InstalledSource
import io.github.stivengjekaj.moekoma.core.OnlineSeries
import io.github.stivengjekaj.moekoma.core.SourceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** A Mihon extension as a source of the app. */
class MihonSourceTest {
    private abstract class Extension : CatalogueSource {
        override val id = 1L
        override val name = "Tea"
        override val lang = "en"
        override val supportsLatest = false
    }

    private fun source(extension: CatalogueSource) =
        MihonSource(InstalledSource(UUID.randomUUID(), SourceInfo("1", "Tea", "en", "1", code = "", novels = false)), extension)

    private fun withChapters(made: List<SChapter>) = source(object : Extension() {
        override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean) = SMangaUpdate(manga, made)
    })

    @Test fun theDatesAreCorrectWhenFourBooksAskAtTheSameTime() {
        val day = 86_400_000L
        val chapters = (1..2_000).map { n -> SChapter.create().apply { url = "$n"; name = "$n"; date_upload = n * day } }
        val source = withChapters(chapters)
        val zone = ZoneId.systemDefault()
        val answers = runBlocking(Dispatchers.Default) {
            (0 until 40).map { async { source.details(OnlineSeries("s", "Tea")) } }.awaitAll()
        }
        val wrong = answers.sumOf { answer ->
            answer.chapters.count { it.date != Instant.ofEpochMilli(it.id.toLong() * day).atZone(zone).toLocalDate().toString() }
        }
        assertEquals(0, wrong)
    }

    @Test fun aChapterNumberHasTheDigitsOfTheSource() {
        val chapter = SChapter.create().apply { url = "a"; name = "a"; chapter_number = 7.1f }
        val answer = runBlocking { withChapters(listOf(chapter)).details(OnlineSeries("s", "Tea")) }
        assertEquals(7.1, answer.chapters.single().number!!, 0.0)
    }

    @Test fun aSearchGivesTheSourceItsOwnFilters() {
        class Sort : Filter.Select<String>("Sort", arrayOf("New"))
        val source = source(object : Extension() {
            override fun getFilterList() = FilterList(Sort())
            override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
                // An extension finds its filter by its type.
                filters.filterIsInstance<Sort>().first()
                return MangasPage(listOf(SManga.create().apply { url = "1"; title = query }), false)
            }
        })
        assertEquals(listOf("tea"), runBlocking { source.search("tea", 1) }.items.map { it.title })
    }
}
