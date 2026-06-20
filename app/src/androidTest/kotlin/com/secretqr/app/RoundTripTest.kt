package com.secretqr.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.secretqr.app.crypto.SecretCipher
import com.secretqr.app.qr.QrPaging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end: encrypt → page → re-assemble → decrypt, exercising the real Android
 * Base64 used by the page framing. Runs on a device/emulator (instrumented).
 */
@RunWith(AndroidJUnit4::class)
class RoundTripTest {

    private val cipher = SecretCipher()

    @Test
    fun encryptPageReassembleDecrypt_recoversMessage() {
        val message = "The drop is behind the third locker at 4pm. Bring the blue folder."
        val pass = "correct horse battery staple"

        val blob = cipher.encrypt(pass.toCharArray(), message.encodeToByteArray())
        val pages = QrPaging.frameBlobToPages(blob)
        assertTrue(pages.isNotEmpty())

        // Reassemble in arbitrary (reversed) order to prove order-independence.
        val parsed = pages.reversed().map { requireNotNull(QrPaging.parsePage(it)) }
        val count = parsed.first().count
        val out = java.io.ByteArrayOutputStream()
        for (i in 0 until count) out.write(parsed.first { it.idx == i }.chunk)

        val recovered = cipher.decrypt(pass.toCharArray(), out.toByteArray())
        assertNotNull(recovered)
        assertEquals(message, requireNotNull(recovered).decodeToString())
    }

    @Test
    fun wrongPassphrase_failsClosed() {
        val blob = cipher.encrypt("right".toCharArray(), "secret".encodeToByteArray())
        assertNull(cipher.decrypt("wrong".toCharArray(), blob))
    }

    @Test
    fun multiPageMessage_spansSeveralPages() {
        val big = "x".repeat(4000)
        val blob = cipher.encrypt("k".toCharArray(), big.encodeToByteArray())
        val pages = QrPaging.frameBlobToPages(blob)
        assertTrue("expected several pages", pages.size > 1)
    }

    @Test
    fun nonPageString_isRejected() {
        assertNull(QrPaging.parsePage("https://example.com"))
    }
}
