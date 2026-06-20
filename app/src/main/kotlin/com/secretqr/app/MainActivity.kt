package com.secretqr.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.secretqr.app.ui.SecretQrScreen
import com.secretqr.app.ui.theme.Clr
import com.secretqr.app.ui.theme.SecretQRTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // FLAG_SECURE blocks OS screenshots, screen recording, and the recents thumbnail.
        // This screen shows decrypted plaintext and secret-bearing QR pages, so we keep them
        // out of any system-owned capture surface. Saving/sharing the QR goes through
        // MediaStore / FileProvider (explicit user actions), which this flag does not affect.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )

        setContent {
            SecretQRTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Clr.Bg0) {
                    SecretQrScreen()
                }
            }
        }
    }
}
