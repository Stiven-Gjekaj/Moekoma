package io.github.stivengjekaj.moekoma.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceSecretsTest {
    /** A device can fail to open a secret one time, such as when its key store is busy. */
    @Test fun aSecretThatTheDeviceCannotReadAtFirstStays() {
        var value: String? = """{"password":"tea"}"""
        var busy = true
        val secrets = SourceSecrets({ value.takeIf { !busy } }, { value = it })
        val values = SecretValues(secrets, emptyMap())
        assertNull(values["password"])
        busy = false
        values["session"] = "1"
        assertEquals(mapOf("password" to "tea", "session" to "1"), SecretValues(secrets, emptyMap()).all)
        values["password"] = null
        assertEquals(mapOf("session" to "1"), SecretValues(secrets, emptyMap()).all)
    }

    @Test fun aSecretThatTheSourceRemovesDoesNotComeBackFromALateRead() {
        var value: String? = """{"password":"tea","session":"1"}"""
        var busy = true
        val secrets = SourceSecrets({ value.takeIf { !busy } }, { value = it })
        val values = SecretValues(secrets, emptyMap())
        busy = false
        values["password"] = null
        assertEquals(mapOf("session" to "1"), SecretValues(secrets, emptyMap()).all)
    }
}
