package io.github.stivengjekaj.moekoma

import android.app.Application
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SharedFilesTest {
    private val one = Uri.parse("content://files/1")
    private val two = Uri.parse("content://files/2")

    @Test
    fun readsTheFilesThatAnotherAppGives() {
        assertEquals(listOf(one), sharedFiles(Intent(Intent.ACTION_VIEW, one)))
        assertEquals(listOf(one), sharedFiles(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, one)))
        val several = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(one, two))
        assertEquals(listOf(one, two), sharedFiles(several))
        assertEquals(emptyList<Uri>(), sharedFiles(Intent(Intent.ACTION_MAIN)))
        assertEquals(emptyList<Uri>(), sharedFiles(null))
    }

    @Test
    fun doesNotReadAnOldIntentFromTheRecentApps() {
        val old = Intent(Intent.ACTION_VIEW, one).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertEquals(emptyList<Uri>(), sharedFiles(old))
    }
}
