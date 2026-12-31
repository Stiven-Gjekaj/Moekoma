package io.github.stivengjekaj.moekoma.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import java.util.UUID
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The key store of Android with one key in memory. The JVM has no such key store. */
private class FakeKeyStore : Provider("AndroidKeyStore", 1.0, "One key in memory") {
    init {
        put("KeyStore.AndroidKeyStore", Store::class.java.name)
        put("KeyGenerator.AES", Generator::class.java.name)
    }

    class Generator : KeyGeneratorSpi() {
        override fun engineInit(random: SecureRandom?) {}
        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {}
        override fun engineInit(size: Int, random: SecureRandom?) {}
        override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(16) { 7 }, "AES")
    }

    class Store : KeyStoreSpi() {
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = null
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) {}
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) {}
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) {}
        override fun engineDeleteEntry(alias: String?) {}
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineContainsAlias(alias: String?) = false
        override fun engineSize() = 0
        override fun engineIsKeyEntry(alias: String?) = false
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) {}
        override fun engineLoad(stream: InputStream?, password: CharArray?) {}
    }
}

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
        secrets.setPassword(source, "tea")
        assertEquals("tea", secrets.password(source))
    }
}
