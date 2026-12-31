package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** What reads QR codes by the camera of the device; null where there is no camera to use. */
val LocalQrReader = staticCompositionLocalOf<QrReader?> { null }

/** The camera of the device: nothing of what it sees is kept, nor leaves it. */
interface QrReader {
    /** Whether the user lets the app use the camera, as it is now. */
    @Composable
    fun rememberAccess(): CameraAccess

    /** What the camera sees, in its own proportions, for as long as this is there. [onRead] gets what each picture of a QR code says, the same one several times over. */
    @Composable
    fun Picture(control: CameraControl, onRead: (String) -> Unit, modifier: Modifier)
}

enum class CameraPermission {
    /** Not asked for since this page is there. */
    UNASKED,
    GIVEN,

    /** It can be asked for again. */
    REFUSED,

    /** Android asks no more: only its settings can give it. */
    BLOCKED,
}

@Stable
interface CameraAccess {
    val permission: CameraPermission

    /** Has Android ask the user, or shows its settings when it asks no more. */
    fun ask()
}

/** What the user does with the camera, and what that one can do. */
@Stable
class CameraControl {
    /** From the widest to the closest, by whichever lens Android takes: those of the device first. */
    var zooms by mutableStateOf(1f..1f)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var hasLamp by mutableStateOf(false)
        private set
    var isLampOn by mutableStateOf(false)
        private set

    /** Whether a touch makes the picture sharp: some cameras look for nothing. */
    var canFocus by mutableStateOf(false)
        private set

    /** Where the picture is to be sharp, null as long as nobody touched it. */
    var focus: CameraFocus? by mutableStateOf(null)
        private set

    /** The camera does not answer, or another app took it. */
    var isFailed by mutableStateOf(false)
        private set

    /** The camera is there. */
    fun opened(zooms: ClosedFloatingPointRange<Float>, hasLamp: Boolean, canFocus: Boolean) {
        this.zooms = zooms
        this.hasLamp = hasLamp
        this.canFocus = canFocus
        zoom = zoom.coerceIn(zooms)
        isFailed = false
    }

    fun failed() {
        isFailed = true
        hasLamp = false
        isLampOn = false
    }

    fun zoomBy(factor: Float) {
        if (factor.isFinite() && factor > 0) zoom = (zoom * factor).coerceIn(zooms)
    }

    fun switchLamp() {
        isLampOn = hasLamp && !isLampOn
    }

    /** At [x] and [y] of the picture, from 0 to 1. */
    fun focusAt(x: Float, y: Float) {
        focus = CameraFocus(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
    }
}

/** One touch: another one at the same place is another one. */
class CameraFocus(val x: Float, val y: Float)

/** What the QR code in a picture says, null without one: [luma] has [height] lines of [width] bytes, [rowStride] bytes apart, each the light of one point. It can be turned any way. */
fun readQr(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
    val source = PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false)
    // By the light around each point, then by that of the whole picture: a screen in the dark is read by the second one.
    return listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source)).firstNotNullOfOrNull { binarizer ->
        try {
            QRCodeReader().decode(BinaryBitmap(binarizer), mapOf(DecodeHintType.TRY_HARDER to true)).text
        } catch (_: ReaderException) {
            null
        } catch (_: RuntimeException) {
            // Some that are damaged have the library fail otherwise.
            null
        }
    }
}
