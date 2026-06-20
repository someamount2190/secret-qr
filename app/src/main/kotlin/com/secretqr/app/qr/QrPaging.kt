package com.secretqr.app.qr

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Deterministic message → QR page framing (ported from ShadowMesh's PhysicalMessageViewModel).
 *
 * An opaque encrypted blob is split into a FIXED, numbered set of QR pages for printing or
 * sharing — NOT a fountain/animated stream. Each page's text is:
 *
 *     QR text = MAGIC + Base64(NO_WRAP)[ [2B pageIdx][2B pageCount][chunk bytes] ]
 *
 *   - MAGIC ([PAGE_MAGIC]) prefixes every page so a stray QR scan (e.g. a URL) is rejected
 *     immediately rather than misread as a page.
 *   - pageIdx / pageCount are big-endian uint16. All pages of one artifact share pageCount.
 *   - chunk is a fixed-size slice of the blob ([CHUNK_BYTES]); the final page may be shorter.
 *     Concatenating chunks in pageIdx order reproduces the exact blob.
 */
object QrPaging {

    data class ParsedPage(val idx: Int, val count: Int, val chunk: ByteArray) {
        override fun equals(other: Any?) =
            other is ParsedPage && idx == other.idx && count == other.count &&
                chunk.contentEquals(other.chunk)

        override fun hashCode() = (31 * idx + count) * 31 + chunk.contentHashCode()
    }

    /** Split [blob] into the deterministic numbered page strings (in index order). */
    fun frameBlobToPages(blob: ByteArray): List<String> {
        val count = ((blob.size + CHUNK_BYTES - 1) / CHUNK_BYTES).coerceAtLeast(1)
        require(count <= 0xFFFF) { "Message too large to page" }
        return (0 until count).map { idx ->
            val start = idx * CHUNK_BYTES
            val end   = minOf(start + CHUNK_BYTES, blob.size)
            val chunk = if (start < blob.size) blob.copyOfRange(start, end) else ByteArray(0)
            val framed = ByteArray(4 + chunk.size)
            framed[0] = (idx ushr 8).toByte()
            framed[1] = (idx and 0xFF).toByte()
            framed[2] = (count ushr 8).toByte()
            framed[3] = (count and 0xFF).toByte()
            System.arraycopy(chunk, 0, framed, 4, chunk.size)
            PAGE_MAGIC + Base64.encodeToString(framed, Base64.NO_WRAP)
        }
    }

    /** Parse one page's QR text back into (idx, count, chunk), or null if not a valid page. */
    fun parsePage(raw: String): ParsedPage? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(PAGE_MAGIC)) return null
        val b64 = trimmed.removePrefix(PAGE_MAGIC)
        val framed = try {
            Base64.decode(b64, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            return null   // not valid Base64 after the magic — not one of our pages
        }
        if (framed.size < 4) return null
        val idx   = ((framed[0].toInt() and 0xFF) shl 8) or (framed[1].toInt() and 0xFF)
        val count = ((framed[2].toInt() and 0xFF) shl 8) or (framed[3].toInt() and 0xFF)
        if (count <= 0 || count > MAX_PAGES) return null
        if (idx < 0 || idx >= count) return null
        val chunkLen = framed.size - 4
        if (chunkLen > MAX_CHUNK_BYTES) return null
        val chunk = framed.copyOfRange(4, framed.size)
        return ParsedPage(idx, count, chunk)
    }

    /**
     * Decode a QR code out of an already-loaded [bmp] (e.g. a saved page image the user picked
     * from their gallery). Returns the embedded text, or null if no QR is found. Tries the image
     * as-is and inverted, so both dark-on-light and light-on-dark captures decode.
     */
    fun decodeQrFromBitmap(bmp: Bitmap): String? {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        )
        // Normal, then inverted luminance — a fresh reader per attempt (MultiFormatReader is stateful).
        for (lum in listOf(source, source.invert())) {
            try {
                return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(lum)), hints).text
            } catch (_: Exception) {
                // not found in this orientation — fall through and try the inverted luminance
            }
        }
        return null
    }

    /** Render a page string as a black-on-white QR bitmap. */
    fun encodeQr(text: String, sizePx: Int = 640): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 1,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) for (y in 0 until sizePx) {
            bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        }
        return bmp
    }

    /** Prefix on every page's QR text — distinguishes our pages from any other QR. */
    const val PAGE_MAGIC = "SQR1:"

    /**
     * Per-page payload chunk size in bytes (pre-base64, excluding the 4-byte page header).
     * ~700 bytes keeps each QR comfortably scannable/printable at ECC level M.
     */
    const val CHUNK_BYTES = 700

    /** Upper bound on pages a scanned artifact may claim (defends the accumulator). */
    const val MAX_PAGES = 256

    /** DoS guard — upper bound on a single page's decoded chunk (~2× headroom). */
    const val MAX_CHUNK_BYTES = CHUNK_BYTES * 2

    /** DoS guard — upper bound on the TOTAL reassembled bytes across all scanned pages. */
    const val MAX_TOTAL_BYTES = MAX_PAGES.toLong() * MAX_CHUNK_BYTES
}
