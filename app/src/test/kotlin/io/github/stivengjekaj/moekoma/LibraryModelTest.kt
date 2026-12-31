package io.github.stivengjekaj.moekoma

import android.os.Looper
import io.github.stivengjekaj.moekoma.core.Book
import io.github.stivengjekaj.moekoma.core.LibraryStore
import java.io.File
import java.time.Duration
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The library of the app and its files: the changes, the imports, the restore, and the folders that the app watches. */
class LibraryModelTest : ModelTest() {
    private val model get() = container.model
    private val root get() = model.root

    /** Runs the main thread, with the waits of the app, until the condition is true. */
    private fun settle(what: String, condition: () -> Boolean) = until(what) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        condition()
    }

    private fun saved() = LibraryStore.load(File(root, "library.json"))

    @Test fun keepsEachChangeOfFourThreads() {
        val threads = (0 until 4).map { t ->
            thread { repeat(300) { n -> model.change { it.copy(books = it.books + Book(title = "$t-$n", fileName = "", pageCount = 1)) } } }
        }
        threads.forEach { it.join() }
        assertEquals(1200, model.library.value.books.size)
        settle("each book in the file") { runCatching { saved().books.size }.getOrDefault(0) == 1200 }
    }
}
