package com.squeezecoin.pandorashield.engine

import android.graphics.BitmapFactory
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FossScanFixtureTest {
    private val squeeze = "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt"

    @Test
    fun qrFixtureDecodesWithZxing() {
        val bitmap = BitmapFactory.decodeFile(fixture("qr-squeeze-ca.png").absolutePath)
        assertThat(bitmap).isNotNull()
        val payload = QrDecoder.decodeBitmap(bitmap)
        assertThat(payload).isEqualTo(squeeze)
        assertThat(ScanCapture.fromQr(payload!!)).isEqualTo(squeeze)
    }

    @Test
    fun printedCaFixtureReadsWithTesseractAndBundledTessdata() {
        val image = fixture("printed-squeeze-ca.png")
        val tessdata = listOf(
            File("src/main/assets/tessdata"),
            File("app/src/main/assets/tessdata"),
        ).first { File(it, "eng.traineddata").exists() }
        val process = ProcessBuilder(
            "tesseract",
            image.absolutePath,
            "stdout",
            "--psm",
            "6",
        ).apply {
            environment()["TESSDATA_PREFIX"] = tessdata.absolutePath
            redirectErrorStream(true)
        }.start()
        val text = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        assertThat(code).isEqualTo(0)
        assertThat(text).contains(squeeze)
        val values = ScanCapture.fromRecordedOcr(text, text.lines())
        assertThat(values).contains(squeeze)
    }

    private fun fixture(name: String): File {
        val hit = listOf(
            File("src/test/resources/fixtures/$name"),
            File("app/src/test/resources/fixtures/$name"),
        ).firstOrNull { it.exists() }
        return hit ?: error("missing fixture $name")
    }
}
