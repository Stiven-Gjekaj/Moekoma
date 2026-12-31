package io.github.stivengjekaj.moekoma.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import io.github.stivengjekaj.moekoma.data.PageFit
import io.github.stivengjekaj.moekoma.data.PageLayout
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The part of the screen that the user taps, from the left edge to the right edge. */
enum class TapZone { Left, Middle, Right }

/**
 * One spread at a time, with a swipe or a tap at the edge. A spread is one page, or two pages on a wide screen. Each
 * page zooms with a pinch or a double tap. [page] and [onPage] count spreads.
 */
@Composable
fun PagedReader(
    pages: List<Any>, spreads: List<List<Int>>, rightToLeft: Boolean, page: Int, eInk: Boolean, layout: PageLayout,
    onSpread: (Int) -> Unit, onTap: (TapZone) -> Unit,
) {
    val onPage = onSpread
    val pager = rememberPagerState(initialPage = page) { spreads.size }
    val scope = rememberCoroutineScope()

    // The pager follows a page that the slider, a tap, or a key chooses. An e-ink screen jumps with no animation, and
    // a turn that comes while the last turn moves jumps too, so that quick taps do not wait for each other.
    val target by rememberUpdatedState(page)
    // A zoom belongs to its page, so a page that the user did not zoom takes a swipe.
    var zoomedAt by remember { mutableStateOf<Int?>(null) }
    val zoomed by remember { derivedStateOf { zoomedAt == target } }
    fun onZoom(index: Int, zoom: Boolean) {
        if (zoom) zoomedAt = index else if (zoomedAt == index) zoomedAt = null
    }
    val turns = remember { intArrayOf(0) }
    LaunchedEffect(page) {
        if (pager.currentPage == page) return@LaunchedEffect
        val jump = eInk || turns[0] > 0 || pager.isScrollInProgress
        turns[0]++
        try {
            if (jump) pager.scrollToPage(page) else pager.animateScrollToPage(page)
        } finally {
            turns[0]--
        }
    }
    // Only a drag of the user chooses a page. A tap during a turn stops the pager between two pages, and that page is
    // not a choice, so the pager goes on to the page of the app.
    val dragged = remember { booleanArrayOf(false) }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { settled ->
            when {
                settled == target -> dragged[0] = false
                dragged[0] -> { dragged[0] = false; onPage(settled) }
                turns[0] == 0 -> pager.scrollToPage(target)
            }
        }
    }
    val tapped by rememberUpdatedState(onTap)
    VolumeHandler { forward -> onPage(page + if (forward) 1 else -1) }

    // In a manga the first page is at the right. reverseLayout puts it there.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        HorizontalPager(
            state = pager,
            reverseLayout = rightToLeft,
            // An e-ink screen does not scroll: a swipe turns the page at once.
            userScrollEnabled = !zoomed && !eInk,
            pageSpacing = 14.dp,
            beyondViewportPageCount = 1,
            key = { it },
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                // A tap at the edge of a page that is not zoomed turns the page at once. The reader takes it before the
                // pager, because the pager uses a tap during a turn only to stop the turn, and quick taps then get lost.
                // A finger that moves is a drag of the user.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val x = down.position.x / maxOf(size.width, 1)
                    val zone = if (x < 0.3f) TapZone.Left else if (x > 0.7f) TapZone.Right else null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            dragged[0] = true
                            return@awaitEachGesture
                        }
                        if (!change.pressed) {
                            if (zone != null && !zoomed && event.changes.size == 1) {
                                change.consume()
                                tapped(zone)
                            }
                            return@awaitEachGesture
                        }
                    }
                }
            }.then(
                if (eInk) Modifier.pointerInput(rightToLeft) {
                    var total = 0f
                    detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                        if (abs(total) > 48.dp.toPx() && !zoomed) {
                            val towardsStart = total > 0
                            scope.launch { onPage(pager.currentPage + if (towardsStart != rightToLeft) -1 else 1) }
                        }
                    }) { _, amount -> total += amount }
                } else Modifier,
            ),
        ) { index ->
            val group = spreads[index]
            if (group.size == 1) {
                ZoomablePage(pages[group[0]], group[0], layout.fit, layout.crop, index == page, onTap = onTap, onZoom = { onZoom(index, it) })
            } else {
                // In a manga the first page of a pair is at the right.
                Row(Modifier.fillMaxSize()) {
                    (if (rightToLeft) group.reversed() else group).forEach { at ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            ZoomablePage(pages[at], at, layout.fit, layout.crop, index == page, onTap = onTap, onZoom = { onZoom(index, it) })
                        }
                    }
                }
            }
        }
    }
}

/** A page that zooms with a pinch and a double tap. While it is zoomed, a drag moves the page and not the pager. The zoom ends when the page is not [open]. */
@Composable
private fun ZoomablePage(file: Any, index: Int, fit: PageFit, crop: Boolean, open: Boolean, onTap: (TapZone) -> Unit, onZoom: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var loaded by remember { mutableStateOf(false) }

    fun clamp(value: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1) / 2
        val maxY = size.height * (s - 1) / 2
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }

    fun set(s: Float, o: Offset) {
        val wasZoomed = scale > 1.01f
        scale = s
        offset = clamp(o, s)
        if ((s > 1.01f) != wasZoomed) onZoom(s > 1.01f)
    }

    LaunchedEffect(open) { if (!open) set(1f, Offset.Zero) }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged {
                size = it
                offset = clamp(offset, scale)
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { point ->
                        val x = point.x / maxOf(size.width, 1)
                        onTap(if (x < 0.3f) TapZone.Left else if (x > 0.7f) TapZone.Right else TapZone.Middle)
                    },
                    onDoubleTap = { point ->
                        if (scale > 1.01f) set(1f, Offset.Zero)
                        else {
                            // The point under the finger stays under the finger.
                            val center = Offset(size.width / 2f, size.height / 2f)
                            set(2.5f, (point - center) * (1 - 2.5f))
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pinch = event.changes.count { it.pressed } > 1
                        if (pinch || scale > 1.01f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            set((scale * zoom).coerceIn(1f, 4f), offset + pan)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .semantics {
                contentDescription = tr("Page ${index + 1}")
                stateDescription = tr(if (loaded) "Loaded" else "Loading")
            },
    ) {
        var failed by remember(file) { mutableStateOf(false) }
        var attempt by remember(file) { mutableIntStateOf(0) }
        key(attempt) {
            val zoom = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }
            val image: @Composable (Modifier, ContentScale) -> Unit = { modifier, contentScale ->
                AsyncImage(
                    model = pageRequest(file, crop = crop),
                    contentDescription = null,
                    contentScale = contentScale,
                    onState = {
                        loaded = it is AsyncImagePainter.State.Success
                        failed = it is AsyncImagePainter.State.Error
                    },
                    modifier = modifier.then(zoom),
                )
            }
            // A page that fills the width or the height scrolls in the other direction.
            when (fit) {
                PageFit.Screen -> image(Modifier.fillMaxSize(), ContentScale.Fit)
                PageFit.Width -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { image(Modifier.fillMaxWidth(), ContentScale.FillWidth) }
                PageFit.Height -> Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) { image(Modifier.fillMaxHeight(), ContentScale.FillHeight) }
            }
        }
        if (!loaded) RemoteState(file, failed, Modifier.align(Alignment.Center)) { failed = false; attempt++ }
    }
}
