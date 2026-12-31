package io.github.stivengjekaj.moekoma.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.stivengjekaj.moekoma.ui.theme.LocalPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A list that comes in pages, as in Asabunko. A new load stops the load before it, so an old answer does not come into
 * the list. A page that fails keeps the pages before it, and [tryAgain] asks for that page again.
 *
 * [join] puts a page after the content. It gives null when the page has nothing new, and the list then ends.
 */
class PageLoader<T : Any, N : Any>(private val join: (T, T) -> T?) {
    /** A page, and the place of the page after it. */
    class Page<T, N>(val content: T, val next: N?)

    var content by mutableStateOf<T?>(null)
        private set
    var next by mutableStateOf<N?>(null)
        private set
    var fault by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var failed: (() -> Unit)? = null

    /** Loads the first page in place of all pages. */
    fun load(scope: CoroutineScope, first: suspend () -> Page<T, N>) {
        clear()
        run(scope, first) { it.content }
    }

    /** Loads the page after the last one. */
    fun loadMore(scope: CoroutineScope, more: suspend (N) -> Page<T, N>) {
        val place = next ?: return
        if (!loading) run(scope, { more(place) }) { page -> content?.let { join(it, page.content) } }
    }

    /** Asks again for the page that failed. */
    fun tryAgain() {
        if (!loading) failed?.invoke()
    }

    /** Stops the load and drops the pages. */
    fun clear() {
        job?.cancel()
        job = null
        content = null
        next = null
        fault = null
        failed = null
        loading = false
    }

    private fun run(scope: CoroutineScope, ask: suspend () -> Page<T, N>, put: (Page<T, N>) -> T?) {
        fault = null
        failed = null
        loading = true
        val mine = Job(scope.coroutineContext[Job])
        job = mine
        scope.launch(mine) {
            try {
                val page = ask()
                if (job !== mine) return@launch
                val all = put(page)
                next = if (all == null) null else page.next
                if (all != null) content = all
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (job !== mine) return@launch
                fault = e.words("The source did not answer.")
                failed = { run(scope, ask, put) }
            } finally {
                if (job === mine) loading = false
                mine.cancel()
            }
        }
    }
}

/** The end of a list that comes in pages: the progress, the fault of the last page, or the button for more. */
@Composable
fun PageEnd(pages: PageLoader<*, *>, title: String, onMore: () -> Unit) {
    val fault = pages.fault
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        when {
            pages.loading -> CircularProgressIndicator(color = LocalPalette.current.accent)
            fault != null -> EmptyArt(title, fault) { PillButton("Try again", pages::tryAgain) }
            pages.next != null -> PillButton("Load more", onMore)
        }
    }
}

/** The message of a fault for the screen. A fault with no message gives [otherwise] and its kind. */
fun Exception.words(otherwise: String): String = message ?: "$otherwise (${javaClass.simpleName})"
