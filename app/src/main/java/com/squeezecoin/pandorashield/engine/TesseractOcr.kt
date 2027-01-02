package com.squeezecoin.pandorashield.engine

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/**
 * On-device OCR with bundled tessdata_fast English.
 * The native Tesseract instance is released after every scan.
 */
object TesseractOcr {
    fun recognize(context: Context, bitmap: Bitmap): Pair<String, List<String>> {
        val dataRoot = ensureTessData(context)
        val tess = TessBaseAPI()
        return try {
            if (!tess.init(dataRoot.absolutePath, "eng")) {
                return "" to emptyList()
            }
            tess.setImage(bitmap)
            val text = tess.getUTF8Text().orEmpty()
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            text to lines
        } finally {
            tess.recycle()
        }
    }

    fun ensureTessData(context: Context): File {
        val root = File(context.filesDir, "tesseract")
        val trained = File(root, "tessdata/eng.traineddata")
        if (!trained.exists() || trained.length() == 0L) {
            trained.parentFile?.mkdirs()
            context.assets.open("tessdata/eng.traineddata").use { input ->
                trained.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return root
    }
}
