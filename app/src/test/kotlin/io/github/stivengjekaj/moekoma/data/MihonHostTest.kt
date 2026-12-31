package io.github.stivengjekaj.moekoma.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.stivengjekaj.moekoma.core.SourceInfo
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** The files of the Mihon extensions. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class MihonHostTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val folder = File(context.filesDir, "Mihon")
    private val asked = mutableListOf<String>()
    private val host = MihonHost(context, OkHttpClient.Builder().addInterceptor { asked += it.request().url.toString(); throw IOException("no network") }.build())

    private fun info(code: String) = SourceInfo("9", "Tea", "en", "1.4.1", code = code, novels = false)

    @Before fun makeFolder() {
        folder.mkdirs()
    }

    @Test fun twoRepositoriesWithTheSameFileNameEachDownloadTheirApk() {
        File(folder, "tea-v1.4.1.apk").writeText("the APK of the first repository")
        runCatching { runBlocking { host.install(info("https://second.test/apk/tea-v1.4.1.apk"), "key") } }
        assertEquals(listOf("https://second.test/apk/tea-v1.4.1.apk"), asked)
    }

    @Test fun anApkOfAnOlderVersionOfTheAppStaysInUseUntilItsLastSourceGoes() {
        val old = File(folder, "tea-v1.4.1.apk").apply { writeText("an APK") }
        val source = info("https://first.test/apk/tea-v1.4.1.apk")
        host.uninstall(source, others = listOf(source.copy(id = "10")))
        assertTrue(old.exists())
        host.uninstall(source, others = emptyList())
        assertFalse(old.exists())
    }
}
