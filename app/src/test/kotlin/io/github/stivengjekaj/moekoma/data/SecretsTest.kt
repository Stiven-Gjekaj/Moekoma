package io.github.stivengjekaj.moekoma.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.security.Security
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SecretsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Before fun addKeyStore() { Security.addProvider(FakeKeyStore()) }

    @After fun removeKeyStore() = Security.removeProvider("AndroidKeyStore")

    @Test fun aSecretStaysUntilTheAppRemovesIt() {
        Secrets(context).setSecret("source.a", "tea")
        assertEquals("tea", Secrets(context).secret("source.a"))
        Secrets(context).setSecret("source.a", null)
        assertNull(Secrets(context).secret("source.a"))
    }

    /** A sign-in leaves its old file when the app keeps the secret. So a secret that is only in memory must be a fault. */
    @Test fun aSecretThatTheDiskRefusesIsAFault() {
        val secrets = Secrets(context)
        val folder = File(context.dataDir, "shared_prefs")
        folder.deleteRecursively()
        folder.writeText("not a folder")
        assertThrows(IOException::class.java) { secrets.setSecret("source.a", "tea") }
        secrets.setSecret("source.a", null)
        val source = UUID.randomUUID()
        assertThrows(IOException::class.java) { secrets.setPassword(source, "tea") }
    }
}
