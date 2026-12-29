package com.phoneai.convo.config

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.*

/** Only references leave encrypted storage; no credential values in audit data. */
internal class CredentialVault(context: Context) {
    private val prefs = context.getSharedPreferences("phoneai_credentials", Context.MODE_PRIVATE)

    private fun key(): SecretKey =
        synchronized(lock) {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)
                ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                    .apply {
                        init(
                            KeyGenParameterSpec.Builder(
                                    ALIAS,
                                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                                )
                                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                                .build()
                        )
                    }
                    .generateKey()
        }

    fun store(value: String): String {
        if (value.isEmpty()) return ""
        require(!value.startsWith(PREFIX)) { "Credential references cannot be supplied as values" }
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val ref = PREFIX + UUID.randomUUID()
        val encoded =
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
                ":" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(prefs.edit().putString(ref, encoded).commit()) { "Credential save failed" }
        check(resolve(ref) == value) { "Credential readback failed" }
        return ref
    }

    fun resolve(value: String): String {
        if (!value.startsWith(PREFIX)) return value
        // Android backup can restore preferences without the hardware-backed key.
        // Treat that credential as unconfigured, rather than crashing app startup.
        return runCatching {
                val encoded = prefs.getString(value, null) ?: return@runCatching ""
                val pieces = encoded.split(':', limit = 2)
                val cipher =
                    Cipher.getInstance("AES/GCM/NoPadding").apply {
                        init(
                            Cipher.DECRYPT_MODE,
                            key(),
                            GCMParameterSpec(128, Base64.decode(pieces[0], Base64.NO_WRAP)),
                        )
                    }
                cipher.doFinal(Base64.decode(pieces[1], Base64.NO_WRAP)).toString(Charsets.UTF_8)
            }
            .getOrDefault("")
    }

    fun transformJson(
        value: JsonElement,
        store: Boolean,
        secret: Boolean = false,
        previous: JsonElement? = null,
    ): JsonElement =
        when (value) {
            is JsonObject ->
                JsonObject(
                    value.mapValues { (key, v) ->
                        transformJson(
                            v,
                            store,
                            secret || sensitive(key) || key == "headers",
                            (previous as? JsonObject)?.get(key),
                        )
                    }
                )
            is JsonArray ->
                JsonArray(
                    value.mapIndexed { index, item ->
                        val prior = previous as? JsonArray
                        val id = (item as? JsonObject)?.get("id")
                        val match =
                            if (id != null)
                                prior?.firstOrNull { (it as? JsonObject)?.get("id") == id }
                            else prior?.getOrNull(index)
                        transformJson(item, store, secret, match)
                    }
                )
            is JsonPrimitive ->
                if (secret && value.isString && value.content.isNotEmpty())
                    JsonPrimitive(
                        if (store) {
                            if (value.content.startsWith(PREFIX)) value.content
                            else if (
                                previous is JsonPrimitive &&
                                    previous.isString &&
                                    previous.content.startsWith(PREFIX) &&
                                    resolve(previous.content) == value.content
                            )
                                previous.content
                            else store(value.content)
                        } else resolve(value.content)
                    )
                else value
            else -> value
        }

    companion object {
        private val lock = Any()
        private const val ALIAS = "phoneai-config-v1"
        const val PREFIX = "credential:"

        fun sensitive(name: String) =
            name.lowercase().replace("_", "").let {
                it in
                    setOf(
                        "key",
                        "apikey",
                        "clientsecret",
                        "accesstoken",
                        "refreshtoken",
                        "authorization",
                        "cookie",
                        "extraconfigjson",
                        "extramcpconfigjson",
                    ) || it.endsWith("apikey")
            }
    }
}
