package com.andmx.workspace

import android.content.Context
import com.andmx.settings.AesGcmCredentialCipher
import com.andmx.settings.AndroidKeystoreCredentialKeys
import com.andmx.settings.CredentialCipher
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class SshCredentials(
    context: Context,
    private val cipher: CredentialCipher = AesGcmCredentialCipher(AndroidKeystoreCredentialKeys()),
) {
    private val prefs = context.getSharedPreferences("andmx_remote_workspace", Context.MODE_PRIVATE)
    private val projects = context.getSharedPreferences("andmx_project", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private fun RemoteWorkspaceSpec.redacted() = copy(password = "", passphrase = "")

    fun protect(spec: RemoteWorkspaceSpec): RemoteWorkspaceSpec = synchronized(lock) {
        val key = "ssh:${spec.id}"
        val edit = prefs.edit()
        for ((field, value) in listOf("password" to spec.password, "passphrase" to spec.passphrase)) {
            val name = "$key:$field"
            if (value.isEmpty()) edit.remove(name)
            else {
                val encrypted = cipher.encrypt(value, name)
                check(cipher.decrypt(encrypted, name) == value)
                edit.putString(name, encrypted)
            }
        }
        check(edit.commit()) { "SSH 凭据保存失败" }
        spec.redacted()
    }

    fun restore(spec: RemoteWorkspaceSpec): RemoteWorkspaceSpec = synchronized(lock) {
        fun read(field: String): String {
            val name = "ssh:${spec.id}:$field"
            return prefs.getString(name, null)?.let { cipher.decrypt(it, name) }.orEmpty()
        }
        spec.copy(password = read("password"), passphrase = read("passphrase"))
    }

    fun remove(id: String) = synchronized(lock) {
        check(prefs.edit().remove("ssh:$id:password").remove("ssh:$id:passphrase").commit())
    }

    fun migrate() = synchronized(lock) {
        val list = prefs.getString("profiles_json", null)?.let { json.decodeFromString<List<RemoteWorkspaceSpec>>(it) }.orEmpty()
        val selected = projects.getString("remote_spec_json", null)?.let { json.decodeFromString<RemoteWorkspaceSpec>(it) }
        if (list.any { it != it.redacted() }) {
            val clean = list.map { if (it != it.redacted()) protect(it) else it }
            check(prefs.edit().putString("profiles_json", json.encodeToString(clean)).commit())
        }
        if (selected != null && selected != selected.redacted()) {
            if (list.none { it.id == selected.id }) protect(selected)
            check(projects.edit().putString("remote_spec_json", json.encodeToString(selected.redacted())).commit())
        }
    }

    private companion object {
        val lock = Any()
    }
}
