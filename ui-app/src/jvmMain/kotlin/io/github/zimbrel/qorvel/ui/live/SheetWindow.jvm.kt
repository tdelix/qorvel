package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.window.DialogProperties

internal actual fun sheetWindow(isSecret: Boolean): DialogProperties = DialogProperties(usePlatformDefaultWidth = false)
