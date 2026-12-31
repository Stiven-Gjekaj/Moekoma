package io.github.stivengjekaj.moekoma

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.stivengjekaj.moekoma.core.AidokuDefaults
import io.github.stivengjekaj.moekoma.core.PaperbackState
import io.github.stivengjekaj.moekoma.core.SourceSecrets
import io.github.stivengjekaj.moekoma.data.Secrets
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Base64

/** Moves the sign-in in the file of an older version into the key store of the device. */
@RunWith(AndroidJUnit4::class)
class SecretsDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "source.device-test"
    private val file = File(context.cacheDir, "secrets-device-test.json")
    private val disk = File(context.dataDir, "shared_prefs/secrets.xml")

    /** Each call makes new secrets, as a new start of the app does. */
    private fun secrets(): SourceSecrets = Secrets(context).let { store -> SourceSecrets({ store.secret(name) }, { store.setSecret(name, it) }) }

    @After fun clean() {
        Secrets(context).setSecret(name, null)
        file.delete()
    }

    @Test fun theSignInOfAnAidokuSourceMovesIntoTheKeyStore() {
        val password = "\u0003tea".toByteArray()
        val old = Base64.getEncoder().encodeToString(password)
        file.writeText("""{"login.password":"$old"}""")
        assertArrayEquals(password, AidokuDefaults(file, emptyMap(), secrets())["login.password"])
        assertFalse(old in file.readText())
        assertTrue(name in disk.readText())
        assertFalse(old in disk.readText())
        val next = AidokuDefaults(file, emptyMap(), secrets())
        assertArrayEquals(password, next["login.password"])
        next["login.password"] = null
        assertNull(AidokuDefaults(file, emptyMap(), secrets())["login.password"])
        assertFalse(name in disk.readText())
    }

    @Test fun theSecureStateOfAPaperbackExtensionMovesIntoTheKeyStore() {
        file.writeText("""{"plain":{"page":"2"},"secure":{"token":"\"tea\""}}""")
        assertEquals("\"tea\"", PaperbackState(file, secrets()).get("token", true))
        assertFalse("tea" in file.readText())
        assertTrue(name in disk.readText())
        val next = PaperbackState(file, secrets())
        assertEquals("\"tea\"", next.get("token", true))
        assertEquals("2", next.get("page", false))
    }
}
