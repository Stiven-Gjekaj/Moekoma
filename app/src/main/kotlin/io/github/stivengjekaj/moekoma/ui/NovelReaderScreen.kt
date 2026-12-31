package io.github.stivengjekaj.moekoma.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.HapticFeedbackConstants
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.stivengjekaj.moekoma.R
import io.github.stivengjekaj.moekoma.VolumeKeys
import io.github.stivengjekaj.moekoma.core.BookMark
import io.github.stivengjekaj.moekoma.core.Novel
import io.github.stivengjekaj.moekoma.core.NovelSearch
import io.github.stivengjekaj.moekoma.core.TextDecoding
import io.github.stivengjekaj.moekoma.core.place
import io.github.stivengjekaj.moekoma.data.AppModel
import io.github.stivengjekaj.moekoma.data.SafeWebViewClient
import io.github.stivengjekaj.moekoma.data.Settings
import io.github.stivengjekaj.moekoma.data.TextStyle
import io.github.stivengjekaj.moekoma.ui.theme.Gutter
import io.github.stivengjekaj.moekoma.ui.theme.LocalPalette
import io.github.stivengjekaj.moekoma.ui.theme.Palette
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The host that serves the files of a book to the web view. It is not a real host. */
private const val BOOK_HOST = "book.moekoma.invalid"

/** Reads a novel one chapter at a time. A tap shows or hides the bars. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovelReaderScreen(
    model: AppModel, settings: Settings, bookId: UUID,
    /** Downloads a chapter of an online novel, when the device does not have its file. */
    fetchChapter: (suspend (Int) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val library by model.library.collectAsState()
    val prefs by settings.preferences.collectAsState()
    val book = library.book(bookId) ?: return
    val folder = remember(bookId) { model.folder(book) }
    val palette = LocalPalette.current
    var novel by remember { mutableStateOf<Novel?>(null) }
    var loaded by remember { mutableStateOf(false) }
    // The library has the place of the user, also after Android made the app again.
    var chapter by remember(bookId) { mutableIntStateOf(book.page) }
    var start by remember(bookId) { mutableStateOf(ChapterPlace(book.position)) }
    var bars by rememberSaveable { mutableStateOf(true) }
    var showChapters by remember { mutableStateOf(false) }
    var showStyle by remember { mutableStateOf(false) }
    // The number of the chapters that the user opened. A page or an answer of an older one must not count.
    var opened by remember { mutableIntStateOf(0) }
    // The number of the chapter whose page loaded and is at its place.
    var pageReady by remember { mutableIntStateOf(-1) }
    val control = remember { ChapterControl() }
    val scope = rememberCoroutineScope()
    var showSearch by remember { mutableStateOf(false) }
    var searchWords by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(NovelSearch.Found()) }
    var showMarks by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val view = LocalView.current
    val speaker = remember { Speaker(context) }
    // True while the speech goes on into the next chapter.
    var speakNext by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            speaker.shutdown()
            // The engine of the speech keeps the speaker, and these calls keep the reader.
            speaker.onSentence = {}
            speaker.onEnd = {}
        }
    }
    // The place that the page reported last, for a bookmark and a highlight.
    var place by remember { mutableStateOf(book.position) }
    /** Before the page is ready, it has no sentences. Then the speech starts when the page is ready. */
    fun startSpeech() {
        if (pageReady != opened) {
            speakNext = true
            return
        }
        val asked = opened
        scope.launch {
            val sentences = control.sentences()
            if (asked == opened) speaker.start(sentences)
        }
    }
    fun toggleSpeech() {
        if (speaker.speaking) {
            speaker.stop()
            scope.launch { control.clearSentence() }
        } else {
            startSpeech()
        }
    }
    fun showSavedMarks() {
        val marks = model.library.value.marks(bookId).filter { it.chapter == chapter && it.kind == BookMark.Kind.Highlight }
        scope.launch { control.showMarks(marks.map { ChapterPlace(words = it.text, start = it.start) }) }
    }

    BackHandler(onBack = onClose)
    SystemBars(visible = bars)
    KeepScreenOn(prefs.keepScreenOn)

    LaunchedEffect(bookId) {
        novel = withContext(Dispatchers.IO) { model.novel(book) }
        novel?.takeIf { it.chapters.isNotEmpty() }?.let { opened ->
            chapter = chapter.coerceIn(opened.chapters.indices)
            // To open a book is to read it, as in the reader of comics.
            model.update(bookId) { it.read(chapter = chapter, position = place) }
        }
        loaded = true
    }

    // A check for new chapters can put one before the open chapter, which then has a new place. The page stays.
    LaunchedEffect(book.pageCount) {
        val old = novel ?: return@LaunchedEffect
        if (old.chapters.size == book.pageCount) return@LaunchedEffect
        val new = withContext(Dispatchers.IO) { model.novel(book) } ?: return@LaunchedEffect
        chapter = new.place(chapter, old) ?: return@LaunchedEffect
        novel = new
    }

    // A chapter of an online novel downloads when it opens.
    var ready by remember { mutableStateOf<Int?>(null) }
    var fault by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(loaded, opened, attempt) {
        val current = novel ?: return@LaunchedEffect
        val item = current.chapters.getOrNull(chapter) ?: return@LaunchedEffect
        fault = null
        if (fetchChapter != null && item.remote != null && !File(folder, item.path).isFile) {
            ready = null
            try {
                fetchChapter(chapter)
            } catch (e: Exception) {
                // A download that stopped has no fault to show.
                ensureActive()
                fault = e.message ?: "The chapter did not load. (${e.javaClass.simpleName})"
                return@LaunchedEffect
            }
        }
        ready = opened
        // The next chapter downloads now, so that it opens with no wait, as in Asabunko. A fault here stays quiet.
        val next = novel?.chapters?.getOrNull(chapter + 1)
        if (fetchChapter != null && next?.remote != null && !File(folder, next.path).isFile) {
            try {
                fetchChapter(chapter + 1)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /**
     * The one way to a place of the book. In the chapter that shows, the page moves and reports its new place, so that
     * the saved place is always the place that shows. Another chapter opens at the place.
     */
    fun go(index: Int, to: ChapterPlace = ChapterPlace(0.0)) {
        val chapters = novel?.chapters ?: return
        if (index !in chapters.indices) return
        if (index == chapter && pageReady == opened) {
            scope.launch { control.go(to) }
            return
        }
        // The speech goes on in the chapter that shows.
        if (speaker.speaking) {
            speaker.stop()
            speakNext = true
        }
        start = to
        place = to.part ?: 0.0
        chapter = index
        opened++
        model.update(bookId) { it.read(chapter = index, position = place) }
    }

    speaker.onSentence = { index -> scope.launch { control.markSentence(index) } }
    speaker.onEnd = {
        val count = novel?.chapters?.size ?: 0
        if (chapter + 1 < count) {
            speakNext = true
            go(chapter + 1)
        }
    }

    val css = prefs.text.css(palette.background.hex(), palette.textPrimary.hex(), palette.accent.hex(), palette.isEInk)

    Box(Modifier.fillMaxSize().background(palette.background)) {
        val current = novel
        when {
            !loaded -> {}
            current == null -> EmptyArt("The book did not open", "The chapters of this book cannot be read. Import the book again.")
            current.chapters.isEmpty() -> EmptyArt("No chapters yet", "The book has no chapters.")
            fault != null -> Column(Modifier.align(Alignment.Center)) {
                EmptyArt("The chapter did not load", fault!!) { PillButton("Try again", { attempt++ }) }
            }
            ready != opened -> CircularProgressIndicator(color = palette.accent, modifier = Modifier.align(Alignment.Center))
            else -> ChapterView(
                folder = folder,
                online = book.origin != null,
                path = current.chapters[chapter.coerceIn(current.chapters.indices)].path,
                page = opened,
                css = css,
                start = start,
                eInk = palette.isEInk,
                background = palette.background,
                onPosition = report@{ page, value ->
                    if (page != opened || page != pageReady) return@report
                    // The end of a chapter gives a light tap of the device, one time.
                    if (value >= 0.995 && place < 0.995) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    place = value
                    model.update(bookId) { it.read(chapter = chapter, position = value) }
                },
                onTap = { bars = !bars },
                onLink = { path, element ->
                    // Two chapters can have the same file. Then a link stays in the open one.
                    val places = current.chapters.indices.filter { File(folder, current.chapters[it].path).canonicalPath == path }
                    (if (chapter in places) chapter else places.firstOrNull())?.let { index ->
                        go(index, if (element == null) ChapterPlace(0.0) else ChapterPlace(element = element))
                    }
                },
                // The answer of a second quick key can come after the next chapter opened.
                onEnd = { page, forward -> if (page == opened) go(chapter + if (forward) 1 else -1, ChapterPlace(if (forward) 0.0 else 1.0)) },
                control = control,
                onLoaded = loaded@{ page ->
                    if (page != opened) return@loaded
                    pageReady = page
                    showSavedMarks()
                    if (speakNext) { speakNext = false; startSpeech() }
                },
                onHighlight = { made ->
                    model.change { it.copy(marks = it.marks + BookMark.at(bookId, chapter, made.part ?: place, made.words.orEmpty(), BookMark.Kind.Highlight, made.start)) }
                    showSavedMarks()
                },
            )
        }

        val title = current?.chapters?.getOrNull(chapter)?.title ?: "Chapter ${chapter + 1}"
        val chrome: @Composable () -> Unit = {
            NovelChrome(
                book.title, title, chapter, current?.chapters?.size ?: 0, book.progress,
                onClose = onClose, onChapters = { showChapters = true }, onStyle = { showStyle = true }, onSearch = { showSearch = true }, onMarks = { showMarks = true },
                speaking = speaker.speaking, sentence = speaker.index, sentences = speaker.count, onSpeech = ::toggleSpeech,
                onPrevious = { go(chapter - 1) }, onNext = { go(chapter + 1) },
            )
        }
        if (palette.isEInk) { if (bars) chrome() } else AnimatedVisibility(bars, enter = fadeIn(), exit = fadeOut()) { chrome() }
    }

    if (showChapters) {
        ModalBottomSheet(onDismissRequest = { showChapters = false }, containerColor = palette.surface) {
            ChapterList(novel?.chapters ?: emptyList(), chapter) { index -> showChapters = false; go(index) }
        }
    }
    if (showSearch) {
        // The search keeps the texts of the chapters that are on the device while the sheet shows.
        val search = remember(novel) {
            val chapters = novel?.chapters.orEmpty()
            NovelSearch(chapters.size) { index ->
                runCatching { File(folder, chapters[index].path).takeIf { it.isFile }?.let { TextDecoding.decode(it.readBytes()) } }.getOrNull()
            }
        }
        LaunchedEffect(search, searchWords) {
            // Each new letter cancels the search of the letters before it.
            delay(300)
            found = withContext(Dispatchers.IO) { search.find(searchWords) { ensureActive() } }
        }
        ModalBottomSheet(onDismissRequest = { showSearch = false }, containerColor = palette.surface) {
            Column(Modifier.padding(horizontal = Gutter).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = searchWords, onValueChange = { searchWords = it }, singleLine = true, placeholder = { Text("Words in the book") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) }, modifier = Modifier.fillMaxWidth(),
                )
                if (found.missing > 0) {
                    Text(
                        if (found.missing == 1) "1 chapter is not on the device, so the search does not read it."
                        else "${found.missing} chapters are not on the device, so the search does not read them.",
                        style = MaterialTheme.typography.bodySmall, color = palette.textSecondary,
                    )
                }
                LazyColumn(Modifier.heightIn(max = 480.dp)) {
                    items(found.results) { result ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                showSearch = false
                                go(result.chapter, ChapterPlace(words = result.words, start = result.start))
                            }.padding(vertical = 10.dp),
                        ) {
                            Text(novel?.chapters?.getOrNull(result.chapter)?.title ?: "Chapter ${result.chapter + 1}", style = MaterialTheme.typography.titleSmall)
                            Text(result.snippet, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    if (showMarks) {
        val chapters = novel?.chapters.orEmpty()
        fun title(index: Int) = chapters.getOrNull(index)?.title ?: "Chapter ${index + 1}"
        ModalBottomSheet(onDismissRequest = { showMarks = false }, containerColor = palette.surface) {
            Column(Modifier.padding(horizontal = Gutter).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    scope.launch {
                        val words = control.visibleText()
                        model.change { it.copy(marks = it.marks + BookMark.at(bookId, chapter, place, words.ifEmpty { title(chapter) }, BookMark.Kind.Bookmark)) }
                    }
                }) {
                    Icon(Icons.Filled.Bookmark, contentDescription = null, tint = palette.accent)
                    Text("Add a bookmark here", color = palette.accent, modifier = Modifier.padding(start = 8.dp))
                }
                Text("Select words in the chapter and choose Highlight to keep them.", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                val marks = library.marks(bookId)
                if (marks.isNotEmpty()) Text("In this book", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                LazyColumn(Modifier.heightIn(max = 480.dp)) {
                    items(marks, key = { it.id }) { mark ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                showMarks = false
                                go(mark.chapter, ChapterPlace(mark.position, mark.text.takeIf { mark.kind == BookMark.Kind.Highlight }, start = mark.start))
                            }.padding(vertical = 8.dp).semantics(mergeDescendants = true) {
                                contentDescription = tr((if (mark.kind == BookMark.Kind.Highlight) "Highlight: " else "Bookmark: ") + mark.text)
                            },
                        ) {
                            Icon(if (mark.kind == BookMark.Kind.Highlight) Icons.Outlined.BorderColor else Icons.Filled.Bookmark, contentDescription = null, tint = palette.accent)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(mark.text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text(title(mark.chapter), style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                            }
                            IconButton(onClick = {
                                model.change { it.copy(marks = it.marks.filterNot { m -> m.id == mark.id }) }
                                showSavedMarks()
                            }) { Icon(Icons.Outlined.Close, contentDescription = tr("Remove the mark"), tint = palette.textSecondary) }
                        }
                    }
                }
            }
        }
    }
    if (showStyle) {
        ModalBottomSheet(onDismissRequest = { showStyle = false }, containerColor = palette.surface) {
            StyleSheet(prefs.text) { style -> settings.update { it.copy(text = style) } }
        }
    }
}

private fun Color.hex() = "#%06X".format(toArgb() and 0xFFFFFF)

/**
 * One chapter of a novel in a web view. The scripts of the book do not run: each file comes with a
 * Content Security Policy that blocks them. A frame of another site does not have this policy, so no frame loads.
 * The scripts of the app run with evaluateJavascript:
 * they apply the style, keep the place, and report taps. [page] is the number of the page, so that a new number loads
 * the chapter again, and each report names its page. Only a chapter of a source is [online]: its images can be on a
 * server. A book from a file has all its files, so the page asks no server.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ChapterView(
    folder: File, online: Boolean, path: String, page: Int, css: String, start: ChapterPlace, eInk: Boolean, background: Color,
    onPosition: (page: Int, Double) -> Unit, onTap: () -> Unit, onLink: (path: String, element: String?) -> Unit, onEnd: (page: Int, forward: Boolean) -> Unit,
    control: ChapterControl, onLoaded: (page: Int) -> Unit, onHighlight: (ChapterPlace) -> Unit,
) {
    val highlight by rememberUpdatedState(onHighlight)
    val loaded by rememberUpdatedState(onLoaded)
    val context = LocalContext.current
    val position by rememberUpdatedState(onPosition)
    val tap by rememberUpdatedState(onTap)
    val link by rememberUpdatedState(onLink)
    val end by rememberUpdatedState(onEnd)
    val currentCss by rememberUpdatedState(css)
    val currentStart by rememberUpdatedState(start)
    val currentEInk by rememberUpdatedState(eInk)
    val currentPath by rememberUpdatedState(path)
    val root = remember(folder) { folder.canonicalFile }
    var view by remember { mutableStateOf<WebView?>(null) }
    // The page that is at its place. A key before that does nothing.
    val shown = remember { intArrayOf(-1) }

    fun style(web: WebView, keepPlace: Boolean) {
        val go = if (keepPlace) "" else "window.moekoma.go(${currentStart.json()});"
        web.evaluateJavascript("window.moekoma.applyStyle(${JSONObject.quote(currentCss + ChapterControl.CSS)}); $go") {
            web.alpha = 1f
            if (keepPlace) return@evaluateJavascript
            shown[0] = web.tag as Int
            loaded(shown[0])
            // The page reports no place before it is at its place.
            web.evaluateJavascript(script(shown[0]), null)
        }
    }

    /** Moves one screen. At the end of a chapter, it goes to the next chapter. */
    fun screen(web: WebView, forward: Boolean) {
        val page = shown[0]
        if (page != web.tag) return
        web.evaluateJavascript("window.moekoma.screen($forward, '${if (currentEInk) "instant" else "smooth"}')") { moved ->
            if (moved == "false") end(page, forward)
        }
    }

    DisposableEffect(Unit) {
        val handler: (Boolean) -> Unit = { forward -> view?.let { screen(it, forward) } }
        VolumeKeys.handler = handler
        onDispose { if (VolumeKeys.handler === handler) VolumeKeys.handler = null }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            ChapterWebView(context).apply {
                this.onHighlight = { place -> highlight(place) }
                setBackgroundColor(background.toArgb())
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.textZoom = 100
                isVerticalScrollBarEnabled = false
                addJavascriptInterface(object {
                    @JavascriptInterface fun position(page: Int, value: Double) {
                        post { position(page, value) }
                    }
                    @JavascriptInterface fun tap(y: Double) {
                        post {
                            when {
                                currentEInk && y > 0.7 -> screen(this@apply, true)
                                currentEInk && y < 0.3 -> screen(this@apply, false)
                                else -> tap()
                            }
                        }
                    }
                }, "MoekomaReader")
                webViewClient = object : SafeWebViewClient() {
                    // The font of the app is a plain TTF file in res/font, so it opens as a raw resource.
                    @SuppressLint("ResourceType")
                    override fun shouldInterceptRequest(web: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url
                        if (url.host != BOOK_HOST) {
                            val web = url.scheme == "http" || url.scheme == "https"
                            return if (online || !web) null else WebResourceResponse("text/plain", "utf-8", 403, "Not in the book", emptyMap(), null)
                        }
                        if (url.path == "/__app/karla.ttf") {
                            return WebResourceResponse("font/ttf", null, context.resources.openRawResource(R.font.karla))
                        }
                        val file = File(root, url.path ?: "").canonicalFile
                        // A link can point out of the folder of the book. The app never serves such a file.
                        if (!file.path.startsWith(root.path + File.separator) || !file.isFile) return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), null)
                        val headers = mapOf("Content-Security-Policy" to "script-src 'none'; object-src 'none'; frame-src 'none'")
                        return WebResourceResponse(mime(file.name), null, 200, "OK", headers, file.inputStream())
                    }

                    override fun onPageFinished(web: WebView, url: String) {
                        // The end of an older page can come after the start of the next one.
                        if (File(root, Uri.parse(url).path ?: "").canonicalPath != File(root, currentPath).canonicalPath) return
                        web.evaluateJavascript(ChapterControl.SCRIPT, null)
                        style(web, keepPlace = false)
                    }

                    override fun shouldOverrideUrlLoading(web: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        if (url.host == BOOK_HOST) {
                            link(File(root, url.path ?: "").canonicalPath, url.fragment)
                        } else if (request.hasGesture() && (url.scheme == "http" || url.scheme == "https")) {
                            // A page can also go to an address with no tap of the user.
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url)) }
                        }
                        return true
                    }
                }
                view = this
                control.view = this
            }
        },
        update = { web ->
            if (web.tag != page) {
                web.tag = page
                web.alpha = 0f
                web.setBackgroundColor(background.toArgb())
                web.loadUrl("https://$BOOK_HOST/" + path.split('/').joinToString("/") { Uri.encode(it) })
            } else if (web.getTag(R.id.moekoma_css) != css && page == shown[0]) {
                style(web, keepPlace = true)
            }
            web.setTag(R.id.moekoma_css, css)
        },
        onRelease = { web ->
            if (control.view === web) control.view = null
            web.destroy()
        },
    )
}

/** Reports the place on each scroll, and each tap that is not on a link. [page] is the number of the page. */
private fun script(page: Int) = """
    (function () {
      if (window.moekomaReady) return;
      window.moekomaReady = true;
      let viewport = document.querySelector('meta[name=viewport]');
      if (!viewport) { viewport = document.createElement('meta'); viewport.name = 'viewport'; (document.head || document.documentElement).appendChild(viewport); }
      viewport.content = 'width=device-width, initial-scale=1';
      let timer = null;
      window.addEventListener('scroll', function () {
        if (timer) return;
        timer = setTimeout(function () { timer = null; MoekomaReader.position($page, window.moekoma.place()); }, 250);
      }, { passive: true });
      document.addEventListener('click', function (event) {
        if (event.target.closest('a')) return;
        MoekomaReader.tap(event.clientY / window.innerHeight);
      });
      MoekomaReader.position($page, window.moekoma.place());
    })();
""".trimIndent()

private fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "xhtml", "xht" -> "application/xhtml+xml"
    "html", "htm" -> "text/html"
    "css" -> "text/css"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "svg" -> "image/svg+xml"
    "ttf" -> "font/ttf"
    "otf" -> "font/otf"
    "woff" -> "font/woff"
    "woff2" -> "font/woff2"
    else -> "application/octet-stream"
}

@Composable
private fun NovelChrome(
    title: String, chapterTitle: String, chapter: Int, count: Int, progress: Double,
    onClose: () -> Unit, onChapters: () -> Unit, onStyle: () -> Unit, onSearch: () -> Unit, onMarks: () -> Unit, onPrevious: () -> Unit, onNext: () -> Unit,
    speaking: Boolean, sentence: Int, sentences: Int, onSpeech: () -> Unit,
) {
    val palette = LocalPalette.current
    val barColor = palette.surface
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().background(barColor).statusBarsPadding().padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = tr("Close")) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(chapterTitle, style = MaterialTheme.typography.labelSmall, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = onSpeech,
                modifier = Modifier.semantics { if (speaking) stateDescription = tr("Sentence ${sentence + 1} of $sentences") },
            ) {
                Icon(if (speaking) Icons.Outlined.StopCircle else Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = tr(if (speaking) "Stop reading aloud" else "Read aloud"))
            }
            IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, contentDescription = tr("Search the book")) }
            IconButton(onClick = onMarks) { Icon(Icons.Outlined.BookmarkBorder, contentDescription = tr("Marks")) }
            IconButton(onClick = onChapters) { Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, contentDescription = tr("Chapters")) }
            IconButton(onClick = onStyle) { Icon(Icons.Outlined.FormatSize, contentDescription = tr("Text settings")) }
        }
        Box(Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().background(barColor).navigationBarsPadding().padding(horizontal = Gutter, vertical = 6.dp),
        ) {
            IconButton(onClick = onPrevious, enabled = chapter > 0) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = tr("Previous chapter")) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ProgressLine(progress)
                Text("Chapter ${chapter + 1} of $count", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
            }
            IconButton(onClick = onNext, enabled = chapter + 1 < count) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = tr("Next chapter")) }
        }
    }
}

/** The chapters, or the chapters whose title or number has the text of the search. */
@Composable
private fun ChapterList(chapters: List<Novel.Chapter>, current: Int, onChoose: (Int) -> Unit) {
    val palette = LocalPalette.current
    var query by remember { mutableStateOf("") }
    val shown = chapters.withIndex().filter { (index, item) ->
        val text = query.trim()
        text.isEmpty() || (index + 1).toString() == text || (item.title ?: "").contains(text, ignoreCase = true)
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(current - 3, 0))
    Column(Modifier.padding(horizontal = Gutter)) {
        Text("Chapters", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text("Title or number") },
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = palette.accent, cursorColor = palette.accent),
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        )
        LazyColumn(state = list, modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            items(shown, key = { it.index }) { (index, item) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onChoose(index) }.padding(vertical = 8.dp),
                ) {
                    Text(
                        item.title ?: "Chapter ${index + 1}", style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (index == current) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f),
                    )
                    if (index == current) Icon(Icons.Filled.Bookmark, contentDescription = tr("Now"), tint = palette.accent)
                }
            }
        }
    }
}

/** The font, the size, the line spacing, the margins, and justified text. */
@Composable
private fun StyleSheet(style: TextStyle, onChange: (TextStyle) -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.padding(horizontal = Gutter).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Text", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextStyle.Family.entries.forEach { family ->
                FilterChip(
                    selected = style.family == family, onClick = { onChange(style.copy(family = family)) }, label = { Text(family.label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.accent, selectedLabelColor = palette.onAccent),
                )
            }
        }
        Stepper("Size", style.size.toString(), { onChange(style.copy(size = (style.size - 1).coerceAtLeast(12))) }, { onChange(style.copy(size = (style.size + 1).coerceAtMost(34))) })
        Stepper(
            "Line spacing", "%.1f".format(style.lineHeight),
            { onChange(style.copy(lineHeight = ((style.lineHeight * 10).toInt() - 1).coerceAtLeast(12) / 10f)) },
            { onChange(style.copy(lineHeight = ((style.lineHeight * 10).toInt() + 1).coerceAtMost(22) / 10f)) },
        )
        Stepper("Margins", style.margin.toString(), { onChange(style.copy(margin = (style.margin - 4).coerceAtLeast(8))) }, { onChange(style.copy(margin = (style.margin + 4).coerceAtMost(56))) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Justify the text", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(
                checked = style.justify, onCheckedChange = { onChange(style.copy(justify = it)) },
                colors = SwitchDefaults.colors(checkedTrackColor = palette.accent, checkedThumbColor = palette.onAccent),
            )
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onLess) { Icon(Icons.Outlined.Remove, contentDescription = tr("Less $label")) }
        Text(value, style = MaterialTheme.typography.titleSmall)
        IconButton(onClick = onMore) { Icon(Icons.Outlined.Add, contentDescription = tr("More $label")) }
    }
}
