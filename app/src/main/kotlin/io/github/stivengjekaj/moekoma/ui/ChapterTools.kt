package io.github.stivengjekaj.moekoma.ui

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/** A place in a chapter. The page goes to the words, else to the element, and else to the part. With no part, the page then stays where it is. */
data class ChapterPlace(
    /** The part of the chapter before the screen, from 0 to 1. */
    val part: Double? = null,
    val words: String? = null,
    /** The ID or the name of an element, such as a note. */
    val element: String? = null,
    /**
     * The number of the UTF-16 units of the chapter before the words, with no white space. The page goes to the words
     * that are nearest to it. With null, it goes to the first ones.
     */
    val start: Int? = null,
) {
    fun json(): String = JSONObject().putOpt("part", part).putOpt("words", words).putOpt("element", element).putOpt("start", start).toString()
}

/**
 * The calls of the novel reader to the page of a chapter: the sentences for the speech, the search, and the marks, as
 * in Asabunko. A sentence and a mark are ranges of the text of the page, and the CSS Custom Highlight API shows them
 * with no change of the page.
 */
class ChapterControl {
    var view: WebView? = null

    /** The result of a script as JSON, or null with no page. */
    private suspend fun call(script: String): String? {
        val web = view ?: return null
        return suspendCancellableCoroutine { done -> web.evaluateJavascript("(function () { $script })()") { done.resume(it) } }
    }

    suspend fun sentences(): List<String> {
        val json = call("return window.moekoma ? window.moekoma.sentences() : [];") ?: return emptyList()
        return runCatching { JSONArray(json).let { array -> List(array.length()) { array.getString(it) } } }.getOrDefault(emptyList())
    }

    suspend fun markSentence(index: Int) { call("window.moekoma && window.moekoma.markSentence($index); return true;") }

    suspend fun clearSentence() { call("window.moekoma && window.moekoma.clear('moekoma-speech'); return true;") }

    suspend fun go(place: ChapterPlace) { call("window.moekoma && window.moekoma.go(${place.json()}); return true;") }

    suspend fun showMarks(places: List<ChapterPlace>) {
        call("window.moekoma && window.moekoma.marks([${places.joinToString(",") { it.json() }}]); return true;")
    }

    /** The first words at the top of the screen, for the title of a bookmark. */
    suspend fun visibleText(): String = text(call("return window.moekoma ? window.moekoma.visible() : '';")).orEmpty()

    /** A JSON string as text. */
    private fun text(json: String?): String? = json?.let { runCatching { JSONArray("[$it]").getString(0) }.getOrNull() }

    companion object {
        /** The scripts of the page. */
        val SCRIPT = """
            (function () {
              if (window.moekoma) return;
              function textNodes() {
                const walker = document.createTreeWalker(document.body || document.documentElement, NodeFilter.SHOW_TEXT, {
                  acceptNode: (node) => node.nodeValue.trim() && !node.parentElement.closest('script, style') ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_REJECT });
                const list = [];
                while (walker.nextNode()) list.push(walker.currentNode);
                return list;
              }
              // All the text of the page in one string, with the start of each text node in it.
              function flat() {
                const nodes = textNodes(); const starts = []; let text = '';
                for (const node of nodes) { starts.push(text.length); text += node.nodeValue; }
                return { nodes, starts, text };
              }
              function locate(f, offset) {
                let low = 0, high = f.nodes.length - 1;
                while (low < high) { const mid = (low + high + 1) >> 1; if (f.starts[mid] <= offset) low = mid; else high = mid - 1; }
                return { node: f.nodes[low], offset: Math.min(offset - f.starts[low], f.nodes[low].nodeValue.length) };
              }
              function range(f, start, end) {
                const a = locate(f, start), b = locate(f, Math.max(end - 1, start));
                const r = document.createRange(); r.setStart(a.node, a.offset); r.setEnd(b.node, b.offset + 1); return r;
              }
              // The text with no white space and no soft hyphens, and the offset of each unit in the full text.
              // The words of two paragraphs have line breaks between them, and the text of the page can have none there.
              function dense(text) {
                let words = ''; const at = [];
                for (let i = 0; i < text.length; i++) if (!/[\s\u00ad]/.test(text[i])) { words += text[i]; at.push(i); }
                return { words, at };
              }
              // Small letters, with the same number of units.
              function small(text) {
                const all = text.toLowerCase();
                return all.length === text.length ? all : Array.from(text, (c) => c.toLowerCase().length === c.length ? c.toLowerCase() : c).join('');
              }
              function nearest(text, words, start) {
                let best = text.indexOf(words);
                for (let at = best; start != null && at >= 0; at = text.indexOf(words, at + 1)) if (Math.abs(at - start) < Math.abs(best - start)) best = at;
                return best;
              }
              // The range of the words in the page that are nearest to the start, or null. The same letters come before
              // large and small letters that are not the same.
              function seek(f, text, start) {
                const page = f.dense || (f.dense = dense(f.text)), words = dense(String(text)).words;
                if (!words) return null;
                let at = nearest(page.words, words, start);
                if (at < 0) at = nearest(small(page.words), small(words), start);
                return at < 0 ? null : range(f, page.at[at], page.at[at + words.length - 1] + 1);
              }
              // A chapter with vertical lines scrolls from side to side. With "vertical-rl" it starts at the right,
              // and its scroll goes from 0 down.
              function axis() {
                const mode = getComputedStyle(document.body || document.documentElement).writingMode, root = document.documentElement;
                return /^(vertical|sideways)/.test(mode)
                  ? { sideways: true, sign: mode.endsWith('-rl') ? -1 : 1, max: root.scrollWidth - window.innerWidth, at: Math.abs(window.scrollX) }
                  : { sideways: false, sign: 1, max: root.scrollHeight - window.innerHeight, at: window.scrollY };
              }
              // The part of the chapter before the screen, from 0 to 1.
              function part() { const a = axis(); return a.max > 0 ? Math.min(Math.max(a.at / a.max, 0), 1) : 0; }
              function goToPart(part) { const a = axis(), to = a.sign * part * Math.max(a.max, 0); window.scrollTo(a.sideways ? to : 0, a.sideways ? 0 : to); }
              function show(r) {
                const rect = r.getBoundingClientRect(), a = axis(), width = window.innerWidth;
                if (a.sideways) {
                  if (rect.left < 20 || rect.right > width - 20) window.scrollBy(a.sign < 0 ? rect.right - width * 2 / 3 : rect.left - width / 3, 0);
                } else if (rect.top < 60 || rect.bottom > window.innerHeight - 90) window.scrollBy(0, rect.top - window.innerHeight / 3);
              }
              let sentences = null;
              window.moekoma = {
                // The place for the library. A chapter that fits the screen is read.
                place() { return axis().max > 0 ? part() : 1; },
                // Goes to a ChapterPlace.
                go(place) {
                  const words = place.words && seek(flat(), place.words, place.start);
                  if (words) { CSS.highlights.set('moekoma-find', new Highlight(words)); show(words); return; }
                  const element = place.element && (document.getElementById(place.element) || document.getElementsByName(place.element)[0]);
                  if (element && element.getClientRects().length) { show(element); return; }
                  if (place.part != null) goToPart(place.part);
                },
                // Puts the style of the reader into the page. The text keeps its place.
                applyStyle(css) {
                  const old = part();
                  let style = document.getElementById('moekoma-style');
                  if (!style) { style = document.createElement('style'); style.id = 'moekoma-style'; (document.head || document.documentElement).appendChild(style); }
                  style.textContent = css;
                  goToPart(old);
                },
                // Moves one screen. It gives false at the end of the chapter in that direction.
                screen(forward, behavior) {
                  const a = axis();
                  if (forward ? this.place() >= 0.995 : part() <= 0.005) return false;
                  const by = (forward ? 0.9 : -0.9) * a.sign * (a.sideways ? window.innerWidth : window.innerHeight);
                  window.scrollBy({ left: a.sideways ? by : 0, top: a.sideways ? 0 : by, behavior });
                  return true;
                },
                sentences() {
                  const f = flat(); const list = [];
                  const pattern = /[^.!?。！？…]+[.!?。！？…]*["'”’」』)\]]*\s*/g;
                  let m;
                  while ((m = pattern.exec(f.text))) {
                    const words = m[0].trim();
                    if (words) list.push({ words, start: m.index, end: m.index + m[0].trimEnd().length });
                  }
                  sentences = { f, list };
                  return list.map((s) => s.words);
                },
                markSentence(index) {
                  if (!sentences || !sentences.list[index]) return;
                  const s = sentences.list[index]; const r = range(sentences.f, s.start, s.end);
                  CSS.highlights.set('moekoma-speech', new Highlight(r)); show(r);
                },
                clear(name) { CSS.highlights.delete(name); },
                // Shows the marks. Each one is a ChapterPlace.
                marks(list) {
                  const f = flat(); const h = new Highlight();
                  for (const mark of list) { const r = seek(f, mark.words, mark.start); if (r) h.add(r); }
                  CSS.highlights.set('moekoma-marks', h);
                },
                // The words that the user selected, as a ChapterPlace, or null.
                selection() {
                  const selection = window.getSelection(), words = String(selection || '').trim();
                  if (!words) return null;
                  const r = selection.getRangeAt(0); let before = '';
                  for (const node of textNodes()) {
                    if (node === r.startContainer) { before += node.nodeValue.slice(0, r.startOffset); break; }
                    if (r.comparePoint(node, 0) >= 0) break;
                    before += node.nodeValue;
                  }
                  return { words, start: dense(before).words.length, part: part() };
                },
                visible() {
                  for (const node of textNodes()) {
                    const r = document.createRange(); r.selectNodeContents(node); const rect = r.getBoundingClientRect(), a = axis();
                    if (a.sideways ? (a.sign < 0 ? rect.left < window.innerWidth : rect.right > 0) : rect.bottom > 60) return node.nodeValue.trim().slice(0, 80);
                  }
                  return '';
                },
              };
            })();
        """.trimIndent()

        /** The colors of the sentence of the speech, of the marks, and of a result of a search. */
        const val CSS = """
            ::highlight(moekoma-speech) { background-color: rgba(230, 170, 40, 0.35); }
            ::highlight(moekoma-marks) { background-color: rgba(255, 214, 10, 0.45); }
            ::highlight(moekoma-find) { background-color: rgba(60, 150, 255, 0.35); }
        """
    }
}

/** A web view of a chapter with "Highlight" in the menu of a selection. */
class ChapterWebView(context: Context) : WebView(context) {
    /** Gets the place of a highlight that the user made from a selection. */
    var onHighlight: ((ChapterPlace) -> Unit)? = null

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(withHighlight(callback), type)

    private fun withHighlight(callback: ActionMode.Callback) = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            val shown = callback.onCreateActionMode(mode, menu)
            menu.add(Menu.NONE, HIGHLIGHT, 0, tr("Highlight"))
            return shown
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = callback.onPrepareActionMode(mode, menu)

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != HIGHLIGHT) return callback.onActionItemClicked(mode, item)
            // The page reads the selection before the menu closes, because the close clears the selection.
            evaluateJavascript("window.moekoma && window.moekoma.selection()") { json ->
                val place = runCatching { JSONObject(json) }.getOrNull()
                mode.finish()
                if (place != null) onHighlight?.invoke(ChapterPlace(place.getDouble("part"), place.getString("words"), start = place.getInt("start")))
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = callback.onDestroyActionMode(mode)

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (callback is ActionMode.Callback2) callback.onGetContentRect(mode, view, outRect) else super.onGetContentRect(mode, view, outRect)
        }
    }

    private companion object {
        const val HIGHLIGHT = 0x6d6b
    }
}

/** Reads the sentences of a chapter aloud, one at a time, with the text to speech of Android. The reader shows the sentence that it reads. */
class Speaker(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    /** True when the device has no engine that starts. */
    private var failed = false
    private var waiting: List<String>? = null
    private var sentences: List<String> = emptyList()
    var speaking by mutableStateOf(false)
        private set
    var index by mutableIntStateOf(0)
        private set
    val count: Int get() = sentences.size
    var onSentence: (Int) -> Unit = {}
    var onEnd: () -> Unit = {}

    private val tts = TextToSpeech(context.applicationContext) { status ->
        main.post {
            ready = status == TextToSpeech.SUCCESS
            failed = !ready
            waiting?.let { waiting = null; if (ready) start(it) else speaking = false }
        }
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                main.post { if (speaking) { index = id.toInt(); onSentence(index) } }
            }

            override fun onDone(id: String) {
                main.post { if (speaking && id.toInt() == sentences.size - 1) { speaking = false; onEnd() } }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String) {
                main.post { speaking = false }
            }
        })
    }

    fun start(list: List<String>) {
        stop()
        sentences = list
        if (list.isEmpty()) { onEnd(); return }
        if (failed) return
        speaking = true
        // The engine starts after a moment. The first sentences wait for it.
        if (!ready) { waiting = list; return }
        list.forEachIndexed { i, sentence ->
            tts.speak(sentence, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, i.toString())
        }
    }

    fun stop() {
        speaking = false
        waiting = null
        if (ready) tts.stop()
    }

    fun shutdown() {
        stop()
        tts.shutdown()
    }
}
