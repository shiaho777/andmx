package com.andmx.workspace

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.andmx.settings.AesGcmCredentialCipher
import com.andmx.settings.CredentialKeySource
import com.andmx.settings.CredentialStorageException
import javax.crypto.KeyGenerator
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SshCredentialsTest {
    @Test fun legacyCopiesMigrateOnceAndRemovalClearsSecrets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val keys = object : CredentialKeySource {
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            var ready = false
            override fun encryptionKey() = if (ready) key else throw CredentialStorageException()
            override fun decryptionKey() = encryptionKey()
        }
        val vault = SshCredentials(context, AesGcmCredentialCipher(keys))
        val spec = RemoteWorkspaceSpec(host = "fixture", password = "fixture-password", passphrase = "fixture-passphrase")
        val remote = context.getSharedPreferences("andmx_remote_workspace", Context.MODE_PRIVATE)
        val active = context.getSharedPreferences("andmx_project", Context.MODE_PRIVATE)
        remote.edit().putString("profiles_json", Json.encodeToString(listOf(spec))).commit()
        active.edit().putString("remote_spec_json", Json.encodeToString(spec)).commit()
        assertThrows(CredentialStorageException::class.java) { vault.migrate() }
        assertTrue(remote.all.toString().contains(spec.password))
        keys.ready = true
        vault.migrate()
        val saved = remote.all.toMap()
        vault.migrate()
        assertEquals(saved, remote.all)
        for (copy in listOf(remote.all, active.all)) {
            assertFalse(copy.toString().contains(spec.password))
            assertFalse(copy.toString().contains(spec.passphrase))
        }
        val clean = spec.copy(password = "", passphrase = "")
        assertEquals(spec, vault.restore(clean))
        keys.ready = false
        assertThrows(CredentialStorageException::class.java) { vault.restore(clean) }
        assertEquals(saved, remote.all)
        keys.ready = true
        vault.remove(spec.id)
        assertEquals(clean, vault.restore(clean))
    }
}
