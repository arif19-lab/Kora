package com.example.kora.core

import com.example.kora.core.device.CredentialKind
import com.example.kora.core.device.DeviceAccessStore
import com.example.kora.core.device.DeviceCredential
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import java.io.File

data class DeviceAccessConfig(
    val enabled: Boolean = false,
    val localEnabled: Boolean = false,
    val kind: CredentialKind? = null,
    val blocked: Boolean = false,
)

class DeviceAccessSettings(private val dir: File, private val cipher: KeyCipher) : DeviceAccessStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutable = MutableStateFlow(runCatching { read()?.let(::configOf) }.getOrNull() ?: DeviceAccessConfig())
    val config: StateFlow<DeviceAccessConfig> = mutable.asStateFlow()

    override val enabled: Boolean get() = config.value.enabled
    override val localEnabled: Boolean get() = config.value.localEnabled
    override val credentialConfigured: Boolean get() = config.value.kind != null
    override val attemptBlocked: Boolean get() = config.value.blocked

    @Synchronized
    fun setEnabled(on: Boolean) {
        val curr = config.value
        update(curr.copy(enabled = on))
    }

    @Synchronized
    fun setLocalEnabled(on: Boolean) {
        val curr = config.value
        update(curr.copy(localEnabled = on))
    }

    @Synchronized
    override fun credential(): DeviceCredential? {
        val curr = config.value
        val kind = curr.kind ?: return null
        val encrypted = readEncryptedCredential() ?: return null
        val decrypted = runCatching { cipher.decrypt(encrypted) }.getOrNull() ?: return null
        val chars = CharArray(decrypted.size) { decrypted[it].toInt().toChar() }
        decrypted.fill(0)
        return DeviceCredential(kind, chars)
    }

    @Synchronized
    fun setCredential(kind: CredentialKind, value: String) {
        val bytes = value.toByteArray()
        val encrypted = cipher.encrypt(bytes)
        bytes.fill(0)
        saveEncryptedCredential(encrypted)
        update(config.value.copy(kind = kind, blocked = false))
    }

    @Synchronized
    fun clearCredential() {
        deleteCredentialFile()
        update(config.value.copy(kind = null, blocked = false))
    }

    @Synchronized
    override fun beginAttempt(credential: DeviceCredential): Boolean {
        if (!enabled) return false
        update(config.value.copy(blocked = true))
        return true
    }

    @Synchronized
    override fun beginLocalAttempt(): Boolean {
        if (!localEnabled) return false
        update(config.value.copy(blocked = true))
        return true
    }

    @Synchronized
    override fun completeAttempt(credential: DeviceCredential) {
        update(config.value.copy(blocked = false))
    }

    private fun configOf(o: JsonObject): DeviceAccessConfig {
        val kind = (o["kind"] as? JsonPrimitive)?.content?.let { k ->
            runCatching { CredentialKind.valueOf(k) }.getOrNull()
        }
        return DeviceAccessConfig(
            enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull == true,
            localEnabled = (o["localEnabled"] as? JsonPrimitive)?.booleanOrNull == true,
            kind = kind,
            blocked = (o["blocked"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    private fun update(config: DeviceAccessConfig) {
        val file = File(dir, "device_access.json")
        val obj = buildJsonObject {
            put("enabled", JsonPrimitive(config.enabled))
            put("localEnabled", JsonPrimitive(config.localEnabled))
            config.kind?.let { put("kind", JsonPrimitive(it.name)) }
            put("blocked", JsonPrimitive(config.blocked))
        }
        dir.mkdirs()
        file.writeText(json.encodeToString(JsonObject.serializer(), obj))
        mutable.value = config
    }

    private fun read(): JsonObject? {
        val file = File(dir, "device_access.json")
        if (!file.exists()) return null
        return json.decodeFromString(JsonObject.serializer(), file.readText())
    }

    private fun readEncryptedCredential(): ByteArray? {
        val file = File(dir, "device_credential.bin")
        if (!file.exists()) return null
        return file.readBytes()
    }

    private fun saveEncryptedCredential(encrypted: ByteArray) {
        dir.mkdirs()
        File(dir, "device_credential.bin").writeBytes(encrypted)
    }

    private fun deleteCredentialFile() {
        File(dir, "device_credential.bin").delete()
    }
}
