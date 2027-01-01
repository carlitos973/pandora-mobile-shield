package com.squeezecoin.pandorashield.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import java.io.File
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.squeezecoin.pandorashield.engine.PandoraLog
import com.squeezecoin.pandorashield.engine.ScanCapture
import com.squeezecoin.pandorashield.ui.theme.Cream
import com.squeezecoin.pandorashield.ui.theme.Lemon
import com.squeezecoin.pandorashield.ui.theme.Mute
import java.util.concurrent.Executors

data class ScanHit(
    val source: String,
    val values: List<String>,
    val selected: String,
)

@Composable
fun ScanCaptureControls(
    busy: Boolean,
    onHit: (ScanHit) -> Unit,
    onRun: () -> Unit,
    onScanStart: () -> Unit = {},
) {
    val context = LocalContext.current
    var showQr by remember { mutableStateOf(false) }
    var captureMessage by remember { mutableStateOf<String?>(null) }
    var captureUri by remember { mutableStateOf<Uri?>(null) }
    fun beginCapture() {
        captureMessage = null
        onScanStart()
    }
    fun onCaptureMessage(message: String) {
        onScanStart()
        captureMessage = message
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) ocrUri(context, uri, onHit, ::onCaptureMessage)
    }
    val fallbackPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) ocrUri(context, uri, onHit, ::onCaptureMessage)
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = captureUri
        if (ScanCapture.acceptFullResCapture(saved, uri?.toString()) && uri != null) {
            ocrUri(context, uri, onHit, ::onCaptureMessage)
        } else if (!saved) {
            onCaptureMessage(ScanCapture.OCR_FAILED)
        }
    }
    fun launchFullPhoto() {
        val dir = File(context.cacheDir, "bug-reports").apply { mkdirs() }
        val file = File(dir, ScanCapture.FULL_RES_CAPTURE)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        captureUri = uri
        photo.launch(uri)
    }
    fun openPicker() {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) showQr = true else openPicker()
    }
    val photoPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchFullPhoto() else openPicker()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onRun,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color(0xFF1A1600)),
            ) { Text(if (busy) "Checking…" else "Run Pandora check") }
            OutlinedButton(
                onClick = {
                    beginCapture()
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    if (granted) showQr = true else cameraPermission.launch(Manifest.permission.CAMERA)
                },
                enabled = !busy,
            ) { Text("Scan QR", color = Lemon) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    beginCapture()
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    if (granted) launchFullPhoto() else photoPermission.launch(Manifest.permission.CAMERA)
                },
                enabled = !busy,
            ) { Text("Photo", color = Lemon) }
            IconButton(
                onClick = {
                    beginCapture()
                    openPicker()
                    // GetContent remains available if the photo picker is missing.
                    if (Build.VERSION.SDK_INT < 19) fallbackPicker.launch("image/*")
                },
                enabled = !busy,
            ) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = "Gallery or screenshot", tint = Lemon)
            }
        }
        captureMessage?.let { message ->
            Text(message, color = Cream, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    beginCapture()
                    openPicker()
                }) { Text("Try again", color = Lemon) }
                TextButton(onClick = { captureMessage = null }) { Text("Paste instead", color = Lemon) }
            }
        }
        if (showQr) {
            ScanQrPreview(
                onDecoded = { raw ->
                    val value = ScanCapture.fromQr(raw) ?: return@ScanQrPreview
                    showQr = false
                    onHit(ScanHit("qr", listOf(value), value))
                },
                onClose = { showQr = false },
            )
        }
    }
}

@Composable
fun ScanCandidateBar(
    hit: ScanHit,
    onPick: (String) -> Unit,
    onCheck: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(ScanCapture.candidateLine(hit.source, hit.values), color = Cream, fontSize = 14.sp)
        if (hit.values.size > 1) {
            hit.values.forEach { value ->
                TextButton(onClick = { onPick(value) }) {
                    Text(if (value == hit.selected) "• ${ScanCapture.shortLabel(value)}" else ScanCapture.shortLabel(value), color = Lemon)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onCheck,
                colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color(0xFF1A1600)),
            ) { Text("Check now") }
            TextButton(onClick = onEdit) { Text("Edit", color = Lemon) }
        }
        Text("Nothing is checked until you tap Check now.", color = Mute, fontSize = 12.sp)
    }
}

@Composable
private fun ScanQrPreview(onDecoded: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    var hint by remember { mutableStateOf<String?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        delay(4_000)
        if (hint == null) hint = ScanCapture.NO_QR_HINT
    }
    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }
    Column {
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(240.dp),
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                providerFuture.addListener({
                    val provider = providerFuture.get()
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    val scanner = BarcodeScanning.getClient(
                        BarcodeScannerOptions.Builder()
                            .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_AZTEC, Barcode.FORMAT_DATA_MATRIX)
                            .build(),
                    )
                    analysis.setAnalyzer(executor) { image ->
                        decodeBarcode(scanner, image, onDecoded) { scanError = ScanCapture.OCR_FAILED }
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            },
        )
        hint?.let { Text(it, color = Mute, fontSize = 12.sp) }
        scanError?.let { Text(it, color = Cream, fontSize = 12.sp) }
        TextButton(onClick = onClose) { Text("Close camera", color = Lemon) }
    }
}

private fun decodeBarcode(
    scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
    image: ImageProxy,
    onDecoded: (String) -> Unit,
    onFailure: () -> Unit,
) {
    val media = image.image
    if (media == null) {
        image.close()
        return
    }
    val input = InputImage.fromMediaImage(media, image.imageInfo.rotationDegrees)
    scanner.process(input)
        .addOnSuccessListener { codes ->
            codes.firstOrNull()?.rawValue?.takeIf { it.isNotBlank() }?.let(onDecoded)
        }
        .addOnFailureListener { onFailure() }
        .addOnCompleteListener { image.close() }
}

private fun ocrUri(
    context: android.content.Context,
    uri: Uri,
    onHit: (ScanHit) -> Unit,
    onMessage: (String) -> Unit,
) {
    PandoraLog.i("PandoraScan", "input uri=$uri")
    val bitmap = try {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
            }
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }
    } catch (error: Exception) {
        PandoraLog.i("PandoraScan", "decode failed uri=$uri ${error.javaClass.simpleName}: ${error.message}")
        onMessage(ScanCapture.OCR_FAILED)
        return
    }
    scanBitmap(softwareBitmap(bitmap), uri.toString(), onHit, onMessage)
}

private fun softwareBitmap(bitmap: Bitmap): Bitmap {
    if (bitmap.config != Bitmap.Config.HARDWARE) return bitmap
    return bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
}

private fun scanBitmap(
    bitmap: Bitmap,
    uri: String,
    onHit: (ScanHit) -> Unit,
    onMessage: (String) -> Unit,
) {
    PandoraLog.i("PandoraScan", "bitmap size=${bitmap.width}x${bitmap.height} config=${bitmap.config} uri=$uri")
    val image = InputImage.fromBitmap(bitmap, 0)
    val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_AZTEC, Barcode.FORMAT_DATA_MATRIX)
            .build(),
    )
    scanner.process(image)
        .addOnSuccessListener { codes ->
            val raw = codes.firstOrNull()?.rawValue?.takeIf { it.isNotBlank() }
            PandoraLog.i("PandoraScan", "barcode count=${codes.size} raw=${raw.orEmpty().take(200)}")
            val qr = raw?.let { ScanCapture.fromQr(it) }
            if (qr != null) {
                PandoraLog.i("PandoraScan", "candidates found qr=$qr")
                onHit(ScanHit("qr", listOf(qr), qr))
            } else {
                ocrBitmap(image, onHit, onMessage)
            }
        }
        .addOnFailureListener { error ->
            PandoraLog.i("PandoraScan", "barcode failed ${error.javaClass.simpleName}: ${error.message}")
            ocrBitmap(image, onHit, onMessage)
        }
}

private fun ocrBitmap(image: InputImage, onHit: (ScanHit) -> Unit, onMessage: (String) -> Unit) {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        .process(image)
        .addOnSuccessListener { text ->
            val lines = recordedLines(text)
            val raw = text.text.orEmpty()
            PandoraLog.i(
                "PandoraScan",
                "raw recognized text length=${raw.length} first200=${ScanCapture.scanPreview(raw)} lines=${lines.size}",
            )
            val values = ScanCapture.fromRecordedOcr(raw, lines)
            PandoraLog.i("PandoraScan", "candidates found=${values.joinToString(",")}")
            val message = ScanCapture.ocrMessage(values, failed = false)
            if (message != null) onMessage(message)
            else onHit(ScanHit("ocr", values, values.first()))
        }
        .addOnFailureListener { error ->
            PandoraLog.i("PandoraScan", "ocr exception ${error.javaClass.simpleName}: ${error.message}")
            onMessage(ScanCapture.ocrMessage(emptyList(), failed = true) ?: ScanCapture.OCR_FAILED)
        }
}

private fun recordedLines(text: Text): List<String> {
    val lines = mutableListOf<String>()
    text.textBlocks.forEach { block ->
        block.lines.forEach { line ->
            line.text.takeIf { it.isNotBlank() }?.let { lines += it }
        }
        if (block.lines.isEmpty() && block.text.isNotBlank()) lines += block.text
    }
    if (lines.isEmpty() && text.text.isNotBlank()) lines += text.text.lines()
    return lines
}
