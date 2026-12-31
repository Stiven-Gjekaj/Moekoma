package io.github.stivengjekaj.moekoma.ui

import android.view.HapticFeedbackConstants
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.stivengjekaj.moekoma.core.BookFormat
import io.github.stivengjekaj.moekoma.core.ReadingMode
import io.github.stivengjekaj.moekoma.core.Spreads
import io.github.stivengjekaj.moekoma.data.PdfDocument
import io.github.stivengjekaj.moekoma.data.PdfPage
import io.github.stivengjekaj.moekoma.data.AppModel
import io.github.stivengjekaj.moekoma.data.Preferences
import io.github.stivengjekaj.moekoma.data.PageFit
import io.github.stivengjekaj.moekoma.data.PageLayout
import io.github.stivengjekaj.moekoma.data.TapZones
import io.github.stivengjekaj.moekoma.ui.theme.Gutter
import io.github.stivengjekaj.moekoma.ui.theme.LocalPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

val ReadingMode.label
    get() = when (this) {
        ReadingMode.LeftToRight -> "Left to right"
        ReadingMode.RightToLeft -> "Right to left"
        ReadingMode.Vertical -> "Vertical scroll"
    }

private val ReadingMode.icon: ImageVector
    get() = when (this) {
        ReadingMode.LeftToRight -> Icons.AutoMirrored.Outlined.ArrowForward
        ReadingMode.RightToLeft -> Icons.AutoMirrored.Outlined.ArrowBack
        ReadingMode.Vertical -> Icons.Outlined.ArrowDownward
    }

/** Reads one comic or one PDF of the library. */
@Composable
fun ReaderScreen(model: AppModel, bookId: UUID, prefs: Preferences, onLayout: (PageLayout) -> Unit, onClose: () -> Unit) {
    val library by model.library.collectAsState()
    val book = library.book(bookId) ?: return
    // A page is the file of an image, or a page of a PDF that the image loader draws.
    val pdf = remember(bookId) { if (book.format == BookFormat.Pdf) runCatching { PdfDocument(model.pdf(book)) }.getOrNull() else null }
    DisposableEffect(pdf) { onDispose { pdf?.close() } }
    val pages: List<Any> = remember(bookId) { pdf?.let { doc -> List(doc.pageCount) { PdfPage(doc, it) } } ?: model.pages(book) }
    // To open a book is to read it, so the book goes into the history and into Continue reading.
    LaunchedEffect(bookId) { model.update(bookId) { it.read(it.page) } }
    PageReader(
        title = book.title, pages = pages, start = book.page, mode = library.mode(book), prefs = prefs,
        onPage = { page -> model.update(bookId) { it.read(page) } },
        onMode = { m -> model.update(bookId) { it.copy(mode = m) } },
        onClose = onClose,
        onLayout = onLayout,
    )
}

/**
 * Pages with the bars of the reader: the files of a book, the pages of a PDF, or the pages of a catalog.
 * A tap in the middle shows or hides the bars. A tap at an edge turns the page.
 */
@Composable
fun PageReader(
    title: String, pages: List<Any>, start: Int, mode: ReadingMode, prefs: Preferences,
    onPage: (Int) -> Unit, onMode: (ReadingMode) -> Unit, onClose: () -> Unit,
    onLayout: (PageLayout) -> Unit = {},
) {
    val layout = prefs.layout
    val palette = LocalPalette.current
    val eInk = palette.isEInk
    var page by rememberSaveable { mutableIntStateOf(start.coerceIn(0, maxOf(pages.size - 1, 0))) }
    var bars by rememberSaveable { mutableStateOf(true) }
    var turns by remember { mutableIntStateOf(0) }
    var flash by remember { mutableStateOf(false) }

    BackHandler(onBack = onClose)
    SystemBars(visible = bars)
    KeepScreenOn(prefs.keepScreenOn)

    // On an e-ink screen, a black frame clears the ghost image of the last pages.
    LaunchedEffect(turns) {
        if (eInk && prefs.refreshEvery > 0 && turns > 0 && turns % prefs.refreshEvery == 0) {
            flash = true
            delay(120)
            flash = false
        }
    }

    fun go(to: Int) {
        if (to in pages.indices && to != page) {
            page = to
            turns++
        }
    }

    // Two pages show side by side when the screen is wider than it is tall. A page of two pages in one image is alone.
    val configuration = LocalConfiguration.current
    val pairs = mode != ReadingMode.Vertical && layout.spreads && configuration.screenWidthDp > configuration.screenHeightDp
    // Null until the reader knows the size of each page. No pair shows before that, because it can be a wrong pair.
    var widePages by remember(pages) { mutableStateOf<Set<Int>?>(null) }
    LaunchedEffect(pages, pairs) {
        if (pairs && widePages == null) widePages = withContext(Dispatchers.IO) { pages.indices.filter { isWide(pages[it]) }.toSet() }
    }
    val spreads = remember(pages, pairs, layout.shift, widePages) {
        if (pairs) widePages?.let { wide -> Spreads.make(pages.size, { it in wide }, layout.shift) }.orEmpty() else pages.indices.map { listOf(it) }
    }
    val spread = Spreads.index(page, spreads)
    val currentSpreads by rememberUpdatedState(spreads)
    /** Goes by one spread. A spread of two pages counts as one turn. */
    val view = LocalView.current
    fun turn(by: Int) {
        val all = currentSpreads
        val next = all.getOrNull(Spreads.index(page, all) + by)
        if (next != null) go(next.first())
        // A turn past the last page stops there, with a light tap of the device.
        else if (by > 0) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
    // "3 of 20", or "2-3 of 20" for a spread of two pages.
    val shown = spreads.getOrNull(spread) ?: listOf(page)
    // The last page of the book can be the second page of a pair.
    val reached = if (spread == spreads.lastIndex) shown.last() else page
    LaunchedEffect(reached) {
        if (pages.isNotEmpty()) onPage(reached)
    }
    val pageLabel = if (shown.size > 1) "${shown.first() + 1}-${shown.last() + 1} of ${pages.size}" else "${page + 1} of ${pages.size}"

    // The page holds a reference to tap from its first composition, so tap reads the layout and the mode of now.
    val taps by rememberUpdatedState(layout.taps)
    val direction by rememberUpdatedState(mode)
    fun tap(zone: TapZone) {
        when {
            zone == TapZone.Middle || taps == TapZones.Off -> bars = !bars
            taps == TapZones.Forward -> turn(1)
            // The left edge goes back in a western comic and forward in a manga.
            else -> turn(if ((zone == TapZone.Right) != (direction == ReadingMode.RightToLeft)) 1 else -1)
        }
    }

    Box(Modifier.fillMaxSize().background(palette.readerBackground)) {
        when {
            pages.isEmpty() -> Text(
                "This book has no pages.", color = palette.textSecondary,
                modifier = Modifier.align(Alignment.Center),
            )
            spreads.isEmpty() -> {}
            mode == ReadingMode.Vertical -> VerticalReader(pages, page, eInk, onPage = { page = it }, onTurn = { turns++ }, onTap = { bars = !bars })
            else -> PagedReader(
                pages, spreads, mode == ReadingMode.RightToLeft, spread, eInk, layout,
                onSpread = { index -> spreads.getOrNull(index)?.let { go(it.first()) } }, onTap = ::tap,
            )
        }

        if (eInk) {
            if (bars) Chrome(title, page, pages.size, pageLabel, mode, layout, onClose, onMode = onMode, onLayout = onLayout, onPage = ::go)
        } else {
            AnimatedVisibility(bars, enter = fadeIn(), exit = fadeOut()) {
                Chrome(title, page, pages.size, pageLabel, mode, layout, onClose, onMode = onMode, onLayout = onLayout, onPage = ::go)
            }
        }
        if (flash) Box(Modifier.fillMaxSize().background(Color.Black))
    }
}

/** True when a page of the device is wider than it is tall, such as two pages in one image. A page of the network counts as one page. */
private fun isWide(page: Any): Boolean {
    if (page is PdfPage) return runCatching { page.document.isWide(page.index) }.getOrDefault(false)
    val file = page as? File ?: return false
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    return options.outWidth > options.outHeight && options.outHeight > 0
}

/** The title of a group of choices in a menu. */
@Composable
private fun MenuLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = LocalPalette.current.textSecondary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
private fun Chrome(
    title: String, page: Int, count: Int, pageLabel: String, mode: ReadingMode, layout: PageLayout,
    onClose: () -> Unit, onMode: (ReadingMode) -> Unit, onLayout: (PageLayout) -> Unit, onPage: (Int) -> Unit,
) {
    val palette = LocalPalette.current
    // An e-ink screen shows a solid bar. A translucent bar shows the page through it.
    val barColor = if (palette.isEInk) palette.surface else palette.surface.copy(alpha = 0.92f)
    var modes by remember { mutableStateOf(false) }
    var layoutMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth().background(barColor).statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = tr("Close")) }
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            // The fit and the taps of the paged reader.
            if (mode != ReadingMode.Vertical) Box {
                IconButton(onClick = { layoutMenu = true }) { Icon(Icons.Outlined.ViewAgenda, contentDescription = tr("Page layout")) }
                DropdownMenu(expanded = layoutMenu, onDismissRequest = { layoutMenu = false }) {
                    MenuLabel("Fit")
                    PageFit.entries.forEach { fit ->
                        DropdownMenuItem(
                            text = { Text(fit.label) },
                            trailingIcon = { if (fit == layout.fit) Icon(Icons.Outlined.Check, contentDescription = tr("Chosen"), Modifier.size(18.dp)) },
                            onClick = { layoutMenu = false; onLayout(layout.copy(fit = fit)) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Crop the borders") },
                        trailingIcon = { if (layout.crop) Icon(Icons.Outlined.Check, contentDescription = tr("On"), Modifier.size(18.dp)) },
                        onClick = { layoutMenu = false; onLayout(layout.copy(crop = !layout.crop)) },
                    )
                    DropdownMenuItem(
                        text = { Text("Two pages on a wide screen") },
                        trailingIcon = { if (layout.spreads) Icon(Icons.Outlined.Check, contentDescription = tr("On"), Modifier.size(18.dp)) },
                        onClick = { layoutMenu = false; onLayout(layout.copy(spreads = !layout.spreads)) },
                    )
                    if (layout.spreads) {
                        DropdownMenuItem(
                            text = { Text("Move the pairs by one page") },
                            trailingIcon = { if (layout.shift) Icon(Icons.Outlined.Check, contentDescription = tr("On"), Modifier.size(18.dp)) },
                            onClick = { layoutMenu = false; onLayout(layout.copy(shift = !layout.shift)) },
                        )
                    }
                    HorizontalDivider()
                    MenuLabel("Taps at the edges")
                    TapZones.entries.forEach { taps ->
                        DropdownMenuItem(
                            text = { Text(taps.label) },
                            trailingIcon = { if (taps == layout.taps) Icon(Icons.Outlined.Check, contentDescription = tr("Chosen"), Modifier.size(18.dp)) },
                            onClick = { layoutMenu = false; onLayout(layout.copy(taps = taps)) },
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { modes = true }) { Icon(mode.icon, contentDescription = tr("Reading mode, ${tr(mode.label)}")) }
                DropdownMenu(expanded = modes, onDismissRequest = { modes = false }) {
                    ReadingMode.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            leadingIcon = { Icon(option.icon, null) },
                            trailingIcon = { if (option == mode) Icon(Icons.Outlined.Check, contentDescription = tr("Chosen"), Modifier.size(18.dp)) },
                            onClick = { modes = false; onMode(option) },
                        )
                    }
                }
            }
        }
        Box(Modifier.weight(1f))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().background(barColor).navigationBarsPadding().padding(horizontal = Gutter, vertical = 12.dp),
        ) {
            if (count > 1) {
                // In a manga the first page is at the right.
                CompositionLocalProvider(LocalLayoutDirection provides if (mode == ReadingMode.RightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Slider(
                        value = page.toFloat(),
                        onValueChange = { onPage(it.roundToInt()) },
                        valueRange = 0f..(count - 1).toFloat(),
                        steps = if (count > 2) count - 2 else 0,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.accent, activeTrackColor = palette.accent, inactiveTrackColor = palette.outline,
                            activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
                        ),
                        modifier = Modifier.semantics { contentDescription = tr("Page") },
                    )
                }
            }
            Text(pageLabel, style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        }
    }
}
