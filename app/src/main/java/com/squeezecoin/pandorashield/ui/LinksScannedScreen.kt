package com.squeezecoin.pandorashield.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squeezecoin.pandorashield.ui.theme.BlockRed
import com.squeezecoin.pandorashield.ui.theme.Cream
import com.squeezecoin.pandorashield.ui.theme.HoldAmber
import com.squeezecoin.pandorashield.ui.theme.Lemon
import com.squeezecoin.pandorashield.ui.theme.Mute
import com.squeezecoin.pandorashield.ui.theme.Panel
import com.squeezecoin.pandorashield.ui.theme.PassGreen

@Composable
fun LinksScannedScreen(
    rows: List<ScanListRow>,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(screenScrollPadding())) {
        TextButton(onClick = onBack) { Text("Back", color = Lemon) }
        Text("Links scanned", color = Lemon, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Text("${rows.size} counted", color = Mute, fontSize = 12.sp)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(bottom = 96.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (rows.isEmpty()) Text("No links scanned yet.", color = Mute)
            rows.forEach { row ->
                Card(
                    Modifier.fillMaxWidth().clickable { onOpen(row.receiptId) },
                    colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(row.title, color = Cream, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        Text(row.subtitle, color = Mute, fontSize = 12.sp)
                        Text(row.verdict, color = verdictColor(row.verdict), fontWeight = FontWeight.Bold)
                        Text(row.why, color = Mute, fontSize = 12.sp)
                        if (row.retrying) Text("Not verified yet · retry queued", color = Mute, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

internal fun verdictColor(verdict: String) = when (verdict) {
    "Scam-Blocked" -> BlockRed
    "Suspicious" -> HoldAmber
    "Not verified yet", "No red flags found" -> Mute
    "Legit" -> PassGreen
    else -> Cream
}
