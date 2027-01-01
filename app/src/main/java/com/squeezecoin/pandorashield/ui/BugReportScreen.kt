package com.squeezecoin.pandorashield.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.squeezecoin.pandorashield.BuildConfig
import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.engine.BugDeviceInfo
import com.squeezecoin.pandorashield.engine.BugReceiptInfo
import com.squeezecoin.pandorashield.engine.BugReportBuilder
import com.squeezecoin.pandorashield.engine.PandoraLog
import com.squeezecoin.pandorashield.ui.theme.Cream
import com.squeezecoin.pandorashield.ui.theme.Lemon
import com.squeezecoin.pandorashield.ui.theme.Mute
import java.io.File

@Composable
fun BugReportScreen(receipt: ReceiptEntity?, onBack: () -> Unit) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(if (receipt == null) "" else "wrong verdict") }
    var detail by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<String?>(null) }
    var screenshot by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        screenshot = uri
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(screenScrollPadding()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = onBack) { Text("Back", color = Lemon) }
        Text(if (receipt == null) "Report a bug" else "Report wrong verdict", color = Lemon, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        OutlinedTextField(
            value = title,
            onValueChange = { title = it; preview = null },
            label = { Text("Short title") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = detail,
            onValueChange = { detail = it; preview = null },
            label = { Text("What went wrong") },
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }) { Text(if (screenshot == null) "Add screenshot" else "Screenshot attached", color = Lemon) }
        Button(
            onClick = { preview = buildPreview(title, detail, receipt) },
            colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color(0xFF1A1600)),
        ) { Text("Preview report") }
        preview?.let { body ->
            Text("Preview. Nothing is sent until you tap Send.", color = Mute, fontSize = 12.sp)
            Text(body, color = Cream, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            Button(
                onClick = { sendReport(context, title, body, screenshot) },
                colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color(0xFF1A1600)),
            ) { Text("Send") }
            TextButton(onClick = { copyReport(context, body) }) { Text("Copy report", color = Lemon) }
        }
    }
}

private fun buildPreview(title: String, detail: String, receipt: ReceiptEntity?): String {
    val device = BugDeviceInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        androidRelease = Build.VERSION.RELEASE ?: "",
        sdkInt = Build.VERSION.SDK_INT,
        model = Build.MODEL ?: "",
    )
    val info = receipt?.let { BugReceiptInfo(it.receiptId, it.headline, it.reason, it.json) }
    return BugReportBuilder.build(title, detail, device, info, PandoraLog.snapshot())
}

private fun copyReport(context: Context, body: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Pandora bug report", body))
}

private fun sendReport(context: Context, title: String, body: String, screenshot: Uri?) {
    val dir = File(context.cacheDir, "bug-reports").apply { mkdirs() }
    val report = File(dir, "pandora-bug-report.txt").apply { writeText(body) }
    val shot = screenshot?.let { uri ->
        val extension = BugReportBuilder.screenshotExtension(context.contentResolver.getType(uri))
        val out = File(dir, "screenshot.$extension")
        context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
        out.takeIf { it.exists() }
    }
    val plan = BugReportBuilder.sendPlan(
        title,
        body,
        report.name,
        shot?.name,
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE,
    )
    val reportUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", report)
    val uris = arrayListOf(reportUri)
    if (shot != null) uris += FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shot)
    val intent = Intent(plan.action).apply {
        type = plan.mimeType
        putExtra(Intent.EXTRA_EMAIL, arrayOf(plan.to))
        putExtra(Intent.EXTRA_SUBJECT, plan.subject)
        putExtra(Intent.EXTRA_TEXT, plan.body)
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        clipData = ClipData.newUri(context.contentResolver, "pandora-bug", uris.first()).also { clip ->
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Send bug report"))
}
