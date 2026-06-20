package com.secretqr.app.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.secretqr.app.crypto.SecretCipher
import com.secretqr.app.qr.QrPaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Drives the two flows of Secret QR:
 *
 *   CREATE — type a message + password → [encrypt] it → split the opaque blob into a
 *            deterministic, numbered set of QR pages ([CreateState.Pages]) to save / share.
 *   SCAN   — capture each page (camera or an uploaded image) via [onScannedPage]. The pages
 *            accumulate and, once the full set is present, the reassembled encrypted blob is
 *            held on-device in [ScanState.ReadyToDecrypt]. Decryption does NOT run yet: the
 *            user then types the password and calls [decrypt], which authenticates the blob.
 *
 * All crypto / QR work runs off the main thread on [ioDispatcher]; the UI observes the two
 * state flows.
 *
 * [cipher] and [ioDispatcher] are constructor parameters (with production defaults) rather
 * than hardcoded, so unit tests can substitute a fake cipher and a test dispatcher. Because
 * every parameter has a default, the Compose `viewModel()` factory can still instantiate this
 * through its synthesized no-arg constructor.
 */
class SecretQrViewModel(
    private val cipher: SecretCipher = SecretCipher(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    // ── Create flow ──────────────────────────────────────────────────────────────

    private val _createState = MutableStateFlow<CreateState>(CreateState.Idle)
    val createState: StateFlow<CreateState> = _createState.asStateFlow()

    sealed class CreateState {
        object Idle : CreateState()
        object Working : CreateState()
        data class Pages(
            val pages:       List<Bitmap>,
            val pageStrings: List<String>,
        ) : CreateState()
        data class Error(val message: String) : CreateState()
    }

    /** Encrypt [text] under [password] and produce the fixed numbered QR page set. */
    fun encrypt(password: String, text: String) {
        if (text.isBlank()) {
            _createState.value = CreateState.Error("Message is empty")
            return
        }
        if (password.isBlank()) {
            _createState.value = CreateState.Error("Password is empty")
            return
        }
        _createState.value = CreateState.Working
        viewModelScope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    val plaintext = text.encodeToByteArray()
                    val pass = password.toCharArray()
                    val blob = try {
                        cipher.encrypt(pass, plaintext)
                    } finally {
                        pass.fill(' ')
                        plaintext.fill(0)
                    }
                    val pageStrings = QrPaging.frameBlobToPages(blob)
                    val bitmaps = pageStrings.map { QrPaging.encodeQr(it) }
                    CreateState.Pages(bitmaps, pageStrings)
                }
                _createState.value = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _createState.value = CreateState.Error(e.message ?: "Could not create message")
            }
        }
    }

    fun resetCreate() { _createState.value = CreateState.Idle }

    // ── Scan flow ────────────────────────────────────────────────────────────────

    private val _scanState = MutableStateFlow<ScanState>(ScanState.Idle)
    val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

    sealed class ScanState {
        object Idle : ScanState()
        /** Still capturing: [have] of [total] distinct pages collected. */
        data class Progress(val have: Int, val total: Int) : ScanState()
        /** Every page captured; the encrypted blob is held in memory, awaiting the password. */
        data class ReadyToDecrypt(val total: Int) : ScanState()
        /** [decrypt] is running. */
        object Decrypting : ScanState()
        data class Decoded(val text: String) : ScanState()
        /** Password didn't authenticate the blob (wrong password / corrupt pages). */
        object NotDecryptable : ScanState()
        data class Error(val message: String) : ScanState()
    }

    private val scannedPages = mutableMapOf<Int, ByteArray>()
    private var scanPageCount = -1

    // The reassembled encrypted blob, held on-device once all pages are captured, until the
    // user supplies the password. Cleared after a decrypt attempt or a scan reset.
    private var pendingBlob: ByteArray? = null

    /**
     * Feed one captured QR page's [contents] (from the camera or an uploaded image) into the
     * accumulator. No password is needed here — once the full page set is present the blob is
     * reassembled and the flow moves to [ScanState.ReadyToDecrypt].
     */
    fun onScannedPage(contents: String?) {
        val raw = contents ?: return
        viewModelScope.launch {
            try {
                val parsed = QrPaging.parsePage(raw)
                if (parsed == null) {
                    if (scannedPages.isEmpty()) {
                        _scanState.value = ScanState.Error("Not a Secret QR page")
                    }
                    return@launch
                }
                val (idx, count, chunk) = parsed

                // A page from a different artifact (different total) restarts accumulation.
                if (scanPageCount != -1 && count != scanPageCount) {
                    scannedPages.clear()
                    pendingBlob = null
                }
                scanPageCount = count
                scannedPages[idx] = chunk

                val accumulated = scannedPages.values.sumOf { it.size.toLong() }
                if (accumulated > QrPaging.MAX_TOTAL_BYTES) {
                    clearScanBuffer()
                    _scanState.value = ScanState.Error("Message too large to scan")
                    return@launch
                }

                val have = scannedPages.keys.count { it in 0 until count }
                if (have < count) {
                    _scanState.value = ScanState.Progress(have, count)
                    return@launch
                }

                // All pages present — reassemble and hold the blob, but DON'T decrypt yet.
                val blob = withContext(ioDispatcher) {
                    val out = java.io.ByteArrayOutputStream()
                    for (i in 0 until count) {
                        val part = scannedPages[i] ?: return@withContext null
                        out.write(part)
                    }
                    out.toByteArray()
                } ?: run {
                    _scanState.value = ScanState.Progress(have, count)
                    return@launch
                }
                pendingBlob = blob
                _scanState.value = ScanState.ReadyToDecrypt(count)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _scanState.value = ScanState.Error(e.message ?: "Could not read page")
            }
        }
    }

    /**
     * Decrypt the held blob with [password]. Only valid in [ScanState.ReadyToDecrypt]; on
     * success the recovered message is surfaced and the buffer is cleared.
     */
    fun decrypt(password: String) {
        val blob = pendingBlob
        if (blob == null) {
            _scanState.value = ScanState.Error("Scan all pages first")
            return
        }
        if (password.isBlank()) {
            _scanState.value = ScanState.Error("Enter the password")
            return
        }
        _scanState.value = ScanState.Decrypting
        viewModelScope.launch {
            try {
                val plaintext = withContext(ioDispatcher) {
                    val pass = password.toCharArray()
                    try {
                        cipher.decrypt(pass, blob)
                    } finally {
                        pass.fill(' ')
                    }
                }
                if (plaintext != null) {
                    val text = plaintext.decodeToString()
                    plaintext.fill(0)
                    _scanState.value = ScanState.Decoded(text)
                    clearScanBuffer()
                } else {
                    // Keep the blob so the user can retry a mistyped password.
                    _scanState.value = ScanState.NotDecryptable
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _scanState.value = ScanState.Error(e.message ?: "Could not decrypt")
            }
        }
    }

    /** Return to the held-blob state so the user can retry the password after a failure. */
    fun retryPassword() {
        val count = scanPageCount
        if (pendingBlob != null && count > 0) {
            _scanState.value = ScanState.ReadyToDecrypt(count)
        } else {
            resetScan()
        }
    }

    fun resetScan() {
        clearScanBuffer()
        _scanState.value = ScanState.Idle
    }

    private fun clearScanBuffer() {
        scannedPages.clear()
        scanPageCount = -1
        pendingBlob?.fill(0)
        pendingBlob = null
    }
}
