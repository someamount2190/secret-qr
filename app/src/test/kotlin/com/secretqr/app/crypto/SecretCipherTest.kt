package com.secretqr.app.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure-JVM unit tests for [SecretCipher]. The cipher depends only on `javax.crypto` /
 * `java.security`, so these run on the local JVM (no device/emulator) for fast feedback —
 * complementing the instrumented [com.secretqr.app.RoundTripTest], which additionally exercises
 * the Android `Base64` used by the QR page framing.
 */
class SecretCipherTest {

    private val cipher = SecretCipher()

    @Test
    fun roundTrip_recoversExactPlaintext() {
        val pass = "correct horse battery staple".toCharArray()
        val message = "The drop is behind the third locker at 4pm.".encodeToByteArray()

        val blob = cipher.encrypt(pass.copyOf(), message)
        val recovered = cipher.decrypt(pass.copyOf(), blob)

        assertNotNull(recovered)
        assertArrayEquals(message, recovered)
    }

    @Test
    fun emptyPlaintext_roundTrips() {
        val pass = "pw".toCharArray()
        val blob = cipher.encrypt(pass.copyOf(), ByteArray(0))
        assertArrayEquals(ByteArray(0), cipher.decrypt(pass.copyOf(), blob))
    }

    @Test
    fun wrongPassphrase_failsClosed() {
        val blob = cipher.encrypt("right".toCharArray(), "secret".encodeToByteArray())
        assertNull(cipher.decrypt("wrong".toCharArray(), blob))
    }

    @Test
    fun sameMessageTwice_producesDifferentBlobs() {
        // Random per-message salt + IV ⇒ ciphertext must differ even for identical inputs.
        val pass = "pw".toCharArray()
        val msg = "same message".encodeToByteArray()
        val a = cipher.encrypt(pass.copyOf(), msg)
        val b = cipher.encrypt(pass.copyOf(), msg)
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun tamperedCiphertext_failsClosed() {
        val pass = "pw".toCharArray()
        val blob = cipher.encrypt(pass.copyOf(), "hello".encodeToByteArray())
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 0x01).toByte() // flip a tag bit
        assertNull(cipher.decrypt(pass.copyOf(), blob))
    }

    @Test
    fun unknownVersionByte_returnsNull() {
        val pass = "pw".toCharArray()
        val blob = cipher.encrypt(pass.copyOf(), "hello".encodeToByteArray())
        blob[0] = 0x7F
        assertNull(cipher.decrypt(pass.copyOf(), blob))
    }

    @Test
    fun truncatedBlob_returnsNull() {
        assertNull(cipher.decrypt("pw".toCharArray(), ByteArray(4)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyPassphrase_isRejectedOnEncrypt() {
        cipher.encrypt(CharArray(0), "hello".encodeToByteArray())
    }

    @Test
    fun emptyPassphrase_returnsNullOnDecrypt() {
        val blob = cipher.encrypt("pw".toCharArray(), "hello".encodeToByteArray())
        assertNull(cipher.decrypt(CharArray(0), blob))
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedPlaintext_isRejected() {
        cipher.encrypt("pw".toCharArray(), ByteArray(SecretCipher.MAX_PLAINTEXT_BYTES + 1))
    }

    @Test
    fun blobLayout_matchesDocumentedWireFormat() {
        // [1B version][16B salt][12B IV][ciphertext + 16B tag] — for empty plaintext the
        // ciphertext is just the 16-byte GCM tag, so the blob is exactly 1 + 16 + 12 + 16 = 45.
        val blob = cipher.encrypt("pw".toCharArray(), ByteArray(0))
        assertEquals(45, blob.size)
        assertEquals(SecretCipher.VERSION, blob[0])
    }
}
