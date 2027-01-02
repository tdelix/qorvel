package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.ui.CameraAccess
import io.github.zimbrel.qorvel.ui.CameraControl
import io.github.zimbrel.qorvel.ui.CameraPermission
import io.github.zimbrel.qorvel.ui.QrReader

/** A camera that sees what the test shows it. */
internal class FakeQrReader(permission: CameraPermission = CameraPermission.GIVEN) : QrReader {
    var permission by mutableStateOf(permission)

    /** How many times Android was to ask. */
    var asked = 0

    /** How many times the camera was taken, and whether it is held now. */
    var opened = 0
    var isHeld = false
    var hasLamp = true
    var canFocus = true
    lateinit var control: CameraControl
    private var onRead: (String) -> Unit = {}

    /** Several pictures of one code. */
    fun see(text: String) {
        check(isHeld) { "the camera is off" }
        repeat(3) { onRead(text) }
    }

    @Composable
    override fun rememberAccess() = object : CameraAccess {
        override val permission get() = this@FakeQrReader.permission

        override fun ask() {
            asked++
        }
    }

    @Composable
    override fun Picture(control: CameraControl, onRead: (String) -> Unit, modifier: Modifier) {
        SideEffect {
            this.control = control
            this.onRead = onRead
        }
        DisposableEffect(Unit) {
            opened++
            isHeld = true
            onDispose { isHeld = false }
        }
        LaunchedEffect(Unit) { control.opened(1f..4f, hasLamp, canFocus) }
        Box(modifier.size(300.dp, 400.dp))
    }
}
