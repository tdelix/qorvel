package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

internal actual fun sheetWindow(isSecret: Boolean): DialogProperties =
    DialogProperties(usePlatformDefaultWidth = false, securePolicy = if (isSecret) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)
