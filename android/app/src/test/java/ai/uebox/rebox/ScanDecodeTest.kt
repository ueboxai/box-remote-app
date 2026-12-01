package ai.uebox.rebox

import ai.uebox.rebox.ui.pair.decodeLuminance
import com.google.zxing.BarcodeFormat
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 扫码解码：在合成的相机画面上解电脑屏幕那种配对码 */
class ScanDecodeTest {
    private val link =
        "https://token.uebox.ai/relay/h/AbCdEfGhIjKlMnOp/#k=abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ&code=ABCD2345&lan=192.168.31.88:17880"

    private fun reader() = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }

    /** 把码画进一帧 [width]×[height] 的亮度图：每格 [module] 像素，块和底的亮度给定，行宽带对齐的空白 */
    private fun frame(width: Int, height: Int, module: Int, dark: Int, light: Int, background: Int): Pair<ByteArray, Int> {
        val matrix = QRCodeWriter().encode(
            link,
            BarcodeFormat.QR_CODE,
            0,
            0,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2),
        )
        val stride = width + 64
        val data = ByteArray(stride * height) { background.toByte() }
        val side = matrix.width * module
        val left = (width - side) / 2
        val top = (height - side) / 2
        for (y in 0 until side) {
            for (x in 0 until side) {
                val on = matrix.get(x / module, y / module)
                data[(top + y) * stride + left + x] = (if (on) dark else light).toByte()
            }
        }
        return data to stride
    }

    @Test
    fun `small dense code in a 1080p frame`() {
        val (data, stride) = frame(1920, 1080, module = 4, dark = 40, light = 230, background = 120)
        assertEquals(link, decodeLuminance(reader(), data, stride, 1920, 1080, frame = 0))
    }

    @Test
    fun `low contrast screen`() {
        val (data, stride) = frame(1920, 1080, module = 5, dark = 110, light = 170, background = 140)
        assertEquals(link, decodeLuminance(reader(), data, stride, 1920, 1080, frame = 0))
    }

    @Test
    fun `inverted code is tried on alternate frames`() {
        val (data, stride) = frame(1280, 720, module = 5, dark = 230, light = 30, background = 30)
        assertNull(decodeLuminance(reader(), data, stride, 1280, 720, frame = 0))
        assertEquals(link, decodeLuminance(reader(), data, stride, 1280, 720, frame = 1))
    }
}
