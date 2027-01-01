package com.squeezecoin.pandorashield.share

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.squeezecoin.pandorashield.engine.ShieldLog
import com.squeezecoin.pandorashield.ui.VerdictCard
import com.squeezecoin.pandorashield.ui.theme.HoldAmber
import com.squeezecoin.pandorashield.ui.theme.Ink
import com.squeezecoin.pandorashield.ui.theme.Lemon
import com.squeezecoin.pandorashield.ui.theme.PandoraTheme
import kotlinx.coroutines.launch

class ShareCheckActivity : ComponentActivity() {
    private var result by mutableStateOf<ScanResult?>(null)
    private var error by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> intent.getStringExtra(Intent.EXTRA_TEXT)
        }.orEmpty()
        setContent {
            PandoraTheme {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Ink)
                        .verticalScroll(rememberScrollState())
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(20.dp)
                        .padding(bottom = 96.dp),
                ) {
                    Text("Pandora pre-sign check", color = Lemon)
                    Spacer(Modifier.height(12.dp))
                    when {
                        error != null -> Text(error ?: "", color = HoldAmber)
                        result == null -> Text("Checking free sources…", color = Color(0xFFF4F1DE))
                        else -> VerdictCard(result!!)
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
        if (text.isBlank()) {
            error = "Nothing to scan. Share a mint, link, or serialized transaction."
            return
        }
        lifecycleScope.launch {
            try {
                val mint = text.trim()
                if (com.squeezecoin.pandorashield.engine.Extractor.isSolanaAddress(mint)) {
                    val (scan, _) = PandoraApp.instance.repo.scanMintProgressive(mint, ScanKind.SHARE) { partial ->
                        result = partial
                    }
                    result = scan
                } else {
                    val (scan, _) = PandoraApp.instance.repo.scanAndStore(text, ScanKind.SHARE, localOnly = false)
                    result = scan
                }
            } catch (e: Exception) {
                ShieldLog.e("Share check failed", e)
                error = "Scan failed: ${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }
}
