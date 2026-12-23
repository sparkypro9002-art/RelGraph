package com.relgraph.app.domain.security

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedBlob(
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String
)

class CryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

object CryptoEngine {
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 100_000
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_TAG_LENGTH_BITS = 128
    const val SALT_LENGTH_BYTES = 16
    const val IV_LENGTH_BYTES = 12

    private val secureRandom = SecureRandom()

    fun encrypt(plaintext: ByteArray, password: String): EncryptedBlob {
        require(password.isNotEmpty()) { "Password must not be empty when encryption is enabled." }
        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)
        val encoder = Base64.getEncoder()
        return EncryptedBlob(
            saltBase64 = encoder.encodeToString(salt),
            ivBase64 = encoder.encodeToString(iv),
            ciphertextBase64 = encoder.encodeToString(ciphertext)
        )
    }

    fun decrypt(blob: EncryptedBlob, password: String): Result<ByteArray> {
        if (password.isEmpty()) {
            return Result.failure(CryptoException("Password is required to decrypt this file."))
        }
        return try {
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(blob.saltBase64)
            val iv = decoder.decode(blob.ivBase64)
            val ciphertext = decoder.decode(blob.ciphertextBase64)

            if (salt.size != SALT_LENGTH_BYTES) {
                return Result.failure(CryptoException("Invalid encryption salt length."))
            }
            if (iv.size != IV_LENGTH_BYTES) {
                return Result.failure(CryptoException("Invalid encryption IV length."))
            }
            if (ciphertext.size < GCM_TAG_LENGTH_BITS / 8) {
                return Result.failure(CryptoException("Encrypted payload is truncated or corrupted."))
            }

            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            Result.success(cipher.doFinal(ciphertext))
        } catch (e: AEADBadTagException) {
            Result.failure(CryptoException("Incorrect password or corrupted encrypted file.", e))
        } catch (e: IllegalArgumentException) {
            Result.failure(CryptoException("Malformed encrypted data encoding.", e))
        } catch (e: Exception) {
            Result.failure(CryptoException("Unable to decrypt file: ${e.message ?: "unknown error"}", e))
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, KDF_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }
}
