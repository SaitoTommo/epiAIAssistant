package com.phoneai.convo.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class McpOAuthTokens(
    val accessToken: String,
    val refreshToken: String = "",
    val expiresAtMillis: Long = 0L,
)

/** Stores MCP OAuth tokens encrypted with an Android Keystore AES key. */
object McpOAuthTokenStore {
    private const val PREFS = "phoneai_mcp_oauth_tokens"
    private const val KEY_ALIAS = "phoneai_mcp_oauth_aes"
    private const val VALUE_SEPARATOR = ":"
    private val json = Json { ignoreUnknownKeys = true }

    fun read(context: Context, serverId: String): McpOAuthTokens? {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(serverId, null) ?: return null
        return runCatching {
            val parts = encoded.split(VALUE_SEPARATOR, limit = 2)
            val iv = Base64.decode(parts.first(), Base64.NO_WRAP)
            val cipherText = Base64.decode(parts.getOrNull(1).orEmpty(), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            json.decodeFromString<McpOAuthTokens>(
                cipher.doFinal(cipherText).toString(StandardCharsets.UTF_8),
            )
        }.getOrNull()
    }

    fun write(context: Context, serverId: String, tokens: McpOAuthTokens) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val cipherText = Base64.encodeToString(
            cipher.doFinal(json.encodeToString(McpOAuthTokens.serializer(), tokens).toByteArray()),
            Base64.NO_WRAP,
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(serverId, iv + VALUE_SEPARATOR + cipherText)
            .apply()
    }

    fun clear(context: Context, serverId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(serverId).apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }
}

object McpOAuthClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun accessToken(context: Context, server: McpServerConfig): String? {
        val stored = McpOAuthTokenStore.read(context, server.id) ?: return null
        if (stored.expiresAtMillis == 0L || stored.expiresAtMillis > System.currentTimeMillis() + 30_000L) {
            return stored.accessToken
        }
        if (stored.refreshToken.isBlank() || server.oauth.tokenUrl.isBlank()) return stored.accessToken
        return runCatching {
            refresh(server, stored.refreshToken).also {
                McpOAuthTokenStore.write(context, server.id, it)
            }.accessToken
        }.getOrNull()
    }

    suspend fun exchangeCode(
        context: Context,
        server: McpServerConfig,
        code: String,
        verifier: String,
    ): Result<McpOAuthTokens> = withContext(Dispatchers.IO) {
        runCatching {
            require(server.oauth.tokenUrl.isNotBlank()) { "请填写 OAuth Token URL" }
            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", server.oauth.redirectUri)
                .add("client_id", server.oauth.clientId)
                .add("code_verifier", verifier)
                .apply {
                    if (server.oauth.clientSecret.isNotBlank()) {
                        add("client_secret", server.oauth.clientSecret)
                    }
                }
                .build()
            val response = http.newCall(Request.Builder().url(server.oauth.tokenUrl).post(form).build()).execute()
            val body = response.body?.string().orEmpty()
            check(response.isSuccessful) { "OAuth Token 请求失败 (${response.code}): $body" }
            parseTokens(body).also { McpOAuthTokenStore.write(context, server.id, it) }
        }
    }

    private suspend fun refresh(server: McpServerConfig, refreshToken: String): McpOAuthTokens = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", server.oauth.clientId)
            .apply {
                if (server.oauth.clientSecret.isNotBlank()) add("client_secret", server.oauth.clientSecret)
            }
            .build()
        val response = http.newCall(Request.Builder().url(server.oauth.tokenUrl).post(form).build()).execute()
        val body = response.body?.string().orEmpty()
        check(response.isSuccessful) { "OAuth Token 刷新失败 (${response.code}): $body" }
        parseTokens(body).let { if (it.refreshToken.isBlank()) it.copy(refreshToken = refreshToken) else it }
    }

    private fun parseTokens(body: String): McpOAuthTokens {
        val obj = json.parseToJsonElement(body).jsonObject
        val access = obj["access_token"]?.jsonPrimitive?.content.orEmpty()
        require(access.isNotBlank()) { "OAuth 响应缺少 access_token" }
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 0L
        return McpOAuthTokens(
            accessToken = access,
            refreshToken = obj["refresh_token"]?.jsonPrimitive?.content.orEmpty(),
            expiresAtMillis = if (expiresIn > 0) System.currentTimeMillis() + expiresIn * 1000L else 0L,
        )
    }
}

object McpOAuthCoordinator {
    private const val CALLBACK_SCHEME = "phoneai"
    private const val CALLBACK_HOST = "oauth"
    private val random = SecureRandom()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pending: Pending? = null

    private data class Pending(
        val context: Context,
        val server: McpServerConfig,
        val state: String,
        val verifier: String,
        val onResult: (Result<McpOAuthTokens>) -> Unit,
    )

    fun start(context: Context, server: McpServerConfig, onResult: (Result<McpOAuthTokens>) -> Unit): Result<Unit> {
        val oauth = server.oauth
        if (oauth.authorizationUrl.isBlank() || oauth.tokenUrl.isBlank() || oauth.clientId.isBlank()) {
            return Result.failure(IllegalArgumentException("OAuth 需要 Authorization URL、Token URL 和 Client ID"))
        }
        val verifier = randomString(64)
        val state = randomString(32)
        val challenge = base64Url(sha256(verifier.toByteArray(StandardCharsets.US_ASCII)))
        val redirect = oauth.redirectUri.ifBlank { "$CALLBACK_SCHEME://$CALLBACK_HOST/callback" }
        val uri = Uri.parse(oauth.authorizationUrl).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", oauth.clientId)
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .apply { if (oauth.scopes.isNotBlank()) appendQueryParameter("scope", oauth.scopes) }
            .build()
        pending = Pending(context.applicationContext, server, state, verifier, onResult)
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }.onFailure { pending = null }.map { Unit }
    }

    fun handleRedirect(context: Context, uri: Uri): Boolean {
        if (uri.scheme != CALLBACK_SCHEME || uri.host != CALLBACK_HOST) return false
        val current = pending ?: return true
        pending = null
        val error = uri.getQueryParameter("error")
        if (error != null) {
            current.onResult(Result.failure(IllegalStateException("OAuth 授权失败：$error")))
            return true
        }
        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        if (code.isNullOrBlank() || state != current.state) {
            current.onResult(Result.failure(IllegalStateException("OAuth 回调无效或 state 不匹配")))
            return true
        }
        scope.launch {
            val result = McpOAuthClient.exchangeCode(context, current.server, code, current.verifier)
            current.onResult(result)
        }
        return true
    }

    private fun randomString(length: Int): String {
        val bytes = ByteArray(length)
        random.nextBytes(bytes)
        return base64Url(bytes).take(length)
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
}
