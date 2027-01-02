package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_scan_allow
import io.github.zimbrel.qorvel.resources.vault_scan_blocked
import io.github.zimbrel.qorvel.resources.vault_scan_camera
import io.github.zimbrel.qorvel.resources.vault_scan_failed
import io.github.zimbrel.qorvel.resources.vault_scan_lamp_off
import io.github.zimbrel.qorvel.resources.vault_scan_lamp_on
import io.github.zimbrel.qorvel.resources.vault_scan_permission
import io.github.zimbrel.qorvel.resources.vault_scan_refused
import io.github.zimbrel.qorvel.resources.vault_scan_settings
import io.github.zimbrel.qorvel.resources.vault_scan_warning
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_help
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_in
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_only_help
import io.github.zimbrel.qorvel.resources.vault_scan_zoom_out
import io.github.zimbrel.qorvel.ui.CameraControl
import io.github.zimbrel.qorvel.ui.CameraPermission
import io.github.zimbrel.qorvel.ui.QrReader
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The camera, for the QR code of another device: Android asks for it as this comes on the screen, which the user just asked for.
 *
 * @param help where that code is.
 * @param wrong why what was read last is not the one, null before.
 * @param onRead gets each text once, as long as another one does not come; again when it gave false, for whoever was looking at another one.
 * @param isBusy whether what was read is being looked at: the camera goes on, for it may be another code.
 * @param shortCode the name of the way that needs no camera, to which [onShortCode] leads.
 */
@Composable
internal fun ScanPage(reader: QrReader, help: String, wrong: String?, onRead: (String) -> Boolean, shortCode: String, isBusy: Boolean = false, onShortCode: () -> Unit) = Column(Modifier.keepScreenOn(), Arrangement.spacedBy(12.dp)) {
    val access = reader.rememberAccess()
    LaunchedEffect(Unit) { if (access.permission == CameraPermission.UNASKED) access.ask() }
    Told(help)
    Told(stringResource(Res.string.vault_scan_warning))
    when (access.permission) {
        CameraPermission.GIVEN -> Camera(reader, wrong, isBusy, onRead)
        CameraPermission.UNASKED -> Allow(Res.string.vault_scan_permission, access::ask)
        CameraPermission.REFUSED -> {
            Fault(stringResource(Res.string.vault_scan_refused))
            Allow(Res.string.vault_scan_permission, access::ask)
        }
        CameraPermission.BLOCKED -> {
            Fault(stringResource(Res.string.vault_scan_blocked))
            GuideButton(stringResource(Res.string.vault_scan_settings), isMain = false, access::ask)
        }
    }
    if (!isBusy) GuideButton(shortCode, isMain = access.permission != CameraPermission.GIVEN, onShortCode)
}

@Composable
private fun Allow(why: StringResource, onAsk: () -> Unit) {
    Help(stringResource(why))
    GuideButton(stringResource(Res.string.vault_scan_allow), isMain = false, onAsk)
}

@Composable
private fun Camera(reader: QrReader, wrong: String?, isBusy: Boolean, onRead: (String) -> Boolean) {
    val control = remember { CameraControl() }
    var last by remember { mutableStateOf<String?>(null) }
    val latest by rememberUpdatedState(onRead)
    if (control.isFailed) return Fault(stringResource(Res.string.vault_scan_failed))
    val said = stringResource(Res.string.vault_scan_camera)
    if (isBusy) Busy() else wrong?.let { Fault(it) }
    Box(Modifier.fillMaxWidth().heightIn(max = PICTURE_HEIGHT), Alignment.Center) {
        reader.Picture(
            control,
            onRead = { read -> if (read != last && latest(read)) last = read },
            Modifier.semantics { contentDescription = said }.pointerInput(control) { gestures(control::zoomBy) { at -> control.focusAt(at.x / size.width, at.y / size.height) } },
        )
    }
    Help(stringResource(if (control.canFocus) Res.string.vault_scan_zoom_help else Res.string.vault_scan_zoom_only_help))
    Choices {
        GuideButton(stringResource(Res.string.vault_scan_zoom_in), isMain = false) { control.zoomBy(ZOOM_STEP) }
        GuideButton(stringResource(Res.string.vault_scan_zoom_out), isMain = false) { control.zoomBy(1 / ZOOM_STEP) }
        if (control.hasLamp) GuideButton(stringResource(if (control.isLampOn) Res.string.vault_scan_lamp_off else Res.string.vault_scan_lamp_on), isMain = false, control::switchLamp)
    }
}

/** Two fingers zoom, and one of them alone goes on scrolling the page; a touch that does not move is told by [onTouch]. */
private suspend fun PointerInputScope.gestures(onZoom: (Float) -> Unit, onTouch: (Offset) -> Unit) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false).position
    var isTouch = true
    do {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) {
            isTouch = false
            onZoom(event.calculateZoom())
            event.changes.forEach { it.consume() }
        }
        if (event.changes.any { it.isConsumed || (it.position - first).getDistance() > viewConfiguration.touchSlop }) isTouch = false
    } while (event.changes.any { it.pressed })
    if (isTouch) onTouch(first)
}

private const val ZOOM_STEP = 1.5f

/** The page has its buttons under it. */
private val PICTURE_HEIGHT = 420.dp
