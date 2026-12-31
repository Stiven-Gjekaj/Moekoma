package io.github.stivengjekaj.moekoma.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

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
