package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.staticCompositionLocalOf

/** The clipboard of the device, for what is not to stay in it. What goes through it is never logged. */
interface SecretClipboard {
    /** Puts [text] there, told to the system as a secret where it can be; false when it is refused. */
    suspend fun put(text: String): Boolean

    /** Whether what was [put] last is still what is there; null when that cannot be known now, as from behind another app. */
    suspend fun isOurs(): Boolean?

    suspend fun clear()

    /** What is there, null without a text. For a gesture of the user alone: the system tells of it. */
    suspend fun read(): String?
}

/** Null where nothing is to be copied nor pasted by a button. */
internal val LocalSecretClipboard = staticCompositionLocalOf<SecretClipboard?> { null }
