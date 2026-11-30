package app.pwhs.blockads.utils

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class EncryptedBackupPassphraseRequiredException :
    IllegalStateException("Passphrase required for encrypted backup")

/**
 * Authenticated encryption helper (AES-256-GCM + PBKDF2-HMAC-SHA256) for settings backups.
 */
object BackupCryptoHelper {
    const val MAGIC_PREFIX = "BLKADS_ENC_V1:"
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val KEY_BITS = 256
    private const val ITERATIONS = 100_000

    fun isEncrypted(payload: String): Boolean = payload.trimStart().startsWith(MAGIC_PREFIX)

    fun encrypt(plaintext: String, passphrase: String): String {
        require(passphrase.isNotEmpty()) { "Passphrase cannot be empty" }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
        val key = deriveKey(passphrase, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val packed = ByteArray(salt.size + iv.size + ciphertext.size)
        System.arraycopy(salt, 0, packed, 0, salt.size)
        System.arraycopy(iv, 0, packed, salt.size, iv.size)
        System.arraycopy(ciphertext, 0, packed, salt.size + iv.size, ciphertext.size)

        return MAGIC_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    fun decrypt(envelope: String, passphrase: String): String {
        val trimmed = envelope.trim()
        require(isEncrypted(trimmed)) { "Not an encrypted BlockAds backup" }
        require(passphrase.isNotEmpty()) { "Passphrase required to unlock encrypted backup" }
        val packed = Base64.decode(trimmed.removePrefix(MAGIC_PREFIX), Base64.DEFAULT)
        require(packed.size > SALT_LEN + IV_LEN) { "Corrupt encrypted backup payload" }

        val salt = packed.copyOfRange(0, SALT_LEN)
        val iv = packed.copyOfRange(SALT_LEN, SALT_LEN + IV_LEN)
        val ciphertext = packed.copyOfRange(SALT_LEN + IV_LEN, packed.size)
        val key = deriveKey(passphrase, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            val encoded = factory.generateSecret(spec).encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
