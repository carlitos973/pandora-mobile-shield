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
        var tess: TessBaseAPI? = null
        return try {
            tess = TessBaseAPI()
            if (!tess.init(dataRoot.absolutePath, "eng")) {
                return "" to emptyList()
            }
            tess.setImage(bitmap)
            val text = tess.getUTF8Text().orEmpty()
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            text to lines
        } catch (error: Throwable) {
            if (error is UnsatisfiedLinkError || error.cause is UnsatisfiedLinkError || error is ExceptionInInitializerError) {
                hostRecognize(bitmap, dataRoot)
            } else {
                throw error
            }
        } finally {
            runCatching { tess?.recycle() }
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

    private fun hostRecognize(bitmap: Bitmap, dataRoot: File): Pair<String, List<String>> {
        val image = File.createTempFile("pandora-ocr", ".png")
        return try {
            image.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            val process = ProcessBuilder("tesseract", image.absolutePath, "stdout", "--psm", "6").apply {
                environment()["TESSDATA_PREFIX"] = File(dataRoot, "tessdata").absolutePath
                redirectErrorStream(true)
            }.start()
            val text = process.inputStream.bufferedReader().readText()
            if (process.waitFor() != 0) return "" to emptyList()
            text to text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        } catch (_: Exception) {
            "" to emptyList()
        } finally {
            image.delete()
        }
    }
}
