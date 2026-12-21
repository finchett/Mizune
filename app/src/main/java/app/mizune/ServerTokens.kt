package app.mizune

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import app.mizune.servers.ServerSecrets
import java.io.IOException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where [EncryptedSecrets] keeps what it has encrypted. */
interface SecretStrings {
    operator fun get(name: String): String?

    /** False if it couldn't be written. */
    fun put(name: String, value: String): Boolean

    fun remove(name: String)
}

/**
 * Media servers' tokens, each kept in [kept] encrypted with AES-GCM under [key], which is asked for
 * when first needed. A token is tied to its account's id, so it can't be moved to another account.
 */
class EncryptedSecrets(private val kept: SecretStrings, key: () -> SecretKey) : ServerSecrets {
    private val key by lazy(key)

    override val keptInFile get() = false

    override fun read(accountId: String): String? {
        val stored = kept[accountId] ?: return null
        // a key that's gone, as after a restore to another device, leaves a token to sign in for again
        return runCatching {
            val bytes = Base64.getDecoder().decode(stored)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 1, bytes[0].toInt()))
            cipher.updateAAD(accountId.toByteArray())
            val start = 1 + bytes[0]
            String(cipher.doFinal(bytes, start, bytes.size - start), Charsets.UTF_8)
        }.getOrNull()
    }

    override fun write(accountId: String, token: String) {
        val bytes = try {
            val cipher = Cipher.getInstance(TRANSFORM)
            // the keystore chooses the IV itself
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(accountId.toByteArray())
            val sealed = cipher.doFinal(token.toByteArray())
            byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + sealed
        } catch (e: Exception) {
            throw IOException("The token couldn't be encrypted", e)
        }
        if (!kept.put(accountId, Base64.getEncoder().encodeToString(bytes))) throw IOException("The token couldn't be written")
    }

    override fun delete(accountId: String) = kept.remove(accountId)

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}

/** The app's store: private preferences, under a key that never leaves the Android Keystore. */
fun keystoreSecrets(context: Context): ServerSecrets {
    val prefs = context.getSharedPreferences("server_tokens", Context.MODE_PRIVATE)
    val strings = object : SecretStrings {
        override fun get(name: String): String? = prefs.getString(name, null)

        override fun put(name: String, value: String): Boolean = prefs.edit().putString(name, value).commit()

        override fun remove(name: String) = prefs.edit { remove(name) }
    }
    return EncryptedSecrets(strings, ::keystoreKey)
}

private const val KEY_ALIAS = "mizune.servers"
private const val KEYSTORE = "AndroidKeyStore"

private fun keystoreKey(): SecretKey {
    val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (keystore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
        KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build(),
    )
    return generator.generateKey()
}
