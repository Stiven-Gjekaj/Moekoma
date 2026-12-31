package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Test

class OnlineNovelTest {
    @Test fun addsOnlyTheNewChaptersAndKeepsTheOldOnes() {
        val (first, added) = Novel("Dawn", chapters = emptyList()).merge(listOf(OnlineChapter("c/1", "One"), OnlineChapter("c/2", "Two")))
        assertEquals(listOf(0, 1), added)
        assertEquals(listOf("chapters/00001.html", "chapters/00002.html"), first.chapters.map { it.path })
        // The source removed the first chapter and added a third.
        val (second, more) = first.merge(listOf(OnlineChapter("c/2", "Two"), OnlineChapter("c/3", "Three")))
        assertEquals(listOf(2), more)
        assertEquals(listOf("c/1", "c/2", "c/3"), second.chapters.map { it.remote })
        assertEquals(Novel.Chapter("Three", "chapters/00003.html", "c/3"), second.chapters[2])
    }

    private fun online(vararg ids: String) = ids.map { OnlineChapter(it, it) }

    private fun novel(vararg ids: String) = Novel("x", chapters = emptyList()).merge(online(*ids)).novel

    @Test fun putsANewChapterAtItsPlaceInTheOrderOfTheSource() {
        val merged = novel("a", "b", "gone", "c").merge(online("first", "a", "a5", "b", "b5", "c", "d"))
        assertEquals(listOf("first", "a", "a5", "b", "gone", "b5", "c", "d"), merged.novel.chapters.map { it.remote })
        assertEquals(listOf(0, 2, 5, 7), merged.added)
        assertEquals(listOf(1, 3, 4, 6), merged.places)
        assertEquals(8, merged.novel.chapters.map { it.path }.toSet().size)
        assertEquals("A chapter keeps its file.", "chapters/00001.html", merged.novel.chapters[1].path)
    }

    @Test fun putsTheNewChaptersAtTheEndWhenTheSourceChangedItsOrder() {
        assertEquals(listOf("c", "b", "a", "d"), novel("c", "b", "a").merge(online("a", "b", "c", "d")).novel.chapters.map { it.remote })
    }

    @Test fun addsAChapterThatTheSourceGivesTwoTimesOneTime() {
        assertEquals(listOf("a", "b", "c"), novel("a", "b", "a", "c").chapters.map { it.remote })
    }

    @Test fun keepsAChapterWhoseMemoChanged() {
        val merged = novel("/1\n{\"v\":1}", "/2").merge(online("/1\n{\"v\":2}", "/2"))
        assertEquals(emptyList<Int>(), merged.added)
        assertEquals("The source needs its last memo.", listOf("/1\n{\"v\":2}", "/2"), merged.novel.chapters.map { it.remote })
    }

    @Test fun findsTheChapterOfAnOlderCopy() {
        val old = novel("a", "b")
        val now = old.merge(online("first", "a", "a5", "b")).novel
        assertEquals(listOf(1, 3, null), listOf(0, 1, 2).map { now.place(it, old) })
        val file = Novel("x", chapters = listOf(Novel.Chapter("One", "a.xhtml"), Novel.Chapter("Two", "a.xhtml")))
        assertEquals("Two chapters of a file can have one path.", 1, file.place(1, file))
    }

    @Test fun findsThePlaceOfAChapterInTheListOfTheSource() {
        val (novel, _) = Novel("Dawn", chapters = emptyList()).merge(online("a", "b", "c", "d"))
        assertEquals(2, novel.index(1, online("new", "a", "b", "c", "d")))
        // The source removed "b" and "c", so the next chapter that it has is "d".
        assertEquals(1, novel.index(1, online("a", "d")))
        assertEquals(0, novel.index(3, online("a")))
        assertEquals(null, novel.index(1, emptyList()))
        assertEquals(null, novel.index(9, online("a")))
    }

    @Test fun keepsTheChaptersWhoseIdsStartWithALineBreak() {
        val merged = novel("\n  /1\n", "\n  /2\n").merge(online("\n  /1\n", "\n  /2\n", "\n  /3\n"))
        assertEquals(listOf("\n  /1\n", "\n  /2\n", "\n  /3\n"), merged.novel.chapters.map { it.remote })
        assertEquals(listOf(2), merged.added)
    }

    @Test fun putsANewChapterAtItsPlaceWhenTheSourceGivesAnotherChapterTwoTimes() {
        // Some sources also show the last chapter at the start of the list.
        val merged = novel("c", "a", "b").merge(online("c", "a", "a5", "b", "c"))
        assertEquals(listOf("c", "a", "a5", "b"), merged.novel.chapters.map { it.remote })
    }

    @Test fun findsThePlaceOfAChapterWhoseMemoChanged() {
        assertEquals(1, novel("/1", "/2\n{\"v\":1}", "/3").index(1, online("/1", "/2\n{\"v\":2}", "/3")))
    }
}
