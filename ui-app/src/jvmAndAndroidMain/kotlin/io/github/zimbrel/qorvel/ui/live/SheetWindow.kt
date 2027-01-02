package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.window.DialogProperties

/** Those of the window of a [Sheet]: as wide as what it is over, and left out of the pictures of the screen, where the system can, when it [isSecret]; as what is under it otherwise. */
internal expect fun sheetWindow(isSecret: Boolean): DialogProperties
