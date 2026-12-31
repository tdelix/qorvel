package io.github.zimbrel.qorvel.mobile

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.Settings
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.zimbrel.qorvel.ui.CameraAccess
import io.github.zimbrel.qorvel.ui.CameraControl
import io.github.zimbrel.qorvel.ui.CameraPermission
import io.github.zimbrel.qorvel.ui.QrReader
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull

/** Null on a device without a camera. */
internal fun qrReaderOf(context: Context): QrReader? = Camera2QrReader.takeIf { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }

private object Camera2QrReader : QrReader {
    @Composable
    override fun rememberAccess(): CameraAccess {
        val context = LocalContext.current
        val activity = LocalActivity.current
        val access = remember(context, activity) { AccessToCamera(context, activity) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), access::answered)
        access.asks = { launcher.launch(Manifest.permission.CAMERA) }
        // It may have been given in the settings meanwhile.
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access.look() }
        return access
    }

    @Composable
    override fun Picture(control: CameraControl, onRead: (String) -> Unit, modifier: Modifier) {
        val manager = LocalContext.current.getSystemService(CameraManager::class.java)
        val lens = remember(manager) { manager.lensToRead() }
        LaunchedEffect(lens) { if (lens == null) control.failed() }
        if (lens == null) return
        val latest by rememberUpdatedState(onRead)
        val view = LocalView.current
        val display = remember(view) { { (view.display?.rotation ?: Surface.ROTATION_0) * 90 } }
        // Read anew as the phone is turned.
        val isAcross = remember(LocalConfiguration.current) { turnOf(lens.sensorTurn, display()) % 180 == 0 }
        val held = remember(lens) { HeldCamera(control) { picture -> QrCamera(manager, lens, picture, { control.opened(lens.zooms, lens.hasLamp, focusesOnTouch(lens.focuses)) }, { latest(it) }, control::failed) } }
        val ratio = lens.size.run { width.toFloat() / height }
        AndroidView(
            factory = { context ->
                SurfaceView(context).apply {
                    // What it shows may be a code: no picture is taken of it, as of all that is around.
                    setSecure(true)
                    holder.setFixedSize(lens.size.width, lens.size.height)
                    holder.addCallback(held)
                }
            },
            modifier = modifier.aspectRatio(if (isAcross) ratio else 1 / ratio).clipToBounds(),
            onRelease = {
                it.holder.removeCallback(held)
                held.close()
            },
        )
        val camera = held.camera ?: return
        LaunchedEffect(camera) {
            // Neither before the camera is there: what it can do is not known.
            combine(snapshotFlow { control.zoom }, snapshotFlow { control.isLampOn }, ::Pair).collect { (zoom, isLit) ->
                camera.zoomTo(zoom)
                camera.light(isLit)
            }
        }
        LaunchedEffect(camera) { snapshotFlow { control.focus }.filterNotNull().collect { camera.focusAt(it.x, it.y, display()) } }
    }
}

/** The camera, for as long as there is a surface to show it on. */
@Stable
private class HeldCamera(private val control: CameraControl, private val open: (Surface) -> QrCamera) : SurfaceHolder.Callback {
    var camera: QrCamera? by mutableStateOf(null)
        private set

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    /** The camera looks at the size of the surface: it is there from here on. */
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (camera == null && holder.surface.isValid && !control.isFailed) camera = open(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = close()

    fun close() {
        camera?.close()
        camera = null
    }
}

@Stable
private class AccessToCamera(private val context: Context, private val activity: Activity?) : CameraAccess {
    var asks: () -> Unit = {}
    private val isGiven get() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    override var permission by mutableStateOf(if (isGiven) CameraPermission.GIVEN else CameraPermission.UNASKED)
        private set

    fun look() {
        if (isGiven) permission = CameraPermission.GIVEN else if (permission == CameraPermission.GIVEN) permission = CameraPermission.UNASKED
    }

    private val answers = CameraAnswers()

    /** Whether the user said no once, and Android asks once more. */
    private val wasRefusedOnce get() = activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true

    fun answered(given: Boolean) {
        permission = answers.after(given, wasRefusedOnce)
    }

    override fun ask() {
        if (permission != CameraPermission.BLOCKED) {
            answers.asking(wasRefusedOnce)
            return asks()
        }
        try {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        } catch (_: ActivityNotFoundException) {
            // The page says where it is all the same.
        }
    }
}
