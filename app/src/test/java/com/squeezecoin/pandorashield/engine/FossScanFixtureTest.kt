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
        val bitmap = BitmapFactory.decodeFile(image.absolutePath)
        assertThat(bitmap).isNotNull()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val (text, lines) = TesseractOcr.recognize(context, bitmap)
        assertThat(text).contains(squeeze)
        val values = ScanCapture.fromRecordedOcr(text, lines)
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
