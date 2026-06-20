package com.secretqr.app.crypto

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Self-contained passphrase encryption for Secret QR.
 *
 * This replaces ShadowMesh's channel-key model: there is no key store, no channel, no
 * membership — the *passphrase the user types is the secret*. Anyone who knows the
 * passphrase (and scans every page) can recover the message; anyone who does not gets a
 * "wrong passphrase / corrupt" result. The passphrase is never written into the blob.
 *
 * Blob wire format (opaque; nothing identifying):
 *
 *     [1B version=VERSION][16B salt][12B GCM IV][ciphertext + 16B GCM tag]
 *
 *   - salt   — per-message random PBKDF2 salt, so the same passphrase yields a different
 *              key (and different ciphertext) every time.
 *   - IV     — per-message random AES-GCM nonce.
 *   - The GCM tag authenticates both the ciphertext and the [AAD] domain separator, so a
 *     wrong passphrase fails closed (AEADBadTagException) rather than returning garbage.
 *
 * Key derivation: PBKDF2-HMAC-SHA256 over the passphrase, [PBKDF2_ITERATIONS] rounds,
 * producing a 256-bit AES key. Derived keys are wiped (fill(0)) immediately after use.
 */
class SecretCipher {

    private val rng = SecureRandom()

    /**
     * Encrypt [plaintext] under [passphrase] and return the opaque blob.
     *
     * @throws IllegalArgumentException if [plaintext] exceeds [MAX_PLAINTEXT_BYTES] or the
     *                                  passphrase is blank.
     */
    fun encrypt(passphrase: CharArray, plaintext: ByteArray): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase is empty" }
        require(plaintext.size <= MAX_PLAINTEXT_BYTES) {
            "Message too long: ${plaintext.size} > $MAX_PLAINTEXT_BYTES bytes"
        }
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv   = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val key  = deriveKey(passphrase, salt)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD)
            val ct = cipher.doFinal(plaintext)

            val blob = ByteArray(1 + SALT_BYTES + IV_BYTES + ct.size)
            blob[0] = VERSION
            System.arraycopy(salt, 0, blob, 1, SALT_BYTES)
            System.arraycopy(iv, 0, blob, 1 + SALT_BYTES, IV_BYTES)
            System.arraycopy(ct, 0, blob, 1 + SALT_BYTES + IV_BYTES, ct.size)
            return blob
        } finally {
            key.fill(0)
        }
    }

    /**
     * Trial-decrypt [blob] with [passphrase].
     *
     * Returns the recovered plaintext, or null if the blob is malformed, the version is
     * unknown, or the passphrase does not authenticate it (wrong secret / corrupt scan).
     * The caller owns the returned bytes and should wipe them when done.
     */
    fun decrypt(passphrase: CharArray, blob: ByteArray): ByteArray? {
        if (passphrase.isEmpty()) return null
        if (blob.size < 1 + SALT_BYTES + IV_BYTES + TAG_BYTES) return null
        if (blob.size > MAX_BLOB_BYTES) return null
        if (blob[0] != VERSION) return null

        val salt = blob.copyOfRange(1, 1 + SALT_BYTES)
        val iv   = blob.copyOfRange(1 + SALT_BYTES, 1 + SALT_BYTES + IV_BYTES)
        val ct   = blob.copyOfRange(1 + SALT_BYTES + IV_BYTES, blob.size)

        val key = deriveKey(passphrase, salt)
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(AAD)
            return cipher.doFinal(ct)
        } catch (_: AEADBadTagException) {
            return null   // wrong passphrase or corrupt blob — fail closed
        } catch (_: Exception) {
            // Any other failure (bad key spec, provider error, malformed GCM params from a
            // corrupt scan) is treated the same as a failed decrypt: return null and let the
            // caller re-prompt. We deliberately surface no detail — it could leak why it failed.
            return null
        } finally {
            key.fill(0)
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, PBKDF2_ITERATIONS, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            return factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val VERSION: Byte = 1

        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8       // 16
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12
        private const val PBKDF2_ITERATIONS = 120_000

        /** AEAD domain separator — binds the ciphertext to the Secret QR purpose. */
        val AAD: ByteArray = "secretqr_physical_v1".toByteArray()

        /** Sane upper bound on a message's plaintext (a printed note, not a file). */
        const val MAX_PLAINTEXT_BYTES = 8 * 1024

        /** Hard ceiling on an incoming blob (defends decrypt against an oversized scan). */
        const val MAX_BLOB_BYTES = 64 * 1024
    }
}
