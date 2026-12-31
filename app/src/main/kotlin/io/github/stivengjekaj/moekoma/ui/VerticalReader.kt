package io.github.stivengjekaj.moekoma.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import kotlinx.coroutines.launch

/**
 * All pages in one column, as in a webtoon. The page at the top of the screen is the current page.
 * An e-ink screen moves one screen at each tap at the bottom, and back at each tap at the top.
 */
@Composable
fun VerticalReader(
    pages: List<Any>, page: Int, eInk: Boolean,
    onPage: (Int) -> Unit, onTurn: () -> Unit, onTap: () -> Unit,
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = page)
    val scope = rememberCoroutineScope()
    var height by remember { mutableIntStateOf(0) }

    fun screen(forward: Boolean) {
        scope.launch {
            val step = height * 0.9f * if (forward) 1 else -1
            if (eInk) list.scroll { scrollBy(step) } else list.animateScrollBy(step)
            onTurn()
        }
    }

    LaunchedEffect(list) {
        // At the end of the list, the last page shows, and a short page does not get to the top of the screen.
        snapshotFlow { if (list.canScrollForward || list.layoutInfo.visibleItemsInfo.isEmpty()) list.firstVisibleItemIndex else pages.size - 1 }
            .collect { onPage(it) }
    }
    LaunchedEffect(page) {
        if (list.firstVisibleItemIndex != page) list.scrollToItem(page)
    }
    VolumeHandler(::screen)

    LazyColumn(
        state = list,
        userScrollEnabled = !eInk,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { height = it.height }
            .pointerInput(eInk) {
                detectTapGestures { point ->
                    val y = point.y / maxOf(height, 1)
                    when {
                        eInk && y > 0.7f -> screen(true)
                        eInk && y < 0.3f -> screen(false)
                        else -> onTap()
                    }
                }
            },
    ) {
        itemsIndexed(pages, key = { index, _ -> index }) { index, file ->
            var loaded by remember { mutableStateOf(false) }
            var failed by remember { mutableStateOf(false) }
            var attempt by remember { mutableIntStateOf(0) }
            Box {
                key(attempt) {
                    AsyncImage(
                        model = pageRequest(file, strip = true),
                        contentDescription = tr("Page ${index + 1}"),
                        contentScale = ContentScale.FillWidth,
                        onState = {
                            loaded = it is AsyncImagePainter.State.Success
                            failed = it is AsyncImagePainter.State.Error
                        },
                        // Before the image loads, a page has the shape of a paperback, so that the list does not load each page at once.
                        modifier = Modifier.fillMaxWidth().then(if (loaded) Modifier else Modifier.aspectRatio(2f / 3f)),
                    )
                }
                if (!loaded) RemoteState(file, failed, Modifier.align(Alignment.Center)) { failed = false; attempt++ }
            }
        }
    }
}
