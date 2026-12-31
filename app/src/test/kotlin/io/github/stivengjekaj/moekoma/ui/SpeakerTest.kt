package io.github.stivengjekaj.moekoma.ui

import android.app.Application
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech

/** The speech of a novel, with an engine whose answer the test gives. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SpeakerTest {
    private val speaker = Speaker(ApplicationProvider.getApplicationContext())

    private fun answer(status: Int) {
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(status)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun waitsForTheEngine() {
        speaker.start(listOf("One."))
        assertTrue(speaker.speaking)
        answer(TextToSpeech.SUCCESS)
        assertEquals(listOf("One."), shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).spokenTextList)
    }

    /** A device can have no engine. Then no answer comes a second time. */
    @Test fun doesNotSpeakWhenTheEngineDidNotStart() {
        answer(TextToSpeech.ERROR)
        speaker.start(listOf("One."))
        assertFalse(speaker.speaking)
    }
}
