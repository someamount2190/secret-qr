@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.secretqr.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.secretqr.app.qr.QrFiles
import com.secretqr.app.qr.QrPaging
import com.secretqr.app.ui.theme.Clr
import com.secretqr.app.ui.theme.MonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Secret QR — encrypt a message under a password and render it as printable/savable QR pages,
 * or capture pages (camera or uploaded image) and decrypt them with the password. No accounts,
 * no network: the password is the only secret, and the pages reveal nothing about it.
 */
@Composable
fun SecretQrScreen(vm: SecretQrViewModel = viewModel()) {
    var mode by rememberSaveable { mutableStateOf(Mode.CREATE) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Clr.Bg0)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Clr.Bg1)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "SECRET QR",
                color      = Clr.Green,
                fontSize   = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = MonoFamily
            )
        }
        HorizontalDivider(color = Clr.Border, thickness = 1.dp)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Clr.Bg1),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Mode.values().forEach { m ->
                val selected = mode == m
                TextButton(
                    onClick = {
                        mode = m
                        if (m == Mode.CREATE) vm.resetScan() else vm.resetCreate()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        if (m == Mode.CREATE) "CREATE" else "RECEIVE",
                        color      = if (selected) Clr.Green else Clr.TextMute,
                        fontSize   = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = MonoFamily
                    )
                }
            }
        }
        HorizontalDivider(color = Clr.Border, thickness = 1.dp)

        when (mode) {
            Mode.CREATE  -> CreatePane(vm)
            Mode.RECEIVE -> ReceivePane(vm)
        }
    }
}

private enum class Mode { CREATE, RECEIVE }

// ── Create pane ─────────────────────────────────────────────────────────────────

@Composable
private fun CreatePane(vm: SecretQrViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by vm.createState.collectAsStateWithLifecycle()

    var message  by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    // Pre-29 needs WRITE_EXTERNAL_STORAGE to save into the public gallery. We stash the pages to
    // save when a permission round-trip is required, then save once granted.
    var pendingSave by remember { mutableStateOf<List<android.graphics.Bitmap>?>(null) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pages = pendingSave
        pendingSave = null
        if (granted && pages != null) {
            scope.launch { doSave(context, pages) }
        } else if (!granted) {
            Toast.makeText(context, "Storage permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    fun saveQr(pages: List<android.graphics.Bitmap>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED
        ) {
            scope.launch { doSave(context, pages) }
        } else {
            pendingSave = pages
            permLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Encrypt a message under a password and turn it into QR page(s). Only someone who " +
            "knows the password can read it. Nothing on the page reveals the password.",
            color = Clr.TextSec, fontSize = 12.sp, lineHeight = 17.sp
        )

        Text("Password", color = Clr.TextMute, fontSize = 11.sp, fontFamily = MonoFamily)
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            placeholder = { Text("Shared secret…", fontSize = 13.sp) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            colors = fieldColors()
        )

        Text("Message", color = Clr.TextMute, fontSize = 11.sp, fontFamily = MonoFamily)
        OutlinedTextField(
            value = message,
            onValueChange = { message = it },
            placeholder = { Text("Type your message…", fontSize = 13.sp) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp),
            keyboardOptions = KeyboardOptions.Default,
            colors = fieldColors()
        )

        Button(
            onClick = { vm.encrypt(password, message) },
            enabled = password.isNotBlank() && message.isNotBlank() &&
                state !is SecretQrViewModel.CreateState.Working,
            colors  = ButtonDefaults.buttonColors(containerColor = Clr.Green),
            shape   = RoundedCornerShape(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Generate QR", fontSize = 13.sp, color = Clr.Bg0, fontWeight = FontWeight.SemiBold)
        }

        when (val s = state) {
            is SecretQrViewModel.CreateState.Working ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = Clr.Green, modifier = Modifier.size(20.dp))
                    Text("Encrypting…", color = Clr.TextMute, fontSize = 12.sp)
                }

            is SecretQrViewModel.CreateState.Error ->
                Text("⚠ ${s.message}", color = Clr.Amber, fontSize = 12.sp)

            is SecretQrViewModel.CreateState.Pages -> {
                HorizontalDivider(color = Clr.Border, thickness = 0.5.dp)
                Text(
                    "${s.pages.size} page(s)",
                    color = Clr.Green, fontSize = 12.sp, fontFamily = MonoFamily
                )
                s.pages.forEachIndexed { i, bmp ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "Page ${i + 1} / ${s.pages.size}",
                            color = Clr.TextSec, fontSize = 11.sp, fontFamily = MonoFamily
                        )
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "QR page ${i + 1}",
                            modifier = Modifier
                                .size(260.dp)
                                .background(androidx.compose.ui.graphics.Color.White)
                                .padding(8.dp)
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { saveQr(s.pages) },
                        colors = ButtonDefaults.buttonColors(containerColor = Clr.Bg4, contentColor = Clr.Green),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { scope.launch { QrFiles.shareImages(context, s.pages) } },
                        colors = ButtonDefaults.buttonColors(containerColor = Clr.Green, contentColor = Clr.Bg0),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Share QR", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            else -> {}
        }
    }
}

private suspend fun doSave(context: android.content.Context, pages: List<android.graphics.Bitmap>) {
    val n = QrFiles.saveToGallery(context, pages)
    val msg = if (n == pages.size) "Saved $n image(s) to Pictures/SecretQR"
              else "Saved $n of ${pages.size} image(s)"
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

// ── Receive pane ────────────────────────────────────────────────────────────────

@Composable
private fun ReceivePane(vm: SecretQrViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by vm.scanState.collectAsStateWithLifecycle()
    var password by rememberSaveable { mutableStateOf("") }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        vm.onScannedPage(result.contents)
    }

    fun launchScan() {
        scanLauncher.launch(
            ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt("Scan a Secret QR page")
                setBeepEnabled(false)
            }
        )
    }

    // Upload one or more saved QR images; decode each and feed it into the page accumulator.
    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var decoded = 0
            for (uri in uris) {
                val text = decodeUri(context, uri)
                if (text != null) {
                    vm.onScannedPage(text)
                    decoded++
                }
            }
            if (decoded == 0) {
                Toast.makeText(context, "No Secret QR found in the selected image(s)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Capture every page of a Secret QR — with the camera or by uploading saved page " +
            "images. Once all pages are in, enter the password and decrypt.",
            color = Clr.TextSec, fontSize = 12.sp, lineHeight = 17.sp
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { launchScan() },
                colors  = ButtonDefaults.buttonColors(containerColor = Clr.Green, contentColor = Clr.Bg0),
                shape   = RoundedCornerShape(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Scan", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = { uploadLauncher.launch("image/*") },
                colors  = ButtonDefaults.buttonColors(containerColor = Clr.Bg4, contentColor = Clr.Green),
                shape   = RoundedCornerShape(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Upload QR", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        when (val s = state) {
            is SecretQrViewModel.ScanState.Idle ->
                Text("No pages captured yet.", color = Clr.TextMute, fontSize = 12.sp)

            is SecretQrViewModel.ScanState.Progress ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Clr.Bg2),
                    shape  = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Captured page ${s.have} / ${s.total}",
                            color = Clr.Green, fontSize = 13.sp, fontFamily = MonoFamily
                        )
                        LinearProgressIndicator(
                            progress = { if (s.total == 0) 0f else s.have.toFloat() / s.total },
                            color = Clr.Green,
                            trackColor = Clr.Bg4,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("Scan or upload the remaining pages.", color = Clr.TextMute, fontSize = 11.sp)
                    }
                }

            is SecretQrViewModel.ScanState.ReadyToDecrypt ->
                PasswordDecryptCard(
                    total = s.total,
                    password = password,
                    onPassword = { password = it },
                    working = false,
                    onDecrypt = { vm.decrypt(password) },
                    onReset = { password = ""; vm.resetScan() },
                )

            is SecretQrViewModel.ScanState.Decrypting ->
                PasswordDecryptCard(
                    total = null,
                    password = password,
                    onPassword = { password = it },
                    working = true,
                    onDecrypt = { },
                    onReset = { },
                )

            is SecretQrViewModel.ScanState.Decoded -> {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Clr.SelfBg),
                    shape  = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Decrypted message",
                            color = Clr.Green, fontSize = 12.sp, fontFamily = MonoFamily, fontWeight = FontWeight.Bold
                        )
                        HorizontalDivider(color = Clr.SelfBord, thickness = 0.5.dp)
                        Text(s.text, color = Clr.TextPri, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
                OutlinedButton(
                    onClick = { password = ""; vm.resetScan() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Clr.Green)
                ) {
                    Text("Receive another", fontSize = 12.sp)
                }
            }

            is SecretQrViewModel.ScanState.NotDecryptable ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Clr.RedMute),
                    shape  = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Couldn’t decrypt", color = Clr.Red, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "The password didn’t match, or the pages are from different messages. " +
                            "The captured pages are still held — fix the password and try again.",
                            color = Clr.TextSec, fontSize = 12.sp, lineHeight = 17.sp
                        )
                        Button(
                            onClick = { vm.retryPassword() },
                            colors = ButtonDefaults.buttonColors(containerColor = Clr.Green, contentColor = Clr.Bg0),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Try password again", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

            is SecretQrViewModel.ScanState.Error ->
                Text("⚠ ${s.message}", color = Clr.Amber, fontSize = 12.sp)
        }
    }
}

@Composable
private fun PasswordDecryptCard(
    total: Int?,
    password: String,
    onPassword: (String) -> Unit,
    working: Boolean,
    onDecrypt: () -> Unit,
    onReset: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Clr.Bg2),
        shape  = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (total != null) "All $total page(s) captured" else "Decrypting…",
                color = Clr.Green, fontSize = 13.sp, fontFamily = MonoFamily, fontWeight = FontWeight.Bold
            )
            Text(
                "The encrypted message is held on this device. Enter the password to decrypt it.",
                color = Clr.TextSec, fontSize = 12.sp, lineHeight = 17.sp
            )
            OutlinedTextField(
                value = password,
                onValueChange = onPassword,
                placeholder = { Text("Password…", fontSize = 13.sp) },
                singleLine = true,
                enabled = !working,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                colors = fieldColors()
            )
            if (working) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(color = Clr.Green, modifier = Modifier.size(20.dp))
                    Text("Decrypting…", color = Clr.TextMute, fontSize = 12.sp)
                }
            } else {
                Button(
                    onClick = onDecrypt,
                    enabled = password.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Clr.Green, contentColor = Clr.Bg0),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Decrypt", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                    Text("Start over", color = Clr.TextMute, fontSize = 12.sp)
                }
            }
        }
    }
}

/** Load the image at [uri] and decode a Secret QR page string from it (off the main thread). */
private suspend fun decodeUri(context: android.content.Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        try {
            val bmp = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            } ?: return@withContext null
            QrPaging.decodeQrFromBitmap(bmp)
        } catch (_: Exception) {
            null   // unreadable image / not a QR — caller counts it as "nothing decoded"
        }
    }

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor   = Clr.Green,
    unfocusedBorderColor = Clr.Border,
    focusedTextColor     = Clr.TextPri,
    unfocusedTextColor   = Clr.TextPri,
    cursorColor          = Clr.Green
)
