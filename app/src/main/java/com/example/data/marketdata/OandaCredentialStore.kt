package com.example.data.marketdata

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class OandaDirectCredentials(
    val apiToken: String,
    val accountId: String,
    val environment: String = "practice"
) {
    val isLive: Boolean get() = environment.equals("live", ignoreCase = true)
    val restBaseUrl: String
        get() = if (isLive) "https://api-fxtrade.oanda.com" else "https://api-fxpractice.oanda.com"
    val streamBaseUrl: String
        get() = if (isLive) "https://stream-fxtrade.oanda.com" else "https://stream-fxpractice.oanda.com"
}

/**
 * Stores the user's own OANDA API token & Account ID exclusively on their device,
 * encrypted with a hardware-backed Android Keystore AES-256-GCM key.
 * Never embeds credentials in the APK, GitHub, logs, or cloud storage.
 */
class OandaCredentialStore(private val context: Context) {

    private val prefs by lazy {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun load(): OandaDirectCredentials? {
        val encToken = prefs.getString(KEY_TOKEN_CT, null) ?: return null
        val ivToken = prefs.getString(KEY_TOKEN_IV, null) ?: return null
        val encAcct = prefs.getString(KEY_ACCT_CT, null) ?: return null
        val ivAcct = prefs.getString(KEY_ACCT_IV, null) ?: return null
        val env = prefs.getString(KEY_ENV, "practice") ?: "practice"

        val token = decrypt(encToken, ivToken)?.trim().orEmpty()
        val acct = decrypt(encAcct, ivAcct)?.trim().orEmpty()
        if (token.isEmpty() || acct.isEmpty()) return null
        return OandaDirectCredentials(
            apiToken = token,
            accountId = acct,
            environment = if (env.equals("live", ignoreCase = true)) "live" else "practice"
        )
    }

    fun hasCredentials(): Boolean =
        !prefs.getString(KEY_TOKEN_CT, null).isNullOrEmpty() &&
            !prefs.getString(KEY_ACCT_CT, null).isNullOrEmpty()

    fun save(apiToken: String, accountId: String, environment: String): Boolean {
        val cleanToken = apiToken.trim()
        val cleanAcct = accountId.trim()
        if (cleanToken.isEmpty() || cleanAcct.isEmpty()) return false
        val env = if (environment.equals("live", ignoreCase = true)) "live" else "practice"

        val (tokCt, tokIv) = encrypt(cleanToken) ?: return false
        val (acctCt, acctIv) = encrypt(cleanAcct) ?: return false

        prefs.edit()
            .putString(KEY_TOKEN_CT, tokCt)
            .putString(KEY_TOKEN_IV, tokIv)
            .putString(KEY_ACCT_CT, acctCt)
            .putString(KEY_ACCT_IV, acctIv)
            .putString(KEY_ENV, env)
            .apply()
        return true
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        gen.generateKey()
    }.getOrNull()

    private fun encrypt(plaintext: String): Pair<String, String>? = runCatching {
        val key = getOrCreateKey() ?: return@runCatching null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        Base64.encodeToString(ct, Base64.NO_WRAP) to Base64.encodeToString(iv, Base64.NO_WRAP)
    }.getOrNull()

    private fun decrypt(ctBase64: String, ivBase64: String): String? = runCatching {
        val key = getOrCreateKey() ?: return@runCatching null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
        val ct = Base64.decode(ctBase64, Base64.NO_WRAP)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "lkfx_oanda_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private const val PREFS_NAME = "oanda_secure_creds"
        private const val KEY_TOKEN_CT = "token_ct"
        private const val KEY_TOKEN_IV = "token_iv"
        private const val KEY_ACCT_CT = "acct_ct"
        private const val KEY_ACCT_IV = "acct_iv"
        private const val KEY_ENV = "env"
    }
}
