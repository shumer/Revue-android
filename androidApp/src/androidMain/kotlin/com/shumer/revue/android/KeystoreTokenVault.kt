package com.shumer.revue.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.shumer.revue.TextFile
import com.shumer.revue.TokenVault
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Tokens, one entry per account, encrypted with a key the app cannot export.
 *
 * A phone gets lost, so each token is sealed with an AES key held in the Android Keystore: the
 * ciphertext in preferences is useless on its own, and the key never leaves the device.
 * This is deliberately not androidx.security's EncryptedSharedPreferences, which is deprecated
 * and pulls in Tink for what is thirty lines of platform API.
 */
class KeystoreTokenVault(context: Context) : TokenVault {
    private val prefs = context.getSharedPreferences("tokens", Context.MODE_PRIVATE)

    override fun token(accountId: String): String? {
        val stored = prefs.getString(accountId, null) ?: return null
        try {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM).apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
            }
            return String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            // The key is gone, for example after the data moved to another phone. The cause carries
            // no secret, and the message is what the person reads.
            throw IllegalStateException("The stored token could not be decrypted. Remove the account and add it again.", e)
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("The stored token is damaged. Remove the account and add it again.", e)
        }
    }

    override fun store(token: String, accountId: String) {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val body = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        // The IV travels with the ciphertext. GCM makes a fresh one per call, and reusing one
        // would be the whole vulnerability.
        val sealed = Base64.encodeToString(cipher.iv + body, Base64.NO_WRAP)
        // Written at once, not in the background: the account is listed only after its token is kept.
        check(prefs.edit().putString(accountId, sealed).commit()) { "The token could not be saved on this device." }
    }

    override fun removeToken(accountId: String) {
        check(prefs.edit().remove(accountId).commit()) { "The token could not be removed from this device." }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "revue.tokens"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** The accounts file in the app's private storage. It holds logins and addresses, never tokens. */
class PrivateFile(private val file: File) : TextFile {
    override fun read(): String? = if (file.exists()) file.readText() else null
    override fun write(text: String) = file.writeText(text)
}
