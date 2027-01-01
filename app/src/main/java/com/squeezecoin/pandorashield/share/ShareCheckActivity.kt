package com.squeezecoin.pandorashield.share

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.squeezecoin.pandorashield.MainActivity
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.ui.VerdictCard
import com.squeezecoin.pandorashield.ui.theme.Ink
import com.squeezecoin.pandorashield.ui.theme.Lemon
import com.squeezecoin.pandorashield.ui.theme.PandoraTheme
import kotlinx.coroutines.launch

class ShareCheckActivity : ComponentActivity() {
    private var result by mutableStateOf<ScanResult?>(null)
    private var receiptId by mutableStateOf<String?>(null)
    private var hash by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> intent.getStringExtra(Intent.EXTRA_TEXT)
        }.orEmpty()
        setContent {
            PandoraTheme {
                Column(Modifier.fillMaxSize().padding(20.dp)) {
                    Text("Pandora pre-sign check", color = Lemon)
                    Spacer(Modifier.height(12.dp))
                    val r = result
                    if (r == null) {
                        Text("Checking…")
                    } else {
                        VerdictCard(r)
                        Spacer(Modifier.height(8.dp))
                        Text("Receipt ${receiptId ?: "—"}")
                        Text("SHA-256 ${hash ?: "—"}")
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            startActivity(Intent(this@ShareCheckActivity, MainActivity::class.java))
                            finish()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color.Black),
                    ) { Text("Open shield") }
                }
            }
        }
        if (text.isNotBlank()) {
            lifecycleScope.launch {
                val (scan, receipt) = PandoraApp.instance.repo.scanAndStore(text, ScanKind.SHARE, localOnly = false)
                result = scan
                receiptId = receipt.receiptId
                hash = receipt.hash
            }
        }
    }
}
