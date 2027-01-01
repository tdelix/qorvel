package io.github.zimbrel.qorvel.mobile

import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceHolder
import io.github.zimbrel.qorvel.ui.readQr
import java.util.concurrent.Executor

/** The camera that codes are read by, and what it can do. */
internal class QrLens(val id: String, val size: PictureSize, val sensorTurn: Int, val zooms: ClosedFloatingPointRange<Float>, val hasLamp: Boolean, val sensor: SensorArea, val focuses: Set<Int>, val focusAreas: Int, val lightAreas: Int) {
    /** Android takes the lens for each zoom by itself, those of the device before what is made of their points. */
    val isZoomedByRatio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
}

/** One at the back first: null when none gives pictures to read, or when the system says nothing of them. */
internal fun CameraManager.lensToRead(): QrLens? = try {
    cameraIdList.map { it to getCameraCharacteristics(it) }.sortedBy { (_, about) -> if (about[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK) 0 else 1 }
        .firstNotNullOfOrNull { (id, about) -> lensOf(id, about) }
} catch (_: CameraAccessException) {
    null
} catch (_: RuntimeException) {
    // Some devices say what is not so of a camera that is not there.
    null
}

private fun lensOf(id: String, about: CameraCharacteristics): QrLens? {
    val given = about[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP] ?: return null
    val sensor = about[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE] ?: return null
    val read = given.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().toSet()
    val size = sizeToRead(given.getOutputSizes(SurfaceHolder::class.java).orEmpty().filter { it in read }.map { PictureSize(it.width, it.height) }) ?: return null
    val ratios = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) about[CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE]?.upper else about[CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM]
    return QrLens(
        id, size, about[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90, 1f..(ratios ?: 1f).coerceIn(1f, MOST_ZOOM), about[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true,
        SensorArea(0, 0, sensor.width(), sensor.height()), about[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES]?.toSet().orEmpty(),
        about[CameraCharacteristics.CONTROL_MAX_REGIONS_AF] ?: 0, about[CameraCharacteristics.CONTROL_MAX_REGIONS_AE] ?: 0,
    )
}

/**
 * The pictures of [lens] on [picture], and what their QR codes say to [onRead]. The camera is held from here to [close], which can come before it is there. All that is done with it is done on a thread of its
 * own; [onOpened], [onRead] and [onFailed] are called on that of the screen, and none of them after [close].
 */
internal class QrCamera(private val manager: CameraManager, private val lens: QrLens, private val picture: Surface, private val onOpened: () -> Unit, private val onRead: (String) -> Unit, private val onFailed: () -> Unit) {
    private val thread = HandlerThread("qr-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val screen = Handler(Looper.getMainLooper())
    private val pictures = ImageReader.newInstance(lens.size.width, lens.size.height, ImageFormat.YUV_420_888, HELD_PICTURES)

    /** Of the thread of the screen. */
    private var isLeft = false

    /** These are of the thread of the camera. */
    private var isClosed = false
    private var isOpening = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var luma = ByteArray(0)
    private var zoom = 1f
    private var isLit = false
    private var focus: SensorArea? = null

    init {
        handler.post(::open)
    }

    fun close() {
        isLeft = true
        handler.post(::shut)
    }

    fun zoomTo(zoom: Float) = change { this.zoom = zoom }

    fun light(isOn: Boolean) = change { isLit = isOn }

    /** Has the picture sharp at [x] and [y] of the screen, turned by [display] degrees; it follows what it sees again a moment later. */
    fun focusAt(x: Float, y: Float, display: Int): Unit = post {
        val seen = if (lens.isZoomedByRatio) lens.sensor else closer(lens.sensor, zoom)
        focus = areaAt(x, y, turnOf(lens.sensorTurn, display), shownOf(seen, lens.size))
        show()
        trigger()
        handler.removeCallbacksAndMessages(FOLLOWING)
        handler.postAtTime(::follow, FOLLOWING, SystemClock.uptimeMillis() + SHARP_FOR_MILLIS)
    }

    private fun follow() = guarded {
        focus = null
        show()
    }

    private fun change(what: () -> Unit) = post {
        what()
        show()
    }

    private fun post(what: () -> Unit) {
        handler.post { guarded(what) }
    }

    /** The camera can go at any time, whatever is asked of it. */
    private fun guarded(what: () -> Unit) {
        if (isClosed) return
        try {
            what()
        } catch (_: CameraAccessException) {
            fail()
        } catch (_: RuntimeException) {
            fail()
        }
    }

    private fun fail() {
        if (isClosed) return
        shut()
        tell(onFailed)
    }

    private fun tell(what: () -> Unit) {
        screen.post { if (!isLeft) what() }
    }

    private fun open() {
        if (isClosed) return
        isOpening = true
        try {
            manager.openCamera(lens.id, Opened(), handler)
        } catch (_: SecurityException) {
            // The user took the camera back since.
            isOpening = false
            fail()
        } catch (_: CameraAccessException) {
            isOpening = false
            fail()
        } catch (_: RuntimeException) {
            isOpening = false
            fail()
        }
    }

    /** Its thread ends once the camera is let go: one that comes late would be held for ever. */
    private fun shut() {
        if (isClosed) return
        isClosed = true
        handler.removeCallbacksAndMessages(FOLLOWING)
        session = null
        val held = device
        if (held != null) held.close() else if (!isOpening) end()
    }

    private fun end() {
        pictures.close()
        thread.quitSafely()
    }

    private inner class Opened : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            isOpening = false
            if (isClosed) return camera.close()
            device = camera
            guarded { begin(camera) }
        }

        override fun onDisconnected(camera: CameraDevice) = gone(camera)

        override fun onError(camera: CameraDevice, error: Int) = gone(camera)

        private fun gone(camera: CameraDevice) {
            isOpening = false
            device = camera
            if (isClosed) camera.close() else fail()
        }

        override fun onClosed(camera: CameraDevice) = end()
    }

    private fun begin(camera: CameraDevice) {
        pictures.setOnImageAvailableListener({ guarded(::read) }, handler)
        val state = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) = guarded {
                session = configured
                show()
                tell(onOpened)
            }

            override fun onConfigureFailed(refused: CameraCaptureSession) = fail()
        }
        val surfaces = listOf(picture, pictures.surface)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, surfaces.map(::OutputConfiguration), Executor { handler.post(it) }, state))
        } else {
            @Suppress("DEPRECATION")
            camera.createCaptureSession(surfaces, state, handler)
        }
    }

    /** From here on as the user last asked. */
    private fun show() {
        session?.setRepeatingRequest(request().build(), null, handler)
    }

    /** Looks once for what is sharp around the point that was touched. */
    private fun trigger() {
        if (!focusesOnTouch(lens.focuses)) return
        session?.capture(request().apply { set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START) }.build(), null, handler)
    }

    private fun request(): CaptureRequest.Builder = checkNotNull(device).createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
        addTarget(picture)
        addTarget(pictures.surface)
        val touched = focus
        focusOf(lens.focuses, isTouched = touched != null)?.let { set(CaptureRequest.CONTROL_AF_MODE, it) }
        if (touched != null) {
            val area = arrayOf(MeteringRectangle(touched.left, touched.top, touched.width, touched.height, MeteringRectangle.METERING_WEIGHT_MAX))
            if (lens.focusAreas > 0) set(CaptureRequest.CONTROL_AF_REGIONS, area)
            if (lens.lightAreas > 0) set(CaptureRequest.CONTROL_AE_REGIONS, area)
        }
        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        set(CaptureRequest.FLASH_MODE, if (isLit && lens.hasLamp) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        else set(CaptureRequest.SCALER_CROP_REGION, closer(lens.sensor, zoom).run { Rect(left, top, left + width, top + height) })
    }

    /** The last picture alone: those that came meanwhile are let go. */
    private fun read() {
        val said = pictures.acquireLatestImage()?.use { image ->
            val light = image.planes[0]
            val bytes = light.buffer
            // The last line may be shorter than the others.
            val needed = maxOf(bytes.remaining(), light.rowStride * image.height)
            if (luma.size < needed) luma = ByteArray(needed)
            bytes.get(luma, 0, bytes.remaining())
            readQr(luma, light.rowStride, image.width, image.height)
        } ?: return
        tell { onRead(said) }
    }

    private companion object {
        /** One that is read, and one that comes. */
        const val HELD_PICTURES = 2
        const val SHARP_FOR_MILLIS = 5_000L

        /** Names what is to be done once a focus was held long enough. */
        val FOLLOWING = Any()
    }
}

/** Past this, a hand does not hold a code in the picture. */
private const val MOST_ZOOM = 10f
